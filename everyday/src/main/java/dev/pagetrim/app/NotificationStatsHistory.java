package dev.pagetrim.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/** Seven local calendar days. Notification keys exist only in the live, in-memory deduplicator. */
final class NotificationStatsHistory {
  static final int MAX_SOURCES = 256, MAX_KEYS = 2048, DAYS = 7;
  static final int WEEK = 0, TODAY = 1, YESTERDAY = 2;
  static final long DAY = 86400000L;
  final Map<Source, int[]> buckets = new HashMap<>();
  private final Set<String> active = new HashSet<>();
  private long today;
  long started, missed;
  boolean overflow;

  static final class Source {
    final String pkg, channel;

    Source(String pkg, String id) {
      this.pkg = pkg;
      channel = id == null || id.length() > 160 ? "" : id;
    }

    @Override
    public int hashCode() {
      return 31 * pkg.hashCode() + channel.hashCode();
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Source
          && pkg.equals(((Source) other).pkg)
          && channel.equals(((Source) other).channel);
    }
  }

  NotificationStatsHistory(long now) {
    started = now;
    today = day(now);
  }

  private static long day(long now) {
    return (now + TimeZone.getDefault().getOffset(now)) / DAY;
  }

  boolean advance(long now) {
    long next = day(now);
    if (started > now || missed > now || next < today) {
      buckets.clear();
      missed = started = now;
      today = next;
      return true;
    }
    if (next == today) return false;
    int shift = (int) Math.min(DAYS, next - today);
    today = next;
    if (missed != 0 && day(missed) <= next - DAYS) missed = 0;
    Iterator<int[]> groups = buckets.values().iterator();
    while (groups.hasNext()) {
      int[] counts = groups.next();
      int sum = 0;
      for (int i = DAYS - 1; i >= 0; --i) {
        counts[i] = i < shift ? 0 : counts[i - shift];
        sum += counts[i];
      }
      if (sum == 0) groups.remove();
    }
    return true;
  }

  boolean fullWindow(long now) {
    return day(now) - day(started) >= DAYS;
  }

  void resetKeys() {
    active.clear();
    overflow = false;
  }

  void removed(String key) {
    active.remove(key);
  }

  private boolean remember(String key, long now) {
    if (active.contains(key)) return false;
    if (key == null || key.length() > 768 || active.size() >= MAX_KEYS) {
      missed = now;
      if (active.size() >= MAX_KEYS) overflow = true;
      return false;
    }
    return active.add(key);
  }

  void seed(String key, long now) {
    remember(key, now);
  }

  boolean post(String key, String pkg, String channel, boolean summary, long now) {
    boolean changed = advance(now);
    long oldGap = missed;
    if (!remember(key, now) || summary) return changed || oldGap != missed;
    if (overflow) {
      missed = now;
      return true;
    }
    if (pkg == null || pkg.isEmpty() || pkg.length() > 255) {
      missed = now;
      return true;
    }
    Source s = new Source(pkg, channel);
    int[] counts = buckets.get(s);
    if (counts == null && buckets.size() < MAX_SOURCES) {
      counts = new int[DAYS];
      buckets.put(s, counts);
    }
    if (counts == null || counts[0] >= 1000000) missed = now;
    else counts[0]++;
    return true;
  }

  boolean hasCoverage(int period) {
    return period != YESTERDAY || day(started) < today;
  }

  Map<Source, Long> totals(boolean byChannel) {
    return totals(byChannel, WEEK);
  }

  Map<Source, Long> totals(boolean byChannel, int period) {
    Map<Source, Long> result = new HashMap<>();
    for (Map.Entry<Source, int[]> entry : buckets.entrySet()) {
      Source key = byChannel ? entry.getKey() : new Source(entry.getKey().pkg, null);
      long count = 0;
      if (period == TODAY) count = entry.getValue()[0];
      else if (period == YESTERDAY) count = entry.getValue()[1];
      else for (int value : entry.getValue()) count += value;
      if (count > 0) result.merge(key, count, Long::sum);
    }
    return result;
  }

  byte[] save() throws IOException {
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(data)) {
      out.writeInt(1);
      out.writeLong(today);
      out.writeLong(started);
      out.writeLong(missed);
      out.writeInt(buckets.size());
      for (Map.Entry<Source, int[]> entry : buckets.entrySet()) {
        out.writeUTF(entry.getKey().pkg);
        out.writeUTF(entry.getKey().channel);
        for (int count : entry.getValue()) out.writeInt(count);
      }
    }
    return data.toByteArray();
  }

  static NotificationStatsHistory load(byte[] data, long now) throws IOException {
    NotificationStatsHistory state = new NotificationStatsHistory(now);
    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
      if (in.readInt() != 1) throw new IOException();
      state.today = in.readLong();
      state.started = in.readLong();
      state.missed = in.readLong();
      int size = in.readInt();
      if (size < 0
          || size > MAX_SOURCES
          || state.today < 0
          || state.started <= 0
          || state.missed < 0) throw new IOException();
      for (int i = 0; i < size; i++) {
        String pkg = in.readUTF(), channel = in.readUTF();
        if (pkg.isEmpty() || pkg.length() > 255 || channel.length() > 160) throw new IOException();
        int[] counts = new int[DAYS];
        for (int j = 0; j < DAYS; j++) {
          counts[j] = in.readInt();
          if (counts[j] < 0 || counts[j] > 1000000) throw new IOException();
        }
        state.buckets.put(new Source(pkg, channel), counts);
      }
      if (in.read() != -1) throw new IOException();
    }
    state.advance(now);
    return state;
  }
}
