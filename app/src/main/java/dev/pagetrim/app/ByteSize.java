package dev.pagetrim.app;

import java.util.Locale;

final class ByteSize {
  static String binary(long n) {
    if (n < 0) return "—";
    if (n >= (1L << 30)) return String.format(Locale.ROOT, "%.2f GiB", n / (double) (1L << 30));
    if (n >= (1L << 20)) return String.format(Locale.ROOT, "%.1f MiB", n / (double) (1L << 20));
    if (n >= 1024) return String.format(Locale.ROOT, "%.0f KiB", n / 1024.0);
    return n + " B";
  }

  private ByteSize() {}
}
