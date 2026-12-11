package dev.pagetrim.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Two levels of one scope editor share a draft until the user taps Done. */
final class CleanupScopeView extends FrameLayout {
  interface Navigation {
    void progress(float amount, boolean advanced);
  }

  private static final PathInterpolator EASE = new PathInterpolator(.23f, .75f, .22f, 1f);
  private final EverydayStyle ui;
  private final Navigation navigation;
  private final Set<String> draft;
  private final boolean supported = EverydayMemory.canRequestBackground();
  private final AppList current, all;
  private final View guard;
  private final TextView summary, recommend, clear;
  private final CleanupChoices choices;
  private final Runnable refresh = this::load;
  private boolean advanced, opened, active = true, closed, appEdited;
  private CancellationSignal scan;
  private long allValidUntil;
  private float position;
  private ValueAnimator animation;

  CleanupScopeView(EverydayStyle ui, Bundle saved, Navigation navigation) {
    super(ui.context);
    this.ui = ui;
    this.navigation = navigation;
    draft = new HashSet<>(EverydayMemory.selection(ui.context));
    if (saved != null && saved.containsKey("choice")) {
      ArrayList<String> previous = saved.getStringArrayList("choice");
      if (previous != null) {
        appEdited = saved.getBoolean("appsEdited", !draft.equals(new HashSet<>(previous)));
        draft.clear();
        draft.addAll(previous);
      }
    }
    int initial = CleanupPlan.read(ui.context);
    current = new AppList(saved, "current");
    LinearLayout card = ui.column();
    card.setBackground(ui.shape(ui.page, 18));
    ui.pad(card, 15, 12, 15, 14);
    card.addView(ui.text("点「智能清理」时", 14, ui.quiet, false));
    summary = ui.text("", 17, ui.ink, true);
    card.addView(summary, ui.block(5));
    current.header.addView(card, ui.block(12));
    current.section(supported ? "一起整理的后台应用" : "后台应用", supported ? action("刷新", this::load) : null);
    current.status.setText(supported ? "正在查看后台状态…" : "这台手机上的其他应用由 Android 管理。");
    LinearLayout more = ui.column();
    ui.pad(more, 0, 14, 0, 6);
    ui.divider(more);
    ui.row(
        more,
        R.drawable.mark_scope,
        "高级选项",
        supported ? "调整清理项目，手动选择应用" : "调整清理项目和文件预选",
        () -> navigate(true));
    current.addFooterView(more, null, false);
    current.setAdapter(current.adapter);

    all = new AppList(saved, "advanced");
    choices =
        new CleanupChoices(
            ui, saved == null ? initial : saved.getInt("plan", initial), true, this::updateSummary);
    all.header.addView(choices, ui.block(0));
    recommend = action("使用推荐组合", choices::recommend);
    all.header.addView(recommend, ui.block(9));
    if (supported) {
      clear =
          action(
              "清除选择",
              () -> {
                draft.clear();
                selectionsChanged();
              });
      all.section("全部可选应用", clear);
      all.status.setText("正在读取可选应用…");
    } else clear = null;
    all.setAdapter(all.adapter);
    addView(current, new LayoutParams(-1, -1));
    all.setBackgroundColor(ui.surface);
    addView(all, new LayoutParams(-1, -1));
    guard = new View(ui.context);
    guard.setClickable(true);
    guard.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    addView(guard, new LayoutParams(-1, -1));
    advanced = saved != null && saved.getBoolean("advanced");
    position = advanced ? 1f : 0f;
    updateSummary();
    settle();
  }

  private TextView action(String label, Runnable click) {
    TextView button = ui.text(label, 15, ui.accent, true);
    ui.pad(button, 12, 0, 12, 0);
    button.setGravity(Gravity.CENTER);
    button.setMinimumHeight(ui.dp(48));
    button.setMinimumWidth(ui.dp(48));
    button.setFocusable(true);
    button.setBackground(ui.touch(ui.tint, 14));
    button.setOnClickListener(v -> click.run());
    return button;
  }

  private void updateSummary() {
    boolean own = (choices.value() & CleanupPlan.MEMORY) != 0;
    String value = own ? "整理落叶自身的内存" : "尚未选择运存清理项目";
    if (supported && !draft.isEmpty()) value = (own ? "整理落叶和 " : "整理 ") + draft.size() + " 个自选应用";
    EverydayStyle.set(summary, value);
    boolean recommended = choices.value() == CleanupPlan.RECOMMENDED;
    EverydayStyle.set(recommend, recommended ? "已使用推荐组合" : "使用推荐组合");
    recommend.setEnabled(!recommended);
    recommend.setTextColor(recommended ? ui.quiet : ui.accent);
    if (clear != null) {
      clear.setEnabled(!draft.isEmpty());
      clear.setTextColor(draft.isEmpty() ? ui.quiet : ui.accent);
    }
  }

  private void selectionsChanged() {
    appEdited = true;
    updateSummary();
    current.adapter.notifyDataSetChanged();
    all.adapter.notifyDataSetChanged();
  }

  private final class AppList extends ListView {
    final LinearLayout header;
    final TextView status;
    final ChoiceAdapter adapter = new ChoiceAdapter();
    int savedRow, savedOffset;

    AppList(Bundle saved, String key) {
      super(ui.context);
      setDivider(null);
      setVerticalScrollBarEnabled(false);
      header = ui.column();
      ui.pad(header, 1, 0, 1, 6);
      addHeaderView(header, null, false);
      status = ui.text("", 15, ui.quiet, false);
      if (saved != null) {
        savedRow = saved.getInt(key + "Row");
        savedOffset = saved.getInt(key + "Offset");
      }
    }

    void section(String name, View trailing) {
      LinearLayout line = new LinearLayout(ui.context);
      line.setGravity(Gravity.CENTER_VERTICAL);
      TextView label = ui.text(name, 18, ui.ink, true);
      ui.heading(label);
      line.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
      if (trailing != null) line.addView(trailing);
      header.addView(line, ui.block(14));
      header.addView(status, ui.block(5));
    }

    void result(List<EverydayMemory.App> apps, boolean full) {
      String message;
      if (apps == null) message = full ? "暂时读不到可选应用，重新进入可重试。" : "暂时读不到后台状态，可以点刷新重试。";
      else if (apps.isEmpty()) message = full ? "这台手机暂无可选应用。" : "系统暂未显示可整理的后台应用。";
      else
        message =
            full ? "可提前选择。点「智能清理」时会向系统请求整理，再次打开应用可能需要重新加载。" : "勾选后，点「智能清理」会一起整理。这里只显示系统当前可见的后台应用。";
      EverydayStyle.set(status, message);
      List<EverydayMemory.App> values = apps == null ? Collections.emptyList() : apps;
      if (!adapter.matches(values)) {
        adapter.items = values;
        adapter.notifyDataSetChanged();
      }
      restoreScroll();
    }

    void restoreScroll() {
      if (savedRow != 0 || savedOffset != 0) {
        setSelectionFromTop(savedRow, savedOffset);
        savedRow = savedOffset = 0;
      }
    }

    void saveScroll(Bundle out, String key) {
      if (getChildCount() == 0 || savedRow != 0 || savedOffset != 0) {
        out.putInt(key + "Row", savedRow);
        out.putInt(key + "Offset", savedOffset);
      } else {
        out.putInt(key + "Row", getFirstVisiblePosition());
        out.putInt(key + "Offset", getChildAt(0).getTop());
      }
    }
  }

  private final class ChoiceAdapter extends BaseAdapter {
    List<EverydayMemory.App> items = Collections.emptyList();

    boolean matches(List<EverydayMemory.App> other) {
      if (other.size() != items.size()) return false;
      for (int i = 0; i < items.size(); i++) {
        EverydayMemory.App a = items.get(i), b = other.get(i);
        if (!a.key.equals(b.key) || !a.label.equals(b.label)) return false;
      }
      return true;
    }

    public int getCount() {
      return items.size();
    }

    public EverydayMemory.App getItem(int i) {
      return items.get(i);
    }

    public long getItemId(int i) {
      return i;
    }

    public View getView(int i, View recycled, ViewGroup parent) {
      CheckBox cb = (CheckBox) recycled;
      if (cb == null) {
        cb = new CheckBox(ui.context);
        cb.setMinHeight(ui.dp(48));
        cb.setTextSize(16);
        cb.setTextColor(ui.ink);
        cb.setButtonTintList(
            new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                new int[] {ui.accent, ui.quiet}));
      }
      EverydayMemory.App app = getItem(i);
      cb.setOnCheckedChangeListener(null);
      cb.setText(app.label);
      cb.setChecked(draft.contains(app.key));
      cb.jumpDrawablesToCurrentState();
      cb.setOnCheckedChangeListener(
          (v, on) -> {
            if (on) draft.add(app.key);
            else draft.remove(app.key);
            selectionsChanged();
          });
      return cb;
    }
  }

  private void load() {
    removeCallbacks(refresh);
    if (!opened || !active || closed || animation != null || scan != null) return;
    boolean full = advanced;
    AppList list = full ? all : current;
    if (!supported || (full && SystemClock.elapsedRealtime() < allValidUntil)) {
      list.restoreScroll();
      return;
    }
    CancellationSignal signal = new CancellationSignal();
    scan = signal;
    Context app = getContext().getApplicationContext();
    EverydaySession session = EverydaySession.get(app);
    session.worker.execute(
        () -> {
          List<EverydayMemory.App> found = null;
          try {
            signal.throwIfCanceled();
            found =
                full
                    ? EverydayMemory.choices(app, signal)
                    : EverydayMemory.backgroundChoices(app, signal);
          } catch (RuntimeException unavailable) {
            /* The status row allows a retry. */
          }
          List<EverydayMemory.App> result = found;
          session.main.post(
              () -> {
                if (scan != signal) return;
                scan = null;
                if (full && result != null) allValidUntil = SystemClock.elapsedRealtime() + 15000;
                list.result(result, full);
                if (!full) postDelayed(refresh, 5000);
              });
        });
  }

  private void stopLoading() {
    removeCallbacks(refresh);
    if (scan != null) scan.cancel();
    scan = null;
  }

  void opened() {
    opened = true;
    load();
  }

  void active(boolean value) {
    if (active == value) return;
    active = value;
    if (active) load();
    else {
      allValidUntil = 0;
      stopLoading();
    }
  }

  boolean advanced() {
    return advanced;
  }

  void navigate(boolean next) {
    if (closed || !opened || advanced == next) return;
    advanced = next;
    stopLoading();
    stopAnimation();
    if (!UiMotion.enabled(this)) {
      settle();
      return;
    }
    current.setVisibility(VISIBLE);
    all.setVisibility(VISIBLE);
    guard.setVisibility(VISIBLE);
    accessible();
    float end = advanced ? 1f : 0f;
    animation = ValueAnimator.ofFloat(position, end);
    animation.setDuration(Math.max(1, Math.round(235 * Math.abs(end - position))));
    animation.setInterpolator(EASE);
    animation.addUpdateListener(a -> position((float) a.getAnimatedValue()));
    animation.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator a) {
            animation = null;
            settle();
          }
        });
    animation.start();
  }

  private void accessible() {
    AppList shown = advanced ? all : current, hidden = advanced ? current : all;
    hidden.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    hidden.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
    shown.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    shown.setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
  }

  private void position(float amount) {
    position = amount;
    int w = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -getWidth() : getWidth();
    current.setTranslationX(-.24f * w * amount);
    all.setTranslationX(w * (1 - amount));
    navigation.progress(amount, advanced);
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldW, int oldH) {
    super.onSizeChanged(w, h, oldW, oldH);
    position(position);
  }

  private void settle() {
    position(advanced ? 1 : 0);
    current.setVisibility(advanced ? INVISIBLE : VISIBLE);
    all.setVisibility(advanced ? VISIBLE : INVISIBLE);
    guard.setVisibility(GONE);
    accessible();
    load();
  }

  private void stopAnimation() {
    if (animation != null) {
      animation.removeAllListeners();
      animation.cancel();
      animation = null;
    }
  }

  void stop() {
    closed = true;
    stopLoading();
    stopAnimation();
  }

  @Override
  protected void onDetachedFromWindow() {
    stop();
    super.onDetachedFromWindow();
  }

  void save(Bundle out) {
    out.putBoolean("advanced", advanced);
    out.putInt("plan", choices.value());
    out.putStringArrayList("choice", new ArrayList<>(draft));
    out.putBoolean("appsEdited", appEdited);
    current.saveScroll(out, "current");
    all.saveScroll(out, "advanced");
  }

  void commit() {
    SharedPreferences.Editor editor =
        EverydayMemory.prefs(ui.context).edit().putInt(CleanupPlan.KEY, choices.value());
    if (supported && appEdited) editor.putStringSet("chosen_apps", new HashSet<>(draft));
    editor.apply();
    HomeWidget.refreshInstalled(ui.context, false);
  }
}
