package dev.pagetrim.app;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;

/** Identical controls on first launch and in the home screen's scope sheet. */
final class CleanupChoices extends LinearLayout {
  private final EverydayStyle ui;
  private final Runnable changed;
  private final Option memory, temp, cache;
  private int plan;

  CleanupChoices(EverydayStyle ui, int initial, boolean inSheet, Runnable changed) {
    super(ui.context);
    this.ui = ui;
    this.changed = changed;
    this.plan = initial;
    setOrientation(VERTICAL);
    int card = inSheet ? ui.page : ui.surface;
    LinearLayout ram = group("点「智能清理」时", card);
    memory = new Option(ram, CleanupPlan.MEMORY, "整理运行内存", "释放落叶自己用完的内存。", card);
    LinearLayout files = group("查看文件清单时", card);
    temp = new Option(files, CleanupPlan.TEMP, "旧临时文件", "预选临时目录里用完后留下的文件。", card);
    View divider = new View(getContext());
    divider.setBackgroundColor(ui.line);
    LayoutParams rule = new LayoutParams(-1, 1);
    rule.setMarginStart(ui.dp(17));
    files.addView(divider, rule);
    cache = new Option(files, CleanupPlan.CACHE, "旧缓存文件", "清理后，应用下次可能需要重新加载。", card);
    addView(ui.text("只在你选的文件夹里预选至少 7 天未改动的文件。确认后才会删除。", 13, ui.quiet, false), ui.block(10));
  }

  int value() {
    return plan;
  }

  void recommend() {
    plan = CleanupPlan.RECOMMENDED;
    memory.update();
    temp.update();
    cache.update();
    changed.run();
  }

  private LinearLayout group(String name, int color) {
    TextView heading = ui.text(name, 15, ui.quiet, true);
    ui.heading(heading);
    addView(heading, ui.block(19));
    LinearLayout group = ui.column();
    group.setBackground(ui.shape(color, 19));
    group.setClipToOutline(true);
    addView(group, ui.block(8));
    return group;
  }

  private final class Option extends LinearLayout implements Checkable {
    private final int bit;
    private final ImageView mark;

    Option(LinearLayout parent, int bit, String title, String detail, int card) {
      super(ui.context);
      this.bit = bit;
      setGravity(Gravity.CENTER_VERTICAL);
      setMinimumHeight(ui.dp(72));
      ui.pad(this, 17, 13, 16, 13);
      setBackground(ui.touch(card, 0));
      setContentDescription(title + "。" + detail);
      setFocusable(true);
      setOnClickListener(v -> toggle());
      LinearLayout labels = ui.column();
      labels.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      labels.addView(ui.text(title, 17, ui.ink, true));
      labels.addView(ui.text(detail, 14, ui.quiet, false), ui.block(5));
      LayoutParams text = new LayoutParams(0, -2, 1);
      text.setMarginEnd(ui.dp(12));
      addView(labels, text);
      FrameLayout circle = new FrameLayout(getContext());
      circle.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      GradientDrawable ring = ui.shape(card, 20);
      ring.setStroke(ui.dp(1.5f), ui.quiet);
      circle.setBackground(ring);
      mark = ui.icon(R.drawable.mark_check, ui.surface);
      mark.setBackground(ui.shape(ui.accent, 20));
      ui.pad(mark, 5, 5, 5, 5);
      circle.addView(mark, new FrameLayout.LayoutParams(-1, -1));
      addView(circle, new LayoutParams(ui.dp(25), ui.dp(25)));
      parent.addView(this, ui.block(0));
      update();
    }

    public boolean isChecked() {
      return (plan & bit) != 0;
    }

    public void toggle() {
      setChecked(!isChecked());
    }

    public void setChecked(boolean checked) {
      if (checked == isChecked()) return;
      plan = checked ? plan | bit : plan & ~bit;
      update();
      changed.run();
    }

    void update() {
      float alpha = isChecked() ? 1f : 0f;
      float scale = isChecked() ? 1f : .78f;
      mark.animate().cancel();
      if (UiMotion.enabled(this)) {
        mark.animate().alpha(alpha).scaleX(scale).scaleY(scale).setDuration(145).start();
      } else {
        mark.setAlpha(alpha);
        mark.setScaleX(scale);
        mark.setScaleY(scale);
      }
      if (isAttachedToWindow())
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
      return CheckBox.class.getName();
    }

    @Override
    public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
      super.onInitializeAccessibilityEvent(event);
      event.setChecked(isChecked());
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(info);
      info.setCheckable(true);
      info.setChecked(isChecked());
    }
  }
}
