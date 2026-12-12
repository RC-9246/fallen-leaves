package dev.pagetrim.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;

final class EverydayStyle {
  static final int MATCH = -1, WRAP = -2;
  private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
  final Activity context;
  final int page, surface, ink, quiet, accent, tint, line;

  EverydayStyle(Activity c) {
    context = c;
    io.github.rootleaf.ui.UiMotion.setReducedMotion(
        EverydayMemory.prefs(c).getBoolean(ControlsActivity.REDUCE, false));
    MemoryJournal.setAutomatic(EverydayMemory.prefs(c).getBoolean(ControlsActivity.SAMPLES, true));
    page = c.getColor(R.color.page);
    surface = c.getColor(R.color.surface);
    ink = c.getColor(R.color.ink);
    quiet = c.getColor(R.color.quiet);
    accent = c.getColor(R.color.accent);
    tint = c.getColor(R.color.tint);
    line = c.getColor(R.color.line);
  }

  int dp(float n) {
    return Math.round(context.getResources().getDisplayMetrics().density * n);
  }

  LinearLayout column() {
    LinearLayout v = new LinearLayout(context);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  LinearLayout pageContent(ScrollView scroll) {
    scroll.setVerticalScrollBarEnabled(false);
    FrameLayout holder = new FrameLayout(context);
    scroll.addView(holder);
    LinearLayout content = column();
    int width = context.getResources().getConfiguration().screenWidthDp;
    int inset = width < 360 ? 16 : 22;
    pad(content, inset, 14, inset, 24);
    holder.addView(
        content,
        new FrameLayout.LayoutParams(
            width > 600 ? dp(600) : MATCH, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    return content;
  }

  LinearLayout brand(View trailing) {
    LinearLayout bar = new LinearLayout(context);
    bar.setMinimumHeight(dp(48));
    bar.setGravity(Gravity.CENTER_VERTICAL);
    ImageView leaf = new ImageView(context);
    leaf.setImageResource(R.drawable.everyday_leaf);
    leaf.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    bar.addView(leaf, new LinearLayout.LayoutParams(dp(28), dp(28)));
    TextView name = text(context.getString(R.string.app_name), 18, ink, true);
    pad(name, 8, 0, 0, 0);
    bar.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
    if (context instanceof EverydayActivity) {
      android.widget.ImageButton find = new android.widget.ImageButton(context);
      find.setImageResource(R.drawable.mark_find);
      find.setColorFilter(accent);
      find.setContentDescription("查找功能");
      find.setBackground(touch(surface, 24));
      pad(find,12,12,12,12);
      find.setOnClickListener(v -> ((EverydayActivity) context).findTool());
      bar.addView(find, new LinearLayout.LayoutParams(dp(48),dp(48)));
    }
    if (trailing != null) {
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48));
      p.setMarginStart(dp(9));
      bar.addView(trailing, p);
    }
    return bar;
  }

  static void amount(TextView view, String display) {
    if (display.contentEquals(view.getText())) return;
    SpannableString measured = new SpannableString(display);
    int unit = display.lastIndexOf(' ');
    if (unit > 0)
      measured.setSpan(
          new RelativeSizeSpan(.48f), unit, display.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    view.setText(measured);
  }

  TextView text(String label, float sp, int color, boolean strong) {
    TextView v = new TextView(context);
    v.setText(label);
    v.setTextSize(sp);
    v.setTextColor(color);
    v.setIncludeFontPadding(false);
    if (strong) v.setTypeface(MEDIUM);
    return v;
  }

  void pad(View v, int left, int top, int right, int bottom) {
    v.setPaddingRelative(dp(left), dp(top), dp(right), dp(bottom));
  }

  LinearLayout.LayoutParams block(int above) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
    p.topMargin = dp(above);
    return p;
  }

  void heading(TextView v) {
    if (Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);
  }

  GradientDrawable shape(int color, int radius) {
    GradientDrawable b = new GradientDrawable();
    b.setColor(color);
    b.setCornerRadius(dp(radius));
    return b;
  }

  RippleDrawable touch(int color, int radius) {
    return new RippleDrawable(ColorStateList.valueOf(0x337CAA8D), shape(color, radius), null);
  }

  ImageView icon(int drawable, int color) {
    ImageView v = new ImageView(context);
    v.setImageResource(drawable);
    v.setImageTintList(ColorStateList.valueOf(color));
    v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    return v;
  }

  TextView row(LinearLayout parent, int graphic, String title, String subtitle, Runnable action) {
    LinearLayout row = new LinearLayout(context);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setMinimumHeight(dp(74));
    pad(row, 15, 13, 14, 13);
    row.setBackground(touch(surface, 18));
    row.setOnClickListener(v -> action.run());
    row.setFocusable(true);
    FrameLayout box = new FrameLayout(context);
    box.setBackground(shape(tint, 12));
    box.addView(
        icon(graphic, accent), new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
    row.addView(box, new LinearLayout.LayoutParams(dp(38), dp(38)));
    LinearLayout labels = column();
    pad(labels, 12, 0, 8, 0);
    TextView name = text(title, 16, ink, true), description = text(subtitle, 13, quiet, false);
    name.setTag("rowTitle");
    labels.addView(name);
    if (!subtitle.isEmpty()) labels.addView(description, block(4));
    row.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
    row.addView(icon(R.drawable.mark_arrow, quiet), new LinearLayout.LayoutParams(dp(14), dp(14)));
    parent.addView(row, block(0));
    return description;
  }

  void divider(LinearLayout parent) {
    View lineView = new View(context);
    lineView.setBackgroundColor(line);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, 1);
    p.setMarginStart(dp(65));
    parent.addView(lineView, p);
  }

  static void set(TextView view, String value) {
    if (!value.contentEquals(view.getText())) view.setText(value);
  }
}
