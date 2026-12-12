package dev.pagetrim.app;

import static dev.pagetrim.app.InsightPolicy.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Worker-only scans. Store installation-scoped measurements, never app contents. */
final class InsightHistory {
  static final class Row {
    final OrganizerApps.App app;
    final String summary, detail;
    final long score;
    final boolean idle;

    Row(OrganizerApps.App app, String summary, String detail, long score, boolean idle) {
      this.app = app;
      this.summary = summary;
      this.detail = detail;
      this.score = score;
      this.idle = idle;
    }
  }

  final List<Row> growth = new ArrayList<>(),
      idle = new ArrayList<>(),
      cache = new ArrayList<>(),
      grants = new ArrayList<>();
  int compared, scanned, missing;
  boolean usage, truncated, saved;

  static SharedPreferences prefs(Context context) {
    return context.getSharedPreferences("app_insights", Context.MODE_PRIVATE);
  }

  static String recommendation(Context context) {
    if (Build.VERSION.SDK_INT < 26 || !StorageRanking.hasUsageAccess(context)) return null;
    SharedPreferences p = prefs(context);
    String key = p.getString("tipKey", "");
    if (key.isEmpty()
        || !recent(System.currentTimeMillis(), p.getLong("tipAt", 0), DAY)
        || OrganizerApps.kept(context).contains(key)) return null;
    int colon = key.indexOf(':');
    if (colon <= 0) return null;
    try {
      android.content.pm.PackageInfo info =
          context.getPackageManager().getPackageInfo(key.substring(0, colon), 0);
      if (info.applicationInfo == null
          || !key.equals(
              info.packageName + ":" + info.applicationInfo.uid + ":" + info.firstInstallTime))
        return null;
      return p.getString("tip", null);
    } catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException changed) {
      return null;
    }
  }

  private static void check() {
    if (Thread.currentThread().isInterrupted()) throw new CancellationException();
  }

  private static String size(long bytes) {
    return ByteSize.binary(bytes);
  }

  private static String delta(long bytes) {
    return bytes == 0 ? "无变化" : (bytes > 0 ? "+" : "−") + size(Math.abs(bytes));
  }

  private static String date(long at) {
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(at));
  }

  private static JSONObject read(SharedPreferences p, String field) {
    try {
      return new JSONObject(p.getString(field, "{}"));
    } catch (JSONException invalid) {
      return new JSONObject();
    }
  }

  private static Point point(JSONObject object, String key) {
    JSONArray a = object == null ? null : object.optJSONArray(key);
    if (a == null || a.length() != 4) return null;
    return new Point(a.optLong(0, -1), a.optLong(1, -1), a.optLong(2, -1), a.optLong(3, -1));
  }

  private static JSONArray array(Point p) {
    return new JSONArray().put(p.at).put(p.code).put(p.data).put(p.cache);
  }

  private static void sort(List<Row> rows) {
    rows.sort((left, right) -> Long.compare(right.score, left.score));
  }

  static InsightHistory sizes(Context c) throws JSONException {
    InsightHistory result = new InsightHistory();
    if (Build.VERSION.SDK_INT < 26 || !StorageRanking.hasUsageAccess(c)) return result;
    result.usage = true;
    SharedPreferences prefs = prefs(c);
    JSONObject old = read(prefs, "sizes"), next = new JSONObject();
    Set<String> kept = OrganizerApps.kept(c);
    Map<String, OrganizerApps.App> byPkg = new HashMap<>();
    for (OrganizerApps.App app : OrganizerApps.idle(c)) byPkg.put(app.pkg, app);
    check();
    List<StorageRanking.Entry> ranked = StorageRanking.list(c);
    check();
    ranked.sort((a, b) -> Long.compare(b.totalBytes, a.totalBytes));
    String visited = prefs.getString("visitKey", "");
    long visitAt = prefs.getLong("visitAt", 0);
    long now = System.currentTimeMillis();
    for (StorageRanking.Entry entry : ranked) {
      check();
      OrganizerApps.App app = byPkg.get(entry.pkg);
      if (app == null) continue;
      if (next.length() == LIMIT) {
        result.truncated = true;
        break;
      }
      Point current = new Point(now, entry.appBytes, entry.dataBytes, entry.cacheBytes);
      JSONObject before = old.optJSONObject(app.key);
      Point previous = point(before, "last");
      if (!entry.available
          || !current.comparable(now)
          || current.size() != entry.totalBytes
          || !app.current(c)) {
        if (previous != null && previous.comparable(now)) next.put(app.key, before);
        result.missing++;
        continue;
      }
      Change change =
          new Change(
              current, previous, point(before, "low"), app.key.equals(visited) ? visitAt : 0);
      JSONObject record = new JSONObject().put("last", array(current));
      if (change.low != null) record.put("low", array(change.low));
      // Keep the comparison on rotation or a repeated refresh of identical values.
      Point base = point(before, "base");
      if (change.previous != null
          && change.growth == 0
          && previous.cache == current.cache
          && previous.code == current.code
          && base != null
          && base.comparable(now)) {
        change = new Change(current, base, change.low, 0);
      }
      if (change.previous != null) record.put("base", array(change.previous));
      next.put(app.key, record);
      result.scanned++;
      if (change.previous != null) result.compared++;
      if (kept.contains(app.key)) continue;
      boolean inactive = idle(app.last, now, false);
      String last = app.last > 0 ? "上次使用在 " + ((now - app.last) / DAY) + " 天前" : "使用时间未知";
      String detail =
          last
              + "\n总占用  "
              + size(current.size())
              + "\n应用本体  "
              + size(current.code)
              + "\n其他数据  "
              + size(current.data)
              + "\n缓存  "
              + size(current.cache);
      String growthLabel = "首次记录";
      if (change.previous != null) {
        Point prev = change.previous;
        growthLabel = delta(change.growth);
        detail +=
            "\n\n与 "
                + date(prev.at)
                + " 相比\n总占用  "
                + growthLabel
                + "\n应用本体  "
                + delta(current.code - prev.code)
                + "\n其他数据  "
                + delta(current.data - prev.data)
                + "\n缓存  "
                + delta(current.cache - prev.cache);
      }
      result.growth.add(
          new Row(
              app,
              growthLabel + " · 占用 " + size(current.size()),
              detail,
              change.previous == null ? Long.MIN_VALUE : change.growth,
              inactive));
      if (inactive && current.size() >= LARGE)
        result.idle.add(
            new Row(
                app,
                last + " · 占用 " + size(current.size()) + "，其中缓存 " + size(current.cache),
                detail,
                current.size(),
                true));
      if (change.low != null)
        result.cache.add(
            new Row(
                app,
                change.rebound > 0
                    ? "回涨 " + size(change.rebound) + " · 现有缓存 " + size(current.cache)
                    : "尚未回涨 · 现有缓存 " + size(current.cache),
                detail
                    + "\n\n"
                    + date(change.low.at)
                    + " 记录的缓存为 "
                    + size(change.low.cache)
                    + "，此后变化 "
                    + delta(change.rebound)
                    + "。",
                change.rebound,
                inactive));
    }
    sort(result.growth);
    sort(result.cache);
    sort(result.idle);
    check();
    if (!StorageRanking.hasUsageAccess(c)) throw new SecurityException();
    SharedPreferences.Editor edit =
        prefs
            .edit()
            .putString("sizes", next.toString())
            .remove("visitKey")
            .remove("visitAt")
            .remove("tipKey")
            .remove("tip")
            .remove("tipAt")
            .remove("tipMode");
    Row tip =
        !result.idle.isEmpty()
            ? result.idle.get(0)
            : !result.growth.isEmpty() && result.growth.get(0).score >= LARGE
                ? result.growth.get(0)
                : null;
    if (tip != null) {
      String hint =
          result.idle.isEmpty()
              ? "上次复查时，「" + tip.app.label + "」多占了 " + size(tip.score)
              : "上次复查时，「" + tip.app.label + "」至少 30 天未用，占用 " + size(tip.score);
      edit.putString("tipKey", tip.app.key)
          .putString("tipMode", result.idle.isEmpty() ? "growth" : "idle")
          .putLong("tipAt", now)
          .putString("tip", hint);
    }
    check();
    result.saved = edit.commit();
    return result;
  }

  static InsightHistory permissions(Context c) throws JSONException {
    InsightHistory result = new InsightHistory();
    SharedPreferences prefs = prefs(c);
    JSONObject old = read(prefs, "grants"), next = new JSONObject();
    Set<String> kept = OrganizerApps.kept(c);
    Map<String, Long> last = new HashMap<>();
    try {
      if (StorageRanking.hasUsageAccess(c)) {
        for (OrganizerApps.App app : OrganizerApps.idle(c)) last.put(app.key, app.last);
        result.usage = true;
      }
    } catch (SecurityException | IllegalStateException unavailable) {
      last.clear();
    }
    long now = System.currentTimeMillis();
    for (OrganizerApps.App app : OrganizerApps.permissions(c)) {
      check();
      if (next.length() == LIMIT) {
        result.truncated = true;
        break;
      }
      Set<String> names = new LinkedHashSet<>(), allowed = new LinkedHashSet<>();
      boolean known = true;
      for (OrganizerApps.Grant grant : app.grants) {
        if (grant.state < 0) known = false;
        if (grant.state != 1) continue;
        names.add(grant.name);
        allowed.add(grant.group);
      }
      JSONObject prior = old.optJSONObject(app.key);
      long then = prior == null ? 0 : prior.optLong("at");
      if (!known) {
        if (recent(now, then, WINDOW)) next.put(app.key, prior);
        result.missing++;
        continue;
      }
      Set<String> previous = null;
      JSONArray values = prior == null ? null : prior.optJSONArray("allowed");
      if (recent(now, then, WINDOW) && values != null) {
        previous = new LinkedHashSet<>();
        for (int i = 0; i < values.length(); i++) previous.add(values.optString(i));
        result.compared++;
      }
      Set<String> changes = added(previous, names);
      // Preserve a newly granted permission through rotation and a short re-check.
      long detected = !changes.isEmpty() ? now : 0;
      if (previous != null && recent(now, prior.optLong("detected"), DAY)) {
        JSONArray priorChanges = prior.optJSONArray("added");
        if (priorChanges != null) {
          if (detected == 0) detected = prior.optLong("detected");
          for (int i = 0; i < priorChanges.length(); i++)
            if (names.contains(priorChanges.optString(i))) changes.add(priorChanges.optString(i));
        }
      }
      next.put(
          app.key,
          new JSONObject()
              .put("at", now)
              .put("allowed", new JSONArray(names))
              .put("detected", detected)
              .put("added", new JSONArray(changes)));
      result.scanned++;
      long used = last.containsKey(app.key) ? last.get(app.key) : 0;
      boolean inactive = idle(used, now, kept.contains(app.key));
      if (changes.isEmpty() && (!inactive || names.isEmpty())) continue;
      Set<String> groups = new LinkedHashSet<>();
      StringBuilder detail = new StringBuilder();
      for (OrganizerApps.Grant grant : app.grants) {
        if (grant.state != 1) continue;
        boolean added = changes.contains(grant.name);
        if (added) groups.add(grant.group);
        detail.append(added ? "新增 · " : "已允许 · ").append(grant.label).append("\n");
      }
      String summary = changes.isEmpty() ? "" : "新增授权  " + TextUtils.join("、", groups);
      if (inactive)
        summary +=
            (summary.isEmpty() ? "" : "\n")
                + (now - used) / DAY
                + " 天未用，仍允许 "
                + TextUtils.join("、", allowed);
      result.grants.add(new Row(app, summary, detail.toString().trim(), changes.size(), inactive));
    }
    sort(result.grants);
    check();
    if (result.usage && !StorageRanking.hasUsageAccess(c)) throw new SecurityException();
    result.saved = prefs.edit().putString("grants", next.toString()).commit();
    return result;
  }

  private InsightHistory() {}
}
