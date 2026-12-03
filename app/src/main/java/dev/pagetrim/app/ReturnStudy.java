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

/** One active comparison, plus a bounded history of timed returns for the selected app version. */
final class ReturnStudy {
  private static final String[] PHASES = {"动作前", "动作后", "切回后"};
  private static final String[] FIELDS = {"rss", "pss", "swappss", "minor", "major"};
  private static final String[] LABELS = {"驻留 RSS", "分摊驻留 PSS", "分摊换出 SwapPss", "轻缺页", "重缺页"};

  private static SharedPreferences prefs(Context c) {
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
    JSONObject sample = new JSONObject(raw);
    study.getJSONArray("samples").put(sample);
    String timings = prefs.getString("timings", "[]");
    if (timed) {
      JSONArray old = new JSONArray(timings), next = new JSONArray();
      for (int i = Math.max(0, old.length() - 39); i < old.length(); i++) next.put(old.get(i));
      JSONObject measurement = new JSONObject(identity.toString()).put("reclaim", study.getBoolean("reclaim"))
          .put("root", root).put("type", sample.optString("type")).put("ms", sample.optLong("ms", -1));
      next.put(measurement);
      timings = next.toString();
    }
    if (!prefs.edit().putString("active", study.toString()).putString("timings", timings).commit())
      throw new IOException("本机保存测量记录失败。");
    String result = report(study) + comparisons(timings, study);
    History.add(c, "指定应用切回对照 · " + PHASES[phase], result);
    return result;
  }

  static String report(JSONObject study) throws Exception {
    StringBuilder out = new StringBuilder(study.getString("pkg")).append(" · v").append(study.getLong("version"))
        .append(study.getBoolean("reclaim") ? " · 回收组" : " · 对照组");
    JSONArray samples = study.getJSONArray("samples");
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
