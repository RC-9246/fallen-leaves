package dev.pagetrim.app;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.service.notification.NotificationListenerService.RankingMap;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import dev.pagetrim.app.NotificationStatsHistory.Source;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Explicit local opt-in. No extras, titles, message text or notification keys in storage. */
final class NotificationStats {
  private static final ScheduledThreadPoolExecutor WORK =
      new ScheduledThreadPoolExecutor(
          1,
          body ->
              new Thread(
                  () -> {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                    body.run();
                  },
                  "notification-counts"));

  static {
    WORK.setKeepAliveTime(30, TimeUnit.SECONDS);
    WORK.allowCoreThreadTimeOut(true);
  }

  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final AtomicInteger queued = new AtomicInteger();
  // The main thread only checks this token and projects the minimal event fields.
  private static volatile OrganizerNotifications recording;
  private static Runnable observer;
  private static final AtomicBoolean uiPending = new AtomicBoolean(),
      gapPending = new AtomicBoolean();
  private static final Runnable notifyUi =
      () -> {
        uiPending.set(false);
        if (observer != null) observer.run();
      };
  private static NotificationStatsHistory history;
  private static boolean initialized, flushPending, diskError, readError;

  static void observe(Runnable f) {
    observer = f;
  }

  static void stop(Runnable f) {
    if (observer == f) observer = null;
  }

  private static void changed() {
    if (uiPending.compareAndSet(false, true)) MAIN.postDelayed(notifyUi, 600);
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("notification_counts_v1", 0);
  }

  private static void init(Context c) {
    if (initialized) return;
    initialized = true;
    long now = System.currentTimeMillis();
    try {
      String encoded = prefs(c).getString("data", null);
      if (encoded == null) return;
      if (encoded.length() > 500000) throw new IOException();
      history = NotificationStatsHistory.load(Base64.decode(encoded, Base64.NO_WRAP), now);
      // Process restart: never claim continuity, even after a clean reconnect.
      history.missed = now;
    } catch (IOException | RuntimeException invalid) {
      // A broken or temporarily unavailable preference is not consent to delete it.
      history = null;
      readError = true;
    }
  }

  private static void save(Context c) {
    try {
      SharedPreferences.Editor edit = prefs(c).edit().clear();
      if (history != null)
        edit.putString("data", Base64.encodeToString(history.save(), Base64.NO_WRAP));
      diskError = !edit.commit();
    } catch (IOException | RuntimeException e) {
      diskError = true;
    }
  }

  private static void flushLater(Context c) {
    if (!flushPending) {
      flushPending = true;
      WORK.schedule(
          () -> {
            flushPending = false;
            if (history != null) save(c);
          },
          1500,
          TimeUnit.MILLISECONDS);
    }
    changed();
  }

  static void connected(OrganizerNotifications listener) {
    Context app = listener.getApplicationContext();
    WORK.execute(
        () -> {
          init(app);
          if (history != null && listener == OrganizerNotifications.listener()) {
            bind(app, listener);
            save(app);
          }
          changed();
        });
  }

  static void disconnected(OrganizerNotifications listener) {
    Context app = listener.getApplicationContext();
    WORK.execute(
        () -> {
          if (listener == recording) {
            recording = null;
            if (history != null) {
              history.resetKeys();
              history.missed = System.currentTimeMillis();
              save(app);
            }
          }
          changed();
        });
  }

  private static void bind(Context app, OrganizerNotifications listener) {
    if (recording == listener && recording != null && !history.overflow) return;
    boolean resumed = recording != null;
    recording = null;
    history.resetKeys();
    long now = System.currentTimeMillis();
    if (resumed || history.missed != 0) history.missed = now;
    try {
      if (listener != null && OrganizerNotifications.allowed(app)) {
        StatusBarNotification[] current = listener.getActiveNotifications();
        if (current != null && listener == OrganizerNotifications.listener()) {
          for (StatusBarNotification row : current)
            if (row != null && Process.myUserHandle().equals(row.getUser()))
              history.seed(row.getKey(), now);
          recording = listener;
          return;
        }
      }
    } catch (RuntimeException unavailable) {
      // Permission can be revoked during the call.
    }
    history.missed = now;
  }

  static void event(OrganizerNotifications listener, StatusBarNotification row, boolean posted) {
    if (recording != listener || row == null || !Process.myUserHandle().equals(row.getUser()))
      return;
    Context app = listener.getApplicationContext();
    int pending = queued.incrementAndGet();
    if (pending > 256) {
      queued.decrementAndGet();
      if (gapPending.compareAndSet(false, true)) markGap(app, listener);
      return;
    }
    String pkg = row.getPackageName(), key = row.getKey();
    Notification notice = posted ? row.getNotification() : null;
    String channel = notice != null && Build.VERSION.SDK_INT >= 26 ? notice.getChannelId() : null;
    boolean summary = notice == null || (notice.flags & Notification.FLAG_GROUP_SUMMARY) != 0;
    long now = System.currentTimeMillis();
    WORK.execute(
        () -> {
          try {
            if (history == null || recording != listener) return;
            if (!posted) {
              history.removed(key);
              if (history.overflow && gapPending.compareAndSet(false, true)) markGap(app, listener);
            } else if (history.post(key, pkg, channel, summary, now)) flushLater(app);
          } finally {
            queued.decrementAndGet();
          }
        });
  }

  private static void markGap(Context c, OrganizerNotifications listener) {
    WORK.execute(
        () -> {
          gapPending.set(false);
          if (history == null || recording != listener) return;
          history.missed = System.currentTimeMillis();
          history.overflow = true;
          bind(c, listener);
          flushLater(c);
        });
  }

  static final class Row {
    final Source source;
    final String label, category, searchable;
    final long count;

    Row(Source source, String label, String category, long count) {
      this.source = source;
      this.label = label;
      this.category = category;
      searchable = AppSearchQuery.index(label, source.pkg, category, source.channel);
      this.count = count;
    }
  }

  static final class Report {
    final List<Row> rows = new ArrayList<>();
    boolean byChannel, enabled, allowed, connected, partial, overflow, error;
    int period;
    boolean covered, unreadable;
    long started, gap, total;
  }

  /** Queue behind in-flight updates. Old callbacks and deferred flushes see no history. */
  static void clearHistory(Context context, Consumer<Boolean> done) {
    Context app = context.getApplicationContext();
    WORK.execute(
        () -> {
          boolean success = erase(app);
          changed();
          MAIN.post(() -> done.accept(success));
        });
  }

  private static boolean erase(Context app) {
    initialized = true;
    readError = false;
    recording = null;
    history = null;
    save(app);
    return !diskError;
  }

  static void load(
      Context context,
      Boolean enabled,
      boolean byChannel,
      int period,
      boolean retry,
      Consumer<Report> done) {
    Context app = context.getApplicationContext();
    WORK.execute(
        () -> {
          if (retry && readError) {
            initialized = false;
            readError = false;
          }
          init(app);
          if (retry && diskError && history != null) save(app);
          Report report = new Report();
          report.byChannel = byChannel;
          report.period = period;
          long now = System.currentTimeMillis();
          try {
            if (Boolean.FALSE.equals(enabled)) erase(app);
            report.allowed = OrganizerNotifications.allowed(app);
            if (Boolean.TRUE.equals(enabled) && history == null && !readError && report.allowed) {
              history = new NotificationStatsHistory(now);
              save(app);
              if (diskError) history = null;
            }
            if (history != null) {
              if (history.advance(now)) flushLater(app);
              if (report.allowed) bind(app, OrganizerNotifications.listener());
              else {
                recording = null;
                history.resetKeys();
                history.missed = now;
              }
              report.enabled = true;
              report.connected = recording != null;
              report.partial = !history.fullWindow(now);
              report.started = history.started;
              report.covered = history.hasCoverage(period);
              report.gap = history.missed;
              report.overflow = history.overflow;
              if (report.allowed) populate(app, byChannel, report);
            }
          } catch (RuntimeException unavailable) {
            report.error = true;
          }
          report.unreadable = readError;
          report.error |= diskError || readError;
          MAIN.post(() -> done.accept(report));
        });
  }

  private static Map<Source, String> channelNames() {
    Map<Source, String> names = new HashMap<>();
    OrganizerNotifications live = recording;
    if (Build.VERSION.SDK_INT < 26 || live == null) return names;
    try {
      RankingMap rankings = live.getCurrentRanking();
      StatusBarNotification[] rows = live.getActiveNotifications();
      if (rows != null)
        for (StatusBarNotification row : rows) {
          if (row == null
              || !Process.myUserHandle().equals(row.getUser())
              || row.getNotification() == null) continue;
          Source source = new Source(row.getPackageName(), row.getNotification().getChannelId());
          String label = OrganizerNotifications.channelName(rankings, row);
          if (!source.channel.isEmpty() && !"应用通知".equals(label)) names.put(source, label);
        }
    } catch (RuntimeException unavailable) {
      // The channel identifier still links to the correct system category.
    }
    return names;
  }

  private static void populate(Context app, boolean channels, Report report) {
    Map<Source, String> names = channels ? channelNames() : new HashMap<>();
    Map<String, String> apps = new HashMap<>();
    PackageManager pm = app.getPackageManager();
    for (Map.Entry<Source, Long> entry : history.totals(channels, report.period).entrySet()) {
      Source source = entry.getKey();
      String label = apps.get(source.pkg);
      if (label == null) {
        try {
          label = pm.getApplicationLabel(pm.getApplicationInfo(source.pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
          label = source.pkg;
        }
        apps.put(source.pkg, label);
      }
      String category = names.get(source);
      if (category == null)
        category = source.channel.isEmpty() ? "应用通知" : "类别 ID · " + source.channel;
      report.rows.add(new Row(source, label, category, entry.getValue()));
      report.total += entry.getValue();
    }
    report.rows.sort(
        (a, b) -> {
          int cmp = Long.compare(b.count, a.count);
          if (cmp == 0) cmp = a.source.pkg.compareTo(b.source.pkg);
          return cmp == 0 ? a.source.channel.compareTo(b.source.channel) : cmp;
        });
  }

  private NotificationStats() {}
}
