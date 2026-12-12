package dev.pagetrim.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;

public final class EverydayActivity extends Activity implements EverydaySession.Listener {
  private static final int PALE = 0xFFC4DACA, WHITE = 0xFFF5FAF1;
  static final String OPEN_STORAGE = "open_storage";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private EverydayStyle ui;
  private EverydaySession session;
  private TextView amount, total, state, last, scope, notice;
  private View meter, overview, scopeRow, lastRow, historyButton;
  private FrameLayout root;
  private EverydayPages pages;
  private StorageHome storage;
  private HomeAdvice advice;
  private LinearLayout pinnedRow;
  private ToolCatalog pinned;
  private TextView pinnedTitle;
  private EverydaySheet sheet;
  private CleanupWelcome welcome;
  private boolean leavingWelcome;
  private Runnable unregisterBack;
  private CleanButton clean;
  private long seenCompletion;
  private boolean started;
  private HomeWidget.Destination afterSheet;
  private final Runnable showWorking =
      () -> {
        if (started && session.busy) clean.busy(true);
      };
  private final Runnable sample =
      new Runnable() {
        @Override
        public void run() {
          if (started && welcome == null && pages.page() == EverydayPages.MEMORY) {
            if (sheet == null && !pages.moving()) session.refresh();
            handler.postDelayed(this, 1000);
          }
        }
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    MemoryJournal.install(getApplication());
    ui = new EverydayStyle(this);
    session = EverydaySession.get(this);
    seenCompletion = session.completed;
    boolean light =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            != Configuration.UI_MODE_NIGHT_YES;
    View decor = getWindow().getDecorView();
    int flags =
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
    if (light && Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    decor.setSystemUiVisibility(flags);
    getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
    getWindow()
        .setNavigationBarColor(
            Build.VERSION.SDK_INT >= 26 ? android.graphics.Color.TRANSPARENT : getColor(R.color.navigation_bar));
    if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);

    root = new FrameLayout(this);
    root.setBackgroundColor(ui.page);
    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
          } else {
            v.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom());
          }
          return insets;
        });
    ScrollView scroll = new ScrollView(this);
    scroll.setId(1001);
    LinearLayout page = ui.pageContent(scroll);
    int width = getResources().getConfiguration().screenWidthDp;
    ImageButton history = new ImageButton(this);
    history.setImageResource(R.drawable.mark_history);
    history.setColorFilter(ui.accent);
    history.setBackground(ui.touch(ui.surface, 24));
    ui.pad(history, 12, 12, 12, 12);
    historyButton = history;
    history.setContentDescription("清理记录");
    history.setOnClickListener(v -> openSheet("history"));
    LinearLayout brand = ui.brand(history);
    ImageButton settings = new ImageButton(this);
    settings.setImageResource(R.drawable.mark_controls);
    settings.setColorFilter(ui.accent);
    settings.setBackground(ui.touch(ui.surface, 24));
    ui.pad(settings, 12, 12, 12, 12);
    settings.setContentDescription("设置与隐私");
    settings.setOnClickListener(v -> startActivity(new Intent(this, ControlsActivity.class)));
    LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
    action.setMarginStart(ui.dp(9));
    brand.addView(settings, action);
    page.addView(brand, ui.block(0));

    TextView title = ui.text("运行内存", 34, ui.ink, true);
    title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    ui.heading(title);
    page.addView(title, ui.block(17));
    page.addView(hero(width), ui.block(14));
    pinnedRow = new LinearLayout(this);
    pinnedRow.setGravity(Gravity.CENTER_VERTICAL);
    pinnedRow.setVisibility(View.GONE);
    pinnedRow.setBackground(ui.shape(ui.surface, 18));
    page.addView(pinnedRow, ui.block(12));
    advice = new HomeAdvice(this, ui, page);
    TextView other = ui.text("清理详情", 20, ui.ink, true);
    ui.heading(other);
    page.addView(other, ui.block(25));
    LinearLayout list = ui.column();
    list.setBackground(ui.shape(ui.surface, 21));
    list.setClipToOutline(true);
    scope = ui.row(list, R.drawable.mark_scope, "清理范围", "落叶自身", () -> openSheet("scope"));
    ui.divider(list);
    last = ui.row(list, R.drawable.mark_history, "上次清理", "还没有清理记录", () -> openSheet("recent"));
    scopeRow = list.getChildAt(0);
    lastRow = list.getChildAt(2);
    overview = last;
    ui.divider(list);
    ui.row(list, R.drawable.mark_clock, "运存趋势", "切换前后对比和本周回顾", this::insights);
    ui.divider(list);
    ui.row(list, R.drawable.mark_widget, getString(R.string.widget_add), "在桌面查看运存、智能清理",
        () -> HomeWidget.pin(this, false));
    page.addView(list, ui.block(10));
    notice = ui.text("", 14, ui.quiet, false);
    notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    page.addView(notice, ui.block(10));
    storage = new StorageHome(ui);
    HomeWidget.Destination shortcut = saved == null
        ? HomeWidget.destination(this, getIntent())
        : HomeWidget.Destination.named(saved.getString("pendingWidget"));
    boolean storageTab = shortcut == null ? getIntent().getBooleanExtra(OPEN_STORAGE, false) : shortcut.storage();
    if (saved != null) storageTab = saved.getBoolean("storageTab");
    int initialPage = storageTab ? EverydayPages.STORAGE : EverydayPages.MEMORY;
    if (saved != null) initialPage = saved.getInt("homePage", initialPage);
    pages = new EverydayPages(ui, scroll, storage, OrganizerActivity.menu(ui), initialPage, this::pageChanged);
    root.addView(pages, new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    // Populate the adjacent page once when idle so a first swipe doesn't build its history.
    root.postDelayed(() -> {
      if (started && welcome == null && sheet == null && !pages.moving() && pages.page() == EverydayPages.MEMORY &&
          !isFinishing() && !isDestroyed()) storage.refresh();
    }, 450);
    changed();
    if (CleanupPlan.needsWelcome(this)) {
      welcome = new CleanupWelcome(this, ui, saved == null ? null : saved.getBundle("welcome"));
      pages.setVisibility(View.INVISIBLE);
      root.addView(
          welcome,
          new FrameLayout.LayoutParams(
              width > 600 ? ui.dp(600) : -1, -1, Gravity.CENTER_HORIZONTAL));
    } else if (shortcut != null) {
      navigate(shortcut);
    } else if (pages.page() == EverydayPages.MEMORY && saved != null && saved.containsKey("sheet")) {
      Bundle restored = saved.getBundle("sheet");
      if (restored != null) root.post(() -> showPanel(restored.getString("page"), restored));
    }
    syncBack();
  }

  void finishWelcome(int plan) {
    if (welcome == null || leavingWelcome) return;
    leavingWelcome = true;
    EverydayMemory.prefs(this).edit().putInt(CleanupPlan.KEY, plan).apply();
    HomeWidget.refreshInstalled(this, false);
    changed();
    pages.setVisibility(View.VISIBLE);
    pages.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    Runnable finish =
        () -> {
          root.removeView(welcome);
          welcome = null;
          pages.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
          pageChanged();
          if (pages.page() == EverydayPages.MEMORY && !pages.isInTouchMode()) scopeRow.requestFocus();
        };
    if (UiMotion.enabled(welcome)) {
      welcome.animate().alpha(0f).setDuration(190).withEndAction(finish).start();
    } else finish.run();
  }

  private View hero(int width) {
    FrameLayout hero = new FrameLayout(this);
    GradientDrawable bg =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {0xFF13493E, 0xFF255D47, 0xFF375E45});
    bg.setCornerRadius(ui.dp(26));
    hero.setBackground(bg);
    hero.setClipToOutline(true);
    if (getResources().getConfiguration().fontScale < 1.3f && width >= 340) {
      ImageView art = new ImageView(this);
      art.setImageResource(R.drawable.canopy);
      art.setScaleType(ImageView.ScaleType.FIT_XY);
      art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      FrameLayout.LayoutParams ap =
          new FrameLayout.LayoutParams(
              ui.dp(width < 390 ? 110 : 134), ui.dp(122), Gravity.TOP | Gravity.END);
      ap.setMarginEnd(ui.dp(5));
      ap.topMargin = ui.dp(7);
      hero.addView(art, ap);
    }
    LinearLayout body = ui.column();
    ui.pad(body, 20, 20, 20, 17);
    TextView label = ui.text("当前可用", 15, PALE, true);
    body.addView(label);
    amount = ui.text("—", 46, WHITE, true);
    amount.setFontFeatureSettings("tnum");
    amount.setLetterSpacing(-0.025f);
    amount.setOnClickListener(v -> insights());
    amount.setFocusable(true);
    body.addView(amount, ui.block(4));
    total = ui.text("正在读取运存", 13, PALE, false);
    body.addView(total, ui.block(4));
    FrameLayout track = new FrameLayout(this);
    track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    track.setBackground(ui.shape(0x557FA78C, 3));
    track.setClipToOutline(true);
    meter = new View(this);
    meter.setBackground(ui.shape(0xFFBCD8A6, 3));
    meter.setScaleX(0f);
    meter.setPivotX(0);
    track.addView(meter, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(5));
    p.topMargin = ui.dp(16);
    body.addView(track, p);
    state = ui.text("正在查看手机状态", 14, WHITE, false);
    body.addView(state, ui.block(10));
    clean = new CleanButton(ui, this::smartClean);
    body.addView(clean, ui.block(18));
    hero.addView(body, new FrameLayout.LayoutParams(-1, -2));
    return hero;
  }

  void findTool() {
    if (sheet == null && welcome == null)
      startActivityForResult(new Intent(this, ToolFinderActivity.class), ToolFinderActivity.PICK);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != ToolFinderActivity.PICK || result != RESULT_OK || data == null) return;
    ToolCatalog item = ToolCatalog.named(data.getStringExtra(ToolFinderActivity.RESULT));
    if (item != null && !isFinishing() && welcome == null && sheet == null)
      ToolRoutes.open(this, item);
  }

  void showFileHistory() {
    storage.allRecords();
  }

  void openMemoryPanel(String screen) {
    pages.showForPanel();
    openSheet(screen);
  }

  private void refreshPin() {
    String name = EverydayMemory.prefs(this).getString(ToolCatalog.PIN, "");
    ToolCatalog item = name.isEmpty() ? null : ToolCatalog.named(name);
    if (item == pinned) return;
    pinned = item;
    if (item != null) {
      if (pinnedTitle == null) {
        pinnedTitle = ui.text("", 16, ui.accent, true);
        pinnedTitle.setMinHeight(ui.dp(54));
        pinnedTitle.setGravity(Gravity.CENTER_VERTICAL);
        pinnedTitle.setFocusable(true);
        pinnedTitle.setBackground(ui.touch(ui.surface, 18));
        ui.pad(pinnedTitle, 16, 10, 5, 10);
        pinnedTitle.setOnClickListener(v -> {
          if (pinned != null) ToolRoutes.open(this, pinned);
        });
        pinnedRow.addView(pinnedTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView change = ui.text("更换", 14, ui.quiet, true);
        change.setContentDescription("更换或取消固定");
        change.setFocusable(true);
        change.setGravity(Gravity.CENTER);
        change.setBackground(ui.touch(ui.surface, 18));
        change.setOnClickListener(v -> findTool());
        ui.pad(change, 14, 8, 16, 8);
        change.setMinHeight(ui.dp(48));
        pinnedRow.addView(change);
      }
      pinnedTitle.setText(item.title + "  ›");
    }
    pinnedRow.setVisibility(item == null ? View.GONE : View.VISIBLE);
  }

  void insights() {
    MemoryInsightsActivity.prepare(this);
    startActivity(new Intent(this, MemoryInsightsActivity.class));
  }

  private void smartClean() {
    boolean own = (CleanupPlan.read(this) & CleanupPlan.MEMORY) != 0;
    java.util.Set<String> chosen = EverydayMemory.selection(this);
    if (own || !chosen.isEmpty()) session.clean(own, chosen);
    else openSheet("scope");
  }

  void openSheet(String screen) {
    showPanel(screen, null);
  }

  private void showPanel(String screen, Bundle restored) {
    if (sheet != null || welcome != null || pages.page() != EverydayPages.MEMORY || isFinishing() || isDestroyed())
      return;
    View anchor =
        "scope".equals(screen) ? scopeRow : "recent".equals(screen) ? lastRow : historyButton;
    sheet = new EverydaySheet(this, ui, screen, anchor, restored);
    pages.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    pages.setDescendantFocusability(ScrollView.FOCUS_BLOCK_DESCENDANTS);
    root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
    syncBack();
  }

  void cancelPendingNavigation() {
    afterSheet = null;
  }

  void panelClosed(EverydaySheet closed, View anchor) {
    if (closed != sheet) return;
    root.removeView(closed);
    sheet = null;
    pages.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    pages.setDescendantFocusability(ScrollView.FOCUS_AFTER_DESCENDANTS);
    if (afterSheet != null) {
      HomeWidget.Destination next = afterSheet;
      afterSheet = null;
      navigate(next);
    } else if (!anchor.isInTouchMode()) anchor.requestFocus();
    syncBack();
    changed();
  }

  private void syncBack() {
    if (Build.VERSION.SDK_INT < 33) return;
    boolean intercept = welcome != null || sheet != null || pages.page() != EverydayPages.MEMORY;
    if (intercept && unregisterBack == null)
      unregisterBack = ModernBack.bind(this, this::onBackPressed);
    else if (!intercept && unregisterBack != null) {
      unregisterBack.run();
      unregisterBack = null;
    }
  }

  private void pageChanged() {
    syncBack();
    handler.removeCallbacks(sample);
    // The selection is immediate for Back. Changing text or rebuilding storage cards
    // waits for a settled page, so interrupted transitions don't start redundant work.
    if (!started || welcome != null || pages.moving()) return;
    if (pages.page() == EverydayPages.STORAGE) storage.refresh();
    else if (pages.page() == EverydayPages.MEMORY) handler.post(sample);
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    HomeWidget.Destination target = HomeWidget.destination(this, intent);
    if (target != null) navigate(target);
    else if (intent.getBooleanExtra(OPEN_STORAGE, false)) navigate(HomeWidget.Destination.STORAGE);
  }

  private void navigate(HomeWidget.Destination target) {
    if (sheet != null) {
      afterSheet = target;
      sheet.close(false);
      return;
    }
    pages.show(target.storage() ? EverydayPages.STORAGE : EverydayPages.MEMORY);
    if (welcome != null) return;
    if (target == HomeWidget.Destination.CLEAN) smartClean();
    if (target == HomeWidget.Destination.ANALYSIS)
      EverydayStorageActivity.open(this, EverydayStorageActivity.Page.ANALYSIS);
  }

  @Override
  public void onBackPressed() {
    if (welcome != null) finishWelcome(CleanupPlan.MANUAL);
    else if (sheet != null) sheet.back();
    else if (pages.page() != EverydayPages.MEMORY) pages.show(EverydayPages.MEMORY);
    else super.onBackPressed();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    int targetPage = pages.page();
    if (afterSheet != null) targetPage = afterSheet.storage() ? EverydayPages.STORAGE : EverydayPages.MEMORY;
    out.putInt("homePage", targetPage);
    if (afterSheet != null) out.putString("pendingWidget", afterSheet.name());
    if (welcome != null && !leavingWelcome) out.putBundle("welcome", welcome.draft());
    if (sheet != null && !sheet.closing()) out.putBundle("sheet", sheet.save());
  }

  @Override
  protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    MemoryJournal.userLeaving(this);
  }

  @Override
  protected void onStart() {
    super.onStart();
    EverydayRefresh.foreground(this);
    started = true;
    session.listener = this;
    changed();
    if (welcome != null) session.refresh();
    if (pages.page() == EverydayPages.MEMORY) handler.post(sample);
  }

  @Override
  protected void onResume() {
    super.onResume();
    refreshPin();
    advice.resume();
    if (sheet != null) sheet.active(true);
    if (pages.page() == EverydayPages.STORAGE && welcome == null && !pages.moving()) storage.refresh();
  }

  @Override
  protected void onPause() {
    advice.pause();
    if (sheet != null) sheet.active(false);
    super.onPause();
  }

  @Override
  protected void onStop() {
    started = false;
    if (session.listener == this) session.listener = null;
    handler.removeCallbacks(sample);
    handler.removeCallbacks(showWorking);
    super.onStop();
  }

  @Override
  public void changed() {
    handler.removeCallbacks(showWorking);
    if (session.busy && started) handler.postDelayed(showWorking, 100);
    else clean.busy(false);
    EverydayMemory.Reading r = session.reading;
    if (r != null) {
      String reading = EverydayMemory.size(r.available);
      if (!reading.contentEquals(amount.getText())) {
        EverydayStyle.amount(amount, reading);
        amount.setContentDescription(reading + "，查看运存趋势");
      }
      EverydayStyle.set(
          total,
          "共 "
              + EverydayMemory.size(r.total)
              + "  ·  可用 "
              + Math.round(100d * r.available / r.total)
              + "%");
      long when = session.history.isEmpty() ? 0 : session.history.get(0).at;
      EverydayStyle.set(state, MemoryReview.advice(System.currentTimeMillis(), when, r.low));
      float fraction = (float) ((double) r.available / r.total);
      if (Math.abs(meter.getScaleX() - fraction) > 0.001f) {
        meter.animate().cancel();
        if (UiMotion.enabled(meter)) meter.animate().scaleX(fraction).setDuration(210).start();
        else meter.setScaleX(fraction);
      }
    } else if (session.unavailable) {
      EverydayStyle.set(amount, "—");
      amount.setContentDescription("暂时没有读数，查看运存趋势");
      EverydayStyle.set(total, "暂时读不到运存");
      EverydayStyle.set(state, "正在等待新的整机读数");
      meter.animate().cancel();
      meter.setScaleX(0f);
    }
    java.util.Set<String> chosen = EverydayMemory.selection(this);
    int count = chosen.size();
    int skipped = EverydayMemory.skipping(this, chosen).size();
    boolean own = (CleanupPlan.read(this) & CleanupPlan.MEMORY) != 0;
    String scopeText = own ? "落叶自身" : "尚未选择运存清理项目";
    if (count > 0) scopeText = (own ? "落叶和 " : "") + count + " 个自选应用";
    if (skipped > 0) scopeText += " · 本次跳过 " + skipped + " 个";
    EverydayStyle.set(scope, scopeText);
    clean.setReadyLabel(own || count > skipped ? "智能清理" : skipped > 0 ? "本次全部跳过" : "选择清理项目");
    if (!session.history.isEmpty()) {
      EverydayMemory.Result result = session.history.get(0);
      EverydayStyle.set(
          last,
          result.outcome()
              + "\n整机可用  "
              + EverydayMemory.size(result.before)
              + " → "
              + EverydayMemory.size(result.after));
    } else EverydayStyle.set(last, "还没有清理记录");
    if (session.completed != seenCompletion) {
      seenCompletion = session.completed;
      if (!session.history.isEmpty()) clean.complete(session.history.get(0).buttonLabel());
      UiMotion.enter(overview, 0);
      if (!session.history.isEmpty() && pages.page() == EverydayPages.MEMORY && welcome == null)
        clean.announceForAccessibility(session.history.get(0).outcome());
    }
    EverydayStyle.set(notice, session.notice);
    notice.setVisibility(session.notice.isEmpty() ? View.GONE : View.VISIBLE);
  }
}
