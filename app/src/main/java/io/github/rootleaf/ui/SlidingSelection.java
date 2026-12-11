package io.github.rootleaf.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;

/** A row of native buttons with one rounded background moving underneath them. */
public final class SlidingSelection extends LinearLayout {
    private static final PathInterpolator EASE = new PathInterpolator(0.24f, 0.72f, 0.20f, 1f);
    private final ValueAnimator slide = ValueAnimator.ofFloat(0f, 1f);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF current = new RectF(), start = new RectF(), target = new RectF();
    private final float radius;
    private final ColorStateList ripple;
    private int selected = -1;

    public SlidingSelection(Context context, int fill, float radiusDp, ColorStateList ripple) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        this.ripple = ripple;
        radius = radiusDp * getResources().getDisplayMetrics().density;
        paint.setColor(fill);
        slide.setDuration(220);
        slide.setInterpolator(EASE);
        slide.addUpdateListener(animation -> setSelectionProgress(animation.getAnimatedFraction()));
    }

    public void addOption(View option) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        option.setBackgroundTintList(null);
        option.setBackground(new RippleDrawable(ripple, null, mask));
        addView(option, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
    }

    public void select(int index) {
        if (beginSelection(index)) {
            slide.setCurrentPlayTime(0);
            slide.start();
        }
    }

    /** Capture the current indicator when a page transition will supply its own progress. */
    public boolean beginSelection(int index) {
        if (selected == index) return false;
        View next = getChildAt(index);
        if (next == null) throw new IndexOutOfBoundsException("No option at " + index);
        View previous = getChildAt(selected);
        if (previous != null) previous.setSelected(false);
        selected = index;
        next.setSelected(true);

        // Cancellation leaves the last drawn bounds in place, including between two options.
        slide.cancel();
        target.set(next.getLeft(), next.getTop(), next.getRight(), next.getBottom());
        if (current.isEmpty() || target.isEmpty() || !UiMotion.enabled(this)) {
            settle();
            return false;
        }
        start.set(current);
        return true;
    }

    public void setSelectionProgress(float t) {
        current.set(start.left + (target.left - start.left) * t,
                start.top + (target.top - start.top) * t,
                start.right + (target.right - start.right) * t,
                start.bottom + (target.bottom - start.bottom) * t);
        invalidate();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        View child = getChildAt(selected);
        if (child == null) return;
        // A font or layout-direction change can move children even when the row stays the same size.
        if (target.left != child.getLeft() || target.top != child.getTop()
                || target.right != child.getRight() || target.bottom != child.getBottom()) {
            slide.cancel();
            target.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
            settle();
        }
    }

    private void settle() {
        start.set(target);
        current.set(target);
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (!current.isEmpty()) canvas.drawRoundRect(current, radius, radius, paint);
        super.dispatchDraw(canvas);
    }

    @Override protected void onDetachedFromWindow() {
        slide.cancel();
        settle();
        super.onDetachedFromWindow();
    }
}
