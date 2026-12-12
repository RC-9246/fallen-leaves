package io.github.rootleaf.ui;

import android.animation.ValueAnimator;
import android.os.Build;
import android.provider.Settings;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/** Native, interruptible transitions for user-initiated changes. */
public final class UiMotion {
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private UiMotion() {}
    private static boolean reduced;

    /** An app can opt out of its own motion without changing system settings. */
    public static void setReducedMotion(boolean value) {
        reduced = value;
    }

    public static boolean enabled(View view) {
        if (reduced || !view.isAttachedToWindow() || !view.isShown()) return false;
        if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
        return Settings.Global.getFloat(view.getContext().getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
    }

    /** A zero direction settles vertically. Page order is mirrored in right-to-left layouts. */
    public static void enter(View view, int direction) {
        view.animate().cancel();
        view.setTranslationX(0f);
        view.setTranslationY(0f);
        if (!enabled(view)) return;
        float density = view.getResources().getDisplayMetrics().density;
        if (direction == 0) view.setTranslationY(6f * density);
        else {
            int layout = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1 : 1;
            view.setTranslationX(layout * Integer.signum(direction) * 12f * density);
        }
        view.animate().translationX(0f).translationY(0f).setDuration(170)
                .setInterpolator(EASE_OUT).start();
    }

    /** Capture only the immediate siblings that change position when this section resizes. */
    public static void resize(View section) {
        if (!(section.getParent() instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) section.getParent();
        if (!group.isLaidOut() || !enabled(group)) return;
        ChangeBounds bounds = new ChangeBounds();
        for (int i = 0; i < group.getChildCount(); i++) bounds.addTarget(group.getChildAt(i));
        // A disappearing Fade temporarily makes a GONE view visible, which breaks rapid toggles.
        bounds.setDuration(150).setInterpolator(EASE_OUT);
        TransitionManager.beginDelayedTransition(group, bounds);
    }

    public static void disclose(View section, boolean open) {
        int target = open ? View.VISIBLE : View.GONE;
        if (section.getVisibility() == target) return;
        resize(section);
        section.animate().cancel();
        section.setAlpha(1f);
        section.setVisibility(target);
        if (open && enabled(section)) {
            section.setAlpha(0.45f);
            section.animate().alpha(1f).setDuration(125).setInterpolator(EASE_OUT).start();
        }
    }
}
