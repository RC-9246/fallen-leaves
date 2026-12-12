package dev.pagetrim.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.CancellationSignal;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class EverydayMemory {
  static final int HISTORY_LIMIT = 20;

  static final class Reading {
    final long available, total;
    final boolean low;

    Reading(long available, long total, boolean low) {
      this.available = available;
      this.total = total;
      this.low = low;
    }
  }

  static Reading read(Context c) {
    MemStats stats = MemStats.read(c);
    if (stats.total <= 0 || stats.available < 0) throw new IllegalStateException("系统暂未提供有效的运存读数。");
    boolean low = false;
    ActivityManager manager = c.getSystemService(ActivityManager.class);
    if (manager != null) {
      ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
      manager.getMemoryInfo(info);
      low = info.lowMemory;
    }
    return new Reading(stats.available, stats.total, low);
  }

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("everyday_memory", 0);
  }

  static final class App {
    final String label, key, pkg, searchable;
    final int uid;

    App(String label, PackageInfo info) {
      this.label = label;
      pkg=info.packageName;
      searchable=AppSearchQuery.index(label,pkg);
      uid = info.applicationInfo.uid;
      key = info.packageName + ":" + uid + ":" + info.firstInstallTime;
    }
  }

  static boolean canRequestBackground() {
    return Build.VERSION.SDK_INT < 34;
  }

  static Set<String> selection(Context c) {
    if (!canRequestBackground()) return Collections.emptySet();
    return new HashSet<>(prefs(c).getStringSet("chosen_apps", Collections.emptySet()));
  }

  static Set<String> skipping(Context c, Set<String> chosen) {
    if (chosen.isEmpty()) return Collections.emptySet();
    return MemoryReview.skipping(chosen, prefs(c).getStringSet("skip_once", Collections.emptySet()));
  }

  private static App checked(Context c, String pkg, String label, Set<String> protectedApps) {
    PackageManager pm = c.getPackageManager();
    if (protectedApps.contains(pkg)
        || "moe.shizuku.privileged.api".equals(pkg)
        || pm.getLaunchIntentForPackage(pkg) == null) return null;
    PackageInfo info = StorageController.checkedPackage(c, pkg);
    if (!BackgroundEligibility.singleOwner(c, info)) return null;
    return new App(label == null ? info.applicationInfo.loadLabel(pm).toString() : label, info);
  }

  static List<App> backgroundChoices(Context c, CancellationSignal signal) {
    if (!canRequestBackground()) return Collections.emptyList();
    ActivityManager manager = c.getSystemService(ActivityManager.class);
    if (manager == null) throw new IllegalStateException("后台状态暂不可用");
    List<ActivityManager.RunningAppProcessInfo> visible = manager.getRunningAppProcesses();
    if (visible == null) return Collections.emptyList();
    BackgroundSnapshot snapshot = new BackgroundSnapshot();
    for (ActivityManager.RunningAppProcessInfo p : visible)
      if (p != null && p.uid != android.os.Process.myUid())
        snapshot.observe(p.uid, p.pid, p.importance, p.pkgList);
    Set<String> names = snapshot.packages();
    if (names.isEmpty()) return Collections.emptyList();
    Set<String> protectedApps = BackgroundEligibility.protectedApps(c);
    List<App> result = new ArrayList<>();
    for (String pkg : names) {
      signal.throwIfCanceled();
      try {
        App app = checked(c, pkg, null, protectedApps);
        if (app != null && snapshot.contains(pkg, app.uid)) result.add(app);
      } catch (IllegalStateException | SecurityException unavailable) {
        // A visible process may belong to an inaccessible or newly reinstalled application.
      }
    }
    Collator collator = Collator.getInstance();
    result.sort(
        (a, b) -> {
          int order = collator.compare(a.label, b.label);
          return order == 0 ? a.key.compareTo(b.key) : order;
        });
    return result;
  }

  static List<App> choices(Context c, CancellationSignal signal) {
    List<App> apps = new ArrayList<>();
    if (!canRequestBackground()) return apps;
    Set<String> protectedApps = BackgroundEligibility.protectedApps(c);
    for (StorageController.Entry entry : StorageController.list(c)) {
      signal.throwIfCanceled();
      try {
        App app = checked(c, entry.pkg, entry.label, protectedApps);
        if (app != null) apps.add(app);
      } catch (IllegalStateException | SecurityException changed) {
        // The package or the caller's visibility can change while the picker is open.
      }
    }
    return apps;
  }

  static final class Result {
    final long at, before, after, database;
    final boolean nativeAccepted, collection;
    boolean unifiedReading = true, own = true;
    final int requested, skipped;
    int intentional;

    Result(
        long at,
        long before,
        long after,
        long database,
        boolean nativeAccepted,
        boolean collection,
        int requested,
        int skipped) {
      this.at = at;
      this.before = before;
      this.after = after;
      this.database = database;
      this.nativeAccepted = nativeAccepted;
      this.collection = collection;
      this.requested = requested;
      this.skipped = skipped;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("at", at)
          .put("before", before)
          .put("after", after)
          .put("database", database)
          .put("native", nativeAccepted)
          .put("gc", collection)
          .put("requested", requested)
          .put("skipped", skipped)
          .put("intentional", intentional)
          .put("unifiedReading", unifiedReading)
          .put("own", own);
    }

    Result(JSONObject o) throws JSONException {
      this(
          o.getLong("at"),
          o.getLong("before"),
          o.getLong("after"),
          o.getLong("database"),
          o.getBoolean("native"),
          o.getBoolean("gc"),
          o.getInt("requested"),
          o.getInt("skipped"));
      unifiedReading = o.optBoolean("unifiedReading", false);
      own = o.optBoolean("own", true);
      intentional = o.optInt("intentional");
    }

    String buttonLabel() {
      if (database > 0) return "已释放缓存";
      if (requested > 0 || nativeAccepted || collection) return "已提交请求";
      if (intentional > 0 && !own) return "已跳过";
      return "检查完成";
    }

    String outcome() {
      if (!own && requested == 0 && intentional > 0) return "本次已跳过，未请求整理应用";
      if (!own) return requested > 0 ? "已请求整理 " + requested + " 个自选应用" : "这次没有可整理的后台应用";
      if (database > 0) return "已释放落叶数据库缓存 " + size(database);
      if (nativeAccepted || collection) return "已请求回收落叶的空闲内存";
      return database == 0 ? "落叶没有可释放的数据库缓存" : "系统暂未确认释放结果";
    }

    String detail() {
      StringBuilder out = new StringBuilder(outcome());
      if (database > 0) out.append("（已确认）");
      if (own && requested > 0) out.append("。已向系统提交 ").append(requested).append(" 个自选应用的后台整理请求");
      if (skipped > 0) out.append("。另有 ").append(skipped).append(" 个应用未能提交");
      if (intentional > 0) out.append("。按你的设置跳过 ").append(intentional).append(" 个应用，原选择已保留");
      out.append("。");
      if (!unifiedReading) out.append("这条旧记录使用 Android 系统接口读数。");
      return out.toString();
    }
  }

  static Result clean(Context c, boolean own, Set<String> chosen) {
    Reading before = read(c);
    long database = -1;
    if (own) {
      try {
        database = SQLiteDatabase.releaseMemory();
      } catch (RuntimeException unavailable) {
      }
    }
    boolean nativeAccepted = false;
    if (own && Build.VERSION.SDK_INT >= 28) {
      try {
        ProcessMemory.purge();
        nativeAccepted = true;
      } catch (IOException | RuntimeException unavailable) {
      }
    }
    if (own && before.low) Runtime.getRuntime().gc();
    int requested = 0;
    if (canRequestBackground() && !chosen.isEmpty()) {
      ActivityManager manager = c.getSystemService(ActivityManager.class);
      for (String key : chosen) {
        int cut = key.indexOf(':');
        if (cut <= 0 || manager == null) continue;
        String pkg = key.substring(0, cut);
        try {
          App app = checked(c, pkg, "", BackgroundEligibility.protectedApps(c));
          if (app != null && app.key.equals(key)) {
            manager.killBackgroundProcesses(pkg);
            requested++;
          }
        } catch (IllegalStateException | SecurityException changed) {
        }
      }
    }
    // A missing after-reading must not discard the outcome of a request already made.
    long after = -1;
    try {
      after = read(c).available;
    } catch (RuntimeException unavailable) {
    }
    Result result =
        new Result(
            System.currentTimeMillis(),
            before.available,
            after,
            database,
            nativeAccepted,
            own && before.low,
            requested,
            chosen.size() - requested);
    result.own = own;
    return result;
  }

  static List<Result> history(Context c) {
    List<Result> out = new ArrayList<>();
    try {
      JSONArray rows = new JSONArray(prefs(c).getString("history", "[]"));
      for (int i = 0; i < rows.length() && out.size() < HISTORY_LIMIT; i++) {
        try {
          out.add(new Result(rows.getJSONObject(i)));
        } catch (JSONException invalid) {
        }
      }
    } catch (JSONException invalid) {
    }
    return out;
  }

  static boolean remember(Context c, Result result) throws JSONException {
    JSONArray rows = new JSONArray().put(result.json());
    for (Result item : history(c)) {
      if (rows.length() == HISTORY_LIMIT) break;
      rows.put(item.json());
    }
    return prefs(c).edit().putString("history", rows.toString()).commit();
  }

  static String size(long bytes) {
    return bytes < 0 ? "暂无读数" : ByteSize.binary(bytes);
  }

  private EverydayMemory() {}
}
