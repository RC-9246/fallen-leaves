package dev.pagetrim.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.github.rootleaf.ui.UiMotion;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** A modal in the home window. Only its clip and transforms change during the transition. */
final class EverydaySheet extends FrameLayout {
  private final EverydayActivity host;
  private final EverydayStyle ui;
  private final String page;
  private final boolean scope, restore;
  private final View anchor, scrim;
  private final LinearLayout panel, rows;
  private final View content;
  private final FrameLayout heading;
  private final LinearLayout advancedHeading;
  private final CleanupScopeView editor;
  private final ScrollView historyScroll;
  private final TextView title, done;
  private final Rect clip = new Rect();
  private final int[] source = new int[2], destination = new int[2], labelOrigin = new int[2];
  private final PathInterpolator ease = new PathInterpolator(.22f, .68f, .14f, 1f);
  private boolean closing, laidOut;
  private float level;
  private float progress, dx, dy, titleX, titleY, titleScale = 1f;
  private int startWidth, startHeight, historyOffset;
  private ValueAnimator motion;

  EverydaySheet(EverydayActivity host, EverydayStyle ui, String page, View anchor, Bundle saved) {
    super(host);
    this.host = host;
    this.ui = ui;
    this.page = page;
    this.anchor = anchor;
    scope = "scope".equals(page);
    restore = saved != null;
    setFocusableInTouchMode(true);
    setClickable(true);
    scrim = new View(host);
    scrim.setBackgroundColor(0x5C07170E);
    scrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    scrim.setOnClickListener(v -> close(false));
    addView(scrim, new LayoutParams(-1, -1));
    panel = ui.column();
    panel.setBackground(ui.shape(ui.surface, 24));
    panel.setClipToOutline(true);
    panel.setClickable(true);
    ui.pad(panel, 19, 14, 19, 10);
    addView(panel, new LayoutParams(-1, -1, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
    LinearLayout header = new LinearLayout(host);
    header.setGravity(Gravity.CENTER_VERTICAL);
    title = ui.text(scope ? "清理范围" : "清理记录", 22, ui.ink, true);
    ui.heading(title);
    heading = new FrameLayout(host);
    heading.addView(
        title, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
    advancedHeading = new LinearLayout(host);
    advancedHeading.setGravity(Gravity.CENTER_VERTICAL);
    TextView up =
        ui.text(
            getResources().getConfiguration().getLayoutDirection() == LAYOUT_DIRECTION_RTL
                ? "›"
                : "‹",
            29,
            ui.accent,
            true);
    up.setContentDescription("返回清理范围");
    up.setGravity(Gravity.CENTER);
    up.setFocusable(true);
    up.setBackground(ui.touch(ui.surface, 12));
    up.setOnClickListener(v -> returnToScope());
    advancedHeading.addView(up, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
    TextView advancedTitle = ui.text("高级选项", 22, ui.ink, true);
    ui.heading(advancedTitle);
    advancedHeading.addView(advancedTitle);
    heading.addView(advancedHeading, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
    advancedHeading.setVisibility(INVISIBLE);
    header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
    done = ui.text("完成", 16, ui.accent, true);
    done.setGravity(Gravity.CENTER);
    done.setMinHeight(ui.dp(46));
    done.setMinimumWidth(ui.dp(60));
    done.setFocusable(true);
    done.setBackground(ui.touch(ui.tint, 17));
    done.setOnClickListener(v -> close(true));
    header.addView(done);
    panel.addView(header);
    if (scope) {
      rows = null;
      historyScroll = null;
      editor = new CleanupScopeView(ui, saved, this::headingPosition);
      content = editor;
    } else {
      editor = null;
      historyScroll = new ScrollView(host);
      historyScroll.setVerticalScrollBarEnabled(false);
      rows = ui.column();
      ui.pad(rows, 1, 0, 1, 12);
      historyScroll.addView(rows);
      content = historyScroll;
      historyOffset = saved == null ? 0 : saved.getInt("historyOffset", -saved.getInt("top"));
      addHistory();
    }
    panel.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    if (Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle(title.getText());
    // Measure the sheet and the origin before showing its first frame.
    scrim.setAlpha(0);
    panel.setAlpha(0);
    getViewTreeObserver()
        .addOnPreDrawListener(
            new android.view.ViewTreeObserver.OnPreDrawListener() {
              @Override
              public boolean onPreDraw() {
                getViewTreeObserver().removeOnPreDrawListener(this);
                laidOut = true;
                geometry();
                panel.setAlpha(1);
                if (closing) {
                  host.panelClosed(EverydaySheet.this, anchor);
                  return true;
                }
                if (restore || !UiMotion.enabled(EverydaySheet.this)) finishOpen();
                else {
                  position(0);
                  animateTo(1);
                }
                return true;
              }
            });
  }

  @Override
  protected void onMeasure(int widthSpec, int heightSpec) {
    int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
    LayoutParams p = (LayoutParams) panel.getLayoutParams();
    p.width = Math.min(w, ui.dp(590));
    float fraction =
        getResources().getConfiguration().fontScale > 1.25f || h < ui.dp(480) ? .91f : .73f;
    p.height = Math.min(ui.dp(720), Math.round(h * fraction));
    super.onMeasure(widthSpec, heightSpec);
  }

  private void geometry() {
    anchor.getLocationInWindow(source);
    panel.getLocationInWindow(destination);
    if (scope && anchor.getHeight() > 0) {
      startWidth = Math.min(panel.getWidth(), anchor.getWidth());
      startHeight = Math.min(panel.getHeight(), anchor.getHeight());
      dx = source[0] - destination[0];
      dy = source[1] - destination[1];
      TextView name = anchor.findViewWithTag("rowTitle");
      if (name != null) {
        name.getLocationInWindow(labelOrigin);
        int[] end = new int[2];
        title.getLocationInWindow(end);
        titleX = labelOrigin[0] - end[0] - dx;
        titleY = labelOrigin[1] - end[1] - dy;
        titleScale = name.getTextSize() / title.getTextSize();
      }
    } else {
      startWidth = panel.getWidth();
      startHeight = panel.getHeight();
      dy = ui.dp(28);
    }
    heading.setPivotX(0);
    heading.setPivotY(0);
  }

  private void position(float value) {
    progress = value;
    float left = 1 - value;
    scrim.setAlpha(value);
    panel.setTranslationX(dx * left);
    panel.setTranslationY(dy * left);
    clip.set(
        0,
        0,
        Math.round(startWidth + (panel.getWidth() - startWidth) * value),
        Math.round(startHeight + (panel.getHeight() - startHeight) * value));
    panel.setClipBounds(value >= 1 ? null : clip);
    heading.setTranslationX(titleX * left);
    heading.setTranslationY(titleY * left);
    float scale = titleScale + (1 - titleScale) * value;
    heading.setScaleX(scale);
    heading.setScaleY(scale);
    if (scope && closing) drawHeading(level * value);
    float reveal = Math.max(0f, Math.min(1f, (value - .18f) / .82f));
    done.setAlpha(reveal);
    content.setAlpha(reveal);
    if (!scope) panel.setAlpha(value);
  }

  private void animateTo(float end) {
    if (motion != null) {
      motion.removeAllListeners();
      motion.cancel();
    }
    if (!UiMotion.enabled(this)) {
      if (end == 1) finishOpen();
      else host.panelClosed(this, anchor);
      return;
    }
    motion = ValueAnimator.ofFloat(progress, end);
    motion.setDuration(Math.max(50, Math.round((end == 1 ? 305 : 235) * Math.abs(end - progress))));
    motion.setInterpolator(ease);
    motion.addUpdateListener(a -> position((Float) a.getAnimatedValue()));
    motion.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator a) {
            motion = null;
            if (end == 1) finishOpen();
            else host.panelClosed(EverydaySheet.this, anchor);
          }
        });
    motion.start();
  }

  private void finishOpen() {
    position(1);
    if (editor != null) editor.opened();
    else historyScroll.scrollTo(0, historyOffset);
    requestFocus();
  }

  void close(boolean save) {
    if (closing) return;
    closing = true;
    if (editor != null) {
      editor.stop();
      if (save) editor.commit();
    }
    if (laidOut) animateTo(0);
  }

  boolean closing() {
    return closing;
  }

  Bundle save() {
    Bundle b = new Bundle();
    b.putString("page", page);
    if (editor != null) editor.save(b);
    else b.putInt("historyOffset", historyScroll.getScrollY());
    return b;
  }

  @Override
  protected void onDetachedFromWindow() {
    if (motion != null) {
      motion.removeAllListeners();
      motion.cancel();
      motion = null;
    }
    super.onDetachedFromWindow();
  }

  private TextView para(String s, int sp, boolean strong) {
    TextView t = ui.text(s, sp, strong ? ui.ink : ui.quiet, strong);
    rows.addView(t, ui.block(strong ? 17 : 10));
    return t;
  }

  void back() {
    if (editor != null && editor.advanced() && !closing) returnToScope();
    else close(false);
  }

  private void returnToScope() {
    if (editor != null) editor.navigate(false);
  }

  void active(boolean visible) {
    if (editor != null) editor.active(visible);
  }

  private void headingPosition(float amount, boolean advanced) {
    level = amount;
    drawHeading(amount);
    int hide = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;
    title.setImportantForAccessibility(advanced ? hide : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    advancedHeading.setImportantForAccessibility(
        advanced ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : hide);
  }

  private void drawHeading(float amount) {
    int offset = ui.dp(16) * (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1 : 1);
    title.setTranslationX(-offset * amount);
    title.setVisibility(amount == 1f ? INVISIBLE : VISIBLE);
    title.setAlpha(1f - amount);
    advancedHeading.setTranslationX(offset * (1f - amount));
    advancedHeading.setVisibility(amount == 0f ? INVISIBLE : VISIBLE);
    advancedHeading.setAlpha(amount);
  }

  private void addHistory() {
    List<EverydayMemory.Result> history = EverydaySession.get(host).history;
    if (history.isEmpty()) {
      para("还没有清理记录。点首页的「智能清理」后，可以在这里回看结果。", 15, false);
      return;
    }
    para("读数为整理前后整台手机的可用运存，也会随其他应用的活动变化。", 15, false);
    DateFormat clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    for (EverydayMemory.Result item : history) {
      para(clock.format(new Date(item.at)), 13, false);
      para(EverydayMemory.size(item.before) + "  →  " + EverydayMemory.size(item.after), 18, true);
      para(item.detail(), 15, false);
    }
  }
}
