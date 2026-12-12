package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** The controls page only touches the entries explicitly chosen by the user. */
final class LocalData {
  enum Kind {
    OPERATIONS("运存清理记录"),
    JOURNAL("运存趋势、切换和本周回顾"),
    FOLDERS("文件操作记录、占用报告和目录对比"),
    APPS("应用占用、缓存和权限对比"),
    COUNTS("通知排行（同时停用计数）");

    final String label;

    Kind(String label) {
      this.label = label;
    }
  }

  private final Context app;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final EverydaySession session;
  private boolean busy;
  private Runnable listener;

  LocalData(Context c) {
    app = c.getApplicationContext();
    session = EverydaySession.get(app);
  }

  void listen(Runnable listener) {
    this.listener = listener;
  }

  boolean busy() {
    return busy;
  }

  private void finish(String message) {
    busy = false;
    Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
    if (listener != null) listener.run();
  }

  private boolean clearFolders() {
    synchronized (History.class) {
      boolean ok = app.getSharedPreferences("local", 0).edit().remove("history").commit();
      ok &=
          app.getSharedPreferences(FolderAnalysis.FOLDER, 0)
              .edit()
              .remove(FolderAnalysis.REPORT)
              .commit();
      SharedPreferences folders = FileFolders.prefs(app);
      SharedPreferences.Editor updates =
          folders.edit().remove("hint").remove("duplicateHint").remove("scanTime");
      // Keep protection rules, references to granted trees and their access flags.
      for (String key : folders.getAll().keySet()) {
        if (key.startsWith("bytes:") || key.startsWith("at:")) updates.remove(key);
      }
      return updates.commit() && ok;
    }
  }

  void clear(List<Kind> selection) {
    if (busy || selection.isEmpty()) return;
    busy = true;
    clearNext(new ArrayList<>(selection), new ArrayList<>());
  }

  private void clearNext(List<Kind> remaining, List<String> failed) {
    if (remaining.isEmpty()) {
      finish(
          failed.isEmpty()
              ? "已清空所选记录"
              : "部分记录未能清空，请重试\n" + android.text.TextUtils.join("、", failed));
      return;
    }
    Kind entry = remaining.remove(0);
    Consumer<Boolean> next =
        ok -> {
          if (!ok) failed.add(entry.label);
          clearNext(remaining, failed);
        };
    switch (entry) {
      case OPERATIONS:
        session.clearResults(next);
        break;
      case JOURNAL:
        MemoryJournal.clearHistory(app, next);
        break;
      case COUNTS:
        NotificationStats.clearHistory(app, next);
        break;
      case APPS:
        InsightActivity.clearHistory(app, next);
        break;
      case FOLDERS:
        FolderAnalysis.discardPendingReports();
        session.worker.execute(
            () -> {
              try {
                boolean done = clearFolders();
                main.post(() -> next.accept(done));
              } catch (RuntimeException error) {
                main.post(() -> next.accept(false));
              }
            });
        break;
    }
  }

  static final class Access {
    final Uri tree;
    final String name, detail;

    Access(Uri tree, int flags) {
      this.tree = tree;
      name = FileFolders.title(tree);
      detail =
          (flags & FileFolders.WRITE) != 0
              ? "允许整理"
              : (flags & FileFolders.READ) != 0 ? "仅查看" : "授权已失效";
    }
  }

  // Include expired entries so users can remove a stale reference even after revocation.
  static List<Access> folders(Context app) {
    Set<Uri> trees = new LinkedHashSet<>(FileFolders.roots(app));
    SharedPreferences old = app.getSharedPreferences(FolderAnalysis.FOLDER, 0);
    for (String name : new String[] {FolderAnalysis.CLEAN_URI, FolderAnalysis.ANALYSIS_URI}) {
      String value = old.getString(name, "");
      if (!value.isEmpty() && FolderAnalysis.localTree(Uri.parse(value)))
        trees.add(Uri.parse(value));
    }
    java.util.Map<Uri, Integer> granted = new java.util.HashMap<>();
    for (UriPermission permission : app.getContentResolver().getPersistedUriPermissions()) {
      Uri uri = permission.getUri();
      if (!FolderAnalysis.localTree(uri)) continue;
      trees.add(uri);
      granted.put(
          uri,
          (permission.isReadPermission() ? FileFolders.READ : 0)
              | (permission.isWritePermission() ? FileFolders.WRITE : 0));
    }
    List<Access> result = new ArrayList<>();
    for (Uri tree : trees) result.add(new Access(tree, granted.getOrDefault(tree, 0)));
    return result;
  }

  private void release(Uri tree) {
    synchronized (StorageReview.class) {
      if (!FolderAnalysis.localTree(tree)) throw new IllegalArgumentException();
      int held = FileFolders.granted(app, tree);
      if (held != 0) app.getContentResolver().releasePersistableUriPermission(tree, held);
      if (FileFolders.granted(app, tree) != 0) throw new IllegalStateException();
      SharedPreferences old = app.getSharedPreferences(FolderAnalysis.FOLDER, 0);
      SharedPreferences.Editor edit = old.edit();
      for (String name : new String[] {FolderAnalysis.CLEAN_URI, FolderAnalysis.ANALYSIS_URI}) {
        if (tree.toString().equals(old.getString(name, "")))
          edit.remove(name).remove(FolderAnalysis.REPORT);
      }
      boolean saved = edit.commit();
      FileFolders.forget(app, tree);
      if (!FileFolders.prefs(app).edit().commit() || !saved) throw new IllegalStateException();
    }
  }

  void forget(Access folder) {
    if (busy) return;
    busy = true;
    FolderAnalysis.discardPendingReports();
    session.worker.execute(
        () -> {
          try {
            release(folder.tree);
            main.post(() -> finish("已移除这个位置的授权，原文件保留"));
          } catch (RuntimeException error) {
            main.post(() -> finish("未能完全移除，请在文件夹授权中复查"));
          }
        });
  }
}
