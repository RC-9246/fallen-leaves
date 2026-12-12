package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.rootleaf.ui.UiMotion;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Only local evidence, never a first-run scan or a permission prompt. */
final class HomeAdvice {
  private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
  private static final long DAY = 86400000L;
  private final Activity host;
  private final LinearLayout card;
  private final TextView hint, title;
  private final SharedPreferences prefs;
  private Future<?> lookup;
  private int generation;
  private Tip current;

  private static final class Tip {
    final String key, label, detail;

    Tip(String key, String label, String detail) {
      this.key = key;
      this.label = label;
      this.detail = detail;
    }
  }

  HomeAdvice(Activity host, EverydayStyle ui, LinearLayout page) {
    this.host = host;
    prefs = host.getSharedPreferences("home_advice", 0);
    card = new LinearLayout(host);
    card.setGravity(Gravity.CENTER_VERTICAL);
    card.setVisibility(View.GONE);
    card.setBackground(ui.shape(ui.surface, 20));
    LinearLayout content = ui.column();
    content.setBackground(ui.touch(ui.surface, 20));
    content.setFocusable(true);
    ui.pad(content, 16, 13, 0, 13);
    title = ui.text("", 15, ui.accent, true);
    hint = ui.text("", 14, ui.ink, false);
    content.addView(title);
    content.addView(hint, ui.block(5));
    content.setOnClickListener(
        v -> {
          if (current == null) return;
          if (current.key.equals("apps")) InsightActivity.open(host);
          else FileToolsActivity.openAdvice(host, current.key.equals("space"));
        });
    card.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
    TextView more = ui.text("•••", 14, ui.quiet, true);
    more.setContentDescription("稍后再看或忽略建议");
    more.setGravity(Gravity.CENTER);
    more.setBackground(ui.touch(ui.surface, 22));
    more.setFocusable(true);
    more.setOnClickListener(v -> dismissMenu());
    card.addView(more, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
    page.addView(card, ui.block(12));
  }

  private void dismissMenu() {
    Tip tip = current;
    if (tip == null) return;
    new AlertDialog.Builder(host)
        .setTitle(tip.label)
        .setItems(
            new String[] {"稍后再看（明天）", "一周内忽略这类建议"},
            (dialog, index) -> {
              if (current != tip) return;
              long now = System.currentTimeMillis();
              prefs
                  .edit()
                  .putLong(index == 0 ? "all" : tip.key, now + (index == 0 ? DAY : 7 * DAY))
                  .apply();
              render(null);
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private boolean allowed(String key, long now) {
    long until = prefs.getLong(key, 0);
    return until <= now || until - now > 7 * DAY;
  }

  private Tip choose(Context app) {
    long now = System.currentTimeMillis();
    if (!EverydayMemory.prefs(app).getBoolean(ControlsActivity.TIPS, true)
        || !allowed("all", now)) return null;
    if (allowed("files", now)) {
      String body = FileToolsActivity.recommend(app);
      if (body != null && !body.trim().isEmpty()) return new Tip("files", "复查文件  ›", body);
    }
    if (allowed("apps", now)) {
      String body = InsightActivity.recommend(app);
      if (body != null && !body.trim().isEmpty()) return new Tip("apps", "查看应用占用  ›", body);
    }
    StorageSpace.Capacity space = StorageSpace.capacity(app.getFilesDir());
    if (allowed("space", now)
        && space != null
        && space.available < Math.min(2L << 30, space.total / 20)) {
      return new Tip(
          "space", "按目标腾空间  ›", "内部存储还剩 " + ByteSize.binary(space.available) + "，可以先看看大文件。");
    }
    return null;
  }

  void resume() {
    pause();
    if (!EverydayMemory.prefs(host).getBoolean(ControlsActivity.TIPS, true)) {
      render(null);
      return;
    }
    Context app = host.getApplicationContext();
    int turn = generation;
    lookup =
        WORK.submit(
            () -> {
              Tip chosen;
              try {
                chosen = choose(app);
              } catch (RuntimeException unavailable) {
                chosen = null;
              }
              Tip result = chosen;
              host.runOnUiThread(
                  () -> {
                    if (turn == generation && !host.isFinishing() && !host.isDestroyed())
                      render(result);
                  });
            });
  }

  private void render(Tip tip) {
    current = tip;
    if (tip != null) {
      EverydayStyle.set(title, tip.label);
      EverydayStyle.set(hint, tip.detail);
    }
    UiMotion.disclose(card, tip != null);
  }

  void pause() {
    generation++;
    if (lookup != null) lookup.cancel(true);
    lookup = null;
  }
}
