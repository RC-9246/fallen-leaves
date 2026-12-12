package dev.pagetrim.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The directory tool stores only selected roots, complete-scan totals and one dated hint. */
final class FileFolders {
  static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
  static final int WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private static final String ROOTS = "roots";

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("file_folders", 0);
  }

  static List<Uri> roots(Context context) {
    List<Uri> roots = new ArrayList<>();
    for (String value : prefs(context).getStringSet(ROOTS, Collections.emptySet())) {
      Uri tree = Uri.parse(value);
      if (FolderAnalysis.localTree(tree)) roots.add(tree);
    }
    Collections.sort(roots);
    return roots;
  }

  static int access(Context c, Uri tree) {
    return prefs(c).getInt("rights:" + tree, 0);
  }

  static int granted(Context c, Uri tree) {
    for (UriPermission grant : c.getContentResolver().getPersistedUriPermissions()) {
      if (grant.getUri().equals(tree))
        return (grant.isReadPermission() ? READ : 0) | (grant.isWritePermission() ? WRITE : 0);
    }
    return 0;
  }

  static String root(Uri tree) {
    return DocumentsContract.getTreeDocumentId(tree);
  }

  static String title(Uri tree) {
    String id = root(tree);
    return FileToolsPolicy.path(id);
  }

  static void add(Context c, Uri tree, int flags) throws IOException {
    if (!FolderAnalysis.localTree(tree)
        || !DocumentsContract.buildTreeDocumentUri(StorageReview.AUTHORITY, root(tree)).equals(tree)
        || (flags & READ) == 0) throw new IOException("请选择系统文件管理器里可读取的本机文件夹。");
    StorageReview.checkTree(c, tree);
    Set<String> keys = new HashSet<>();
    for (Uri known : roots(c)) {
      if (!known.equals(tree) && FileToolsPolicy.overlaps(root(tree), root(known)))
        throw new IOException("已包含相同或上下级目录，避免重复统计。可先移除原文件夹。");
      keys.add(known.toString());
    }
    keys.add(tree.toString());
    if (keys.size() > 12) throw new IOException("一次最多复查 12 个文件夹。可先移除不常用的。");
    int wanted = flags & (READ | WRITE);
    try {
      c.getContentResolver().takePersistableUriPermission(tree, wanted);
    } catch (SecurityException revoked) {
      throw new IOException("这个文件夹无法保留授权。请重新选择本机目录。");
    }
    int rights = wanted & granted(c, tree);
    if ((rights & READ) == 0) throw new IOException("未取得文件夹读取授权。");
    prefs(c)
        .edit()
        .putStringSet(ROOTS, keys)
        .putInt("rights:" + tree, rights)
        .remove("hint")
        .apply();
    releaseUnused(c, tree, rights);
  }

  static void forget(Context c, Uri tree) {
    SharedPreferences p = prefs(c);
    Set<String> keep = new HashSet<>(p.getStringSet(ROOTS, Collections.emptySet()));
    keep.remove(tree.toString());
    p.edit()
        .putStringSet(ROOTS, keep)
        .remove("rights:" + tree)
        .remove("bytes:" + tree)
        .remove("at:" + tree)
        .remove("hint")
        .apply();
    releaseUnused(c, tree, 0);
  }

  private static void releaseUnused(Context c, Uri tree, int keep) {
    SharedPreferences old = c.getSharedPreferences(FolderAnalysis.FOLDER, 0);
    if (tree.toString().equals(old.getString(FolderAnalysis.CLEAN_URI, null))) return;
    if (tree.toString().equals(old.getString(FolderAnalysis.ANALYSIS_URI, null))) keep |= READ;
    int release = granted(c, tree) & ~keep;
    if (release != 0) {
      try {
        c.getContentResolver().releasePersistableUriPermission(tree, release);
      } catch (SecurityException revoked) {
        // The system can revoke this between reading the grant and releasing it.
      }
    }
  }

  static void invalidate(Context c) {
    prefs(c).edit().remove("hint").apply();
    c.getSharedPreferences(FolderAnalysis.FOLDER, 0).edit().remove(FolderAnalysis.REPORT).apply();
  }

  static String hint(Context c) {
    SharedPreferences p = prefs(c);
    String text = p.getString("hint", null);
    long age = System.currentTimeMillis() - p.getLong("scanTime", 0);
    if (text == null || age < 0 || age >= StorageReviewPolicy.WEEK) return null;
    List<Uri> trees = roots(c);
    if (trees.isEmpty()) return null;
    for (Uri tree : trees) if ((granted(c, tree) & READ) == 0) return null;
    return text;
  }

  private FileFolders() {}
}
