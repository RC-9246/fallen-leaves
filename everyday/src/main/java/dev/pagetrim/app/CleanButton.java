package dev.pagetrim.app;

import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.facebook.rebound.SimpleSpringListener;
import com.facebook.rebound.Spring;
import com.facebook.rebound.SpringConfig;
import com.facebook.rebound.SpringSystem;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;

/** The same touch target remains under the finger as the operation changes state. */
final class CleanButton extends FrameLayout {
  private static final int INK = 0xFF173D2E;
  private final LinearLayout ready, working, finished;
  private Spring press;
  private boolean busy;
  private String idleLabel = "智能清理";
  private View current;
  private final Runnable backToReady =
      () -> {
        if (!busy) display(readyLayer(), idleLabel);
      };

  private View readyLayer() {
    return ready;
  }

  CleanButton(EverydayStyle ui, Runnable action) {
    super(ui.context);
    setBackground(ui.touch(0xFFDEF1C9, 18));
    setMinimumHeight(ui.dp(61));
    setContentDescription("智能清理");
    setFocusable(true);
    ready = layer(ui, "智能清理", R.drawable.mark_spark);
    working = layer(ui, "正在整理", 0);
    finished = layer(ui, "整理完成", R.drawable.mark_check);
    current = ready;
    setOnClickListener(
        v -> {
          if (!busy && current == ready) action.run();
        });
    finished.setVisibility(INVISIBLE);
    finished.setAlpha(0f);
    working.setVisibility(INVISIBLE);
    working.setAlpha(0f);
  }

  private LinearLayout layer(EverydayStyle ui, String label, int icon) {
    LinearLayout layer = new LinearLayout(getContext());
    layer.setGravity(Gravity.CENTER);
    ui.pad(layer, 10, 12, 10, 12);
    View symbol;
    if (icon == 0) {
      ProgressBar progress =
          new ProgressBar(getContext(), null, android.R.attr.progressBarStyleSmall);
      progress.setIndeterminateTintList(ColorStateList.valueOf(INK));
      symbol = progress;
    } else symbol = ui.icon(icon, INK);
    layer.addView(symbol, new LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)));
    TextView text = ui.text(label, 19, INK, true);
    ui.pad(text, 8, 0, 0, 0);
    layer.addView(text);
    layer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    addView(layer, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
    return layer;
  }

  void busy(boolean next) {
    if (busy == next) return;
    busy = next;
    removeCallbacks(backToReady);
    display(next ? working : ready, next ? "正在整理运行内存" : idleLabel);
  }

  void setReadyLabel(String value) {
    if (idleLabel.equals(value)) return;
    idleLabel = value;
    ((TextView) ready.getChildAt(1)).setText(value);
    if (current == ready) setContentDescription(value);
  }

  void complete(String label) {
    busy = false;
    removeCallbacks(backToReady);
    EverydayStyle.set((TextView) finished.getChildAt(1), label);
    display(finished, label);
    postDelayed(backToReady, 850);
  }

  private void display(View shown, String description) {
    if (shown == current) return;
    current = shown;
    setContentDescription(description);
    for (View layer : new View[] {ready, working, finished}) {
      layer.animate().cancel();
      if (layer == shown) layer.setVisibility(VISIBLE);
      else if (layer.getVisibility() != VISIBLE) continue;
      float target = layer == shown ? 1f : 0f;
      if (!UiMotion.enabled(this)) {
        layer.setAlpha(target);
        layer.setVisibility(layer == shown ? VISIBLE : INVISIBLE);
      } else {
        layer
            .animate()
            .alpha(target)
            .setDuration(layer == shown ? 135 : 95)
            .withEndAction(
                () -> {
                  if (current != layer) layer.setVisibility(INVISIBLE);
                })
            .start();
      }
    }
  }

  @Override
  public void setPressed(boolean down) {
    super.setPressed(down);
    if (!UiMotion.enabled(this)) {
      settle();
      return;
    }
    if (press == null) {
      press =
          SpringSystem.create()
              .createSpring()
              .setSpringConfig(new SpringConfig(580, 42))
              .setRestDisplacementThreshold(0.0002)
              .setRestSpeedThreshold(0.004)
              .setCurrentValue(1)
              .addListener(
                  new SimpleSpringListener() {
                    @Override
                    public void onSpringUpdate(Spring spring) {
                      float k = (float) spring.getCurrentValue();
                      setScaleX(k);
                      setScaleY(k);
                    }
                  });
    }
    press.setEndValue(down ? 0.969 : 1.0);
  }

  private void settle() {
    if (press != null) {
      press.destroy();
      press = null;
    }
    setScaleX(1f);
    setScaleY(1f);
  }

  @Override
  protected void onDetachedFromWindow() {
    removeCallbacks(backToReady);
    settle();
    super.onDetachedFromWindow();
  }

  @Override
  public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
    super.onInitializeAccessibilityNodeInfo(info);
    info.setClassName(Button.class.getName());
  }
}
