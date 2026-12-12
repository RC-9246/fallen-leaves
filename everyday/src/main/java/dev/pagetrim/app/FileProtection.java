package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.CancellationSignal;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Path exclusions shared by both SAF cleanup screens. Protection never grants file access. */
final class FileProtection {
  private static final String KEY = "protected_paths_v1";

  static Set<String> paths(Context c) {
    return new HashSet<>(FileFolders.prefs(c).getStringSet(KEY, Collections.emptySet()));
  }

  static Set<String> rules(Context c) {
    Set<String> result = new HashSet<>();
    for (String id : paths(c)) result.add(FileToolsPolicy.pathKey(id));
    return result;
  }

  static void change(Context c, String id, boolean protect, CancellationSignal operation)
      throws IOException {
    if (!StorageReviewPolicy.allowedTree(id)) throw new IOException("只支持本机共享存储里的文件或文件夹。");
    synchronized (StorageReview.class) {
      operation.throwIfCanceled();
      Set<String> before = paths(c);
      Set<String> next = new HashSet<>(before);
      if (protect) {
        if (FileToolsPolicy.protectedPath(rules(c), id)) return;
        if (next.size() >= 256) throw new IOException("最多保护 256 个位置，可改为保护所在文件夹。");
        next.add(FileToolsPolicy.location(id));
      } else next.remove(id);
      SharedPreferences prefs = FileFolders.prefs(c);
      operation.throwIfCanceled();
      if (!prefs.edit().putStringSet(KEY, next).remove("hint").commit()) {
        // A failed commit can still update the in-memory preferences. Roll back before unlocking.
        prefs.edit().putStringSet(KEY, before).commit();
        throw new IOException("保护清单未能保存，请重试。");
      }
    }
  }

  static int exclude(List<StorageReview.Item> items, Set<String> rules) {
    int before = items.size();
    items.removeIf(file -> FileToolsPolicy.protectedPath(rules, file.id));
    return before - items.size();
  }

  private FileProtection() {}
}
