package dev.pagetrim.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Base64;
import dev.pagetrim.app.FileInventory.Item;
import java.io.FileDescriptor;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/** Only the reviewed file is removable. Never infer permission to remove its siblings. */
final class FileIntegrity {
  static final class Proof {
    final StructStat identity;
    final byte[] digest;

    Proof(StructStat identity, byte[] digest) {
      this.identity = identity;
      this.digest = digest;
    }

    String key() {
      return Base64.encodeToString(digest, Base64.NO_WRAP);
    }

    boolean same(Proof other) {
      return other != null
          && StorageReview.sameFile(identity, other.identity)
          && MessageDigest.isEqual(digest, other.digest);
    }
  }

  private static final String[] COLUMNS = {
    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
    Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS
  };

  private static void require(boolean valid) throws IOException {
    if (!valid) throw new IOException("文件或权限已变化，请重新检查。");
  }

  static void check(Context c, Item f, boolean write, CancellationSignal stop) throws IOException {
    String root = StorageReview.checkTree(c, f.tree);
    require(f.id.startsWith(root + "/") && StorageReviewPolicy.allowedTree(f.id));
    int rights = FileFolders.access(c, f.tree) & FileFolders.granted(c, f.tree);
    require(
        (rights & FileFolders.READ) != 0
            && (!write || f.writable && (rights & FileFolders.WRITE) != 0));
    try (Cursor row = c.getContentResolver().query(f.uri(), COLUMNS, null, null, null, stop)) {
      require(
          !StorageReview.incomplete(row)
              && row.moveToFirst()
              && row.getCount() == 1
              && f.id.equals(row.getString(0))
              && f.name.equals(row.getString(1))
              && f.mime.equals(row.getString(2))
              && !row.isNull(3)
              && row.getLong(3) == f.size
              && !row.isNull(4)
              && row.getLong(4) == f.modified
              && !row.isNull(5)
              && (row.getInt(5) & (Document.FLAG_VIRTUAL_DOCUMENT | Document.FLAG_PARTIAL)) == 0
              && (!write || StorageReview.deletable(row)));
    }
  }

  private static StructStat stat(FileDescriptor fd, Item item) throws IOException, ErrnoException {
    StructStat s = Os.fstat(fd);
    require(
        OsConstants.S_ISREG(s.st_mode)
            && s.st_size == item.size
            && s.st_mtime == item.modified / 1000);
    return s;
  }

  private static FileToolsPolicy.BlockReader reader(FileDescriptor fd, CancellationSignal stop) {
    return (bytes, n, off) -> {
      int done = 0;
      while (done < n) {
        stop.throwIfCanceled();
        try {
          int count = Os.pread(fd, bytes, done, n - done, off + done);
          require(count > 0);
          done += count;
        } catch (ErrnoException e) {
          throw new IOException("文件内容无法读取。", e);
        }
      }
    };
  }

  static Proof read(Context c, Item f, CancellationSignal stop) throws IOException {
    check(c, f, false, stop);
    return index(c, f, stop);
  }

  // Called right after traversal of a validated local tree. File selection and deletion
  // recheck authorization; don't reload all persisted grants for each digest in the scan.
  static Proof index(Context c, Item f, CancellationSignal stop) throws IOException {
    return compare(c.getContentResolver(), f, null, stop);
  }

  private static Proof compare(ContentResolver resolver, Item f, Item keep, CancellationSignal stop)
      throws IOException {
    try (ParcelFileDescriptor a = resolver.openFileDescriptor(f.uri(), "r", stop);
        ParcelFileDescriptor b =
            keep == null ? null : resolver.openFileDescriptor(keep.uri(), "r", stop)) {
      require(a != null && (keep == null || b != null));
      FileDescriptor source = a.getFileDescriptor(),
          other = b == null ? null : b.getFileDescriptor();
      StructStat id = stat(source, f), otherId = other == null ? null : stat(other, keep);
      if (other != null)
        require(
            keep.size == f.size
                && keep.match != null
                && StorageReview.sameFile(keep.match.identity, otherId)
                && (otherId.st_dev != id.st_dev || otherId.st_ino != id.st_ino));
      byte[] hash =
          FileToolsPolicy.digest(
              f.size, reader(source, stop), other == null ? null : reader(other, stop));
      require(StorageReview.sameFile(id, stat(source, f)));
      if (other != null) require(StorageReview.sameFile(otherId, stat(other, keep)));
      return new Proof(id, hash);
    } catch (ErrnoException e) {
      throw new IOException("内容暂时无法比对。", e);
    }
  }

  private static boolean unchanged(
      Context c, Item f, Proof proof, boolean write, CancellationSignal stop) throws IOException {
    check(c, f, write, stop);
    try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(f.uri(), "r", stop)) {
      return fd != null && StorageReview.sameFile(proof.identity, stat(fd.getFileDescriptor(), f));
    } catch (ErrnoException e) {
      return false;
    }
  }

  static final int MAX_CHOICES = 50;

  /** Only suggest whole, verified groups. No I/O and no effect on the active review. */
  static void suggest(java.util.List<Item> group, boolean newest, java.util.List<Item> result) {
    if (group.size() < 2 || result.size() >= MAX_CHOICES) return;
    Item survivor = group.get(0);
    int count = 0;
    for (Item item : group) {
      if (item.match == null
          || item.copies != group
          || item.modified <= 0
          || item.size != survivor.size
          || !MessageDigest.isEqual(item.match.digest, survivor.match.digest)) return;
      if (item.writable) count++;
      // Resolve ties by path. Read-only copies are always retained as well.
      if (item.modified == survivor.modified
          ? item.id.compareTo(survivor.id) < 0
          : newest ? item.modified > survivor.modified : item.modified < survivor.modified)
        survivor = item;
    }
    if (survivor.writable) count--;
    if (count <= 0 || count > MAX_CHOICES - result.size()) return;
    for (Item item : group) if (item != survivor && item.writable) result.add(item);
  }

  static Item keeper(Item candidate, Map<Item, Proof> chosen) {
    if (candidate.copies != null)
      for (Item copy : candidate.copies)
        if (copy != candidate && !chosen.containsKey(copy)) return copy;
    return null;
  }

  static long available(Context c) {
    StorageSpace.Capacity capacity = StorageSpace.capacity(c.getFilesDir());
    return capacity == null ? -1 : capacity.available;
  }

  static String remove(
      Context c,
      Map<Item, Proof> reviewed,
      long goal,
      long initial,
      CancellationSignal stop,
      FileInventory.Progress progress) {
    // Prevent two concurrent reviews from independently approving opposite survivors.
    synchronized (StorageReview.class) {
      return removeLocked(c, reviewed, goal, initial, stop, progress);
    }
  }

  private static String removeLocked(
      Context c,
      Map<Item, Proof> reviewed,
      long goal,
      long initial,
      CancellationSignal stop,
      FileInventory.Progress progress) {
    java.util.Set<String> rules = FileProtection.rules(c);
    ContentResolver resolver = c.getContentResolver();
    Map<String, Integer> counts = new HashMap<>();
    for (Proof proof : reviewed.values()) counts.merge(proof.key(), 1, Integer::sum);
    int deleted = 0, skipped = 0;
    long bytes = 0;
    for (Item f : reviewed.keySet()) {
      if (stop.isCanceled()) break;
      if (goal > 0) {
        long now = available(c);
        if (now < 0 || initial < 0 || FileToolsPolicy.reached(goal, initial, now)) break;
      }
      try {
        progress.show("正在复核 " + (deleted + skipped + 1) + " / " + reviewed.size());
        Proof original = reviewed.get(f);
        Item keep = keeper(f, reviewed);
        require(!FileToolsPolicy.protectedPath(rules, f.id));
        require(keep == null || !FileToolsPolicy.protectedPath(rules, keep.id));
        require(goal <= 0 || f.primary());
        require(f.copies == null ? counts.get(original.key()) == 1 : keep != null);
        if (keep != null) {
          check(c, keep, false, stop);
          require(keep.match.key().equals(original.key()));
        }
        check(c, f, true, stop);
        require(original.same(compare(resolver, f, keep, stop)));
        // A SAF provider cannot compare-and-delete atomically. Verify both paths once more
        // after reading bytes. A changed/missing survivor always vetoes this deletion.
        if (keep != null) require(unchanged(c, keep, keep.match, false, stop));
        require(unchanged(c, f, original, true, stop));
        if (goal > 0) {
          long now = available(c);
          if (now < 0 || FileToolsPolicy.reached(goal, initial, now)) break;
        }
        stop.throwIfCanceled();
        require(DocumentsContract.deleteDocument(resolver, f.uri()));
        deleted++;
        bytes = FileToolsPolicy.plus(bytes, f.size);
      } catch (OperationCanceledException cancelled) {
        break;
      } catch (IOException | RuntimeException e) {
        skipped++;
      }
    }
    int remaining = reviewed.size() - deleted - skipped;
    String note =
        "永久删除 "
            + deleted
            + " 个文件，文件合计 "
            + ByteSize.binary(bytes)
            + "。"
            + (skipped > 0 ? skipped + " 个未通过复核或无法删除，已跳过。" : "")
            + (remaining > 0 ? remaining + " 个未处理。" : "");
    if (goal > 0) {
      long gained = FileToolsPolicy.gained(initial, available(c));
      note += gained < 0 ? "无法复核空间，已停止。" : "本轮目标期间整机可用空间增加 " + ByteSize.binary(gained) + "。";
    }
    if (deleted > 0) {
      FileFolders.invalidate(c);
      MemoryJournal.files(c, deleted, 0);
      History.add(c, "文件清理", note);
      HomeWidget.refreshInstalled(c, true);
    }
    return note;
  }

  private FileIntegrity() {}
}
