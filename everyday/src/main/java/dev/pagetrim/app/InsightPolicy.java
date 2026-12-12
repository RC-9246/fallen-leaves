package dev.pagetrim.app;

import java.util.LinkedHashSet;
import java.util.Set;

/** Comparisons only make sense for observations of the same installed app. */
final class InsightPolicy {
  static final long DAY = 86_400_000L;
  static final long LARGE = 100L << 20;
  static final long WINDOW = 30L * DAY;
  static final int LIMIT = 512;

  static boolean recent(long now, long then, long limit) {
    return then > 0 && then <= now && now - then <= limit;
  }

  static boolean idle(long lastUse, long now, boolean kept) {
    return !kept && recent(now, lastUse, 365 * DAY) && now - lastUse >= 30 * DAY;
  }

  static final class Point {
    final long at, code, data, cache;

    Point(long at, long code, long data, long cache) {
      this.at = at;
      this.code = code;
      this.data = data;
      this.cache = cache;
    }

    long size() {
      return code + data + cache;
    }

    boolean comparable(long now) {
      return recent(now, at, WINDOW)
          && code >= 0
          && data >= 0
          && cache >= 0
          && code <= Long.MAX_VALUE - data
          && code + data <= Long.MAX_VALUE - cache;
    }
  }

  static final class Change {
    final Point previous, current, low;
    final long growth, rebound;

    Change(Point current, Point previous, Point low, long openedAt) {
      this.current = current;
      this.previous = previous != null && previous.comparable(current.at) ? previous : null;
      growth = this.previous == null ? 0 : current.size() - this.previous.size();

      // A visit alone isn't evidence of cleaning. Require a measured drop on return.
      boolean dropped =
          this.previous != null
              && recent(current.at, openedAt, 3_600_000L)
              && openedAt >= previous.at
              && current.cache < previous.cache;
      boolean keepLow = low != null && low.comparable(current.at);
      this.low = dropped ? current : !keepLow ? null : current.cache < low.cache ? current : low;
      rebound = this.low == null ? 0 : current.cache - this.low.cache;
    }
  }

  static Set<String> added(Set<String> previous, Set<String> current) {
    Set<String> result = new LinkedHashSet<>();
    if (previous != null) {
      result.addAll(current);
      result.removeAll(previous);
    }
    return result;
  }

  private InsightPolicy() {}
}
