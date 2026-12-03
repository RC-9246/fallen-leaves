package dev.pagetrim.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** SurfaceFlinger --latency exposes desired-present, actual-present and frame-ready in nanoseconds. */
final class GameFrameIntervals {
  static List<String> layers(String raw, String pkg) {
    Pattern ownLayer = Pattern.compile("(?:[0-9a-fA-F]{1,16} )?(?:VRI-|SurfaceView(?:\\[|\\s*-\\s*|\\s*\\(\\s*|\\s+))?"
        + Pattern.quote(pkg) + "/[a-zA-Z0-9_.$]+[)\\]]?(?:(?:\\s*\\((?:BLAST|BBQ)\\))|[@#][0-9]+)*");
    Set<String> unique = new LinkedHashSet<>(), repeated = new HashSet<>();
    for (String line : raw.split("\n")) {
      String name = line;
      // Newer SurfaceFlinger --list wraps the actual latency argument in RequestedLayerState.
      if (line.startsWith("RequestedLayerState{") && line.endsWith("}")) {
        int stop = line.indexOf(" parentId=");
        if (stop < 0) stop = line.length() - 1;
        name = line.substring("RequestedLayerState{".length(), stop);
      }
      if (name.length() <= 384 && ownLayer.matcher(name).matches() && !unique.add(name)) repeated.add(name);
    }
    unique.removeAll(repeated);
    List<String> names = new ArrayList<>(unique);
    // Inspect the independently presented game surface before its enclosing activity window.
    names.sort((left, right) -> Integer.compare(rank(left), rank(right)));
    return names;
  }

  private static int rank(String name) {
    if (name.contains("SurfaceView")) return name.contains("(BLAST)") ? 0 : 1;
    return name.startsWith("VRI-") ? 2 : 3;
  }

  private final Map<Long, Long> intervals = new TreeMap<>();

  void add(String raw, long startNs, long endNs) {
    String[] rows = raw.split("\n");
    if (rows.length < 2 || rows.length > 129) return;
    try {
      if (Long.parseLong(rows[0]) <= 0) return;
    } catch (NumberFormatException unsupported) { return; }

    // A pair is observable only inside one ring dump. Gaps between different dumps are unknown.
    long prior = 0;
    Map<Long, Long> pairs = new TreeMap<>();
    for (int i = 1; i < rows.length; i++) {
      String[] fields = rows[i].trim().split("\\s+");
      if (fields.length != 3) return;
      long actual;
      try {
        Long.parseLong(fields[0]);
        actual = Long.parseLong(fields[1]);
        Long.parseLong(fields[2]);
      } catch (NumberFormatException invalidFormat) { return; }
      if (actual <= 0 || actual == Long.MAX_VALUE || actual < startNs || actual > endNs) {
        prior = 0;
        continue;
      }
      if (prior > actual) return; // A second ring or vendor format cannot be attributed here.
      if (prior > 0 && actual > prior) pairs.put(actual, actual - prior);
      prior = actual;
    }
    intervals.putAll(pairs);
  }

  int count() { return intervals.size(); }

  String report() {
    if (intervals.isEmpty()) return "没有可核验的相邻呈现时间戳。";
    List<Long> sorted = new ArrayList<>(intervals.values());
    Collections.sort(sorted);
    double sumNs = 0;
    for (long ns : sorted) sumNs += ns;
    String text = String.format(Locale.ROOT, "%d 个呈现间隔，合计 %.2f 秒\n平均 %.1f FPS · P90 %.1f ms",
        sorted.size(), sumNs / 1e9, sorted.size() * 1e9 / sumNs, percentile(sorted, .90));
    return text + (sorted.size() < 100 ? " · P99 样本不足 100" :
        String.format(Locale.ROOT, " · P99 %.1f ms", percentile(sorted, .99)));
  }

  private static double percentile(List<Long> sorted, double fraction) {
    return sorted.get((int) Math.ceil(sorted.size() * fraction) - 1) / 1e6;
  }
}
