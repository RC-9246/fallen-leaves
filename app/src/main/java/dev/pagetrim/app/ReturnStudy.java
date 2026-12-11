package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** One active comparison, recent completed returns and per-version timing comparisons. */
final class ReturnStudy {
  private static final String[] PHASES = {"动作前", "动作后", "切回后"};
  private static final String[] FIELDS = {"rss", "pss", "swappss", "minor", "major"};
  private static final String[] LABELS = {"驻留 RSS", "分摊驻留 PSS", "分摊换出 SwapPss", "轻缺页", "重缺页"};

  static final String RETURNS = "recent_returns";
  private static final int LIMIT = 40;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("return_study_v1", Context.MODE_PRIVATE);
  }

  static String current(Context c) throws Exception {
    String stored = prefs(c).getString("active", "");
    if (stored.isEmpty()) return "尚未采集。先选定应用并记录动作前的状态。";
    JSONObject study = new JSONObject(stored);
    return report(study) + comparisons(prefs(c).getString("timings", "[]"), study);
  }

  private static boolean sameApp(JSONObject a, JSONObject b) {
    return a.optString("pkg").equals(b.optString("pkg")) && a.optLong("uid") == b.optLong("uid")
        && a.optLong("installed") == b.optLong("installed") && a.optLong("updated") == b.optLong("updated")
        && a.optLong("version") == b.optLong("version");
  }

  static synchronized String take(Context c, AppReview.Target target, boolean root, int phase,
      boolean timed, boolean reclaim) throws Exception {
    if (phase < 0 || phase >= PHASES.length || timed && phase != 2) throw new IOException("阶段无效。");
    AppReview.checkMeasurement(c, target, AppMeasurements.RETURN);
    int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    if (boot < 0) throw new IOException("未取得本次开机标识。");
    JSONObject identity = new JSONObject().put("pkg", target.pkg).put("uid", target.uid)
        .put("version", target.version).put("installed", target.installed).put("updated", target.updated);
    SharedPreferences prefs = prefs(c);
    JSONObject study;
    if (phase == 0) {
      study = identity.put("boot", boot).put("reclaim", reclaim).put("root", root).put("samples", new JSONArray());
    } else {
      String saved = prefs.getString("active", "");
      if (saved.isEmpty()) throw new IOException("请先记录动作前的状态。");
      study = new JSONObject(saved);
      if (!sameApp(study, identity) || boot != study.optInt("boot", -1) || study.getBoolean("root") != root)
        throw new IOException("应用、版本、开机标识或采样权限已改变，请使用原选择或开始新一组。");
      if (study.getJSONArray("samples").length() != phase)
        throw new IOException("请按动作前、动作后、切回后的顺序采集。");
    }
    AppMeasurements.Action action = timed ? AppMeasurements.Action.LAUNCH_AND_SAMPLE : AppMeasurements.Action.SNAPSHOT;
    String raw = root ? AppMeasurements.run(AppMeasurements::rootRead, action, target.pkg, target.uid, target.version)
        : AppShell.measure(c, target, action);
    AppReview.checkMeasurement(c, target, AppMeasurements.RETURN);
    return saveSample(c, target.label, identity, study, new JSONObject(raw));
  }

  private static String saveSample(Context c, String label, JSONObject identity, JSONObject study,
      JSONObject sample) throws Exception {
    JSONArray samples = study.getJSONArray("samples");
    int phase = samples.length();
    samples.put(sample);
    SharedPreferences prefs = prefs(c);
    String timings = prefs.getString("timings", "[]");
    SharedPreferences.Editor save = prefs.edit().putString("active", study.toString());
    JSONObject measurement = null;
    if (phase == 2) {
      measurement = describeReturn(identity, samples).put("label", label).put("time", System.currentTimeMillis())
          .put("reclaim", study.getBoolean("reclaim")).put("root", study.getBoolean("root"));
      // The previous format retained timed returns only. Keep them when the first new return arrives.
      save.putString(RETURNS, append(prefs.getString(RETURNS, timings), measurement));
      if (measurement.getBoolean("timed")) {
        timings = append(timings, measurement);
        save.putString("timings", timings);
      }
    }
    if (!save.commit())
      throw new IOException("本机保存测量记录失败。");
    String result = report(study) + comparisons(timings, study);
    History.add(c, measurement == null ? "指定应用切回对照 · " + PHASES[phase]
        : label + " · " + summaryLine(measurement), result);
    return result;
  }

  static String recent(SharedPreferences prefs) {
    return prefs.getString(RETURNS, prefs.getString("timings", "[]"));
  }

  private static String append(String stored, JSONObject entry) throws Exception {
    JSONArray old = new JSONArray(stored), next = new JSONArray();
    for (int i = Math.max(0, old.length() - LIMIT + 1); i < old.length(); i++) next.put(old.get(i));
    return next.put(entry).toString();
  }

  static String processState(JSONObject before, JSONObject after) {
    if (after.has("sampleError")) return "unknown";
    if (!after.has("pid")) return "absent";
    if (before.has("sampleError") || !before.has("pid")) return "unknown";
    if (!before.optString("pid").equals(after.optString("pid"))) return "changed";
    long start = before.optLong("start", -1), end = after.optLong("start", -1);
    if (start < 0 || end < 0) return "unknown";
    return start == end ? "same" : "changed";
  }

  private static JSONObject describeReturn(JSONObject row, JSONArray samples) throws org.json.JSONException {
    JSONObject after = samples.getJSONObject(2);
    return row.put("timed", after.has("timing")).put("type", after.optString("type"))
        .put("ms", after.optLong("ms", -1)).put("process", processState(samples.getJSONObject(0), after));
  }

  static String summaryLine(JSONObject entry) {
    String launch;
    if (entry.optBoolean("timed", true)) {
      switch (entry.optString("type")) {
        case "HOT": launch = "热切回"; break;
        case "WARM": launch = "温启动"; break;
        case "COLD": launch = "冷启动"; break;
        default: launch = "切回类型未知"; break;
      }
      long ms = entry.optLong("ms", -1);
      launch += ms > 0 ? " " + ms + " 毫秒" : " · 耗时未取得";
    } else {
      launch = "手动切回采样";
    }
    switch (entry.optString("process")) {
      case "same": return launch + " · 原进程仍在";
      case "changed": return launch + " · 主进程已更换";
      case "absent": return launch + " · 未观察到主进程";
      default: return launch + " · 进程连续性未确认";
    }
  }

  static String report(JSONObject study) throws Exception {
    StringBuilder out = new StringBuilder(study.getString("pkg")).append(" · v").append(study.getLong("version"))
        .append(study.getBoolean("reclaim") ? " · 回收组" : " · 对照组");
    JSONArray samples = study.getJSONArray("samples");
    if (samples.length() == 3) out.append("\n").append(summaryLine(describeReturn(new JSONObject(), samples)));
    for (int i = 0; i < samples.length(); i++) {
      JSONObject now = samples.getJSONObject(i), prev = samples.optJSONObject(i - 1);
      out.append("\n\n").append(PHASES[i]);
      if (now.has("timing")) out.append("\n").append(now.getString("timing"));
      if (now.has("sampleError")) { out.append("\n").append(now.getString("sampleError")); continue; }
      boolean present = now.has("pid");
      if (!present) { out.append(" · 未观察到包名主进程"); continue; }
      out.append(" · PID ").append(now.getString("pid"));
      boolean same = prev != null && now.getString("pid").equals(prev.optString("pid"))
          && prev.has("start") && now.has("start") && now.getLong("start") == prev.getLong("start");
      if (prev != null && !same) {
        if (!prev.has("pid")) out.append("（本阶段出现）");
        else if (!prev.optString("pid").equals(now.optString("pid"))
            || prev.has("start") && now.has("start")) out.append("（进程已更换）");
        else out.append("（启动标识不可读，无法核实连续性）");
      }
      for (int f = 0; f < FIELDS.length; f++) {
        String key = FIELDS[f];
        long value = now.optLong(key, -1), prior = same ? prev.optLong(key, -1) : -1;
        out.append("\n").append(LABELS[f]).append("　");
        if (value < 0) { out.append("不可用"); continue; }
        out.append(value).append(f < 3 ? " KiB" : " 次");
        if (prior >= 0 && (f < 3 || value >= prior)) {
          long diff = value - prior;
          out.append("（").append(diff > 0 ? "+" : "").append(diff).append("）");
        }
      }
    }
    return out.toString();
  }

  private static String comparisons(String timings, JSONObject study) throws Exception {
    JSONArray history = new JSONArray(timings);
    StringBuilder result = new StringBuilder();
    for (boolean reclaimed : new boolean[]{false, true}) {
      List<Long> cold = new ArrayList<>(), warm = new ArrayList<>(), hot = new ArrayList<>();
      int classified = 0, coldStarts = 0;
      for (int i = 0; i < history.length(); i++) {
        JSONObject entry = history.getJSONObject(i);
        if (!sameApp(study, entry) || study.getBoolean("root") != entry.optBoolean("root")
            || entry.optBoolean("reclaim") != reclaimed) continue;
        List<Long> bucket;
        switch (entry.optString("type")) {
          case "COLD": bucket = cold; coldStarts++; break;
          case "WARM": bucket = warm; break;
          case "HOT": bucket = hot; break;
          default: continue;
        }
        classified++;
        long ms = entry.optLong("ms", -1);
        if (ms > 0) bucket.add(ms);
      }
      if (classified == 0) continue;
      result.append(reclaimed ? "\n\n回收组" : "\n\n对照组").append(" · 同版本已分类启动 ")
          .append(classified).append(" 次，冷启动 ").append(coldStarts).append(" 次");
      median(result, "冷", cold); median(result, "温", warm); median(result, "热", hot);
    }
    return result.toString();
  }

  private static void median(StringBuilder out, String type, List<Long> list) {
    if (list.isEmpty()) return;
    Collections.sort(list);
    int n = list.size();
    double middle = list.get(n / 2) / 2.0 + list.get((n - 1) / 2) / 2.0;
    out.append("\n").append(type).append("启动中位数 ").append(middle).append(" ms（").append(n).append(" 次）");
  }
  private ReturnStudy() {}
}
