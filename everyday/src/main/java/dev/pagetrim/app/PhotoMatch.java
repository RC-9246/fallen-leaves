package dev.pagetrim.app;

import java.util.Locale;

/** Small on-device candidate filter. Never used to select a file for removal. */
final class PhotoMatch {
  private PhotoMatch() {}

  static boolean screen(String title, boolean video) {
    String name = title.toLowerCase(Locale.ROOT).replace(" ", "").replace("-", "").replace("_", "");
    if (video)
      return name.contains("screenrecord")
          || name.contains("screencast")
          || name.contains("录屏")
          || name.contains("屏幕录制");
    return name.contains("screenshot")
        || name.contains("screencapture")
        || name.contains("截图")
        || name.contains("截屏");
  }

  static final class Sample {
    final long hash;
    final int[] colors;
    final double ratio;

    Sample(int[] colors, int width, int height) {
      if (colors.length != 72 || width < 1 || height < 1) throw new IllegalArgumentException();
      this.colors = colors.clone();
      ratio = (double) width / height;
      long edges = 0;
      for (int i = 0; i < colors.length; i++) {
        if (i % 9 == 8) continue;
        edges = (edges << 1) | (luminance(colors[i]) > luminance(colors[i + 1]) ? 1L : 0L);
      }
      hash = edges;
    }

    private int luminance(int rgb) {
      return 3 * (rgb >> 16 & 255) + 6 * (rgb >> 8 & 255) + (rgb & 255);
    }

    boolean matches(Sample other) {
      if (Math.abs(ratio / other.ratio - 1) > .07 || Long.bitCount(hash ^ other.hash) > 9)
        return false;
      int distance = 0;
      for (int i = 0; i < colors.length; i++)
        for (int shift = 0; shift < 24; shift += 8)
          distance += Math.abs((colors[i] >> shift & 255) - (other.colors[i] >> shift & 255));
      return distance <= 18 * 3 * colors.length;
    }
  }
}
