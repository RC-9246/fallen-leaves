package dev.pagetrim.app;

/** Half-open byte interval from the two KiB fields; the native helper aligns it inward. */
final class FilePageRange {
  final long start, length;

  private FilePageRange(long start, long length) {
    this.start = start;
    this.length = length;
  }

  static FilePageRange fromKiB(String startText, String lengthText) {
    long offset = Long.parseLong(startText.trim());
    long size = Long.parseLong(lengthText.trim());
    if (offset < 0 || size < 1 || size > 128 * 1024 || offset > Long.MAX_VALUE / 1024 - size)
      throw new NumberFormatException();
    return new FilePageRange(offset * 1024, size * 1024);
  }

  String requested() {
    return "从 " + (start / 1024) + " KiB 起，长度 " + (length / 1024) + " KiB";
  }

  boolean contains(long actual, long span) {
    return actual >= start && span > 0 && span <= length && actual <= start + length - span;
  }

  static String effective(long actual, long span) {
    return "实际区间：从 " + actual + " 字节起，共 " + span + " 字节";
  }
}
