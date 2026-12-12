package dev.pagetrim.app;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.AbstractList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.RandomAccess;
import java.util.Set;

final class FileToolsPolicy {
  static final long DAY = 86400000L;
  static final long MONTH = 30 * DAY;
  static final long MIB = 1L << 20;

  // Takes ownership of a finished worker list. Index membership once, so checking
  // up to 50 selections on the UI thread never walks a large directory 50 times.
  static <T> List<T> indexed(List<T> items) {
    return items.size() < 64 ? items : new IndexedRows<>(items);
  }

  private static final class IndexedRows<T> extends AbstractList<T> implements RandomAccess {
    final List<T> rows;
    final Set<T> members;

    IndexedRows(List<T> rows) {
      this.rows = rows;
      members = new HashSet<>(rows);
    }

    @Override
    public T get(int index) {
      return rows.get(index);
    }

    @Override
    public int size() {
      return rows.size();
    }

    @Override
    public boolean contains(Object value) {
      return members.contains(value);
    }
  }

  // ExternalStorageProvider can return both IDs for the same Documents subfolder.
  // Normalize only for display, overlap detection and space attribution, never for I/O.
  static String location(String id) {
    return id.startsWith("home:") ? "primary:Documents/" + id.substring(5) : id;
  }

  static String path(String id) {
    String canonical = location(id);
    return display(canonical.startsWith("primary:") ? "内部存储 / " + canonical.substring(8) : id);
  }

  // Only for labels. Never substitute escaped text in provider IDs or integrity checks.
  static String display(String text) {
    StringBuilder out = null;
    int start = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c != '\\'
          && !Character.isISOControl(c)
          && c != 0x061c
          && c != 0x200b
          && c != 0x200e
          && c != 0x200f
          && (c < 0x2028 || c > 0x202e)
          && (c < 0x2066 || c > 0x206f)
          && c != 0xfeff) continue;
      if (out == null) out = new StringBuilder(text.length() + 8);
      out.append(text, start, i);
      if (c == '\\') out.append("\\\\");
      else out.append(String.format(Locale.ROOT, "\\u%04X", (int) c));
      start = i + 1;
    }
    return out == null ? text : out.append(text, start, text.length()).toString();
  }

  // Keep persisted and provider paths intact. Fold only lookup keys and search text.
  private static String fold(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
  }

  static String pathKey(String id) {
    return fold(location(id));
  }

  static boolean protectedPath(Set<String> rules, String id) {
    if (rules.isEmpty()) return false;
    String key = pathKey(id);
    if (rules.contains(key)) return true;
    for (int end = key.lastIndexOf('/'); end > 0; end = key.lastIndexOf('/', end - 1))
      if (rules.contains(key.substring(0, end))) return true;
    return false;
  }

  static String[] terms(String query) {
    String clean = fold(query).replace('\\', '/').replace('　', ' ').trim();
    if (clean.startsWith("内部存储 / ")) clean = "primary:" + clean.substring("内部存储 / ".length());
    else if (clean.startsWith("内部存储/")) clean = "primary:" + clean.substring("内部存储/".length());
    else if (clean.startsWith("home:")) clean = "primary:documents/" + clean.substring(5);
    return clean.isEmpty() ? new String[0] : clean.split("\\s+");
  }

  static boolean matches(String searchKey, String[] terms) {
    for (String term : terms) if (!searchKey.contains(term)) return false;
    return true;
  }

  static boolean overlaps(String left, String right) {
    String a = pathKey(left) + "/", b = pathKey(right) + "/";
    return a.startsWith(b) || b.startsWith(a);
  }

  static boolean oldArchive(StorageBreakdown.Type type, long modified, long now) {
    return type == StorageBreakdown.Type.ARCHIVE && modified > 0 && now - modified >= MONTH;
  }

  static boolean capture(StorageBreakdown.Type type, String path) {
    String p = path.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
    if (type == StorageBreakdown.Type.IMAGE)
      return p.contains("screenshot")
          || p.contains("screencapture")
          || p.contains("截屏")
          || p.contains("截图")
          || p.contains("屏幕快照");
    if (type == StorageBreakdown.Type.VIDEO)
      return p.contains("screenrecord")
          || p.contains("screencast")
          || p.contains("录屏")
          || p.contains("屏幕录制");
    return false;
  }

  static long plus(long a, long b) {
    return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
  }

  static long gained(long start, long available) {
    return start < 0 || available < 0 ? -1 : Math.max(0, available - start);
  }

  static boolean reached(long goal, long start, long available) {
    return goal > 0 && gained(start, available) >= goal;
  }

  interface BlockReader {
    void read(byte[] buffer, int length, long at) throws IOException;
  }

  static byte[] digest(long size, BlockReader source, BlockReader kept) throws IOException {
    if (size <= 0) throw new IOException("没有可核实的文件内容。");
    MessageDigest hash;
    try {
      hash = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException unsupported) {
      throw new IOException("无法核对内容。", unsupported);
    }
    byte[] buffer = new byte[(int) Math.min(128 * 1024, size)];
    byte[] second = kept == null ? null : new byte[buffer.length];
    for (long at = 0; at < size; ) {
      int n = (int) Math.min(size - at, buffer.length);
      source.read(buffer, n, at);
      if (kept != null) {
        kept.read(second, n, at);
        // Unused bytes on the last block were equal on the previous iteration.
        if (!Arrays.equals(buffer, second)) throw new IOException("保留的副本内容已改变。");
      }
      hash.update(buffer, 0, n);
      at += n;
    }
    return hash.digest();
  }

  private FileToolsPolicy() {}
}
