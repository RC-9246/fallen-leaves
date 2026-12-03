package dev.pagetrim.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.IOException;

final class FilesScope {
  private FilesScope() {}

  private static final int INSPECT = 0, EVICT = 1, SYNC = 2, PROFILE = 4;
  private static final String[] NAME_COLUMN = {OpenableColumns.DISPLAY_NAME};

  static Intent pickIntent() {
    return new Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
  }

  static Intent syncIntent() {
    return pickIntent().addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
  }

  static String run(Context context, Uri uri, boolean evict) throws IOException {
    return access(context, uri, evict ? EVICT : INSPECT, null, null, false);
  }

  static String runSync(Context context, Uri uri) throws IOException {
    return access(context, uri, SYNC, null, null, false);
  }

  static final class Selected {
    final Uri uri;
    final String name;
    final StructStat stat;

    Selected(Uri uri, String name, StructStat stat) {
      this.uri = uri;
      this.name = name;
      this.stat = stat;
    }
  }

  static Selected previewRange(Context context, Uri uri) throws IOException {
    validateProvider(context, uri);
    try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
      if (file == null) throw new IOException("文档提供器未返回文件描述符。");
      StructStat stat = Os.fstat(file.getFileDescriptor());
      if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size < 0)
        throw new IOException("请选择一个本机普通文件。");
      return new Selected(uri, displayName(context, uri), stat);
    } catch (ErrnoException e) {
      throw new IOException("无法读取文件大小和身份。", e);
    }
  }

  static String runRange(Context context, Selected file, FilePageRange range) throws IOException {
    if (range == null) throw new IOException("缺少所选文件区间。");
    return access(context, file.uri, EVICT, range, file.stat, false);
  }

  static String profile(Context context, Selected file, FilePageRange range, boolean detailed) throws IOException {
    return access(context, file.uri, PROFILE, range, file.stat, detailed);
  }

  private static void validateProvider(Context context, Uri uri) throws IOException {
    if (uri == null
        || !"content".equals(uri.getScheme())
        || !DocumentsContract.isDocumentUri(context, uri)) {
      throw new IOException("请选择系统文件选择器提供的本机文档。");
    }
    String authority = uri.getAuthority();
    if (!"com.android.externalstorage.documents".equals(authority)
        && !"com.android.providers.downloads.documents".equals(authority)
        && !"com.android.providers.media.documents".equals(authority)) {
      throw new IOException("仅支持系统的本机存储、下载和媒体文档提供器。");
    }
    ProviderInfo provider = context.getPackageManager().resolveContentProvider(authority, 0);
    if (provider == null
        || (provider.applicationInfo.flags
                & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
            == 0) {
      throw new IOException("无法核实本机系统文档提供器。");
    }
  }

  private static String displayName(Context context, Uri uri) {
    try (Cursor cursor = context.getContentResolver().query(uri, NAME_COLUMN, null, null, null)) {
      if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
        String name = cursor.getString(0).replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        if (!name.isEmpty()) return name.length() <= 120 ? name : name.substring(0, 119) + "…";
      }
    } catch (RuntimeException ignored) {
      // The opened descriptor remains authoritative when optional metadata is unavailable.
    }
    return "所选文件";
  }

  private static String access(Context context, Uri uri, int mode, FilePageRange range, StructStat expected, boolean detailed) throws IOException {
    validateProvider(context, uri);
    if (mode == SYNC
        && context.checkUriPermission(
                uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            != PackageManager.PERMISSION_GRANTED) {
      throw new IOException("未取得这个文档的写授权，已跳过写回。");
    }
    String name = displayName(context, uri);
    long[] r;
    try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
      if (file == null) throw new IOException("文档提供器未返回文件描述符。");
      if (expected != null && !StorageReview.sameFile(expected, Os.fstat(file.getFileDescriptor())))
        throw new IOException("所选文件在确认期间已变化，请重新选择。");
      System.loadLibrary("fallenfilecache");
      if (mode == PROFILE) return FileResidency.render(name, expected.st_size, range, detailed,
          profileRange(file.getFd(), range.start, range.length, detailed));
      r = range == null ? operate(file.getFd(), mode) : operateRange(file.getFd(), range.start, range.length);
    } catch (ErrnoException e) {
      throw new IOException("无法复核所选文件。", e);
    } catch (LinkageError e) {
      throw new IOException("此安装缺少当前架构的文件缓存组件。", e);
    } catch (SecurityException e) {
      throw new IOException("文件访问授权已失效，请重新选择。", e);
    }
    StringBuilder result = new StringBuilder(name).append(" · ").append(MainActivity.fmt(r[0]));
    if (range != null) {
      if (r.length != 8 || !range.contains(r[7], r[2])) throw new IOException("文件区间回执无法核对。");
      result.append("\n").append(FilePageRange.effective(r[7], r[2]));
    }
    boolean sharedView = r[6] != 0;
    if (sharedView) result.append("\n文件由系统共享存储视图提供。");
    if (mode == SYNC) {
      return result.append("\n文件描述符的同步请求已完成。此接口无法报告写入字节数或设备内部状态。").toString();
    }
    if (mode == EVICT && r[0] > 0) {
      result.append(
          sharedView ? "\n共享视图已接受逐出建议，磁盘后端的缓存可能完全没有变化。" : "\n已向内核提交" + (range == null ? "整个文件" : "所选区间") + "的干净页缓存逐出建议。内核也可能安排写回已有的脏页。");
    }
    if (r[5] != 0) return result.append("\n文件在操作期间发生变化或无法复核，驻留变化不可比较。").toString();
    if (r[2] == 0) return result.append("\n空文件，驻留 0 页。").toString();
    if (sharedView) {
      return result.append("\n无法从此视图测量后端驻留页。如果文件位于 Download，可在 Root 下载文件项目中重新选择。").toString();
    }
    if (r[3] < 0) return result.append("\n驻留未知。当前身份或文件系统无法提供可信驻留统计。").toString();
    String coverage = range != null ? "上述区间" : (r[2] == r[0] ? "整个文件" : "仅开头 " + MainActivity.fmt(r[2]));
    result.append("\n").append(coverage).append("的驻留页：").append(r[3]);
    if (mode == EVICT) {
      if (r[4] < 0) return result.append(" → 后读数不可用。").toString();
      long pages = r[3] - r[4];
      result
          .append(" → ")
          .append(r[4])
          .append("。观测到的驻留")
          .append(pages < 0 ? "增加 " : "减少 ")
          .append(MainActivity.fmt(Math.abs(pages) * r[1]))
          .append("。并发读写会影响结果。");
    } else {
      result.append(" 页（").append(MainActivity.fmt(r[3] * r[1])).append("）。");
    }
    return result.toString();
  }

  private static native long[] profileRange(int fd, long offset, long length, boolean detailed) throws IOException;

  // Range receipts append the effective byte offset to the seven fields below.
  private static native long[] operateRange(int fd, long offset, long length) throws IOException;

  // size, system page size, sampled byte range, before/after resident page counts, changed, shared
  // storage view
  private static native long[] operate(int fd, int mode) throws IOException;
}
