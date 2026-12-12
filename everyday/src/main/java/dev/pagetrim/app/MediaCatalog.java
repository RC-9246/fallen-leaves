package dev.pagetrim.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.util.Size;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MediaCatalog {
  static final int SCREEN = 0, VIDEO = 1, SIMILAR = 2, LARGE = 3, BIN_IMAGES = 4, BIN_VIDEO = 5;

  static boolean inBin(int mode) {
    return mode == BIN_IMAGES || mode == BIN_VIDEO;
  }

  static boolean videos(int mode) {
    return mode == VIDEO || mode == LARGE || mode == BIN_VIDEO;
  }

  static final int LIMIT = 12000, COMPARE = 240;
  final List<Item> items = new ArrayList<>();
  final Map<String, List<Item>> byMonth = new LinkedHashMap<>();
  final Map<String, Long> totals = new LinkedHashMap<>();
  String version;
  int missed, inspected, favorites;

  static String version(Context app) {
    return Build.VERSION.SDK_INT < 30
        ? null
        : MediaStore.getVersion(app, MediaStore.VOLUME_EXTERNAL_PRIMARY);
  }

  private void index(boolean groups, CancellationSignal stop) {
    byMonth.put("", items);
    long all = 0;
    for (Item item : items) {
      stop.throwIfCanceled();
      all = FileToolsPolicy.plus(all, item.bytes);
      if (groups) continue;
      byMonth.computeIfAbsent(item.month, k -> new ArrayList<>()).add(item);
      totals.put(item.month, FileToolsPolicy.plus(totals.getOrDefault(item.month, 0L), item.bytes));
    }
    totals.put("", all);
  }

  boolean truncated;

  static final class Item {
    final Uri uri;
    final String name, folder, month, key;
    final long bytes, modified, generation, added;
    final boolean video;
    final int trashed, favorite, pending;
    final long expires;
    final String expiry;
    int group;

    Item(Cursor c, Uri collection, boolean video, SimpleDateFormat months) {
      this.video = video;
      uri = ContentUris.withAppendedId(collection, c.getLong(0));
      name = c.isNull(1) ? "" : c.getString(1);
      bytes = c.getLong(2);
      modified = c.getLong(3);
      added = c.getLong(4);
      folder = Build.VERSION.SDK_INT >= 29 && !c.isNull(5) ? c.getString(5) : "";
      generation = Build.VERSION.SDK_INT >= 30 && !c.isNull(6) ? c.getLong(6) : -1;
      trashed = flag(c, 7);
      favorite = flag(c, 8);
      pending = flag(c, 9);
      expires =
          Build.VERSION.SDK_INT >= 30 && !c.isNull(10) ? AlbumPolicy.expiresAt(c.getLong(10)) : -1;
      expiry =
          trashed != 1
              ? ""
              : expires < 0
                  ? "到期时间未知"
                  : new SimpleDateFormat("yyyy/M/d 到期", Locale.CHINA).format(new Date(expires));
      key = uri + "#" + generation + "#" + bytes + "#" + modified + "#" + added + "#" + trashed;
      long when = added > 0 ? added : modified;
      month =
          when > 0 && when <= Long.MAX_VALUE / 1000 ? months.format(new Date(when * 1000)) : "未知日期";
    }

    private static int flag(Cursor c, int i) {
      return Build.VERSION.SDK_INT < 30 ? 0 : c.isNull(i) ? -1 : c.getInt(i);
    }

    String key() {
      return key;
    }

    boolean same(Item other) {
      return generation >= 0
          && other.generation == generation
          && trashed == other.trashed
          && favorite == other.favorite
          && expires == other.expires
          && AlbumPolicy.visible(trashed == 1, other.trashed, other.favorite, other.pending)
          && added == other.added
          && uri.equals(other.uri)
          && name.equals(other.name)
          && modified == other.modified
          && folder.equals(other.folder)
          && bytes > 0
          && bytes == other.bytes;
    }
  }

  private static String[] projection() {
    String[] fields = {
      MediaColumns._ID,
      MediaColumns.DISPLAY_NAME,
      MediaColumns.SIZE,
      MediaColumns.DATE_MODIFIED,
      MediaColumns.DATE_ADDED,
      MediaColumns.RELATIVE_PATH,
      MediaColumns.GENERATION_MODIFIED,
      MediaColumns.IS_TRASHED,
      MediaColumns.IS_FAVORITE,
      MediaColumns.IS_PENDING,
      MediaColumns.DATE_EXPIRES
    };
    return Arrays.copyOf(
        fields, Build.VERSION.SDK_INT >= 30 ? fields.length : Build.VERSION.SDK_INT >= 29 ? 6 : 5);
  }

  private static Uri collection(boolean video) {
    String volume = Build.VERSION.SDK_INT >= 29 ? MediaStore.VOLUME_EXTERNAL_PRIMARY : "external";
    return video
        ? MediaStore.Video.Media.getContentUri(volume)
        : MediaStore.Images.Media.getContentUri(volume);
  }

  static boolean unchanged(ContentResolver r, Item expected, CancellationSignal cancel) {
    if (Build.VERSION.SDK_INT < 30) return false;
    Bundle args = queryScope(expected.trashed == 1);
    try (Cursor c = r.query(expected.uri, projection(), args, cancel)) {
      return c != null
          && c.moveToFirst()
          && c.getCount() == 1
          && expected.same(new Item(c, collection(expected.video), expected.video, months()));
    }
  }

  private static Bundle queryScope(boolean bin) {
    Bundle args = new Bundle();
    args.putInt(
        MediaStore.QUERY_ARG_MATCH_TRASHED, bin ? MediaStore.MATCH_ONLY : MediaStore.MATCH_EXCLUDE);
    args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE);
    return args;
  }

  private static SimpleDateFormat months() {
    return new SimpleDateFormat("yyyy 年 M 月", Locale.CHINA);
  }

  static MediaCatalog load(Context app, int mode, CancellationSignal cancel) throws IOException {
    ContentResolver r = app.getContentResolver();
    boolean video = videos(mode), bin = inBin(mode);
    if (bin && Build.VERSION.SDK_INT < 30) throw new IOException();
    Uri base = collection(video);
    MediaCatalog out = new MediaCatalog();
    out.version = version(app);
    SimpleDateFormat months = months();
    String order = MediaColumns.DATE_ADDED + " DESC, " + MediaColumns._ID + " DESC";
    if (mode == LARGE) order = MediaColumns.SIZE + " DESC, " + order;
    if (bin) order = MediaColumns.DATE_EXPIRES + " ASC, " + order;
    int limit = mode == SIMILAR ? COMPARE : LIMIT;
    // A provider may ignore the limit. Stop locally as well.
    Cursor source;
    if (Build.VERSION.SDK_INT >= 30) {
      Bundle args = queryScope(bin);
      args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, order);
      args.putInt(ContentResolver.QUERY_ARG_LIMIT, limit + 1);
      source = r.query(base, projection(), args, cancel);
    } else source = r.query(base, projection(), null, null, order, cancel);
    try (Cursor c = source) {
      if (c == null) throw new IOException();
      while (c.moveToNext()) {
        cancel.throwIfCanceled();
        if (out.inspected >= limit) {
          out.truncated = true;
          break;
        }
        out.inspected++;
        Item item = new Item(c, base, video, months);
        if (item.bytes <= 0 || item.name.isEmpty()) {
          out.missed++;
          continue;
        }
        if (!bin
            && mode != SIMILAR
            && (mode == LARGE
                ? !AlbumPolicy.large(item.bytes)
                : !PhotoMatch.screen(item.folder + "/" + item.name, video))) continue;
        if (!AlbumPolicy.visible(bin, item.trashed, item.favorite, item.pending)) {
          if (!bin && item.favorite == 1) out.favorites++;
          else out.missed++;
          continue;
        }
        out.items.add(item);
      }
    }
    if (mode == SIMILAR) out.group(r, cancel);
    if (mode == LARGE)
      out.items.sort(java.util.Comparator.comparingLong((Item i) -> i.bytes).reversed());
    if (bin)
      out.items.sort(
          java.util.Comparator.comparingLong(
              (Item i) -> i.expires < 0 ? Long.MAX_VALUE : i.expires));
    out.index(mode == SIMILAR, cancel);
    if (out.version != null && !out.version.equals(version(app))) throw new IOException();
    return out;
  }

  private void group(ContentResolver r, CancellationSignal cancel) {
    List<PhotoMatch.Sample> anchors = new ArrayList<>();
    List<List<Item>> groups = new ArrayList<>();
    for (Item photo : items) {
      cancel.throwIfCanceled();
      try {
        Bitmap thumb = thumbnail(r, photo, 96, cancel);
        if (thumb == null) {
          missed++;
          continue;
        }
        Bitmap tiny = Bitmap.createScaledBitmap(thumb, 9, 8, true);
        int[] pixels = new int[72];
        tiny.getPixels(pixels, 0, 9, 0, 0, 9, 8);
        PhotoMatch.Sample fingerprint =
            new PhotoMatch.Sample(pixels, thumb.getWidth(), thumb.getHeight());
        if (tiny != thumb) tiny.recycle();
        thumb.recycle();
        int index = 0;
        while (index < anchors.size() && !fingerprint.matches(anchors.get(index))) index++;
        if (index == anchors.size()) {
          anchors.add(fingerprint);
          groups.add(new ArrayList<>());
        }
        groups.get(index).add(photo);
      } catch (IOException | RuntimeException badFile) {
        cancel.throwIfCanceled();
        missed++;
      }
    }
    items.clear();
    int count = 0;
    for (List<Item> group : groups)
      if (group.size() > 1) {
        count++;
        for (Item item : group) {
          item.group = count;
          items.add(item);
        }
      }
  }

  static Bitmap thumbnail(ContentResolver r, Item item, int size, CancellationSignal signal)
      throws IOException {
    signal.throwIfCanceled();
    if (Build.VERSION.SDK_INT >= 29) return r.loadThumbnail(item.uri, new Size(size, size), signal);
    if (item.video)
      return MediaStore.Video.Thumbnails.getThumbnail(
          r, ContentUris.parseId(item.uri), MediaStore.Video.Thumbnails.MINI_KIND, null);
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    try (InputStream stream = r.openInputStream(item.uri)) {
      BitmapFactory.decodeStream(stream, null, opts);
    }
    if (opts.outWidth < 1 || opts.outHeight < 1) return null;
    opts.inSampleSize = 1;
    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > size * 2)
      opts.inSampleSize *= 2;
    opts.inJustDecodeBounds = false;
    signal.throwIfCanceled();
    try (InputStream stream = r.openInputStream(item.uri)) {
      return BitmapFactory.decodeStream(stream, null, opts);
    }
  }
}
