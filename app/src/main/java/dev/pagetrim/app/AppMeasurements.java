package dev.pagetrim.app;

import android.os.Build;
import android.os.Debug;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Fixed operations shared by the explicitly selected root and Shizuku backends. */
final class AppMeasurements {
  static final String BREAKDOWN = "process_breakdown", HISTORY = "process_history", RETURN = "process_return", FRAMES = "hwui_window_frames";
  enum Action {
    CATEGORIES(BREAKDOWN), THREE_HOURS(HISTORY), DAY(HISTORY), SNAPSHOT(RETURN), LAUNCH_AND_SAMPLE(RETURN);
    final String scope;
    Action(String scope) { this.scope = scope; }
  }
  interface Reader { String read(String... argv) throws Exception; }

  private static final String[][] CATEGORIES = {
      {"java-heap", "Java Heap", "Java 堆"}, {"native-heap", "Native Heap", "原生堆"},
      {"code", "Code", "代码"}, {"stack", "Stack", "栈"}, {"graphics", "Graphics", "图形"},
      {"private-other", "Private Other", "其他私有"}, {"system", "System", "系统"},
      {"total-pss", "TOTAL PSS", "总 PSS"}, {"total-rss", "TOTAL RSS", "总 RSS"},
      {"total-swap-pss", "TOTAL SWAP PSS", "分摊换出 SwapPss"}
  };
  private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+");
  private static final Pattern STATE = Pattern.compile("^\\s*([A-Za-z][A-Za-z0-9 /_-]{0,28}):\\s*(?:[<]?[0-9.]+%)?\\s*\\(([0-9.BKMGTPBkmgptb/ -]+) over (\\d+)\\)\\s*$");

  static boolean scope(String scope) {
    return BREAKDOWN.equals(scope) || HISTORY.equals(scope) || RETURN.equals(scope) || FRAMES.equals(scope);
  }

  static String local() {
    Debug.MemoryInfo mem = new Debug.MemoryInfo();
    Debug.getMemoryInfo(mem);
    Map<String,String> stats = mem.getMemoryStats();
    StringBuilder result = new StringBuilder("落叶自身 · 系统内存分类（KiB）");
    for (String[] field : CATEGORIES) {
      String value = stats.get("summary." + field[0]);
      append(result, field[2], number(value));
    }
    if (!stats.containsKey("summary.total-swap-pss") && stats.containsKey("summary.total-swap"))
      append(result, "系统报告的总换出", number(stats.get("summary.total-swap")));
    return result.toString();
  }

  static String run(Reader reader, Action action, String pkg, int uid, long version) throws Exception {
    if (!PACKAGE.matcher(pkg).matches() || uid % 100000 < 10000 || version < 0)
      throw new IOException("目标应用身份无效。");
    switch (action) {
      case THREE_HOURS: case DAY:
        int hours = action == Action.DAY ? 24 : 3;
        return history(reader.read("/system/bin/dumpsys", "-t", "8", "procstats", "--details", "--hours",
            Integer.toString(hours), pkg), pkg, uid, version, hours);
      case CATEGORIES: return breakdown(reader, pkg, uid);
      case LAUNCH_AND_SAMPLE:
        JSONObject timing = launch(reader, pkg, uid / 100000);
        JSONObject sample;
        try {
          sample = snapshot(reader, pkg, uid);
        } catch (InterruptedException stopped) {
          throw stopped;
        } catch (Exception changed) {
          sample = new JSONObject().put("sampleError", "启动后未能核实主进程的内存快照。");
        }
        return sample.put("timing", timing.getString("timing")).put("ms", timing.getLong("ms"))
            .put("type", timing.getString("type")).toString();
      case SNAPSHOT: return snapshot(reader, pkg, uid).toString();
      default: throw new IOException("未知测量操作。");
    }
  }

  static String rootRead(String... args) throws Exception {
    StringBuilder command = new StringBuilder();
    for (String arg : args) command.append(" '").append(arg.replace("'", "'\\''")).append("'");
    return Root.run(command.toString(), args[0].equals("/system/bin/am") ? 22 : 12);
  }

  private static Map<String,String> processes(Reader reader, String pkg, int uid) throws Exception {
    boolean modern = Build.VERSION.SDK_INT >= 26;
    String raw = modern ? reader.read("/system/bin/ps", "-A", "-n", "-o", "PID,UID,NAME")
        : reader.read("/system/bin/ps");
    String[] lines = raw.trim().split("\n");
    if (!lines[0].trim().matches(modern ? "PID\\s+UID\\s+(NAME|CMD)" : "USER\\s+PID\\s+.*"))
      throw new IOException("系统未提供可核验的进程清单。");
    Map<String,String> map = new LinkedHashMap<>();
    String owner = modern ? Integer.toString(uid) : "u" + uid/100000 + "_a" + (uid%100000 - 10000);
    for (int i = 1; i < lines.length; i++) {
      String[] fields = lines[i].trim().split("\\s+");
      if (fields.length < 3 || !owner.equals(fields[modern ? 1 : 0])) continue;
      String name = fields[fields.length - 1], pid = fields[modern ? 0 : 1];
      if ((name.equals(pkg) || name.startsWith(pkg + ":")) && pid.matches("[1-9][0-9]{0,8}"))
        map.put(pid, name);
    }
    return map;
  }

  private static String summary(Reader reader, String pid, String name) throws Exception {
    String dump = reader.read("/system/bin/dumpsys", "-t", "5", "meminfo", "--local", "-s", pid);
    if (!dump.contains("** MEMINFO in pid " + pid + " [" + name + "] **")) return "";
    int start = dump.indexOf("App Summary");
    if (start < 0) return "";
    int end = dump.indexOf("\n Objects", start);
    return dump.substring(start, end < 0 ? dump.length() : end);
  }

  private static long number(String text) {
    if (text == null || !text.matches("[0-9]{1,19}")) return -1;
    try { return Long.parseLong(text); }
    catch (NumberFormatException invalid) { return -1; }
  }

  static long field(String dump, String label) {
    Matcher m = Pattern.compile("(?:^|\\s)" + Pattern.quote(label) + ":[ \\t]+(\\d+)(?:\\s|$)").matcher(dump);
    return m.find() ? number(m.group(1)) : -1;
  }

  private static void append(StringBuilder out, String label, long value) {
    out.append("\n").append(label).append("　").append(value < 0 ? "不可用" : Long.toString(value));
  }

  private static String breakdown(Reader reader, String pkg, int uid) throws Exception {
    Map<String,String> before = processes(reader, pkg, uid);
    Map<String,String> measured = new LinkedHashMap<>();
    for (Map.Entry<String,String> process : before.entrySet()) {
      if (measured.size() == 8) break;
      String pid = process.getKey(), name = process.getValue();
      long[] first = counters(reader, pid);
      String dump = summary(reader, pid, name);
      long[] last = counters(reader, pid);
      StringBuilder row = new StringBuilder();
      if (dump.isEmpty() || first != null && last != null && first[0] != last[0]) {
        row.append("\n身份已变化或没有分类读数。");
      } else {
        for (String[] item : CATEGORIES) {
          long n = field(dump, item[1]);
          if (n < 0 && item[1].equals("TOTAL PSS")) n = field(dump, "TOTAL");
          append(row, item[2], n);
        }
      }
      measured.put(pid, row.toString());
    }
    Map<String,String> after = processes(reader, pkg, uid);
    StringBuilder out = new StringBuilder("系统 App Summary · 单位 KiB，分类采用 PSS 口径");
    for (Map.Entry<String,String> row : measured.entrySet()) {
      String name = before.get(row.getKey());
      out.append("\n\n").append(name).append(" · PID ").append(row.getKey());
      out.append(name.equals(after.get(row.getKey())) ? row.getValue() : "\n进程已退出或改变。");
    }
    if (before.isEmpty()) out.append("\n没有观察到该应用的主进程或私有进程。");
    if (before.size() > 8) out.append("\n仅列出前八个进程。");
    return out.toString();
  }

  static String history(String raw, String pkg, int uid, long version, int hours) {
    String owner = "u" + uid / 100000 + "a" + (uid % 100000 - 10000);
    String suffix = " / " + owner + " / v" + version + ":";
    StringBuilder result = new StringBuilder("系统 procstats · 请求近 ").append(hours)
        .append(" 小时 · v").append(version).append("\n各行依次为 PSS / USS / RSS，每组为最小–平均–最大。");
    boolean inPackages = false, inPackage = false, inRuntime = false;
    String process = null, shownProcess = null, duration = null;
    int rows = 0;
    for (String line : raw.split("\n")) {
      String t = line.trim();
      if (t.equals("Per-Package Stats:")) { inPackages = true; continue; }
      if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) {
        inPackages = false; inPackage = false; inRuntime = t.equals("Run time Stats:");
      }
      if (inRuntime && t.matches("TOTAL:\\s*\\+[0-9dhms.]+")) duration = t.substring(6).trim();
      if (!inPackages) continue;
      if (line.startsWith("  * ")) {
        inPackage = t.equals("* " + pkg + suffix); process = null; continue;
      }
      if (!inPackage) continue;
      if (t.startsWith("*")) {
        process = null; shownProcess = null;
        if (t.startsWith("* ") && t.endsWith(suffix)) {
          int first = t.startsWith("* Prc ") ? 6 : 2;
          String name = t.substring(first, t.length() - suffix.length());
          if (name.equals(pkg) || name.startsWith(pkg + ":")) process = name;
        }
        continue;
      }
      if (process == null) continue;
      Matcher m = STATE.matcher(line);
      if (!m.matches()) continue;
      String[] sizes = m.group(2).trim().split("/");
      if (sizes.length < 2 || sizes.length > 3) continue;
      if (rows++ == 64) { result.append("\n已达到 64 行显示上限。"); break; }
      if (!process.equals(shownProcess)) result.append("\n\n").append(process);
      shownProcess = process;
      result.append("\n").append(m.group(1)).append("　").append(m.group(2))
          .append(sizes.length == 2 ? " / RSS 未提供" : "").append(" · ").append(m.group(3)).append(" 次采样");
    }
    if (rows == 0) result.append("\n当前 UID 和版本没有可核验的分状态内存样本。");
    if (duration != null) result.append("\n系统实际统计时长 ").append(duration);
    return result.toString();
  }

  /** Fields 22, 10 and 12 of proc_pid_stat. The comm field can itself contain parentheses. */
  static long[] parseCounters(String raw, String pid) {
    int end = raw.lastIndexOf(')');
    if (!raw.startsWith(pid + " (") || end < 0) return null;
    String[] words = raw.substring(end + 1).trim().split("\\s+");
    if (words.length < 20) return null;
    long start = number(words[19]), minor = number(words[7]), major = number(words[9]);
    return start >= 0 && minor >= 0 && major >= 0 ? new long[]{start, minor, major} : null;
  }

  private static long[] counters(Reader reader, String pid) {
    try { return parseCounters(reader.read("/system/bin/cat", "/proc/" + pid + "/stat"), pid); }
    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return null; }
    catch (Exception denied) { return null; }
  }

  private static JSONObject snapshot(Reader reader, String pkg, int uid) throws Exception {
    Map<String,String> before = processes(reader, pkg, uid);
    String pid = null;
    for (Map.Entry<String,String> row : before.entrySet()) {
      if (pkg.equals(row.getValue())) {
        if (pid != null) throw new IOException("无法唯一识别包名主进程。");
        pid = row.getKey();
      }
    }
    JSONObject sample = new JSONObject();
    if (pid == null) return sample;
    long[] first = counters(reader, pid);
    String dump = summary(reader, pid, pkg);
    long[] last = counters(reader, pid);
    if (!pkg.equals(processes(reader, pkg, uid).get(pid)) || first != null && last != null && first[0] != last[0])
      throw new IOException("主进程在采样期间已变化，请重测本阶段。");
    sample.put("pid", pid);
    if (first != null && last != null)
      sample.put("start", last[0]).put("minor", last[1]).put("major", last[2]);
    long pss = field(dump, "TOTAL PSS");
    sample.put("pss", pss >= 0 ? pss : field(dump, "TOTAL"));
    sample.put("rss", field(dump, "TOTAL RSS"));
    sample.put("swappss", field(dump, "TOTAL SWAP PSS"));
    return sample;
  }

  private static JSONObject launch(Reader reader, String pkg, int user) throws Exception {
    String id = Integer.toString(user);
    String resolved = reader.read("/system/bin/cmd", "package", "resolve-activity", "--brief",
        "--user", id, "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", pkg);
    String[] rows = resolved.trim().split("\n");
    String component = rows[rows.length - 1].trim();
    if (!component.matches(Pattern.quote(pkg) + "/[A-Za-z_.][A-Za-z0-9_.$]*"))
      throw new IOException("没有可唯一核验的桌面启动入口。");
    String raw = reader.read("/system/bin/am", "start", "-W", "--user", id, "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", component);
    return timing(raw, pkg);
  }

  static JSONObject timing(String raw, String pkg) throws Exception {
    if (!Pattern.compile("(?m)^Status: ok\\s*$").matcher(raw).find())
      throw new IOException("系统没有确认目标应用的启动结果，可能已经切换前台。");
    if (!Pattern.compile("(?m)^Activity: " + Pattern.quote(pkg) + "/\\S+\\s*$").matcher(raw).find())
      return new JSONObject().put("type", "未提供").put("ms", -1)
          .put("timing", "启动请求已返回，缺少可归属到目标应用的首帧计时。");
    Matcher state = Pattern.compile("(?m)^LaunchState: (COLD|WARM|HOT)\\s*$").matcher(raw);
    long ms = field(raw, "TotalTime");
    String type = state.find() ? state.group(1) : "未提供";
    String description = "系统启动类型 " + type
        + (ms > 0 ? " · 至初始显示 TotalTime " + ms + " ms" : " · 无有效首帧计时样本");
    return new JSONObject().put("type", type).put("ms", ms > 0 ? ms : -1).put("timing", description);
  }

  private AppMeasurements() {}
}
