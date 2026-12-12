package dev.pagetrim.app;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Pure rules shared by the home summary, review and the cleanup worker. */
final class MemoryReview {
  static final int DAYS = 7;
  static final int SAMPLES_PER_DAY = 24;
  static final long MAX_BREAK = 24 * 60 * 60_000L;

  static String advice(long now, long when, boolean low) {
    if (low) return "系统提示运存偏低，建议保存当前工作";
    long age = now - when;
    if (when <= 0 || age < 0 || age >= 15 * 60_000L) return "运存充足，可以正常使用";
    return (age < 60_000L ? "刚" : age / 60_000L + " 分钟前") + "检查过，暂时不用再清理";
  }

  static Set<String> skipping(Set<String> chosen, Set<String> next) {
    Set<String> result = new HashSet<>(next);
    result.retainAll(chosen);
    return result;
  }

  static boolean canCompare(long leftAt, long returnedAt, long leftTotal, long returnedTotal) {
    return leftAt > 0
        && returnedAt > leftAt
        && returnedAt - leftAt <= MAX_BREAK
        && leftTotal > 0
        && leftTotal == returnedTotal;
  }

  static boolean validReading(long at, long available, long total) {
    return at > 0 && total > 0 && available >= 0 && available <= total;
  }

  /** Describes just the samples still present in the plot, not an estimate between visits. */
  static final class Day {
    int count, lows;
    long min = Long.MAX_VALUE, max = -1;

    void observe(long bytes, boolean low) {
      if (bytes < 0) return;
      count++;
      if (low) lows++;
      min = Math.min(min, bytes);
      max = Math.max(max, bytes);
    }
  }

  static int column(float x, float left, float width) {
    if (!(width > left) || !(x >= left && x <= width)) return -1;
    return Math.min(DAYS - 1, (int) ((x - left) * DAYS / (width - left)));
  }

  /** The only variable fields are dates, numbers and a fixed yes/no label. */
  static final class Csv {
    private final SimpleDateFormat local =
        new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT);
    private final StringBuilder rows =
        new StringBuilder("\uFEFF采样时间（含时区）,时间戳（毫秒）,整机可用运存（字节）,整机总运存（字节）,系统提示偏低\r\n");
    private int count;

    void add(long at, long available, long total, boolean low) {
      if (!validReading(at, available, total) || count >= DAYS * SAMPLES_PER_DAY)
        throw new IllegalArgumentException("读数无效");
      rows.append(local.format(new Date(at)))
          .append(',')
          .append(at)
          .append(',')
          .append(available)
          .append(',')
          .append(total)
          .append(low ? ",是" : ",否")
          .append("\r\n");
      count++;
    }

    byte[] bytes() {
      if (count == 0) throw new IllegalStateException("没有可导出的读数");
      return rows.toString().getBytes(StandardCharsets.UTF_8);
    }
  }

  // Calendar arithmetic matters for time zones where a day can be 23 or 25 hours.
  static final class Window {
    final long[] starts = new long[DAYS];
    final int monday;
    final long now;

    Window(long now) {
      this.now = now;
      Calendar day = Calendar.getInstance();
      day.setTimeInMillis(now);
      int sinceMonday = (day.get(Calendar.DAY_OF_WEEK) + 5) % 7;
      monday = DAYS - 1 - sinceMonday;
      day.set(Calendar.HOUR_OF_DAY, 0);
      day.set(Calendar.MINUTE, 0);
      day.set(Calendar.SECOND, 0);
      day.set(Calendar.MILLISECOND, 0);
      for (int i = DAYS - 1; i >= 0; i--) {
        starts[i] = day.getTimeInMillis();
        day.add(Calendar.DAY_OF_MONTH, -1);
      }
    }

    int index(long at) {
      if (at > now) return -1;
      for (int i = DAYS - 1; i >= 0; i--) if (at >= starts[i]) return i;
      return -1;
    }
  }

  private MemoryReview() {}
}
