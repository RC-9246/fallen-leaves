package dev.pagetrim.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A snapshot of active notifications. Titles and selections exist only while the user reviews them.
 */
public final class OrganizerNotifications extends NotificationListenerService {
  private static volatile OrganizerNotifications connected;
  // Listener callbacks and the visible activity run on the main thread on the supported Android
  // versions.
  private static Runnable observer;

  static void observe(Runnable listener) {
    observer = listener;
  }

  static void stopObserving(Runnable listener) {
    if (observer == listener) observer = null;
  }

  private static void changed() {
    if (observer != null) observer.run();
  }

  @Override
  public void onListenerConnected() {
    connected = this;
    NotificationStats.connected(this);
    changed();
  }

  @Override
  public void onListenerDisconnected() {
    if (connected == this) {
      connected = null;
      NotificationStats.disconnected(this);
      changed();
    }
  }

  @Override
  public void onDestroy() {
    onListenerDisconnected();
    super.onDestroy();
  }

  @Override
  public void onNotificationPosted(StatusBarNotification item) {
    NotificationStats.event(this, item, true);
    changed();
  }

  @Override
  public void onNotificationRemoved(StatusBarNotification item) {
    NotificationStats.event(this, item, false);
    changed();
  }

  @Override
  public void onNotificationRankingUpdate(RankingMap ranking) {
    changed();
  }

  static OrganizerNotifications listener() {
    return connected;
  }

  static ComponentName component(Context c) {
    return new ComponentName(c, OrganizerNotifications.class);
  }

  static boolean allowed(Context c) {
    if (Build.VERSION.SDK_INT >= 27) {
      NotificationManager manager = c.getSystemService(NotificationManager.class);
      return manager != null && manager.isNotificationListenerAccessGranted(component(c));
    }
    String names =
        Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
    if (names != null)
      for (String name : names.split(":"))
        if (component(c).equals(ComponentName.unflattenFromString(name))) return true;
    return false;
  }

  static void reconnect(Context c) {
    if (connected == null && allowed(c)) requestRebind(component(c));
  }

  static final class Item {
    final String key, title;
    final long posted;
    final boolean removable;

    Item(StatusBarNotification sbn) {
      key = sbn.getKey();
      posted = sbn.getPostTime();
      removable = clearable(sbn);
      title = titleOf(sbn.getNotification());
    }

    private static String titleOf(Notification notice) {
      try {
        CharSequence title =
            notice.extras == null ? null : notice.extras.getCharSequence(Notification.EXTRA_TITLE);
        if (title != null) {
          String text =
              title
                  .subSequence(0, Math.min(120, title.length()))
                  .toString()
                  .replace('\n', ' ')
                  .trim();
          if (!text.isEmpty()) return text;
        }
      } catch (RuntimeException unavailable) {
        // An inaccessible extra should not hide the other active notifications.
      }
      return "通知";
    }
  }

  static final class Group {
    final String pkg, app, channelId, channel, searchable;
    final List<Item> items = new ArrayList<>();
    int removable;

    Group(String pkg, String app, String channelId, String channel) {
      this.pkg = pkg;
      this.app = app;
      this.channelId = channelId;
      this.channel = channel;
      searchable = AppSearchQuery.index(app, pkg, channel, channelId);
    }
  }

  private static boolean clearable(StatusBarNotification item) {
    int flags = item.getNotification().flags;
    // Dismissing a group summary can also remove children the user did not choose.
    return item.isClearable()
        && !item.isOngoing()
        && (flags & Notification.FLAG_GROUP_SUMMARY) == 0;
  }

  static String channelName(RankingMap ranking, StatusBarNotification sbn) {
    if (Build.VERSION.SDK_INT >= 26 && ranking != null) {
      Ranking row = new Ranking();
      if (ranking.getRanking(sbn.getKey(), row)) {
        NotificationChannel channel = row.getChannel();
        if (channel != null && channel.getName() != null) return channel.getName().toString();
      }
    }
    return "应用通知";
  }

  static List<Group> snapshot(Context c) {
    OrganizerNotifications service = connected;
    if (service == null || !allowed(c)) return null;
    StatusBarNotification[] active = service.getActiveNotifications();
    if (active == null || service != connected) return null;
    RankingMap rankings = service.getCurrentRanking();
    Map<String, Map<String, Group>> packages = new HashMap<>();
    List<Group> result = new ArrayList<>();
    PackageManager pm = c.getPackageManager();
    for (StatusBarNotification sbn : active) {
      if (sbn == null || !Process.myUserHandle().equals(sbn.getUser())) continue;
      String pkg = sbn.getPackageName();
      String channel = Build.VERSION.SDK_INT >= 26 ? sbn.getNotification().getChannelId() : null;
      Map<String, Group> channels = packages.get(pkg);
      if (channels == null) {
        channels = new HashMap<>();
        packages.put(pkg, channels);
      }
      Group group = channels.get(channel);
      if (group == null) {
        String label = pkg;
        try {
          label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
          /* Source may lack a launcher entry. */
        }
        group = new Group(pkg, label, channel, channelName(rankings, sbn));
        channels.put(channel, group);
        result.add(group);
      }
      Item item = new Item(sbn);
      group.items.add(item);
      if (item.removable) group.removable++;
    }
    Collator order = Collator.getInstance();
    result.sort(
        (a, b) -> {
          int cmp = order.compare(a.app, b.app);
          if (cmp == 0) cmp = a.pkg.compareTo(b.pkg);
          return cmp == 0 ? order.compare(a.channel, b.channel) : cmp;
        });
    for (Group group : result) group.items.sort((a, b) -> Long.compare(b.posted, a.posted));
    return service == connected && allowed(c) ? result : null;
  }

  static int dismiss(Context c, Map<String, Long> chosen) {
    OrganizerNotifications service = connected;
    if (service == null || !allowed(c)) throw new IllegalStateException("通知连接已断开，请重新打开通知整理。");
    if (chosen.isEmpty()) return 0;
    StatusBarNotification[] active =
        service.getActiveNotifications(chosen.keySet().toArray(new String[0]));
    List<String> keys = new ArrayList<>();
    if (active != null)
      for (StatusBarNotification sbn : active) {
        if (sbn == null || !Process.myUserHandle().equals(sbn.getUser()) || !clearable(sbn))
          continue;
        Long posted = chosen.get(sbn.getKey());
        if (posted != null && posted == sbn.getPostTime()) keys.add(sbn.getKey());
      }
    if (service != connected || !allowed(c)) throw new IllegalStateException("通知使用权已关闭。");
    if (!keys.isEmpty()) service.cancelNotifications(keys.toArray(new String[0]));
    return keys.size();
  }
}
