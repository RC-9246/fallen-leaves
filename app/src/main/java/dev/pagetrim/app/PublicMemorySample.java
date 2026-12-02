package dev.pagetrim.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** On-demand, unprivileged measurements. Missing kernel counters remain unknown. */
final class PublicMemorySample {
  enum Section {
    SYSTEM("系统低内存状态", true), SWAP("交换与重大缺页", true), PRESSURE("内存等待时间", true),
    EXITS("落叶的进程退出记录", true), MONITOR_EXITS("记录监控模式并复盘进程退出（Android 11 起）", false),
    SELF("落叶自身进程的内存占用", false),
    ART("落叶的 Java 垃圾回收", false), RECLAIM("整机工作集与直接回收", false);
    final String label;
    final boolean defaultEnabled;
    Section(String label, boolean defaultEnabled) {
      this.label = label;
      this.defaultEnabled = defaultEnabled;
    }
  }

  final Map<String, Long> values = new HashMap<>();
  long elapsed;
  int boot = -1;
  private long processStart = -1;
  private static PublicMemorySample processBaseline;

  static PublicMemorySample read(Context context, EnumSet<Section> selected) {
    PublicMemorySample now = new PublicMemorySample();
    if (selected.contains(Section.SYSTEM)) {
      try {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (manager != null) {
          manager.getMemoryInfo(info);
          now.values.put("available", info.availMem);
          now.values.put("threshold", info.threshold);
          now.values.put("low", info.lowMemory ? 1L : 0L);
        }
      } catch (RuntimeException ignored) {
        // Other sources may still be available when the system service fails.
      }
    }
    if (selected.contains(Section.SWAP)) {
      try (BufferedReader file = new BufferedReader(new FileReader("/proc/meminfo"))) {
        Map<String, Long> info = new HashMap<>();
        MemStats.readMeminfo(file, info);
        long free = info.getOrDefault("SwapFree", -1L), total = info.getOrDefault("SwapTotal", -1L);
        if (free >= 0 && total >= free) now.values.put("swap", total - free);
      } catch (IOException | SecurityException ignored) {
        // The kernel may restrict either source independently.
      }
    }
    if (selected.contains(Section.SWAP) || selected.contains(Section.RECLAIM))
      now.readFile("/proc/vmstat", selected, false);
    if (selected.contains(Section.PRESSURE)) now.readFile("/proc/pressure/memory", selected, true);
    if (selected.contains(Section.SELF) || selected.contains(Section.ART))
      now.processStart = Process.getStartElapsedRealtime();
    if (selected.contains(Section.SELF)) now.readSelf();
    if (selected.contains(Section.ART)) now.readRuntime();
    now.elapsed = SystemClock.elapsedRealtime();
    try {
      now.boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    } catch (RuntimeException ignored) {
      // A device that withholds its boot count can still compare within this process.
    }
    return now;
  }

  private void readFile(String path, EnumSet<Section> selected, boolean pressure) {
    try (BufferedReader file = new BufferedReader(new FileReader(path))) {
      readCounters(file, selected, pressure);
    } catch (IOException | SecurityException ignored) {
      // Never substitute a zero for a denied or absent source.
    }
  }

  void readCounters(BufferedReader file, EnumSet<Section> selected, boolean pressure) throws IOException {
    for (String line; (line = file.readLine()) != null; ) {
      String[] fields = line.trim().split("\\s+");
      if (fields.length < 2) continue;
      String key = fields[0];
      if (pressure && (key.equals("some") || key.equals("full"))) {
        for (int i = 1; i < fields.length; i++) {
          if (fields[i].startsWith("total=")) readNumber(key, fields[i].substring(6));
        }
      } else if (!pressure && fields.length == 2) {
        switch (key) {
          case "pswpin": case "pswpout": case "pgmajfault":
            if (selected.contains(Section.SWAP)) readNumber(key, fields[1]);
            break;
          case "workingset_refault_file": case "workingset_refault_anon": case "workingset_refault":
          case "pgscan_direct": case "pgsteal_direct":
            if (selected.contains(Section.RECLAIM)) readNumber(key, fields[1]);
            break;
        }
      }
    }
  }

  private void readSelf() {
    try (BufferedReader file = new BufferedReader(new FileReader("/proc/self/status"))) {
      readSelfStatus(file);
    } catch (IOException | SecurityException ignored) {
      // Android's per-process summary is a separate source.
    }
    try {
      Debug.MemoryInfo info = new Debug.MemoryInfo();
      Debug.getMemoryInfo(info);
      putKilobytes("self.pss", info.getMemoryStat("summary.total-pss"));
      putKilobytes("self.java", info.getMemoryStat("summary.java-heap"));
      putKilobytes("self.native", info.getMemoryStat("summary.native-heap"));
    } catch (RuntimeException ignored) {
      // Keep all kernel counters that were available.
    }
  }

  void readSelfStatus(BufferedReader file) throws IOException {
    for (String line; (line = file.readLine()) != null; ) {
      int colon = line.indexOf(':');
      if (colon <= 0) continue;
      String key = line.substring(0, colon);
      switch (key) {
        case "VmRSS": case "VmHWM": case "RssAnon": case "RssFile": case "RssShmem": case "VmSwap":
          String[] value = line.substring(colon + 1).trim().split("\\s+");
          if (value.length == 2 && value[1].equals("kB")) putKilobytes("self." + key, value[0]);
          break;
      }
    }
  }

  private void putKilobytes(String key, String number) {
    if (number == null) return;
    try {
      long kib = Long.parseLong(number);
      if (kib >= 0 && kib <= Long.MAX_VALUE / 1024) values.put(key, kib * 1024);
    } catch (NumberFormatException ignored) {
      // Ignore malformed readings, including numbers too large to represent in bytes.
    }
  }

  private void readRuntime() {
    try {
      Map<String, String> stats = Debug.getRuntimeStats();
      String[] counters = {"gc-count", "gc-time", "blocking-gc-count", "blocking-gc-time",
                           "bytes-allocated", "bytes-freed"};
      for (String key : counters) readNumber("self." + key, stats.get("art.gc." + key));
    } catch (RuntimeException ignored) {
      // Some Android runtimes provide a subset of the counters.
    }
  }

  private void readNumber(String key, String number) {
    if (number == null) return;
    try {
      long value = Long.parseLong(number);
      if (value >= 0) values.put(key, value);
    } catch (NumberFormatException ignored) {
      // Ignore malformed and overflowing counters independently.
    }
  }

  public void saveBaseline(Context context) {
    processBaseline = this;
    SharedPreferences.Editor edit = context.getSharedPreferences("public_memory_start", Context.MODE_PRIVATE)
        .edit().clear();
    if (boot >= 0) {
      edit.putLong("elapsed", elapsed).putInt("boot", boot);
      // A process-local comparison only survives while that process is alive.
      for (Map.Entry<String, Long> entry : values.entrySet()) {
        if (!entry.getKey().startsWith("self.")) edit.putLong(entry.getKey(), entry.getValue());
      }
    }
    edit.apply();
  }

  PublicMemorySample baseline(Context context) {
    if (processBaseline != null && processBaseline.elapsed <= elapsed) return processBaseline;
    SharedPreferences saved = context.getSharedPreferences("public_memory_start", Context.MODE_PRIVATE);
    if (boot < 0 || saved.getInt("boot", -1) != boot) return null;
    long startTime = saved.getLong("elapsed", -1);
    if (startTime < 0 || startTime > elapsed) return null;
    PublicMemorySample start = new PublicMemorySample();
    start.boot = boot;
    start.elapsed = startTime;
    for (String key : values.keySet()) if (saved.contains(key)) start.values.put(key, saved.getLong(key, -1));
    return start;
  }

  private String gauge(String key, PublicMemorySample start) {
    Long value = values.get(key);
    if (value == null) return "未提供";
    String amount = MainActivity.fmt(value);
    Long prior = start == null ? null : start.values.get(key);
    if (prior == null) return amount;
    long diff = value - prior;
    return amount + "（" + (diff < 0 ? "−" : diff > 0 ? "+" : "") + MainActivity.fmt(Math.abs(diff)) + "）";
  }

  enum Unit { COUNT, BYTES, PRESSURE_US }

  String counter(String key, PublicMemorySample start, Unit unit) {
    Long value = values.get(key);
    if (value == null) return "未提供";
    Long prior = start == null ? null : start.values.get(key);
    if (prior == null) {
      if (unit == Unit.PRESSURE_US) return String.format(Locale.ROOT, "累计 %.3f 秒", value / 1e6);
      return "累计 " + (unit == Unit.BYTES ? MainActivity.fmt(value) : Long.toString(value));
    }
    if (value < prior) return "计数已重置，请重设起点";
    long delta = value - prior;
    if (unit == Unit.COUNT) return "区间 " + delta;
    if (unit == Unit.BYTES) return "区间 " + MainActivity.fmt(delta);
    long duration = elapsed - start.elapsed;
    String seconds = String.format(Locale.ROOT, "区间 %.3f 秒", delta / 1e6);
    double percent = duration > 0 ? delta / (duration * 10.0) : -1;
    return percent >= 0 && percent <= 100
        ? seconds + String.format(Locale.ROOT, "（%.2f%%）", percent) : seconds;
  }

  String report(EnumSet<Section> selected, PublicMemorySample start) {
    StringBuilder report = new StringBuilder();
    if (selected.contains(Section.SYSTEM)) {
      report.append("系统低内存信号　");
      Long low = values.get("low");
      report.append(low == null ? "未提供" : low == 1 ? "已触发" : "未触发")
          .append("\n系统可用运存　").append(gauge("available", start))
          .append("\n系统低内存阈值　").append(gauge("threshold", null));
      if (values.containsKey("available") && values.containsKey("threshold")) {
        long margin = values.get("available") - values.get("threshold");
        report.append(margin < 0 ? "\n低于阈值　" : "\n高于阈值的余量　").append(MainActivity.fmt(Math.abs(margin)));
      }
    }
    if (selected.contains(Section.SWAP)) {
      separate(report);
      report.append("逻辑交换区已用　").append(gauge("swap", start))
          .append("\n换入页数　").append(counter("pswpin", start, Unit.COUNT))
          .append("\n换出页数　").append(counter("pswpout", start, Unit.COUNT))
          .append("\n重大缺页次数　").append(counter("pgmajfault", start, Unit.COUNT));
    }
    if (selected.contains(Section.PRESSURE)) {
      separate(report);
      report.append("至少一个任务等待内存　").append(counter("some", start, Unit.PRESSURE_US))
          .append("\n全部活跃任务同时等待　").append(counter("full", start, Unit.PRESSURE_US));
    }
    if (selected.contains(Section.RECLAIM)) {
      separate(report);
      report.append("整机工作集与直接回收");
      if (values.containsKey("workingset_refault")
          && !values.containsKey("workingset_refault_file") && !values.containsKey("workingset_refault_anon")) {
        report.append("\n旧内核工作集重新调入次数　").append(counter("workingset_refault", start, Unit.COUNT));
      } else {
        report.append("\n已逐出文件页重新调入　").append(counter("workingset_refault_file", start, Unit.COUNT))
            .append("\n已逐出匿名页重新调入　").append(counter("workingset_refault_anon", start, Unit.COUNT));
      }
      report.append("\n直接回收扫描页数　").append(counter("pgscan_direct", start, Unit.COUNT))
          .append("\n直接回收取得页数　").append(counter("pgsteal_direct", start, Unit.COUNT));
    }
    PublicMemorySample sameProcess = start != null && processStart >= 0 && processStart == start.processStart
        ? start : null;
    if (selected.contains(Section.SELF)) {
      separate(report);
      report.append("落叶当前进程")
          .append("\n驻留内存 RSS（含共享页）　").append(gauge("self.VmRSS", sameProcess))
          .append("\n启动以来的驻留峰值　").append(gauge("self.VmHWM", null))
          .append("\n匿名页驻留　").append(gauge("self.RssAnon", sameProcess))
          .append("\n文件页驻留　").append(gauge("self.RssFile", sameProcess))
          .append("\n共享内存页驻留　").append(gauge("self.RssShmem", sameProcess))
          .append("\n已换出匿名页（逻辑大小）　").append(gauge("self.VmSwap", sameProcess))
          .append("\n系统统计的分摊内存 PSS　").append(gauge("self.pss", sameProcess))
          .append("\nJava 堆私有占用　").append(gauge("self.java", sameProcess))
          .append("\n原生堆私有占用　").append(gauge("self.native", sameProcess));
    }
    if (selected.contains(Section.ART)) {
      separate(report);
      report.append("落叶当前进程的 Java 垃圾回收")
          .append("\nGC 次数　").append(counter("self.gc-count", sameProcess, Unit.COUNT))
          .append("\nGC 总耗时（毫秒）　").append(counter("self.gc-time", sameProcess, Unit.COUNT))
          .append("\n阻塞式 GC 次数　").append(counter("self.blocking-gc-count", sameProcess, Unit.COUNT))
          .append("\n阻塞式 GC 总耗时（毫秒）　").append(counter("self.blocking-gc-time", sameProcess, Unit.COUNT))
          .append("\n已分配的对象字节　").append(counter("self.bytes-allocated", sameProcess, Unit.BYTES))
          .append("\nGC 回收的对象字节　").append(counter("self.bytes-freed", sameProcess, Unit.BYTES))
          .append("\n对象回收量由运行时估算，可与进程驻留变化分别对照。");
    }
    if ((selected.contains(Section.SELF) || selected.contains(Section.ART)) && start != null && sameProcess == null)
      report.append("\n请在当前进程内设置起点，再比较自身读数。");
    if (report.length() == 0) return "";
    String label = start == null ? "设为起点后，可比较操作前后的读数。"
        : "距起点 " + (elapsed - start.elapsed) / 1000 + " 秒（含休眠）。整机计数包含同期其他应用的活动。";
    return label + "\n\n" + report;
  }

  private static void separate(StringBuilder text) {
    if (text.length() > 0) text.append("\n\n");
  }
}
