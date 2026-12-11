package dev.pagetrim.app;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.EnumSet;
import dev.pagetrim.app.PublicMemorySample.Unit;

public final class PublicMemoryTest {
  private static void expect(String expected, String actual) {
    if (!expected.equals(actual)) throw new AssertionError(actual + " != " + expected);
  }

  private static final EnumSet<PublicMemorySample.Section> ALL = EnumSet.allOf(PublicMemorySample.Section.class);

  private static void checkTrace() throws Exception {
    java.lang.reflect.Constructor<MemStats> ctor = MemStats.class.getDeclaredConstructor(
        java.util.Map.class, long.class, long.class, double.class);
    ctor.setAccessible(true);
    MemStats sample = ctor.newInstance(new java.util.HashMap<>(), 1048576L, 0L, -1d);
    MemoryTrace trace = new MemoryTrace();
    trace.record(0, sample);
    if (trace.snapshot(0) != null) throw new AssertionError("Recorded while off");
    trace.setRecording(true, 0);
    trace.record(1000, sample);
    trace.record(1010, sample);
    trace.mark();
    trace.record(2000, sample);
    trace.interrupt();
    trace.record(3000, sample);
    trace.record(10000, sample);
    String csv = trace.snapshot(10000);
    if (trace.count(10000) != 4 || !csv.contains("1000,1,start,,1048576,0,,,,,\n")
        || !csv.contains("2000,2,mark,1000,") || !csv.contains("3000,3,resume,1000,")
        || !csv.contains("10000,4,gap,7000,")) throw new AssertionError(csv);
    for (long t = 11000; t <= 160000; t += 1000) trace.record(t, sample);
    if (trace.count(160000) != 121 || trace.snapshot(160000).contains("1000,1,start,"))
      throw new AssertionError("Unbounded or stale trace");
    trace.setRecording(false, 161000);
    String stopped = trace.snapshot(161000);
    trace.record(999999, sample);
    expect(stopped, trace.snapshot(999999));
    trace.setRecording(true, 1000000);
    if (trace.snapshot(1000000) != null) throw new AssertionError("stale samples after restart");
  }

  public static void main(String[] args) throws Exception {
    // OnePlus 8T sample from the shared kernel counter. Every edition uses this unit.
    java.util.Map<String, Long> displaySample = new java.util.HashMap<>();
    MemStats.readMeminfo(new BufferedReader(new StringReader("MemAvailable: 6586084 kB\n")), displaySample);
    expect("6.28 GiB", ByteSize.binary(displaySample.get("MemAvailable")));
    expect("6.67 GiB", ByteSize.binary(7163609088L));
    java.text.DateFormat markerTime = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT);
    markerTime.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
    for (WatchService.Mode mode : WatchService.Mode.values()) {
      byte[] marker = MonitorExitMarker.encode(mode, 86400000L);
      String label = MonitorExitMarker.describe(marker, markerTime);
      if (marker.length != 13 || label == null || !label.endsWith("（1970-01-02）"))
        throw new AssertionError("Invalid " + mode + " marker");
    }
    byte[] invalid = MonitorExitMarker.encode(WatchService.Mode.ALERT_ONLY, 1);
    invalid[4] = 120;
    if (MonitorExitMarker.describe(invalid, markerTime) != null
        || MonitorExitMarker.describe(new byte[13], markerTime) != null
        || MonitorExitMarker.describe(null, markerTime) != null
        || MonitorExitMarker.describe(MonitorExitMarker.encode(WatchService.Mode.OFF, 0), markerTime) != null)
      throw new AssertionError("Unrecognized monitor exit marker was displayed");
    PublicMemorySample start = new PublicMemorySample();
    start.elapsed = 1000;
    start.readCounters(new BufferedReader(new StringReader(
        "some avg10=10.5 total=70000\nfull avg10=12.5 total=1000\n")), ALL, true);
    start.readCounters(new BufferedReader(new StringReader(
        "pswpin 10\npswpout 0\npgmajfault 18014398509481985\n")), ALL, false);
    PublicMemorySample now = new PublicMemorySample();
    now.elapsed = 3000;
    now.readCounters(new BufferedReader(new StringReader(
        "some avg10=0.02 total=270000\nfull avg10=0 total=0\nother total=40\n")), ALL, true);
    now.readCounters(new BufferedReader(new StringReader(
        "pswpin 9223372036854775808\npswpout -3\npgmajfault 18014398509481986\nunknown 5\n")), ALL, false);

    expect("区间 0.200 秒（10.00%）", now.counter("some", start, Unit.PRESSURE_US));
    expect("计数已重置，请重设起点", now.counter("full", start, Unit.PRESSURE_US));
    expect("区间 1", now.counter("pgmajfault", start, Unit.COUNT));
    expect("未提供", now.counter("pswpin", start, Unit.COUNT));
    expect("未提供", now.counter("pswpout", start, Unit.COUNT));
    expect("未提供", now.counter("other", start, Unit.PRESSURE_US));
    expect("累计 0.000 秒", now.counter("full", null, Unit.PRESSURE_US));
    now.elapsed = start.elapsed;
    expect("区间 0.200 秒", now.counter("some", start, Unit.PRESSURE_US));
    String report = now.report(EnumSet.of(PublicMemorySample.Section.PRESSURE), start);
    if (report.contains("换入") || report.contains("运存阈值")) throw new AssertionError(report);
    start.readCounters(new BufferedReader(new StringReader(
        "workingset_refault_file 200\npgsteal_direct 51\n")), ALL, false);
    now.readCounters(new BufferedReader(new StringReader(
        "workingset_refault_file 205\npgsteal_direct 51\npgscan_direct 100\npgscan_direct_throttle 99\n")), ALL, false);
    expect("区间 5", now.counter("workingset_refault_file", start, Unit.COUNT));
    expect("区间 0", now.counter("pgsteal_direct", start, Unit.COUNT));
    expect("未提供", now.counter("pgscan_direct_throttle", start, Unit.COUNT));
    String reclaim = now.report(EnumSet.of(PublicMemorySample.Section.RECLAIM), start);
    if (!reclaim.contains("文件页重新调入　区间 5") || reclaim.contains("匿名页驻留")) throw new AssertionError(reclaim);
    PublicMemorySample old = new PublicMemorySample();
    old.readCounters(new BufferedReader(new StringReader("workingset_refault 7\npswpout 5\n")),
        EnumSet.of(PublicMemorySample.Section.RECLAIM), false);
    if (old.values.containsKey("pswpout") || !old.report(ALL, null).contains("旧内核工作集重新调入次数　累计 7"))
      throw new AssertionError(old.values);
    now.readSelfStatus(new BufferedReader(new StringReader(
        "Name: fallen\nVmRSS:\t4096 kB\nVmHWM: 8500 kB\nRssAnon: 1000 kB\n"
        + "RssFile: 9007199254740992 kB\nRssShmem: 9 MB\nVmSwap: 0 kB\n")));
    String self = now.report(EnumSet.of(PublicMemorySample.Section.SELF), null);
    if (!self.contains("（含共享页）　4194304") || !self.contains("逻辑大小）　0")
        || !self.contains("文件页驻留　未提供") || !self.contains("共享内存页驻留　未提供"))
      throw new AssertionError(self);
    start.values.put("self.bytes-freed", 123L);
    now.values.put("self.bytes-freed", 456L);
    expect("区间 333", now.counter("self.bytes-freed", start, Unit.BYTES));
    String art = now.report(EnumSet.of(PublicMemorySample.Section.ART), start);
    if (!art.contains("累计 456") || !art.contains("当前进程内设置起点") || art.contains("扫描页数"))
      throw new AssertionError(art);
    checkTrace();
    System.out.println("Public memory: partial access, reset, zeroes, units, overflow, section filters, refault and process readings passed.");
  }
}
