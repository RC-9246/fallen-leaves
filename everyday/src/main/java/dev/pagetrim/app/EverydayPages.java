package dev.pagetrim.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.SlidingSelection;
import io.github.rootleaf.ui.UiMotion;

/**
 * Both scroll views stay in the same window. Reversing a tab change starts at its current frame.
 */
final class EverydayPages extends LinearLayout {
  private static final PathInterpolator EASE = new PathInterpolator(.24f, .72f, .20f, 1f);
  private final EverydayStyle ui;
  private final ViewGroup memory, storage;
  private final View touchGuard;
  private final SlidingSelection tabs;
  private final Runnable changed;
  private ValueAnimator motion;
  private boolean showingStorage;
  private float progress;

  EverydayPages(
      EverydayStyle ui,
      ViewGroup memory,
      ViewGroup storage,
      boolean initialStorage,
      Runnable changed) {
    super(ui.context);
    this.ui = ui;
    this.memory = memory;
    this.storage = storage;
    this.changed = changed;
    this.showingStorage = initialStorage;
    setOrientation(VERTICAL);
    FrameLayout content = new FrameLayout(getContext());
    content.addView(memory, new FrameLayout.LayoutParams(-1, -1));
    content.addView(storage, new FrameLayout.LayoutParams(-1, -1));
    touchGuard = new View(getContext());
    touchGuard.setClickable(true);
    touchGuard.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    content.addView(touchGuard, new FrameLayout.LayoutParams(-1, -1));
    addView(content, new LayoutParams(-1, 0, 1));

    FrameLayout footer = new FrameLayout(getContext());
    ui.pad(footer, 16, 5, 16, 6);
    tabs = new SlidingSelection(getContext(), ui.tint, 17, ColorStateList.valueOf(0x337CAA8D));
    GradientDrawable tray = ui.shape(ui.surface, 21);
    tray.setStroke(ui.dp(1), ui.line);
    tabs.setBackground(tray);
    ui.pad(tabs, 4, 4, 4, 4);
    tabs.addOption(tab("运行内存", R.drawable.mark_spark, false));
    tabs.addOption(tab("存储清理", R.drawable.mark_folder, true));
    footer.addView(
        tabs,
        new FrameLayout.LayoutParams(
            getResources().getConfiguration().screenWidthDp > 520 ? ui.dp(480) : -1,
            -2,
            Gravity.CENTER));
    addView(footer, new LayoutParams(-1, -2));
    if (Build.VERSION.SDK_INT >= 28) {
      memory.setAccessibilityPaneTitle("运行内存");
      storage.setAccessibilityPaneTitle("存储清理");
    }
    selectControls();
    settle();
  }

  private Button tab(String label, int icon, boolean opensStorage) {
    Button b = new Button(getContext());
    b.setAllCaps(false);
    b.setText(label);
    b.setTextSize(14);
    b.setLetterSpacing(0);
    b.setGravity(Gravity.CENTER);
    b.setIncludeFontPadding(false);
    b.setMinimumHeight(ui.dp(48));
    b.setMinHeight(ui.dp(48));
    b.setStateListAnimator(null);
    ColorStateList ink =
        new ColorStateList(
            new int[][] {new int[] {android.R.attr.state_selected}, new int[0]},
            new int[] {ui.accent, ui.quiet});
    b.setTextColor(ink);
    Drawable symbol = getContext().getDrawable(icon).mutate();
    symbol.setBounds(0, 0, ui.dp(19), ui.dp(19));
    b.setCompoundDrawables(null, symbol, null, null);
    b.setCompoundDrawableTintList(ink);
    b.setCompoundDrawablePadding(ui.dp(2));
    ui.pad(b, 4, 5, 4, 5);
    b.setOnClickListener(v -> showStorage(opensStorage));
    return b;
  }

  boolean isStorage() {
    return showingStorage;
  }

  void showStorage(boolean next) {
    if (showingStorage == next) return;
    showingStorage = next;
    cancelMotion();
    selectControls();
    if (UiMotion.enabled(this)) {
      position(progress);
      memory.setVisibility(VISIBLE);
      storage.setVisibility(VISIBLE);
      touchGuard.setVisibility(VISIBLE);
      float end = next ? 1f : 0f;
      motion = ValueAnimator.ofFloat(progress, end);
      motion.setDuration(Math.max(1, Math.round(220 * Math.abs(end - progress))));
      motion.setInterpolator(EASE);
      motion.addUpdateListener(a -> position((float) a.getAnimatedValue()));
      motion.addListener(
          new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
              motion = null;
              settle();
            }
          });
      motion.start();
    } else settle();
    changed.run();
  }

  private void selectControls() {
    tabs.select(showingStorage ? 1 : 0);
    ViewGroup shown = showingStorage ? storage : memory, hidden = showingStorage ? memory : storage;
    hidden.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    hidden.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    shown.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    shown.setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
  }

  private void position(float value) {
    progress = value;
    int offset = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -getWidth() : getWidth();
    memory.setTranslationX(-offset * value);
    storage.setTranslationX(offset * (1f - value));
  }

  private void settle() {
    position(showingStorage ? 1f : 0f);
    memory.setVisibility(showingStorage ? INVISIBLE : VISIBLE);
    storage.setVisibility(showingStorage ? VISIBLE : INVISIBLE);
    touchGuard.setVisibility(GONE);
  }

  private void cancelMotion() {
    if (motion != null) {
      motion.removeAllListeners();
      motion.cancel();
      motion = null;
    }
  }

  @Override
  protected void onDetachedFromWindow() {
    cancelMotion();
    settle();
    super.onDetachedFromWindow();
  }
}
