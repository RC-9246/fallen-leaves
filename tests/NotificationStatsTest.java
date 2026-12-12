package dev.pagetrim.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TimeZone;

public final class NotificationStatsTest {
  private static int checks;
  private static final long NOW = 1797033600000L;
  private static final long DAY = NotificationStatsHistory.DAY;

  private static void check(boolean ok) {
    checks++;
    if (!ok) throw new AssertionError("notification assertion " + checks);
  }

  private static long count(NotificationStatsHistory h, String pkg, String channel) {
    return h.totals(channel != null)
        .getOrDefault(new NotificationStatsHistory.Source(pkg, channel), 0L);
  }

  public static void main(String[] args) throws Exception {
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
    NotificationStatsHistory h = new NotificationStatsHistory(NOW);
    h.seed("alreadyPresent", NOW);
    h.post("alreadyPresent", "p", "shop", false, NOW);
    h.post("group", "p", "shop", true, NOW);
    check(count(h, "p", null) == 0);
    h.post("tag-do-not-persist", "p", "shop", false, NOW);
    h.post("tag-do-not-persist", "p", "shop", false, NOW);
    h.post("tag-do-not-persist", "p", "other", false, NOW);
    check(count(h, "p", null) == 1);
    h.removed("tag-do-not-persist");
    h.post("tag-do-not-persist", "p", "shop", false, NOW);
    check(!h.hasCoverage(NotificationStatsHistory.YESTERDAY));
    check(h.totals(false, NotificationStatsHistory.YESTERDAY).isEmpty());
    h.post("new", "p", "other", false, NOW + DAY);
    check(h.hasCoverage(NotificationStatsHistory.YESTERDAY));
    h.post("new-id", "q", "shop", false, NOW + DAY);
    check(count(h, "p", null) == 3 && count(h, "q", null) == 1);
    check(count(h, "p", "shop") == 2 && count(h, "p", "other") == 1);
    check(h.totals(false, NotificationStatsHistory.TODAY).size() == 2);
    check(h.totals(true, NotificationStatsHistory.YESTERDAY).size() == 1);
    check(
        h.totals(true, NotificationStatsHistory.YESTERDAY)
                .get(new NotificationStatsHistory.Source("p", "shop"))
            == 2L);
    check(
        h.totals(false, NotificationStatsHistory.TODAY)
                .get(new NotificationStatsHistory.Source("p", null))
            == 1L);
    byte[] stored = h.save();
    NotificationStatsHistory next = NotificationStatsHistory.load(stored, NOW + 2 * DAY);
    check(next.totals(false, NotificationStatsHistory.YESTERDAY).size() == 2);
    check(next.totals(false, NotificationStatsHistory.TODAY).isEmpty());
    check(!new String(stored, StandardCharsets.ISO_8859_1).contains("tag-do-not-persist"));
    NotificationStatsHistory restored = NotificationStatsHistory.load(stored, NOW + 6 * DAY);
    check(count(restored, "p", "shop") == 2);
    restored.advance(NOW + 7 * DAY);
    check(count(restored, "p", "shop") == 0 && count(restored, "p", "other") == 1);
    check(restored.fullWindow(NOW + 7 * DAY));
    restored.advance(NOW + 8 * DAY);
    check(restored.buckets.isEmpty());
    restored.post("resumed", "p", null, false, NOW + 8 * DAY);
    check(count(restored, "p", null) == 1);
    restored.advance(NOW);
    check(restored.buckets.isEmpty() && restored.missed == NOW);

    h = new NotificationStatsHistory(NOW);
    for (int i = 0; i < NotificationStatsHistory.MAX_SOURCES + 2; i++)
      h.post("id" + i, "app", "" + i, false, NOW);
    check(h.buckets.size() == NotificationStatsHistory.MAX_SOURCES);
    check(h.missed == NOW);
    h.advance(NOW + 7 * DAY);
    check(h.buckets.isEmpty() && h.missed == 0);
    h.resetKeys();
    for (int i = 0; i < NotificationStatsHistory.MAX_KEYS; i++) h.seed("id" + i, NOW + 8 * DAY);
    h.post("id1", "app", "", false, NOW + 8 * DAY);
    check(!h.overflow);
    h.post("over", "app", "", false, NOW + 8 * DAY);
    check(h.overflow && h.buckets.isEmpty());
    h.resetKeys();
    h.seed("over", NOW + 8 * DAY);
    h.post("over", "app", "", false, NOW + 8 * DAY);
    check(!h.overflow && h.buckets.isEmpty());
    h.post("again", "app", new String(new char[256]), false, NOW + 8 * DAY);
    check(count(h, "app", "") == 1);
    for (int n : new int[] {0, 1, stored.length - 1, stored.length + 1}) {
      try {
        NotificationStatsHistory.load(Arrays.copyOf(stored, n), NOW);
        throw new AssertionError("bad record");
      } catch (IOException expected) {
        check(true);
      }
    }
    System.out.println("Notification statistics checks passed: " + checks);
  }
}
