package dev.pagetrim.app;

import static android.app.ActivityManager.RunningAppProcessInfo.*;

import java.util.Arrays;
import java.util.HashSet;

public final class BackgroundSnapshotTest {
  private static void check(boolean value, String message) {
    if (!value) throw new AssertionError(message);
  }

  public static void main(String[] args) {
    BackgroundSnapshot snapshot = new BackgroundSnapshot();
    snapshot.observe(10001, 1, IMPORTANCE_CACHED, new String[] {"photo", "photo", null});
    snapshot.observe(10002, 2, IMPORTANCE_SERVICE, new String[] {"notes"});
    snapshot.observe(10003, 3, IMPORTANCE_CACHED, new String[] {"music"});
    snapshot.observe(10003, 4, IMPORTANCE_FOREGROUND_SERVICE, null);
    snapshot.observe(10004, 5, IMPORTANCE_VISIBLE, new String[] {"chat"});
    snapshot.observe(10004, 6, IMPORTANCE_CACHED, new String[] {"chat"});
    snapshot.observe(10005, 0, IMPORTANCE_CACHED, new String[] {"stale"});
    snapshot.observe(10006, 7, IMPORTANCE_TOP_SLEEPING, new String[] {"sleeping"});
    snapshot.observe(10007, 8, IMPORTANCE_GONE, new String[] {"gone"});
    snapshot.observe(10008, 9, IMPORTANCE_CACHED, null);
    snapshot.observe(10009, 10, IMPORTANCE_PERCEPTIBLE, new String[] {"playing"});
    check(
        snapshot.packages().equals(new HashSet<>(Arrays.asList("photo", "notes"))),
        "only live cached or background service packages, regardless of process order");
    check(
        snapshot.contains("photo", 10001)
            && !snapshot.contains("photo", 10002)
            && !snapshot.contains("photo", 110001),
        "require the exact owner and profile");
    check(
        !snapshot.contains("music", 10003) && !snapshot.contains("unknown", 10008),
        "foreground sibling or unknown identity");
    check(new BackgroundSnapshot().packages().isEmpty(), "no cross-app visibility");
    System.out.println(
        "Background snapshot identity, foreground siblings and limited visibility passed.");
  }
}
