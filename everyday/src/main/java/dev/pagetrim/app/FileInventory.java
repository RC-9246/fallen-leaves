package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** All traversal, calendar formatting, grouping and sorting run off the UI thread. */
final class FileInventory {
  enum Mode {
    BROWSE("大文件"),
    COPIES("重复文件"),
    PACKAGES("旧安装包与压缩包"),
    CAPTURES("截图和录屏"),
    GOAL("目标清理");
    final String label;

    Mode(String label) {
      this.label = label;
    }

    boolean verifies() {
      return this == COPIES || this == GOAL;
    }
  }

  interface Progress {
    void show(String message);
  }

  static final class Item {
    final Uri tree;
    final String id, name, mime, date, month, sizeText, searchKey;
    final long size, modified;
    final StorageBreakdown.Type type;
    final boolean writable, capture, oldArchive;
    List<Item> copies;
    FileIntegrity.Proof match;
    int group;

    Item(
        Uri tree,
        String id,
        String name,
        String mime,
        long size,
        long modified,
        boolean writable,
        DateFormat dateFormat,
        DateFormat monthFormat,
        long now) {
      this.tree = tree;
      this.id = id;
      this.searchKey = FileToolsPolicy.pathKey(id);
      this.name = name;
      this.size = size;
      this.modified = modified;
      this.mime = mime;
      this.type = StorageBreakdown.type(name, mime);
      this.capture = FileToolsPolicy.capture(type, id);
      this.oldArchive = FileToolsPolicy.oldArchive(type, modified, now);
      this.writable = writable && modified > 0 && modified <= now;
      this.date = modified > 0 ? dateFormat.format(new Date(modified)) : "日期未知";
      this.month = modified > 0 ? monthFormat.format(new Date(modified)) : "日期未知";
      this.sizeText = ByteSize.binary(size);
    }

    Uri uri() {
      return DocumentsContract.buildDocumentUriUsingTree(tree, id);
    }

    String path() {
      return FileToolsPolicy.path(id);
    }

    boolean primary() {
      return FileToolsPolicy.location(id).startsWith("primary:");
    }

    int priority() {
      if (copies != null) return 0;
      if (oldArchive) return 1;
      if (capture) return 2;
      return 3;
    }

    String note() {
      if (copies != null) return "重复 " + group + "  ·  " + copies.size() + " 份";
      if (oldArchive) return "旧安装包或压缩包";
      if (capture) return type == StorageBreakdown.Type.IMAGE ? "疑似截图" : "疑似录屏";
      return type.label;
    }
  }

  static final class Filter {
    final Mode mode;
    final StorageBreakdown.Type type;
    final long minBytes, ageDays;
    final String month;

    Filter(Mode mode) {
      this(mode, null, 0, 0, null);
    }

    Filter(Mode mode, StorageBreakdown.Type type, long minBytes, long ageDays, String month) {
      this.mode = mode;
      this.type = type;
      this.minBytes = minBytes;
      this.ageDays = ageDays;
      this.month = month;
    }

    boolean includes(Item f, long now) {
      if (mode == Mode.COPIES) return f.copies != null;
      if (mode == Mode.GOAL) return f.primary();
      if (mode == Mode.PACKAGES && !f.oldArchive || mode == Mode.CAPTURES && !f.capture)
        return false;
      return (type == null || type == f.type)
          && f.size >= minBytes
          && (ageDays == 0 || f.modified > 0 && now - f.modified >= ageDays * FileToolsPolicy.DAY)
          && (month == null || month.equals(f.month));
    }

    String detail() {
      List<String> labels = new ArrayList<>();
      if (type != null) labels.add(type.label);
      if (minBytes > 0) labels.add("≥ " + ByteSize.binary(minBytes));
      if (ageDays > 0) labels.add(ageDays + " 天前");
      if (month != null) labels.add(month);
      return labels.isEmpty() ? "筛选" : android.text.TextUtils.join(" · ", labels);
    }
  }

  static final class Folder {
    final Uri tree;
    final long delta;
    final int rights;
    final String summary;

    Folder(Uri tree, long delta, int rights, String summary) {
      this.tree = tree;
      this.delta = delta;
      this.rights = rights;
      this.summary = summary;
    }
  }

  private static final Comparator<Item> SIZE =
      Comparator.comparingLong((Item i) -> i.size).reversed().thenComparing(i -> i.id);
  private static final Comparator<Item> GROUP =
      Comparator.comparingInt(Item::priority).thenComparingInt(i -> i.group).thenComparing(SIZE);
  final List<Folder> folders = new ArrayList<>();
  final List<Item> all = new ArrayList<>();
  final List<Item> keepOldest = new ArrayList<>(), keepNewest = new ArrayList<>();
  final boolean verified;
  final long at = System.currentTimeMillis();
  private int copyGroups, oldCount, unreadable, protectedCount;
  Set<String> protectedPaths = java.util.Collections.emptySet();
  private boolean partial;

  FileInventory(boolean verified) {
    this.verified = verified;
  }

  List<Item> list(Filter filter, CancellationSignal stop) {
    List<Item> result = new ArrayList<>();
    for (Item item : all) {
      stop.throwIfCanceled();
      if (filter.includes(item, at)) result.add(item);
    }
    if (filter.mode.verifies()) result.sort(GROUP);
    else if (filter.mode == Mode.PACKAGES || filter.mode == Mode.CAPTURES)
      result.sort(Comparator.comparingLong((Item i) -> i.modified).reversed().thenComparing(SIZE));
    return result;
  }

  String summary(Mode mode, int count) {
    String found = mode == Mode.COPIES ? copyGroups + " 组重复文件" : count + " 个文件";
    if (protectedCount > 0) found += " · 已保护 " + protectedCount + " 个";
    if (partial) found += " · 仅部分结果，详见文件夹";
    if (unreadable > 0 && mode.verifies()) found += " · " + unreadable + " 个未能比对";
    return found;
  }

  boolean currentAccess(Context c) {
    try {
      if (!protectedPaths.equals(FileProtection.paths(c))) return false;
      List<Uri> roots = FileFolders.roots(c);
      if (roots.size() != folders.size()) return false;
      for (Folder folder : folders)
        if (!roots.contains(folder.tree)
            || folder.rights
                != (FileFolders.access(c, folder.tree) & FileFolders.granted(c, folder.tree)))
          return false;
      return true;
    } catch (RuntimeException revoked) {
      return false;
    }
  }

  static FileInventory scan(Context c, boolean verify, CancellationSignal stop, Progress progress) {
    FileInventory data = new FileInventory(verify);
    data.read(c, stop, progress);
    return data;
  }

  private void read(Context c, CancellationSignal stop, Progress progress) {
    SharedPreferences prefs = FileFolders.prefs(c);
    SharedPreferences.Editor edit = prefs.edit();
    protectedPaths = FileProtection.paths(c);
    Set<String> rules = new HashSet<>();
    for (String id : protectedPaths) rules.add(FileToolsPolicy.pathKey(id));
    List<Uri> trees = FileFolders.roots(c);
    DateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    DateFormat month = new SimpleDateFormat("yyyy 年 MM 月", Locale.ROOT);
    Set<String> seen = new HashSet<>();
    for (Uri tree : trees) {
      stop.throwIfCanceled();
      int rights = FileFolders.access(c, tree) & FileFolders.granted(c, tree);
      boolean write = (rights & FileFolders.WRITE) != 0;
      progress.show("正在检查 " + (folders.size() + 1) + " / " + trees.size() + " 个文件夹");
      int before = all.size();
      int[] excluded = {0};
      try {
        if ((rights & FileFolders.READ) == 0) throw new IOException();
        StorageReview.Scan scan =
            StorageReview.scan(
                c,
                tree,
                EnumSet.noneOf(StorageReviewPolicy.Kind.class),
                stop,
                null,
                (id, name, mime, size, modified, deletable) -> {
                  if (size == 0) {
                    excluded[0]++;
                    return;
                  }
                  if (FileToolsPolicy.protectedPath(rules, id)) {
                    excluded[0]++;
                    protectedCount++;
                    return;
                  }
                  if (size < 0 || mime == null || all.size() >= StorageReview.MAX_ENTRIES) return;
                  if (seen.add(id.toLowerCase(Locale.ROOT)))
                    all.add(
                        new Item(
                            tree,
                            id,
                            name,
                            mime,
                            size,
                            modified,
                            write && deletable,
                            day,
                            month,
                            at));
                });
        String key = "bytes:" + tree;
        long prev = prefs.getLong(key, -1);
        long prevTime = prefs.getLong("at:" + tree, -1);
        boolean complete =
            !scan.limited
                && scan.unavailable == 0
                && scan.unknownSize == 0
                && all.size() - before + excluded[0] == scan.files
                && scan.bytes < Long.MAX_VALUE;
        boolean comparable = complete && prev >= 0 && prevTime > 0 && prevTime <= at;
        long change = comparable ? scan.bytes - prev : 0;
        String label = (write ? "可整理" : "只读") + " · " + ByteSize.binary(scan.bytes);
        if (!complete) {
          partial = true;
          label += " · 部分结果";
        } else {
          edit.putLong(key, scan.bytes).putLong("at:" + tree, at);
          if (comparable)
            label +=
                "\n较 "
                    + day.format(new Date(prevTime))
                    + (change == 0
                        ? " 没有变化"
                        : (change > 0 ? " 增加 " : " 减少 ") + ByteSize.binary(Math.abs(change)));
          else label += " · 首次完整记录";
        }
        folders.add(new Folder(tree, change, rights, label));
      } catch (OperationCanceledException e) {
        throw e;
      } catch (IOException | RuntimeException e) {
        partial = true;
        all.subList(before, all.size()).clear();
        folders.add(new Folder(tree, 0, rights, "无法读取，点此重新授权或移除"));
      }
    }
    folders.sort(Comparator.comparingLong((Folder f) -> f.delta).reversed());
    for (Item item : all) if (item.oldArchive) oldCount++;
    all.sort(SIZE);
    if (verified) match(stop, c, progress);
    stop.throwIfCanceled();
    if (!currentAccess(c)) throw new SecurityException("目录授权已变化");
    String hint =
        copyGroups > 0
            ? "上次检查发现 " + copyGroups + " 组重复文件，复查后再决定保留哪份"
            : oldCount > 0 ? "上次检查发现 " + oldCount + " 个旧安装包或压缩包，可逐项核对" : null;
    edit.putBoolean("duplicateHint", copyGroups > 0)
        .putString("hint", hint)
        .putLong("scanTime", at)
        .apply();
  }

  /** Hash only equal-length candidates. Exact equality is checked again just before deletion. */
  private void match(CancellationSignal stop, Context c, Progress progress) {
    int index = 0;
    while (index < all.size()) {
      stop.throwIfCanceled();
      int end = index + 1;
      while (end < all.size() && all.get(index).size == all.get(end).size) end++;
      if (end - index > 1) {
        Map<String, List<Item>> equal = new LinkedHashMap<>();
        for (int i = index; i < end; i++) {
          stop.throwIfCanceled();
          progress.show("正在核对同大小文件  " + (i + 1) + " / " + all.size());
          Item item = all.get(i);
          try {
            item.match = FileIntegrity.index(c, item, stop);
            equal.computeIfAbsent(item.match.key(), k -> new ArrayList<>()).add(item);
          } catch (OperationCanceledException cancelled) {
            throw cancelled;
          } catch (IOException | RuntimeException e) {
            unreadable++;
          }
        }
        for (List<Item> group : equal.values()) {
          if (group.size() == 1) continue;
          copyGroups++;
          for (Item item : group) {
            item.copies = group;
            item.group = copyGroups;
          }
          FileIntegrity.suggest(group, false, keepOldest);
          FileIntegrity.suggest(group, true, keepNewest);
        }
      }
      index = end;
    }
  }
}
