package dev.pagetrim.app;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;
import java.util.TimeZone;

/**
 * javac -d "$OUT" everyday/src/main/java/dev/pagetrim/app/MemoryReview.java
 * tests/MemoryReviewTest.java
 */
public final class MemoryReviewTest {
  private static void check(boolean ok, String reason) {
    if (!ok) throw new AssertionError(reason);
  }

  private static long local(int year, int month, int date, int hour, int minute) {
    Calendar day = Calendar.getInstance();
    day.clear();
    day.set(year, month - 1, date, hour, minute);
    return day.getTimeInMillis();
  }

  private static void calendar() {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
    long sunday = local(2025, 1, 5, 23, 59);
    MemoryReview.Window week = new MemoryReview.Window(sunday);
    check(week.monday == 0 && week.starts[0] == local(2024, 12, 30, 0, 0), "Monday crosses year");
    check(week.index(sunday) == 6 && week.index(sunday + 1) == -1, "reject future samples");
    check(week.index(week.starts[0]) == 0 && week.index(week.starts[0] - 1) == -1, "seven days");
    MemoryReview.Window next = new MemoryReview.Window(sunday + 60_000L);
    check(next.monday == 6 && next.index(sunday) == 5, "last week still on chart, out of recap");
    TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
    MemoryReview.Window spring = new MemoryReview.Window(local(2026, 3, 9, 12, 0));
    MemoryReview.Window fall = new MemoryReview.Window(local(2026, 11, 2, 12, 0));
    check(spring.starts[6] - spring.starts[5] == 23 * 3600000L, "short Sunday");
    check(fall.starts[6] - fall.starts[5] == 25 * 3600000L, "long Sunday");
  }

  private static void csv() {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
    MemoryReview.Csv csv = new MemoryReview.Csv();
    try {
      csv.bytes();
      throw new AssertionError("empty export");
    } catch (IllegalStateException expected) {
    }
    long at = local(2026, 12, 12, 15, 9);
    long total = 16L << 30;
    csv.add(at, 0, total, true);
    csv.add(at + 123, total, total, false);
    String text = new String(csv.bytes(), StandardCharsets.UTF_8);
    String[] lines = text.split("\r\n", -1);
    check(lines.length == 4 && lines[3].isEmpty(), "CSV record boundaries");
    check(
        lines[0].equals("\uFEFF采样时间（含时区）,时间戳（毫秒）,整机可用运存（字节）,整机总运存（字节）,系统提示偏低"),
        "no identity columns");
    check(
        lines[1].equals("2026-12-12 15:09:00.000 +0800," + at + ",0," + total + ",是"),
        "offset and zero");
    check(
        lines[2].equals(
            "2026-12-12 15:09:00.123 +0800," + (at + 123) + "," + total + "," + total + ",否"),
        "millisecond and 64-bit precision");
    try {
      csv.add(at, total + 1, total, false);
      throw new AssertionError("impossible reading");
    } catch (IllegalArgumentException expected) {
    }
    for (int i = 2; i < MemoryReview.DAYS * MemoryReview.SAMPLES_PER_DAY; i++)
      csv.add(at + i, i, total, false);
    try {
      csv.add(at, 1, total, false);
      throw new AssertionError("unbounded CSV");
    } catch (IllegalArgumentException expected) {
    }
  }

  public static void main(String[] args) {
    TimeZone original = TimeZone.getDefault();
    try {
      calendar();
      csv();
    } finally {
      TimeZone.setDefault(original);
    }
    Set<String> chosen = new HashSet<>(Arrays.asList("a:1:1", "b:2:2", "c:3:3"));
    Set<String> requested = new HashSet<>(Arrays.asList("a:1:1", "b:2:1", "z:5:2"));
    Set<String> once = MemoryReview.skipping(chosen, requested);
    check(once.size() == 1 && once.contains("a:1:1"), "skip matches the exact installation");
    once.clear();
    check(chosen.size() == 3 && requested.size() == 3, "persistent choices intact");
    check(MemoryReview.canCompare(1, 1 + MemoryReview.MAX_BREAK, 64, 64), "24 hours inclusive");
    check(!MemoryReview.canCompare(1, 2 + MemoryReview.MAX_BREAK, 64, 64), "stale comparison");
    check(!MemoryReview.canCompare(500, 499, 64, 64), "clock reset");
    check(!MemoryReview.canCompare(1, 999, 64, 63), "different memory total");
    check(!MemoryReview.canCompare(1, 999, 0, 0), "unknown total");
    MemoryReview.Day profile = new MemoryReview.Day();
    profile.observe(-1, true);
    check(profile.count == 0 && profile.lows == 0, "empty is not zero");
    profile.observe(0, true);
    profile.observe(4L << 30, false);
    profile.observe(11L << 30, false);
    check(
        profile.min == 0 && profile.max == (11L << 30) && profile.count == 3 && profile.lows == 1,
        "daily range");
    check(
        MemoryReview.column(9, 10, 80) == -1 && MemoryReview.column(81, 10, 80) == -1,
        "outside plot");
    check(
        MemoryReview.column(10, 10, 80) == 0 && MemoryReview.column(80, 10, 80) == 6,
        "inclusive chart edges");
    check(
        MemoryReview.column(20, 10, 80) == 1 && MemoryReview.column(10, 10, 10) == -1,
        "column boundaries");
    long now = 12345678;
    check(MemoryReview.advice(now, now - 59999, false).contains("刚"), "recent action");
    check(MemoryReview.advice(now, now - 60000, false).contains("1 分钟"), "minute boundary");
    check(!MemoryReview.advice(now, now + 1, false).contains("刚"), "future history");
    check(!MemoryReview.advice(now, now - 900000, false).contains("分钟"), "reminder expires");
    check(MemoryReview.advice(now, now, true).contains("偏低"), "system signal wins");
    System.out.println(
        "Memory review, foreground comparisons, skip identity, advice and CSV passed.");
  }
}
