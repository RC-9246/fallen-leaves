package dev.pagetrim.app;

import android.app.ActivityManager;
import android.app.ApplicationStartInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.UserManager;
import android.provider.Settings;

/** A live service records one orderly shutdown. BOOT_COMPLETED arrives after first unlock. */
public final class WatchBootReceiver extends BroadcastReceiver {
  static final String SHUTDOWN_BOOT = "orderly_shutdown_boot";

  static boolean enabled(Context c) {
    return c.getPackageManager().getComponentEnabledSetting(new ComponentName(c, WatchBootReceiver.class))
        == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
  }

  static void setEnabled(Context c, boolean enable) {
    c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, WatchBootReceiver.class),
        enable ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
        PackageManager.DONT_KILL_APP);
    if (!enable) session(c).edit().remove(SHUTDOWN_BOOT).commit();
  }

  static SharedPreferences session(Context c) {
    return c.getSharedPreferences(WatchService.SESSION, Context.MODE_PRIVATE);
  }

  static void markShutdown(Context c) {
    if (!WatchService.isRunning() || !enabled(c)) return;
    int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    if (boot >= 0) session(c).edit().putInt(SHUTDOWN_BOOT, boot).commit();
  }

  static boolean shouldResume(Context c) {
    if (!enabled(c) || WatchService.isRunning()) return false;
    UserManager users = c.getSystemService(UserManager.class);
    if (users == null || !users.isUserUnlocked()) return false;
    int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    SharedPreferences saved = session(c);
    return boot > 0 && saved.getBoolean("running", false) && saved.getInt(SHUTDOWN_BOOT, -1) == boot - 1;
  }

  @Override public void onReceive(Context c, Intent event) {
    if (!Intent.ACTION_BOOT_COMPLETED.equals(event.getAction()) || !shouldResume(c)) return;
    try {
      // Since Android 15 a manual launch after force-stop can replay BOOT_COMPLETED.
      if (Build.VERSION.SDK_INT >= 35 && afterForceStop(c, event)) {
        session(c).edit().remove(SHUTDOWN_BOOT).commit();
        return;
      }
      WatchConfig config = WatchService.restoredConfig(session(c));
      if (config == null || !config.hasTriggers() || !WatchService.notificationsEnabled(c, config.mode))
        throw new IllegalStateException("通知已关闭或上次会话不可用。");
      Intent start = new Intent(c, WatchService.class).setAction(WatchService.ACTION_BOOT_RESUME);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(start);
      else c.startService(start);
    } catch (RuntimeException blocked) {
      session(c).edit().remove(SHUTDOWN_BOOT).commit();
      History.add(c, "开机监控未恢复", "请打开监控设置。" + WatchService.errorDetail(blocked));
    }
  }

  private static boolean afterForceStop(Context c, Intent event) {
    ActivityManager am = c.getSystemService(ActivityManager.class);
    if (am != null) {
      int pid = android.os.Process.myPid();
      for (ApplicationStartInfo start : am.getHistoricalProcessStartReasons(16)) {
        if (start.getPid() == pid && start.wasForceStopped()) return true;
      }
    }
    // AOSP also addresses its replay to this package. A normal boot broadcast is implicit.
    return event.getPackage() != null;
  }
}
