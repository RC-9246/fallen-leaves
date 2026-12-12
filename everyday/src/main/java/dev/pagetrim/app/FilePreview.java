package dev.pagetrim.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.CancellationSignal;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.app.FileInventory.Item;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A bounded local preview. An external reader receives only this one item, on explicit request. */
final class FilePreview {
  private static final ExecutorService DECODER = Executors.newSingleThreadExecutor();
  private static final int EDGE = 800;

  static void show(FileToolsActivity host, EverydayStyle ui, FileReviewSession state, Item item) {
    boolean marked = state.checked.containsKey(item);
    ScrollView scroll = new ScrollView(host);
    LinearLayout body = ui.column();
    scroll.addView(body);
    ui.pad(body, 24, 10, 24, 4);
    body.addView(
        ui.text(item.note() + " · " + item.sizeText + " · " + item.date, 14, ui.quiet, false));
    body.addView(ui.text(item.path(), 15, ui.ink, false), ui.block(8));
    boolean picture = item.type == StorageBreakdown.Type.IMAGE,
        movie = item.type == StorageBreakdown.Type.VIDEO;
    ImageView image = new ImageView(host);
    image.setAdjustViewBounds(true);
    image.setMaxHeight(ui.dp(265));
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    image.setContentDescription(FileToolsPolicy.display(item.name));
    body.addView(image, ui.block(10));
    TextView status = ui.text("", 14, ui.quiet, false);
    body.addView(status, ui.block(6));
    if (!item.writable)
      body.addView(ui.text("此项只供查看。请检查文件夹写入授权和修改日期。", 14, ui.quiet, false), ui.block(6));
    AlertDialog.Builder builder =
        new AlertDialog.Builder(host)
            .setTitle("文件详情")
            .setView(scroll)
            .setNegativeButton("关闭", null);
    if (item.writable && !state.reached() && !state.missingCapacity())
      builder.setPositiveButton(marked ? "移出清单" : "加入清单", (d, i) -> state.select(item));
    if (item.mime.startsWith("image/")
        || item.mime.startsWith("video/")
        || item.mime.startsWith("audio/")
        || item.mime.equals("application/pdf")
        || item.mime.equals("text/plain")) {
      builder.setNeutralButton("其他应用预览", (d, i) -> openReader(host, state, item));
    }
    AlertDialog dialog = builder.create();
    CancellationSignal cancel = new CancellationSignal();
    TextView protect = ui.text("保护文件或所在文件夹", 15, ui.accent, true);
    protect.setMinHeight(ui.dp(48));
    protect.setGravity(android.view.Gravity.CENTER);
    protect.setBackground(ui.touch(ui.tint, 12));
    protect.setFocusable(true);
    protect.setOnClickListener(
        v -> {
          dialog.dismiss();
          host.protectItem(item);
        });
    body.addView(protect, ui.block(10));
    dialog.setOnDismissListener(d -> cancel.cancel());
    host.present(dialog);
    if (!picture && !movie) return;
    status.setText("正在读取预览…");
    Context app = host.getApplicationContext();
    DECODER.execute(
        () -> {
          if (cancel.isCanceled()) return;
          Bitmap thumbnail = decode(app, item, picture, cancel);
          if (cancel.isCanceled()) return;
          image.post(
              () -> {
                if (cancel.isCanceled() || !dialog.isShowing() || host.isDestroyed()) return;
                if (thumbnail == null) status.setText("没有可用缩略图。");
                else {
                  image.setImageBitmap(thumbnail);
                  status.setVisibility(View.GONE);
                }
              });
        });
  }

  private static void openReader(FileToolsActivity host, FileReviewSession state, Item item) {
    Context app = host.getApplicationContext();
    DECODER.execute(
        () -> {
          try {
            FileIntegrity.check(app, item, false, new CancellationSignal());
          } catch (Exception changed) {
            host.runOnUiThread(
                () -> {
                  if (host.interactive()) host.notice("文件或权限已变化，请重新检查。");
                });
            return;
          }
          host.runOnUiThread(
              () -> {
                if (!host.interactive() || state.busy() || !state.visible.contains(item)) return;
                try {
                  Intent view =
                      new Intent(Intent.ACTION_VIEW)
                          .setDataAndType(item.uri(), item.mime)
                          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                  host.startActivity(Intent.createChooser(view, "选择预览应用"));
                } catch (RuntimeException unavailable) {
                  host.notice("暂时无法打开预览。");
                }
              });
        });
  }

  private static Bitmap decode(Context c, Item item, boolean picture, CancellationSignal cancel) {
    try {
      FileIntegrity.check(c, item, false, cancel);
      if (picture) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = c.getContentResolver().openInputStream(item.uri())) {
          BitmapFactory.decodeStream(input, null, options);
        }
        int side = Math.max(options.outWidth, options.outHeight);
        if (side <= 0 || side > 100000 || cancel.isCanceled()) return null;
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (side / options.inSampleSize > EDGE) options.inSampleSize *= 2;
        try (InputStream input = c.getContentResolver().openInputStream(item.uri())) {
          return BitmapFactory.decodeStream(input, null, options);
        }
      }
      if (Build.VERSION.SDK_INT >= 27) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
          reader.setDataSource(c, item.uri());
          return reader.getScaledFrameAtTime(
              -1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, EDGE, EDGE);
        } finally {
          reader.release();
        }
      }
    } catch (Exception | OutOfMemoryError unavailable) {
      // Missing/corrupt media must never block reviewing other files.
    }
    return null;
  }

  private FilePreview() {}
}
