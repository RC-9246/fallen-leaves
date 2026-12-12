package dev.pagetrim.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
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
  private boolean closing, laidOut, expandFromRow;
  private float level;
  private float progress, dx, dy, titleX, titleY, titleScale = 1f;
  private int startWidth, startHeight, historyOffset;
  private ValueAnimator motion, settling;
  private final PanelGesture gesture = new PanelGesture();
  private float settleFrom, settleTo;
  private boolean settleDismiss;
  private AlertDialog prompt;
  private VelocityTracker tracker;
  private float downX, downY, initialY, drag;
  private boolean pulling;
  private final int slop;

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
    slop = ViewConfiguration.get(host).getScaledTouchSlop();
    ui.pad(panel, 19, 0, 19, 10);
    LinearLayout grip = ui.column();
    grip.setOnTouchListener(this::handlePull);
    ui.pad(grip, 0, 6, 0, 0);
    View bar = new View(host);
    bar.setBackground(ui.shape(ui.quiet, 2));
    bar.setAlpha(.38f);
    bar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams handle = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(4));
    handle.gravity = Gravity.CENTER_HORIZONTAL;
    handle.bottomMargin = ui.dp(4);
    grip.addView(bar, handle);
    panel.addView(grip);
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
    grip.addView(header);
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
    Rect visible = new Rect();
    expandFromRow =
        scope
            && anchor.getHeight() > 0
            && anchor.getLocalVisibleRect(visible)
            && visible.width() == anchor.getWidth()
            && visible.height() == anchor.getHeight();
    if (expandFromRow) {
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
    if (!expandFromRow) panel.setAlpha(value);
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

  // Children consume button taps first. A gesture on the list never reaches this listener.
  private boolean handlePull(View view, MotionEvent event) {
    if (closing || motion != null || prompt != null || !laidOut) return false;
    int action = event.getActionMasked();
    float x = event.getRawX(), y = event.getRawY();
    if (action == MotionEvent.ACTION_DOWN) {
      releaseTracker();
      stopSettling();
      initialY = drag;
      gesture.begin(drag, getResources().getDisplayMetrics().density, slop);
      downX = x;
      downY = y;
      tracker = VelocityTracker.obtain();
    }
    if (tracker == null) return true;
    if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1) {
      releaseTracker();
      settle(false);
      return true;
    }
    // View-local motion no longer represents finger speed once the panel follows the finger.
    float dx = x - event.getX(), dy = y - event.getY();
    event.offsetLocation(dx, dy);
    tracker.addMovement(event);
    event.offsetLocation(-dx, -dy);
    float distance = y - downY;
    if (!pulling && Math.abs(distance) > slop && Math.abs(distance) > Math.abs(x - downX)) {
      pulling = true;
      downY += Math.copySign(slop, distance);
    }
    if (pulling) {
      movePanel(initialY + y - downY);
      gesture.move(drag);
    }
    if (action == MotionEvent.ACTION_UP) {
      tracker.computeCurrentVelocity(1000);
      boolean dismiss =
          pulling
              && gesture.shouldClose(
                  drag,
                  panel.getHeight(),
                  tracker.getYVelocity(),
                  getResources().getDisplayMetrics().density);
      releaseTracker();
      if (dismiss) close(false);
      else settle(false);
    }
    return true;
  }

  private void releaseTracker() {
    if (tracker != null) tracker.recycle();
    tracker = null;
    pulling = false;
  }

  private void movePanel(float distance) {
    int height = Math.max(1, panel.getHeight());
    drag = Math.min(height, Math.max(0, distance));
    panel.setTranslationY(drag);
    scrim.setAlpha(1f - drag / height);
  }

  private void stopSettling() {
    if (settling == null || !settling.isStarted()) return;
    // A cancelled animator still calls onAnimationEnd.
    settleDismiss = false;
    settling.cancel();
  }

  private void settle(boolean dismiss) {
    stopSettling();
    float end = dismiss ? panel.getHeight() : 0;
    if (drag == end || !UiMotion.enabled(this)) {
      if (dismiss) host.panelClosed(this, anchor);
      else if (drag != 0) movePanel(0);
      return;
    }
    if (settling == null) {
      settling = ValueAnimator.ofFloat(0f, 1f);
      settling.setInterpolator(ease);
      settling.addUpdateListener(
          a -> movePanel(settleFrom + (settleTo - settleFrom) * a.getAnimatedFraction()));
      settling.addListener(
          new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
              if (!settleDismiss) return;
              settleDismiss = false;
              host.panelClosed(EverydaySheet.this, anchor);
            }
          });
    }
    settleFrom = drag;
    settleTo = end;
    settleDismiss = dismiss;
    settling.setDuration(dismiss ? Math.round(110 + 125 * (1 - drag / panel.getHeight())) : 180);
    settling.start();
  }

  void close(boolean save) {
    if (closing) return;
    releaseTracker();
    if (!save && editor != null && editor.changed()) {
      host.cancelPendingNavigation();
      if (prompt != null) return;
      settle(false);
      prompt =
          new AlertDialog.Builder(host)
              .setTitle("保存清理范围？")
              .setMessage("你修改了清理项目。保存后，下次清理会使用新的选择。")
              .setNegativeButton("继续编辑", null)
              .setNeutralButton("放弃修改", (d, w) -> finishClose(false))
              .setPositiveButton("保存", (d, w) -> finishClose(true))
              .setOnDismissListener(d -> prompt = null)
              .show();
      return;
    }
    finishClose(save);
  }

  private void finishClose(boolean save) {
    if (closing || !isAttachedToWindow()) return;
    closing = true;
    if (editor != null) {
      editor.stop();
      if (save) editor.commit();
    }
    if (drag > 0) settle(true);
    else if (laidOut) animateTo(0);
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
    releaseTracker();
    stopSettling();
    if (prompt != null) prompt.dismiss();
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
    if (!visible && tracker != null) {
      releaseTracker();
      settle(false);
    }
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
