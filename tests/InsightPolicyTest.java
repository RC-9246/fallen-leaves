package dev.pagetrim.app;

import static dev.pagetrim.app.InsightPolicy.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class InsightPolicyTest {
  private static void check(boolean condition) {
    if (!condition) throw new AssertionError();
  }

  private static Set<String> set(String... values) {
    return new HashSet<>(Arrays.asList(values));
  }

  public static void main(String[] args) {
    long now = 500 * DAY;
    check(!idle(0, now, false));
    check(!idle(now + 1, now, false));
    check(!idle(now - 30 * DAY, now, true));
    check(!idle(now - 30 * DAY + 1, now, false));
    check(idle(now - 30 * DAY, now, false));
    check(idle(now - 365 * DAY, now, false));
    check(!idle(now - 365 * DAY - 1, now, false));

    Point original = new Point(now - DAY, 150, 100, 70);
    Point downsized = new Point(now, 150, 110, 20);
    Point rebound = new Point(now + DAY, 170, 120, 50);
    check(!new Point(now + 1, 1, 0, 3).comparable(now));
    check(!new Point(now, 0, 20, -1).comparable(now));
    check(!new Point(now, Long.MAX_VALUE, 0, 1).comparable(now));
    check(!new Point(now, Long.MAX_VALUE, 1, 0).comparable(now));
    check(new Point(now - WINDOW, 1, 1, 1).comparable(now));
    check(!new Point(now - WINDOW - 1, 1, 1, 1).comparable(now));

    check(new Change(original, null, null, 0).previous == null);
    check(new Change(downsized, original, null, 0).low == null);
    check(new Change(downsized, original, null, now - 3_600_001).low == null);
    check(new Change(downsized, original, null, now + 1).low == null);
    check(new Change(downsized, null, null, now).low == null);
    check(new Change(downsized, rebound, null, now).previous == null);
    Change drop = new Change(downsized, original, null, now - 45_000);
    check(drop.low == downsized && drop.rebound == 0);
    check(drop.growth == -40);
    check(new Change(rebound, downsized, null, rebound.at - 1).low == null);
    Change next = new Change(rebound, downsized, drop.low, 0);
    check(next.growth == 60 && next.rebound == 30);
    check(next.low == downsized);
    Point expired = new Point(now + WINDOW + 1, 200, 80, 30);
    check(new Change(expired, rebound, downsized, 0).low == null);
    check(new Change(expired, original, null, 0).previous == null);

    check(added(null, set("camera")).isEmpty());
    check(added(set("camera"), set("camera")).isEmpty());
    check(added(set("camera"), set("location", "camera")).equals(set("location")));
    check(added(set("camera"), set()).isEmpty());
    check(added(set(), set("mic")).equals(set("mic")));
    System.out.println(
        "App insight eligibility, comparison windows, cache drops and grants passed.");
  }
}
