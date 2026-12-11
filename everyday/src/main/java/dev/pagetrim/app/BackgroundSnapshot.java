package dev.pagetrim.app;

import android.app.ActivityManager.RunningAppProcessInfo;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Only suggest a package reported in a live background process of its own UID. */
final class BackgroundSnapshot {
  private final Set<Integer> active = new HashSet<>();
  private final Map<Integer, Set<String>> background = new HashMap<>();

  void observe(int uid, int pid, int importance, String[] packages) {
    if (pid <= 0 || uid < 0) return;
    if (importance != RunningAppProcessInfo.IMPORTANCE_SERVICE
        && importance != RunningAppProcessInfo.IMPORTANCE_CACHED
        && importance != RunningAppProcessInfo.IMPORTANCE_EMPTY) {
      active.add(uid);
      return;
    }
    if (packages == null) return;
    Set<String> names = background.get(uid);
    if (names == null) {
      names = new HashSet<>();
      background.put(uid, names);
    }
    for (String name : packages) if (name != null && !name.isEmpty()) names.add(name);
  }

  Set<String> packages() {
    Set<String> names = new HashSet<>();
    for (Map.Entry<Integer, Set<String>> entry : background.entrySet())
      if (!active.contains(entry.getKey())) names.addAll(entry.getValue());
    return names;
  }

  boolean contains(String pkg, int uid) {
    Set<String> names = background.get(uid);
    return !active.contains(uid) && names != null && names.contains(pkg);
  }
}
