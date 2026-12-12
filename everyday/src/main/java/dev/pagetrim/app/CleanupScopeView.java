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
import io.github.rootleaf.ui.SlidingSelection;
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
  private final Set<String> draft, skip;
  private boolean skipEdited;
  private final boolean supported = EverydayMemory.canRequestBackground();
  private final AppList current, all;
  private final View guard;
  private final TextView summary;
  private final int initialPlan;
  private TextView recommend, clear;
  private CleanupChoices choices;
  private AppSearch search;
  private LinearLayout filterArea;
  private final Runnable prepare = () -> prepareAdvanced(null);
  private SlidingSelection filter;
  private TextView selectedTab, undoClear;
  private final Set<String> removedApps = new HashSet<>(), removedSkips = new HashSet<>();
  private List<EverydayMemory.App> available;
  private boolean selectedOnly;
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
    ArrayList<String> pending = saved == null ? null : saved.getStringArrayList("skipOnce");
    skip = new HashSet<>(pending != null ? pending : EverydayMemory.skipping(ui.context, draft));
    skip.retainAll(draft);
    skipEdited = saved != null && saved.getBoolean("skipEdited");
    int initial = CleanupPlan.read(ui.context);
    initialPlan = saved == null ? initial : saved.getInt("plan", initial);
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
    addView(current, new LayoutParams(-1, -1));
    all.setBackgroundColor(ui.surface);
    addView(all, new LayoutParams(-1, -1));
    guard = new View(ui.context);
    guard.setClickable(true);
    guard.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    addView(guard, new LayoutParams(-1, -1));
    advanced = saved != null && saved.getBoolean("advanced");
    position = advanced ? 1f : 0f;
    if (saved != null) prepareAdvanced(saved);
    else updateSummary();
    settle();
  }

  // Keep the second page out of the opening and reversal frames. A fast tap,
  // restoration or disabled animations can still enter the page synchronously.
  private void prepareAdvanced(Bundle saved) {
    if (closed || choices != null) return;
    choices = new CleanupChoices(ui, initialPlan, true, this::updateSummary);
    all.header.addView(choices, ui.block(0));
    recommend = action("使用推荐组合", choices::recommend);
    all.header.addView(recommend, ui.block(9));
    if (supported) {
      selectedOnly = saved != null && saved.getBoolean("selectedOnly");
      clear = action("清除选择", this::clearDisplayed);
      all.section("可选应用", clear);
      if (saved != null) {
        ArrayList<String> removed = saved.getStringArrayList("removedApps");
        ArrayList<String> previousSkips = saved.getStringArrayList("removedSkips");
        if (removed != null) removedApps.addAll(removed);
        if (previousSkips != null) removedSkips.addAll(previousSkips);
        removedSkips.retainAll(removedApps);
      }
      if (!removedApps.isEmpty()) showUndo();
      filterArea = ui.column();
      all.header.addView(filterArea, ui.block(0));
      search = new AppSearch(ui, all, filterArea, saved, this::filterApps);
      all.status.setText("正在读取可选应用…");
    }
    all.setAdapter(all.adapter);
    updateSummary();
  }

  private int plan() {
    return choices == null ? initialPlan : choices.value();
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
    boolean own = (plan() & CleanupPlan.MEMORY) != 0;
    String value = own ? "整理落叶自身的内存" : "尚未选择运存清理项目";
    if (supported && !draft.isEmpty()) value = (own ? "整理落叶和 " : "整理 ") + draft.size() + " 个自选应用";
    if (!skip.isEmpty()) value += " · 本次跳过 " + skip.size() + " 个";
    EverydayStyle.set(summary, value);
    if (recommend == null) return;
    boolean recommended = plan() == CleanupPlan.RECOMMENDED;
    EverydayStyle.set(recommend, recommended ? "已使用推荐组合" : "使用推荐组合");
    recommend.setEnabled(!recommended);
    recommend.setTextColor(recommended ? ui.quiet : ui.accent);
    if (clear != null && available == null) clear.setEnabled(false);
  }

  private void showAppFilters() {
    if (filter == null) {
      filter = new SlidingSelection(ui.context, ui.tint, 12, ColorStateList.valueOf(0x337CAA8D));
      filter.setBackground(ui.shape(ui.page, 15));
      ui.pad(filter, 3, 3, 3, 3);
      for (int i = 0; i < 2; i++) {
        boolean selected = i == 1;
        TextView tab =
            action(
                selected ? "只看已选" : "全部可选应用",
                () -> {
                  if (selectedOnly == selected) return;
                  selectedOnly = selected;
                  filter.select(selected ? 1 : 0);
                  filterApps();
                });
        if (selected) selectedTab = tab;
        filter.addOption(tab);
      }
      filterArea.addView(filter, 0, ui.block(10));
    }
    filter.select(selectedOnly ? 1 : 0);
    search.show(true);
  }

  private void clearDisplayed() {
    if (available == null || !search.ready()) return;
    Set<String> removed = new HashSet<>();
    if (!search.filtering()) removed.addAll(draft);
    else
      for (EverydayMemory.App app : all.adapter.items)
        if (draft.contains(app.key)) removed.add(app.key);
    if (removed.isEmpty()) return;
    removedApps.clear();
    removedSkips.clear();
    removedApps.addAll(removed);
    removedSkips.addAll(skip);
    removedSkips.retainAll(removed);
    draft.removeAll(removed);
    showUndo();
    selectionsChanged();
  }

  private void showUndo() {
    if (undoClear == null) {
      undoClear = action("", this::undoRemoved);
      undoClear.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
      all.header.addView(undoClear, all.header.indexOfChild(all.status) + 1, ui.block(8));
    }
    undoClear.setVisibility(VISIBLE);
    undoClear.setText("撤销刚才的取消 · " + removedApps.size() + " 个应用");
  }

  private void undoRemoved() {
    if (removedApps.isEmpty() || closed) return;
    draft.addAll(removedApps);
    if (skip.addAll(removedSkips)) skipEdited = true;
    removedApps.clear();
    removedSkips.clear();
    undoClear.setVisibility(GONE);
    selectionsChanged();
  }

  private void forgetUndo(String key) {
    if (!removedApps.remove(key)) return;
    removedSkips.remove(key);
    if (removedApps.isEmpty()) undoClear.setVisibility(GONE);
    else showUndo();
  }

  private void filterApps() {
    if (available == null) return;
    boolean querying = search.filtering();
    boolean canClear = !querying && !draft.isEmpty();
    List<EverydayMemory.App> matches = new ArrayList<>();
    for (EverydayMemory.App app : available) {
      boolean chosen = draft.contains(app.key);
      if (selectedOnly && !chosen || !search.matches(app.searchable)) continue;
      matches.add(app);
      if (chosen) canClear = true;
    }
    EverydayStyle.set(selectedTab, "只看已选 · " + draft.size());
    EverydayStyle.set(clear, querying ? "取消匹配项" : "清除选择");
    clear.setEnabled(canClear);
    clear.setTextColor(canClear ? ui.accent : ui.quiet);
    String message;
    if (querying)
      message = matches.isEmpty() ? "当前范围没有匹配的应用。" : "找到 " + matches.size() + " 个应用，其他应用的勾选不变。";
    else if (selectedOnly)
      message =
          draft.isEmpty()
              ? "还没有勾选应用。"
              : matches.size() < draft.size() ? "部分已选应用当前不可用。" : "已选应用可单独跳过一次。";
    else message = available.isEmpty() ? "这台手机暂无可选应用。" : "勾选后可单独跳过一次。整理后再次打开应用可能需要重新加载。";
    EverydayStyle.set(all.status, message);
    all.adapter.items = matches;
    all.adapter.notifyDataSetChanged();
  }

  private void selectionsChanged() {
    appEdited = true;
    if (skip.retainAll(draft)) skipEdited = true;
    updateSummary();
    current.adapter.notifyDataSetChanged();
    filterApps();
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
      if (full) {
        available = apps;
        if (apps != null) {
          showAppFilters();
          filterApps();
          restoreScroll();
          return;
        }
        clear.setEnabled(false);
      }
      String message;
      if (apps == null) message = full ? "暂时读不到可选应用，重新进入可重试。" : "暂时读不到后台状态，可以点刷新重试。";
      else if (apps.isEmpty()) message = full ? "这台手机暂无可选应用。" : "系统暂未显示可整理的后台应用。";
      else message = full ? "勾选后可单独跳过一次。整理后再次打开应用可能需要重新加载。" : "只显示系统当前可见的后台应用。勾选后可单独跳过一次。";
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
      LinearLayout row = (LinearLayout) recycled;
      if (row == null) {
        row = new LinearLayout(ui.context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean stack = getResources().getConfiguration().fontScale >= 1.35f;
        if (stack) row.setOrientation(LinearLayout.VERTICAL);
        CheckBox box = new CheckBox(ui.context);
        box.setMinHeight(ui.dp(48));
        box.setTextSize(16);
        box.setTextColor(ui.ink);
        box.setButtonTintList(
            new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                new int[] {ui.accent, ui.quiet}));
        row.addView(box, stack ? ui.block(0) : new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(action("本次跳过", () -> {}));
      }
      CheckBox cb = (CheckBox) row.getChildAt(0);
      TextView once = (TextView) row.getChildAt(1);
      EverydayMemory.App app = getItem(i);
      cb.setOnCheckedChangeListener(null);
      cb.setText(
          this == all.adapter && search.filtering() ? app.label + "\n" + app.pkg : app.label);
      boolean chosen = draft.contains(app.key);
      cb.setChecked(chosen);
      cb.jumpDrawablesToCurrentState();
      cb.setOnCheckedChangeListener(
          (v, on) -> {
            forgetUndo(app.key);
            if (on) draft.add(app.key);
            else draft.remove(app.key);
            selectionsChanged();
          });
      boolean skipped = skip.contains(app.key);
      boolean stacked = row.getOrientation() == LinearLayout.VERTICAL;
      once.setVisibility(chosen ? VISIBLE : (stacked ? GONE : INVISIBLE));
      once.setText(skipped ? "取消跳过" : "本次跳过");
      once.setContentDescription(once.getText() + " · " + app.label);
      once.setOnClickListener(
          v -> {
            if (!draft.contains(app.key)) return;
            if (!skip.add(app.key)) skip.remove(app.key);
            skipEdited = true;
            updateSummary();
            current.adapter.notifyDataSetChanged();
            all.adapter.notifyDataSetChanged();
          });
      return row;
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
    if (choices == null) post(prepare);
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
    if (next) prepareAdvanced(null);
    advanced = next;
    if (!advanced && search != null) search.dismissKeyboard();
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
    removeCallbacks(prepare);
    if (search != null) {
      search.dismissKeyboard();
      search.pause();
    }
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
    if (search != null) {
      search.save(out);
      out.putBoolean("selectedOnly", selectedOnly);
      if (!removedApps.isEmpty()) {
        out.putStringArrayList("removedApps", new ArrayList<>(removedApps));
        out.putStringArrayList("removedSkips", new ArrayList<>(removedSkips));
      }
    }
    out.putInt("plan", plan());
    out.putStringArrayList("choice", new ArrayList<>(draft));
    out.putBoolean("appsEdited", appEdited);
    out.putStringArrayList("skipOnce", new ArrayList<>(skip));
    out.putBoolean("skipEdited", skipEdited);
    current.saveScroll(out, "current");
    all.saveScroll(out, "advanced");
  }

  boolean changed() {
    if (plan() != CleanupPlan.read(ui.context)) return true;
    return supported
        && ((appEdited && !draft.equals(EverydayMemory.selection(ui.context)))
            || (skipEdited && !skip.equals(EverydayMemory.skipping(ui.context, draft))));
  }

  void commit() {
    SharedPreferences.Editor editor =
        EverydayMemory.prefs(ui.context).edit().putInt(CleanupPlan.KEY, plan());
    if (supported && appEdited) editor.putStringSet("chosen_apps", new HashSet<>(draft));
    if (supported && skipEdited) {
      long revision = EverydayMemory.prefs(ui.context).getLong("skip_revision", 0);
      editor.putLong("skip_revision", revision + 1).putStringSet("skip_once", new HashSet<>(skip));
    }
    editor.apply();
    HomeWidget.refreshInstalled(ui.context, false);
  }
}
