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
            if (sheet == null) session.refresh();
            handler.postDelayed(this, 1000);
          }
        }
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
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
            Build.VERSION.SDK_INT >= 26 ? android.graphics.Color.TRANSPARENT : ui.ink);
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
    page.addView(ui.brand(history), ui.block(0));

    TextView title = ui.text("运行内存", 34, ui.ink, true);
    title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    ui.heading(title);
    page.addView(title, ui.block(17));
    page.addView(hero(width), ui.block(14));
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
    if (!started || welcome != null) return;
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
    if (sheet != null) sheet.active(true);
    if (pages.page() == EverydayPages.STORAGE && welcome == null) storage.refresh();
  }

  @Override
  protected void onPause() {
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
      EverydayStyle.amount(amount, EverydayMemory.size(r.available));
      EverydayStyle.set(
          total,
          "共 "
              + EverydayMemory.size(r.total)
              + "  ·  可用 "
              + Math.round(100d * r.available / r.total)
              + "%");
      EverydayStyle.set(state, r.low ? "系统报告可用运存偏低" : "运存充足，可以正常使用");
      float fraction = (float) ((double) r.available / r.total);
      if (Math.abs(meter.getScaleX() - fraction) > 0.001f) {
        meter.animate().cancel();
        if (UiMotion.enabled(meter)) meter.animate().scaleX(fraction).setDuration(210).start();
        else meter.setScaleX(fraction);
      }
    }
    int count = EverydayMemory.selection(this).size();
    boolean own = (CleanupPlan.read(this) & CleanupPlan.MEMORY) != 0;
    String scopeText = own ? "落叶自身" : "尚未选择运存清理项目";
    if (count > 0) scopeText = (own ? "落叶和 " : "") + count + " 个自选应用";
    EverydayStyle.set(scope, scopeText);
    clean.setReadyLabel(own || count > 0 ? "智能清理" : "选择清理项目");
    if (!session.history.isEmpty()) {
      EverydayMemory.Result result = session.history.get(0);
      EverydayStyle.set(
          last,
          result.outcome()
              + "\n可用运存  "
              + EverydayMemory.size(result.before)
              + " → "
              + EverydayMemory.size(result.after));
    }
    if (session.completed != seenCompletion) {
      seenCompletion = session.completed;
      clean.complete();
      UiMotion.enter(overview, 0);
      if (!session.history.isEmpty() && pages.page() == EverydayPages.MEMORY && welcome == null)
        clean.announceForAccessibility(session.history.get(0).outcome());
    }
    EverydayStyle.set(notice, session.notice);
    notice.setVisibility(session.notice.isEmpty() ? View.GONE : View.VISIBLE);
  }
}
