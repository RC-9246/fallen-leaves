package dev.pagetrim.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * File metadata totals for one traversal. These categories never determine deletion eligibility.
 */
final class StorageBreakdown {
  enum Type {
    IMAGE("照片与图片"),
    VIDEO("视频"),
    AUDIO("音频"),
    DOCUMENT("文档"),
    ARCHIVE("压缩包与安装包"),
    OTHER("其他文件");

    final String label;

    Type(String label) {
      this.label = label;
    }
  }

  private final long[] bytes = new long[Type.values().length];
  private final int[] counts = new int[bytes.length], unknown = new int[bytes.length];
  long knownBytes;
  int files, unknownSizes;
  boolean overflow;

  void add(String name, String mime, long size) {
    addTotals(type(name, mime), size < 0 ? 0 : size, 1, size < 0 ? 1 : 0);
  }

  void addTotals(Type type, long known, int count, int missing) {
    int i = type.ordinal();
    bytes[i] = sum(bytes[i], known);
    knownBytes = sum(knownBytes, known);
    counts[i] += count;
    files += count;
    unknown[i] += missing;
    unknownSizes += missing;
  }

  private long sum(long a, long b) {
    if (b <= Long.MAX_VALUE - a) return a + b;
    overflow = true;
    return Long.MAX_VALUE;
  }

  long bytes(Type type) {
    return bytes[type.ordinal()];
  }

  int count(Type type) {
    return counts[type.ordinal()];
  }

  int unknown(Type type) {
    return unknown[type.ordinal()];
  }

  List<Type> present() {
    List<Type> result = new ArrayList<>();
    for (Type type : Type.values()) if (count(type) > 0) result.add(type);
    result.sort(Comparator.comparingLong(this::bytes).reversed());
    return result;
  }

  static Type type(String name, String mime) {
    String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
    int param = m.indexOf(';');
    if (param >= 0) m = m.substring(0, param);
    m = m.trim();
    if (m.startsWith("image/")) return Type.IMAGE;
    if (m.startsWith("video/")) return Type.VIDEO;
    if (m.startsWith("audio/")) return Type.AUDIO;
    if (m.startsWith("text/")
        || m.equals("application/pdf")
        || m.equals("application/msword")
        || m.startsWith("application/vnd.openxmlformats-officedocument.")
        || m.startsWith("application/vnd.oasis.opendocument.")
        || m.startsWith("application/vnd.ms-word.")
        || m.startsWith("application/vnd.ms-excel")
        || m.startsWith("application/vnd.ms-powerpoint")
        || m.equals("application/epub+zip")
        || m.equals("application/rtf")
        || m.equals("application/json")
        || m.equals("application/xml")) return Type.DOCUMENT;
    switch (m) {
      case "application/zip":
      case "application/x-zip-compressed":
      case "application/x-rar-compressed":
      case "application/vnd.rar":
      case "application/x-7z-compressed":
      case "application/gzip":
      case "application/x-gzip":
      case "application/x-tar":
      case "application/vnd.android.package-archive":
        return Type.ARCHIVE;
    }
    int dot = name == null ? -1 : name.lastIndexOf('.');
    if (dot <= 0) return Type.OTHER;
    switch (name.substring(dot + 1).toLowerCase(Locale.ROOT)) {
      case "jpg":
      case "jpeg":
      case "png":
      case "gif":
      case "webp":
      case "heic":
      case "heif":
      case "avif":
      case "dng":
      case "bmp":
      case "tiff":
      case "svg":
        return Type.IMAGE;
      case "mp4":
      case "mov":
      case "mkv":
      case "webm":
      case "avi":
      case "m4v":
      case "3gp":
        return Type.VIDEO;
      case "mp3":
      case "aac":
      case "m4a":
      case "flac":
      case "wav":
      case "opus":
      case "ogg":
      case "amr":
        return Type.AUDIO;
      case "pdf":
      case "doc":
      case "docx":
      case "xls":
      case "xlsx":
      case "ppt":
      case "pptx":
      case "txt":
      case "rtf":
      case "csv":
      case "md":
      case "epub":
      case "odt":
      case "ods":
      case "odp":
        return Type.DOCUMENT;
      case "apk":
      case "apks":
      case "aab":
      case "xapk":
      case "zip":
      case "rar":
      case "7z":
      case "tar":
      case "gz":
      case "bz2":
      case "xz":
      case "tgz":
        return Type.ARCHIVE;
      default:
        return Type.OTHER;
    }
  }
}
