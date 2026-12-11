package dev.pagetrim.app;

public final class OrganizerUsageTest {
  private static void check(boolean value) {
    if (!value) throw new AssertionError();
  }

  public static void main(String[] args) {
    long day = OrganizerApps.DAY, now = 1700L * day, installed = now - 400 * day;
    check(OrganizerApps.lastUse(0, installed, now) == 0);
    check(OrganizerApps.lastUse(now + 1, installed, now) == 0);
    check(OrganizerApps.lastUse(now - 366 * day, installed, now) == 0);
    check(OrganizerApps.lastUse(now - day, now - day + 1, now) == 0);
    check(OrganizerApps.lastUse(now - 365 * day, installed, now) == now - 365 * day);
    check(OrganizerApps.lastUse(now, installed, now) == now);
    check(!OrganizerApps.Filter.MONTH.matches(0, now, false));
    check(!OrganizerApps.Filter.MONTH.matches(now - 30 * day + 1, now, false));
    check(OrganizerApps.Filter.MONTH.matches(now - 30 * day, now, false));
    check(!OrganizerApps.Filter.QUARTER.matches(now - 89 * day, now, false));
    check(OrganizerApps.Filter.QUARTER.matches(now - 90 * day, now, false));
    check(!OrganizerApps.Filter.MONTH.matches(now - 100 * day, now, true));
    check(OrganizerApps.Filter.KEPT.matches(0, now, true));
    check(!OrganizerApps.Filter.KEPT.matches(now - day, now, false));
    check(OrganizerApps.Filter.ALL.matches(0, now, false));
    System.out.println(
        "Idle-app age boundaries, missing records, package reinstall and kept filters passed.");
  }
}
