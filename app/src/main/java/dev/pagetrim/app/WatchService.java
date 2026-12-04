package dev.pagetrim.app;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class WatchService extends Service {
  public enum Mode {
    OFF,
    ALERT_ONLY,
    ROOT_RECLAIM,
    LOCAL_RECLAIM;

    static Mode fromPreference(String name) {
      if (ROOT_RECLAIM.name().equals(name)) return ROOT_RECLAIM;
      if (LOCAL_RECLAIM.name().equals(name)) return LOCAL_RECLAIM;
      return ALERT_ONLY;
    }
  }

  public static final String ACTION_CONFIGURE = "dev.pagetrim.app.watch.CONFIGURE";
  private static final String TAG = "PageTrimWatch";
  private static final String ACTION_START = "dev.pagetrim.app.watch.START";
  private static final String ACTION_STOP = "dev.pagetrim.app.watch.STOP";
  static final String ACTION_BOOT_RESUME = "dev.pagetrim.app.watch.BOOT_RESUME";
  private static final String EXTRA_THRESHOLD = "threshold";
  private static final String EXTRA_USED = "used_percent";
  private static final String EXTRA_THRESHOLD_ENABLED = "threshold_enabled";
  private static final String EXTRA_INTERVAL = "interval_minutes";
  private static final String EXTRA_INTERVAL_ENABLED = "interval_enabled";
  private static final String EXTRA_LOW_MEMORY_ONLY = "low_memory_only";
  private static final String EXTRA_MODE = "mode";
  private static final String ALERT_CHANNEL = "low_memory_alerts";
  private static final int ALERT_ID = 105;
  private static final String CHANNEL = "memory_watch";
  private static final int NOTIFICATION_ID = 104;

  private static final String PREFS = "memory_watch";
  static final String SESSION = "watch_running_session";
  private static final String DEADLINE = "next_interval_elapsed";
  private static final String ARMED = "threshold_armed";
  private static final String PSI_ARMED = "psi_armed";
  private static final String UI_STOP = "stop_from_ui";
  private static volatile long userRequest;
  private static boolean startPending;

  private static final String LAST_ATTEMPT = "last_attempt_elapsed_ms";
  private static final String LAST_ALERT = "last_alert_elapsed_ms";
  private static final Object ATTEMPT_LOCK = new Object();

  private static volatile Mode activeMode = Mode.OFF;
  private final Handler main = new Handler(Looper.getMainLooper());
  private volatile Sampler sampler;
  private final BroadcastReceiver shutdown = new BroadcastReceiver() {
    @Override public void onReceive(Context context, Intent intent) {
      if (Intent.ACTION_SHUTDOWN.equals(intent.getAction())) WatchBootReceiver.markShutdown(context);
    }
  };

  @Override public void onCreate() {
    super.onCreate();
    IntentFilter filter = new IntentFilter(Intent.ACTION_SHUTDOWN);
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(shutdown, filter, Context.RECEIVER_NOT_EXPORTED);
    else registerReceiver(shutdown, filter);
  }


  // All user commands originate on the main thread. Workers only compare the request id.
  static long beginUserRequest() { return ++userRequest; }
  static boolean isLatestRequest(long request) { return request == userRequest; }

  public static boolean isRunning() {
    return activeMode != Mode.OFF;
  }

  public static Mode mode() {
    return activeMode;
  }

  public static boolean notificationsEnabled(Context context, Mode mode) {
    if (mode == null || mode == Mode.OFF) return false;
    if (Build.VERSION.SDK_INT >= 33
        && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return false;
    NotificationManager manager = context.getSystemService(NotificationManager.class);
    if (manager == null || !manager.areNotificationsEnabled()) return false;
    if (Build.VERSION.SDK_INT < 26) return true;
    return channelEnabled(manager, CHANNEL)
        && (mode != Mode.ALERT_ONLY || channelEnabled(manager, ALERT_CHANNEL));
  }

  private static boolean channelEnabled(NotificationManager manager, String id) {
    NotificationChannel channel = manager.getNotificationChannel(id);
    return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
  }

  public static void start(Context context, int thresholdPercent) {
    start(context, thresholdPercent, Mode.ROOT_RECLAIM);
  }

  public static void start(Context context, int thresholdPercent, Mode mode) {
    if (!validThreshold(thresholdPercent))
      throw new IllegalArgumentException("低内存阈值必须为 5%、8% 或 10%。");
    start(context, new WatchConfig(true, 100 - thresholdPercent, false, 30, mode));
  }

  public static void start(Context context, WatchConfig config) {
    if (config == null || !config.hasTriggers()) {
      throw new IllegalArgumentException("请至少启用一个触发条件。");
    }
    if (!notificationsEnabled(context, config.mode)) {
      throw new IllegalStateException("请允许应用发送通知，并开启相应的通知类别。");
    }
    Intent request = new Intent(context, WatchService.class).setAction(ACTION_START)
        .putExtra(EXTRA_USED, config.usedPercent)
        .putExtra(WatchConfig.PSI_ENABLED, config.pressureEnabled)
        .putExtra(WatchConfig.PSI_PERCENT, config.pressurePercent)
        .putExtra(EXTRA_THRESHOLD_ENABLED, config.thresholdEnabled)
        .putExtra(EXTRA_INTERVAL, config.intervalMinutes)
        .putExtra(EXTRA_INTERVAL_ENABLED, config.intervalEnabled)
        .putExtra("local_scopes", config.localScopes)
        .putExtra(EXTRA_LOW_MEMORY_ONLY, config.lowMemoryOnly)
        .putExtra(EXTRA_MODE, config.mode.name());
    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(request);
    else context.startService(request);
    startPending = true;
  }

  public static void stop(Context context) {
    beginUserRequest();
    Intent command = new Intent(context, WatchService.class);
    if (startPending || isRunning()) {
      // Deliver in start order, even when the initial foreground promotion is still pending.
      context.startService(command.setAction(ACTION_STOP).putExtra(UI_STOP, true));
    } else {
      clearSession(context);
      context.stopService(command);
    }
  }

  private static void clearSession(Context context) {
    synchronized (ATTEMPT_LOCK) {
      context.getSharedPreferences(SESSION, MODE_PRIVATE).edit().clear().commit();
    }
  }

  static WatchConfig restoredConfig(SharedPreferences session) {
    if (!session.getBoolean("running", false)) return null;
    // Never derive permission to restart from editable preferences or last-used root settings.
    return new WatchConfig(
        session.getBoolean("threshold_enabled", false), session.getInt("used_percent", -1),
        session.getBoolean("interval_enabled", false), session.getInt("interval_minutes", -1),
        Mode.valueOf(session.getString("action_mode", "")), session.getBoolean("low_memory_only", false),
        session.getInt("local_scopes", 0), session.getBoolean(WatchConfig.PSI_ENABLED, false),
        session.getInt(WatchConfig.PSI_PERCENT, WatchConfig.DEFAULT_PSI_PERCENT));
  }

  private void finishSession(int startId) {
    cancelSampling();
    MonitorExitMarker.changed(this, Mode.OFF);
    clearSession(this);
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf(startId);
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    String action = intent == null ? null : intent.getAction();
    startPending = false;
    if (ACTION_STOP.equals(action)) {
      if (!intent.getBooleanExtra(UI_STOP, false)) beginUserRequest();
      finishSession(startId);
      return START_NOT_STICKY;
    }
    try {
      SharedPreferences session = getSharedPreferences(SESSION, MODE_PRIVATE);
      WatchConfig config;
      boolean fromBoot = ACTION_BOOT_RESUME.equals(action);
      if (fromBoot && !WatchBootReceiver.shouldResume(this)) {
        if (isRunning()) return START_STICKY;
        stopSelf(startId);
        return START_NOT_STICKY;
      }
      if (intent == null || fromBoot) {
        config = restoredConfig(session);
        if (config == null) {
          finishSession(startId);
          return START_NOT_STICKY;
        }
      } else if (ACTION_START.equals(action)) {
        Mode mode = Mode.valueOf(intent.getStringExtra(EXTRA_MODE));
        if (intent.hasExtra(EXTRA_USED)) {
          config = new WatchConfig(intent.getBooleanExtra(EXTRA_THRESHOLD_ENABLED, false),
              intent.getIntExtra(EXTRA_USED, -1), intent.getBooleanExtra(EXTRA_INTERVAL_ENABLED, false),
              intent.getIntExtra(EXTRA_INTERVAL, -1), mode, intent.getBooleanExtra(EXTRA_LOW_MEMORY_ONLY, false),
              intent.getIntExtra("local_scopes", 0), intent.getBooleanExtra(WatchConfig.PSI_ENABLED, false),
              intent.getIntExtra(WatchConfig.PSI_PERCENT, WatchConfig.DEFAULT_PSI_PERCENT));
        } else {
          int threshold = intent.getIntExtra(EXTRA_THRESHOLD, -1);
          if (!validThreshold(threshold)) throw new IllegalArgumentException("阈值无效");
          config = new WatchConfig(true, 100 - threshold, false, 30, mode);
        }
      } else {
        throw new IllegalArgumentException("监控请求无效。");
      }
      if (!config.hasTriggers()) throw new IllegalArgumentException("没有启用的触发条件");
      Notification notification = createNotification(config);
      if (Build.VERSION.SDK_INT >= 34) {
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
      } else {
        startForeground(NOTIFICATION_ID, notification);
      }
      if (!notificationsEnabled(this, config.mode))
        throw new IllegalStateException("系统通知或监控通知类别已关闭。");
      synchronized (ATTEMPT_LOCK) {
        if (sampler == null || !sampler.config.sameSettings(config)) {
          cancelSampling();
          if (fromBoot && !getSharedPreferences(PREFS, MODE_PRIVATE).edit()
              .remove(LAST_ATTEMPT).remove(LAST_ALERT).remove("last_local_attempt_elapsed_ms").commit())
            throw new IllegalStateException("本次启动的监控计时无法重置。");
          Sampler next = new Sampler(config);
          sampler = next;
          if (intent == null) {
            next.timing.resume(session.getLong(DEADLINE, -1L), session.getBoolean(ARMED, true),
                session.getBoolean(PSI_ARMED, true));
          } else if (!config.write(session.edit()).remove(WatchBootReceiver.SHUTDOWN_BOOT).putBoolean("running", true)
              .putLong(DEADLINE, next.timing.intervalDeadline()).putBoolean(ARMED, true).putBoolean(PSI_ARMED, true).commit()) {
            throw new IllegalStateException("无法保存本次运行的监控配置。");
          }
          next.scheduleNext(next.timing.delay(SystemClock.elapsedRealtime()));
        }
        activeMode = config.mode;
      }
      MonitorExitMarker.changed(this, config.mode);
      MemoryWidget.refreshInstalled(this);
      if (fromBoot) History.add(this, "开机监控已恢复", "首次解锁后恢复关机前的监控，重新开始计时。");
      else if (intent != null) config.save(this);
      else History.add(this, "后台监控已恢复", "Android 重新创建了监控服务，继续本次配置。");
      return START_STICKY;
    } catch (RuntimeException failure) {
      History.add(this, "监控启动失败", errorDetail(failure));
      finishSession(startId);
      return START_NOT_STICKY;
    }
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public void onDestroy() {
    unregisterReceiver(shutdown);
    cancelSampling();
    MonitorExitMarker.changed(this, Mode.OFF);
    MemoryWidget.refreshInstalled(this);
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }

  private void cancelSampling() {
    activeMode = Mode.OFF;
    Sampler current = sampler;
    sampler = null;
    getSystemService(NotificationManager.class).cancel(ALERT_ID);
    if (current != null) current.worker.shutdownNow();
  }

  private Notification createNotification(WatchConfig config) {
    Mode mode = config.mode;
    NotificationManager manager = getSystemService(NotificationManager.class);
    if (Build.VERSION.SDK_INT >= 26) {
      manager.createNotificationChannel(
          new NotificationChannel(CHANNEL, "内存监控", NotificationManager.IMPORTANCE_LOW));
      if (mode == Mode.ALERT_ONLY) {
        manager.createNotificationChannel(
            new NotificationChannel(ALERT_CHANNEL, "低运存提醒", NotificationManager.IMPORTANCE_DEFAULT));
      }
    }
    Intent stop = new Intent(this, WatchService.class).setAction(ACTION_STOP);
    PendingIntent stopAction =
        PendingIntent.getService(
            this, 0, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    String operation = " · 仅提醒";
    if (mode == Mode.LOCAL_RECLAIM) operation = " · 仅回收落叶自身运存";
    if (mode == Mode.ROOT_RECLAIM) operation = config.lowMemoryOnly
        ? " · 系统低内存时回收文件页" : " · 仅回收文件页缓存";
    Notification.Builder builder =
        notificationBuilder(CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name) + " 正在监控可用内存")
            .setContentText(summary(config) + operation)
            .setContentIntent(openApp(false))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null, "调整", openApp(true)).build())
            .addAction(new Notification.Action.Builder(null, "停止", stopAction).build());
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    }
    return builder.build();
  }

  private Notification.Builder notificationBuilder(String channel) {
    if (Build.VERSION.SDK_INT >= 26) return new Notification.Builder(this, channel);
    return new Notification.Builder(this).setPriority(CHANNEL.equals(channel)
        ? Notification.PRIORITY_LOW : Notification.PRIORITY_DEFAULT);
  }

  private PendingIntent openApp(boolean configure) {
    Intent open = new Intent(this, MainActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    if (configure) open.setAction(ACTION_CONFIGURE);
    return PendingIntent.getActivity(
        this, configure ? 1 : 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static String summary(WatchConfig config) {
    java.util.ArrayList<String> conditions = new java.util.ArrayList<>(3);
    if (config.thresholdEnabled) conditions.add("已用 ≥ " + config.usedPercent + "%");
    if (config.pressureEnabled) conditions.add("内存压力 ≥ " + config.pressurePercent + "%");
    if (config.intervalEnabled) conditions.add("每 " + config.intervalMinutes + " 分钟");
    return android.text.TextUtils.join(" 或 ", conditions);
  }

  private static boolean validThreshold(int threshold) {
    return threshold == 5 || threshold == 8 || threshold == 10;
  }

  static String errorDetail(Exception error) {
    String message = error.getMessage();
    if (message == null || message.trim().isEmpty()) return error.getClass().getSimpleName();
    return message.length() > 160 ? message.substring(0, 160) : message;
  }

  private final class Sampler implements Runnable {
    private final WatchConfig config;
    private final WatchTiming timing;
    private boolean reportedMissingPressure;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();

    Sampler(WatchConfig config) {
      this.config = config;
      timing = new WatchTiming(config.thresholdEnabled, config.usedPercent, config.intervalEnabled,
          config.intervalMinutes, config.pressureEnabled, config.pressurePercent, SystemClock.elapsedRealtime());
    }

    private void scheduleNext(long delay) {
      if (inactive() || worker.isShutdown()) return;
      try {
        worker.schedule(this, delay, TimeUnit.MILLISECONDS);
      } catch (RejectedExecutionException closed) {
        if (!worker.isShutdown()) throw closed;
      }
    }

    @Override public void run() {
      if (inactive()) return;
      try {
        sample();
      } catch (RuntimeException error) {
        Log.w(TAG, "Memory sampling failed", error);
        scheduleNext(WatchTiming.SAMPLE_MS);
        return;
      }
      scheduleNext(timing.delay(SystemClock.elapsedRealtime()));
    }

    private void sample() {
      if (!notificationsEnabled(WatchService.this, config.mode)) {
        main.post(this::stopForBlockedNotifications);
        return;
      }
      long now = SystemClock.elapsedRealtime();
      double used = Double.NaN;
      double psi = Double.NaN;
      MemStats stats = null;
      if ((config.thresholdEnabled || config.pressureEnabled) && timing.sampleDue(now)) {
        try {
          stats = MemStats.read(WatchService.this);
          psi = stats.psiSome;
          if (stats.total > 0 && stats.available >= 0 && stats.available <= stats.total) {
            used = 100.0 * (stats.total - stats.available) / stats.total;
          }
        } catch (RuntimeException error) {
          Log.w(TAG, "Memory counters unavailable", error);
        }
      }
      LongMemoryLog.observe(WatchService.this, now, stats);
      if (config.pressureEnabled && timing.sampleDue(now) && !(psi >= 0) && !reportedMissingPressure) {
        reportedMissingPressure = true;
        History.add(WatchService.this, "内存压力读数不可用", "当前无法读取内核 PSI。本次采样跳过压力条件，其他触发条件继续检查。");
      }
      boolean guarded = config.lowMemoryOnly && config.mode != Mode.ALERT_ONLY;
      boolean checkDue = timing.intervalDue(now) || ((config.thresholdEnabled || config.pressureEnabled) && timing.sampleDue(now));
      boolean pressureAllows = !guarded || !checkDue || systemLowMemory();
      String key = config.mode == Mode.LOCAL_RECLAIM ? "last_local_attempt_elapsed_ms"
          : config.mode == Mode.ALERT_ONLY ? LAST_ALERT : LAST_ATTEMPT;
      boolean wasArmed = timing.isArmed();
      boolean wasPressureArmed = timing.isPressureArmed();
      int reasons;
      synchronized (ATTEMPT_LOCK) {
        if (inactive()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        long previousDeadline = timing.intervalDeadline();
        reasons = timing.tick(now, used, psi, prefs.getLong(key, -1L), pressureAllows);
        if (previousDeadline != timing.intervalDeadline() || wasArmed != timing.isArmed()
            || wasPressureArmed != timing.isPressureArmed()) {
          boolean saved = getSharedPreferences(SESSION, MODE_PRIVATE).edit()
              .putLong(DEADLINE, timing.intervalDeadline()).putBoolean(ARMED, timing.isArmed())
              .putBoolean(PSI_ARMED, timing.isPressureArmed()).commit();
          if (!saved) {
            main.post(() -> {
              if (sampler == this) stopForFailure("无法保存监控计时。");
            });
            return;
          }
        }
        int thresholdBits = WatchTiming.THRESHOLD | WatchTiming.PRESSURE;
        if ((reasons & thresholdBits) != 0 && !prefs.edit().putLong(key, now).commit()) {
          reasons &= ~thresholdBits;
        }
      }
      if ((!wasArmed || !wasPressureArmed) && timing.isArmed() && timing.isPressureArmed()
          && !config.intervalEnabled && config.mode == Mode.ALERT_ONLY) {
        main.post(() -> {
          if (sampler == this) getSystemService(NotificationManager.class).cancel(ALERT_ID);
        });
      }
      if (reasons == 0 || inactive()) return;
      java.util.ArrayList<String> triggers = new java.util.ArrayList<>(3);
      if ((reasons & WatchTiming.THRESHOLD) != 0) {
        triggers.add(String.format(Locale.ROOT, "已用运存 %.1f%%，阈值 %d%%", used, config.usedPercent));
      }
      if ((reasons & WatchTiming.PRESSURE) != 0) {
        triggers.add(String.format(Locale.ROOT, "连续 3 次内存压力达标，PSI some avg10 %.2f%%，阈值 %d%%", psi, config.pressurePercent));
      }
      if ((reasons & WatchTiming.INTERVAL) != 0) triggers.add("已到 " + config.intervalMinutes + " 分钟间隔");
      String detail = android.text.TextUtils.join("；", triggers);
      if (config.mode == Mode.ALERT_ONLY) {
        int alertReasons = reasons;
        main.post(() -> postAlert(alertReasons, detail));
        return;
      }
      if (config.mode == Mode.LOCAL_RECLAIM) {
        synchronized (RamController.class) {
          if (inactive()) return;
          if (guarded && (!pressureAllows || !systemLowMemory())) {
            History.add(WatchService.this, "自身回收已跳过", detail + "。系统未报告低内存。");
            return;
          }
          String report = LocalMemory.run(config.localScopes, this::inactive);
          History.add(WatchService.this, "落叶自身回收", detail + "。\n" + report);
        }
        return;
      }
      if (!LegacyScope.enabled(WatchService.this, LegacyScope.Scope.FILES)) {
        History.add(WatchService.this, "自动回收已跳过", "全机干净文件页开关已关闭");
        return;
      }
      if (!pressureAllows) {
        History.add(WatchService.this, "自动回收已跳过", detail + "。未确认系统处于低内存状态。");
        return;
      }
      try {
        synchronized (RamController.class) {
          if (inactive()) throw new InterruptedException();
          LegacyScope.require(WatchService.this, LegacyScope.Scope.FILES);
          if (guarded && !systemLowMemory()) {
            History.add(WatchService.this, "自动回收已跳过", "执行前未确认系统处于低内存状态。");
            return;
          }
          History.add(WatchService.this, "自动回收尝试", detail);
          RamController.reclaim(1);
        }
        History.add(WatchService.this, "自动回收完成", "文件页缓存回收命令已完成");
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        History.add(WatchService.this, "自动回收结束", "监控停止，等待操作被中断");
      } catch (Exception error) {
        History.add(WatchService.this, "自动回收失败", errorDetail(error));
      }
    }

    // Both notification delivery and service lifecycle changes are serialized on the main thread.
    private void stopForBlockedNotifications() {
      if (sampler != this || notificationsEnabled(WatchService.this, config.mode)) return;
      stopForFailure("系统通知或监控通知类别已关闭");
    }

    private void stopForFailure(String reason) {
      History.add(WatchService.this, "监控已停止", reason);
      beginUserRequest();
      cancelSampling();
      MonitorExitMarker.changed(WatchService.this, Mode.OFF);
      clearSession(WatchService.this);
      stopForeground(STOP_FOREGROUND_REMOVE);
      stopSelf();
    }

    private void postAlert(int reasons, String detail) {
      if (sampler != this) return;
      if (!notificationsEnabled(WatchService.this, config.mode)) {
        stopForBlockedNotifications();
        return;
      }

      boolean pressure = (reasons & WatchTiming.PRESSURE) != 0;
      boolean low = (reasons & WatchTiming.THRESHOLD) != 0;
      String title = pressure ? "持续内存压力提醒" : low ? "可用内存偏低" : "定时内存提醒";
      Notification alert = notificationBuilder(ALERT_CHANNEL)
          .setSmallIcon(android.R.drawable.stat_notify_more)
          .setContentTitle(title)
          .setContentText(detail)
          .setContentIntent(openApp(false))
          .setAutoCancel(true)
          .build();
      try {
        getSystemService(NotificationManager.class).notify(ALERT_ID, alert);
      } catch (SecurityException denied) {
        stopForBlockedNotifications();
        return;
      }
      History.add(WatchService.this, pressure ? "持续内存压力提醒" : low ? "低运存提醒" : "定时内存提醒", detail);
    }

    private boolean systemLowMemory() {
      ActivityManager manager = getSystemService(ActivityManager.class);
      if (manager == null) return false;
      ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
      try {
        manager.getMemoryInfo(info);
        return info.lowMemory;
      } catch (RuntimeException unavailable) {
        return false;
      }
    }

    private boolean inactive() {
      return sampler != this || Thread.currentThread().isInterrupted();
    }
  }
}
