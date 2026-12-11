package dev.pagetrim.app;

import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;

final class CleanupWelcome extends ScrollView {
  private final CleanupChoices choices;
  private final Button apply;

  CleanupWelcome(EverydayActivity host, EverydayStyle ui, Bundle draft) {
    super(host);
    setFillViewport(true);
    setVerticalScrollBarEnabled(false);
    setBackgroundColor(ui.page);
    setClickable(true);
    if (Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("选择清理项目");
    LinearLayout page = ui.column();
    int inset = getResources().getConfiguration().screenWidthDp < 360 ? 16 : 22;
    ui.pad(page, inset, 12, inset, 20);
    addView(page);

    LinearLayout brand = new LinearLayout(host);
    brand.setGravity(Gravity.CENTER_VERTICAL);
    ImageView leaf = new ImageView(host);
    leaf.setImageResource(R.drawable.everyday_leaf);
    leaf.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    brand.addView(leaf, new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)));
    TextView name = ui.text("落叶", 18, ui.ink, true);
    ui.pad(name, 8, 0, 0, 0);
    brand.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
    Button skip = new Button(host);
    skip.setText("跳过");
    skip.setTextSize(15);
    skip.setTextColor(ui.accent);
    skip.setMinimumHeight(ui.dp(48));
    skip.setMinWidth(ui.dp(58));
    skip.setBackground(ui.touch(ui.page, 16));
    skip.setStateListAnimator(null);
    ui.pad(skip, 12, 4, 12, 4);
    skip.setOnClickListener(v -> host.finishWelcome(CleanupPlan.MANUAL));
    brand.addView(skip);
    page.addView(brand);

    TextView title = ui.text("选择清理项目", 32, ui.ink, true);
    ui.heading(title);
    page.addView(title, ui.block(20));
    page.addView(ui.text("已为你勾好两项日常清理。可以直接使用，也可以按需调整。", 16, ui.quiet, false), ui.block(8));
    choices =
        new CleanupChoices(
            ui,
            draft == null ? CleanupPlan.RECOMMENDED : draft.getInt("plan", CleanupPlan.RECOMMENDED),
            false,
            this::labelButton);
    page.addView(choices, ui.block(1));
    page.addView(new View(host), new LinearLayout.LayoutParams(1, ui.dp(22), 1));
    apply = new Button(host);
    apply.setTextColor(ui.surface);
    apply.setTextSize(17);
    apply.setMinimumHeight(ui.dp(55));
    apply.setBackground(ui.touch(ui.accent, 17));
    apply.setStateListAnimator(null);
    ui.pad(apply, 14, 12, 14, 12);
    apply.setOnClickListener(v -> host.finishWelcome(choices.value()));
    labelButton();
    page.addView(apply, ui.block(0));
    TextView later = ui.text("以后可以在首页的「清理范围」修改。", 13, ui.quiet, false);
    later.setGravity(Gravity.CENTER);
    page.addView(later, ui.block(10));
    if (draft != null) post(() -> scrollTo(0, draft.getInt("y")));
  }

  private void labelButton() {
    apply.setText(choices.value() == CleanupPlan.RECOMMENDED ? "使用推荐设置" : "保存我的选择");
  }

  Bundle draft() {
    Bundle out = new Bundle();
    out.putInt("plan", choices.value());
    out.putInt("y", getScrollY());
    return out;
  }
}
