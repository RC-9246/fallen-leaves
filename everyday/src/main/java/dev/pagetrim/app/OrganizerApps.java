package dev.pagetrim.app;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ResolveInfo;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class OrganizerApps {
  static final long DAY = 86_400_000L;
  static final int HISTORY_DAYS = 365;

  enum Filter {
    MONTH("30 天以上", 30),
    QUARTER("90 天以上", 90),
    ALL("全部应用", 0),
    KEPT("已保留", 0);
    final String label;
    final int days;

    Filter(String label, int days) {
      this.label = label;
      this.days = days;
    }

    boolean matches(long last, long now, boolean kept) {
      if (this == ALL) return true;
      if (this == KEPT) return kept;
      return !kept && last > 0 && last <= now - days * DAY;
    }
  }

  static long lastUse(long reported, long install, long now) {
    return reported > 0
            && reported >= install
            && reported >= now - HISTORY_DAYS * DAY
            && reported <= now
        ? reported
        : 0;
  }

  static final class Grant {
    final String name, group, label;
    final int state; // 1 granted, 0 denied, -1 unavailable.

    Grant(String name, String group, String label, int state) {
      this.name = name;
      this.group = group;
      this.label = label;
      this.state = state;
    }
  }

  static final class App {
    final String pkg, label, key, searchable;
    final int uid;
    final long installed, last;
    final List<Grant> grants;

    App(PackageInfo p, String label, long last, List<Grant> grants) {
      pkg = p.packageName;
      uid = p.applicationInfo.uid;
      installed = p.firstInstallTime;
      key = pkg + ":" + uid + ":" + installed;
      this.label = label;
      searchable = AppSearchQuery.index(label, pkg);
      this.last = last;
      this.grants = grants;
    }

    boolean current(Context c) {
      try {
        PackageInfo p = c.getPackageManager().getPackageInfo(pkg, 0);
        return p.applicationInfo != null
            && p.applicationInfo.uid == uid
            && p.firstInstallTime == installed;
      } catch (PackageManager.NameNotFoundException | SecurityException missing) {
        return false;
      }
    }
  }

  static List<App> idle(Context c) {
    if (!StorageRanking.hasUsageAccess(c)) throw new SecurityException();
    long now = System.currentTimeMillis();
    UsageStatsManager usage = c.getSystemService(UsageStatsManager.class);
    if (usage == null) throw new IllegalStateException("系统暂未提供使用记录。");
    Map<String, UsageStats> stats =
        usage.queryAndAggregateUsageStats(now - HISTORY_DAYS * DAY, now);
    if (stats == null) throw new IllegalStateException("系统暂未提供使用记录。");
    PackageManager pm = c.getPackageManager();
    Set<String> essential = BackgroundEligibility.protectedApps(c);
    List<App> result = new ArrayList<>();
    for (StorageController.Entry entry : StorageController.list(c)) {
      if (Thread.currentThread().isInterrupted()) break;
      if (essential.contains(entry.pkg) || pm.getLaunchIntentForPackage(entry.pkg) == null)
        continue;
      try {
        PackageInfo p = pm.getPackageInfo(entry.pkg, 0);
        if (p.applicationInfo == null) continue;
        UsageStats stat = stats.get(entry.pkg);
        long last = lastUse(stat == null ? 0 : stat.getLastTimeUsed(), p.firstInstallTime, now);
        result.add(new App(p, entry.label, last, Collections.emptyList()));
      } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
        /* No longer visible. */
      }
    }
    if (!StorageRanking.hasUsageAccess(c)) throw new SecurityException();
    Collator order = Collator.getInstance();
    result.sort(
        (a, b) -> {
          int cmp =
              Long.compare(
                  a.last == 0 ? Long.MAX_VALUE : a.last, b.last == 0 ? Long.MAX_VALUE : b.last);
          if (cmp == 0) cmp = order.compare(a.label, b.label);
          return cmp == 0 ? a.pkg.compareTo(b.pkg) : cmp;
        });
    return result;
  }

  static Set<String> kept(Context c) {
    return new HashSet<>(
        c.getSharedPreferences("organizer", 0).getStringSet("kept", Collections.emptySet()));
  }

  static void keep(Context c, App app, boolean keep) {
    if (!app.current(c)) throw new IllegalStateException("应用已变更，请刷新列表。");
    Set<String> copy = kept(c);
    if (keep) copy.add(app.key);
    else copy.remove(app.key);
    c.getSharedPreferences("organizer", 0).edit().putStringSet("kept", copy).apply();
  }

  private static String category(String name) {
    switch (name) {
      case "android.permission.ACCESS_FINE_LOCATION":
      case "android.permission.ACCESS_COARSE_LOCATION":
      case "android.permission.ACCESS_BACKGROUND_LOCATION":
        return "位置";
      case "android.permission.CAMERA":
        return "相机";
      case "android.permission.RECORD_AUDIO":
        return "麦克风";
      case "android.permission.GET_ACCOUNTS":
      case "android.permission.READ_CONTACTS":
      case "android.permission.WRITE_CONTACTS":
        return "通讯录";
      case "android.permission.READ_CALENDAR":
      case "android.permission.WRITE_CALENDAR":
        return "日历";
      case "android.permission.CALL_PHONE":
      case "android.permission.READ_PHONE_STATE":
      case "android.permission.READ_PHONE_NUMBERS":
      case "android.permission.ANSWER_PHONE_CALLS":
      case "android.permission.READ_CALL_LOG":
      case "android.permission.WRITE_CALL_LOG":
      case "android.permission.PROCESS_OUTGOING_CALLS":
        return "电话与通话记录";
      case "android.permission.READ_SMS":
      case "android.permission.RECEIVE_SMS":
      case "android.permission.SEND_SMS":
      case "android.permission.RECEIVE_MMS":
      case "android.permission.RECEIVE_WAP_PUSH":
        return "短信";
      case "android.permission.POST_NOTIFICATIONS":
        return "通知";
      case "android.permission.READ_MEDIA_IMAGES":
      case "android.permission.READ_MEDIA_VIDEO":
      case "android.permission.READ_MEDIA_VISUAL_USER_SELECTED":
      case "android.permission.ACCESS_MEDIA_LOCATION":
        return "照片与视频";
      case "android.permission.READ_MEDIA_AUDIO":
      case "android.permission.READ_EXTERNAL_STORAGE":
      case "android.permission.WRITE_EXTERNAL_STORAGE":
        return "文件与媒体";
      case "android.permission.BLUETOOTH_CONNECT":
      case "android.permission.BLUETOOTH_SCAN":
      case "android.permission.BLUETOOTH_ADVERTISE":
      case "android.permission.NEARBY_WIFI_DEVICES":
      case "android.permission.UWB_RANGING":
        return "附近设备";
      case "android.permission.BODY_SENSORS":
      case "android.permission.BODY_SENSORS_BACKGROUND":
      case "android.permission.ACTIVITY_RECOGNITION":
        return "运动与健康";
      default:
        return name.startsWith("android.permission.health.") ? "运动与健康" : "其他权限";
    }
  }

  static List<App> permissions(Context c) {
    PackageManager pm = c.getPackageManager();
    List<ResolveInfo> entries =
        pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
    Set<String> seen = new HashSet<>();
    Map<String, PermissionInfo> definitions = new HashMap<>();
    Collator order = Collator.getInstance();
    List<App> result = new ArrayList<>();
    for (ResolveInfo entry : entries) {
      if (Thread.currentThread().isInterrupted()) break;
      if (entry.activityInfo == null || !seen.add(entry.activityInfo.packageName)) continue;
      try {
        PackageInfo p =
            pm.getPackageInfo(entry.activityInfo.packageName, PackageManager.GET_PERMISSIONS);
        ApplicationInfo info = p.applicationInfo;
        if (info == null || p.requestedPermissions == null) continue;
        List<Grant> grants = readGrants(pm, p, definitions, order);
        if (grants.isEmpty()) continue;
        result.add(new App(p, info.loadLabel(pm).toString(), 0, grants));
      } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
        /* No longer visible. */
      }
    }
    result.sort(
        (a, b) -> {
          int cmp = order.compare(a.label, b.label);
          return cmp == 0 ? a.pkg.compareTo(b.pkg) : cmp;
        });
    return result;
  }

  static List<Grant> permissionsFor(Context c, App app)
      throws PackageManager.NameNotFoundException {
    PackageManager pm = c.getPackageManager();
    PackageInfo p = pm.getPackageInfo(app.pkg, PackageManager.GET_PERMISSIONS);
    if (p.applicationInfo == null
        || p.firstInstallTime != app.installed
        || p.applicationInfo.uid != app.uid)
      throw new PackageManager.NameNotFoundException(app.pkg);
    return readGrants(pm, p, new HashMap<>(), Collator.getInstance());
  }

  private static List<Grant> readGrants(
      PackageManager pm, PackageInfo p, Map<String, PermissionInfo> definitions, Collator order) {
    if (p.requestedPermissions == null) return Collections.emptyList();
    List<Grant> grants = new ArrayList<>();
    for (int i = 0; i < p.requestedPermissions.length; i++) {
      String name = p.requestedPermissions[i];
      if (!definitions.containsKey(name)) {
        PermissionInfo def = null;
        try {
          def = pm.getPermissionInfo(name, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
          /* Not defined on this OS. */
        }
        definitions.put(name, def);
      }
      PermissionInfo def = definitions.get(name);
      if (def == null
          || (def.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
              != PermissionInfo.PROTECTION_DANGEROUS) continue;
      int state = -1;
      if (p.requestedPermissionsFlags != null && i < p.requestedPermissionsFlags.length)
        state =
            (p.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                ? 1
                : 0;
      grants.add(new Grant(name, category(name), def.loadLabel(pm).toString(), state));
    }
    grants.sort(
        (a, b) -> {
          int cmp = order.compare(a.group, b.group);
          return cmp == 0 ? order.compare(a.label, b.label) : cmp;
        });
    return grants;
  }

  private OrganizerApps() {}
}
