package dev.pagetrim.app;

import io.github.rootleaf.ui.ThemePack;
import io.github.rootleaf.ui.ThemeHome;
import io.github.rootleaf.ui.UiMotion;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity implements ThemePack.Host {
  private ThemePack theme;
  private ThemeHome themeHome;
  private ScrollView pageScroll;
  private String journalSource, journalEntry = "";

  @Override public View onInterfaceThemeChanged() {
    theme = ThemePack.load(this, false);
    draw();
    return tab == 0 ? themeHome : body;
  }

  private int uiColor(int res) {
    if (res == R.color.leaf_background) return theme.page;
    if (res == R.color.leaf_surface) return theme.surface;
    if (res == R.color.leaf_accent) return theme.accent;
    if (res == R.color.leaf_soft) return theme.soft;
    if (res == R.color.leaf_rule) return theme.rule;
    if (res == R.color.leaf_text) return theme.ink;
    if (res == R.color.leaf_secondary) return theme.muted;
    // Old controls explicitly pair their solid accent background with a defined foreground.
    if (res == R.color.leaf_on_accent) return theme.page;
    return super.getColor(res);
  }

  private static final int MATCH = -1, WRAP = -2;
  private static final View.AccessibilityDelegate BUTTON_ROLE = new View.AccessibilityDelegate() {
    @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(host, info);
      info.setClassName(Button.class.getName());
    }
  };
  private static final String[] TABS = {"运存", "存储", "记录"};
  private static final AtomicBoolean ACTIVE = new AtomicBoolean();
  private static final ExecutorService JOBS = Executors.newSingleThreadExecutor();
  private static final ExecutorService MONITOR_AUTH = Executors.newSingleThreadExecutor();
  private static final String MONITOR_PROCESS = java.util.UUID.randomUUID().toString();
  private static volatile boolean rootVerified;
  private static volatile String jobName = "";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService sampleReader = Executors.newSingleThreadExecutor();
  private boolean samplePending;
  private long sampleGeneration, lastMemoryTime;
  private MemStats lastMemory;
  private int tab;
  private FrameLayout pageHost;
  private LinearLayout[] pages;
  private int visibleTab = -1;
  private TextView diskAvailable, diskTotal;
  private LinearLayout body, nav;
  private TextView monitorNote, progress, rootButton, runSelection;
  private MemoryDashboard dashboard;
  private AlertDialog watchDialog, manualDialog;
  private AlertDialog appearanceDialog, extendedDialog, inspectionDialog;
  private WatchConfig pendingMonitor;
  private long monitorRequest;
  private boolean permissionInFlight, monitorRootReady;
  private String monitorFailure;
  private Future<?> monitorProbe;
  private int confirmMask;
  private Switch askBeforeReclaim;
  private CheckBox skipFileConfirmation;
  private MemoryTrend.Samples trendSamples;
  private MemoryTrend trend;
  private Button traceExport, traceMark;
  private TextView traceDetail;
  private String pendingTraceCsv;
  private static final int CREATE_TRACE = 74, CREATE_HISTORY = 75;
  private AlertDialog historyDialog;
  private boolean returnToRanking, rankByCache = true;
  private static final int ALERT_PERMISSION = 71;
  private boolean resumed;
  private String shownHistory = "";
  private final Runnable poll =
      new Runnable() {
        @Override
        public void run() {
          if (!resumed) return;
          update();
          handler.postDelayed(this, tab == 0 ? 1000 : 2000);
        }
      };

  @Override
  protected void attachBaseContext(Context base) {
    super.attachBaseContext(base);
    AppAppearance.applyThemeOverride(this, base);
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    theme = ThemePack.load(this, false);
    Object retained = getLastNonConfigurationInstance();
    trendSamples = retained instanceof MemoryTrend.Samples
        ? (MemoryTrend.Samples) retained : new MemoryTrend.Samples();
    if (state != null) {
      tab = state.getInt("tab");
      pendingTraceCsv = state.getString("pendingTraceCsv");
      rankByCache = state.getBoolean("rankByCache", true);
      returnToRanking = state.getBoolean("returnToRanking");
      Bundle config = state.getBundle("pendingMonitor");
      monitorRequest = state.getLong("monitorRequest");
      boolean sameProcess = MONITOR_PROCESS.equals(state.getString("monitorProcess"));
      permissionInFlight = sameProcess && state.getBoolean("monitorPermissionInFlight");
      if (sameProcess && config != null && WatchService.isLatestRequest(monitorRequest)) {
        pendingMonitor = new WatchConfig(
            config.getBoolean("threshold"), config.getInt("used"), config.getBoolean("interval"),
            config.getInt("minutes"), WatchService.Mode.fromPreference(config.getString("mode")),
            config.getBoolean("lowMemoryOnly"), config.getInt("localScopes"),
            config.getBoolean(WatchConfig.PSI_ENABLED), config.getInt(WatchConfig.PSI_PERCENT, WatchConfig.DEFAULT_PSI_PERCENT));
      }
    }
    draw();
    if (state == null) {
      handleShortcut(getIntent());
    } else if (state.containsKey("appearanceDraft")) {
      appearanceDialog = AppAppearance.show(this, state.getBundle("appearanceDraft"));
    } else if (state.getBoolean("extendedDialog")) {
      openExtended();
    } else if (state.getBoolean("historyDialog")) {
      openMemoryHistory();
    } else if (state.getBoolean("inspectionDialog")) {
      inspectionDialog = MemoryInspection.show(this);
    } else if (state.getBundle("watchEditor") != null) {
      openMonitor(state.getBundle("watchEditor"));
    } else if (state.containsKey("confirmMask")) {
      confirmReclaim(state.getInt("confirmMask"), true);
      if (skipFileConfirmation != null) {
        skipFileConfirmation.setChecked(state.getBoolean("skipFileConfirmation"));
      }
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleShortcut(intent);
  }

  private void handleShortcut(Intent intent) {
    if (intent == null) return;
    String shortcut = intent.getAction();
    if (!WatchService.ACTION_CONFIGURE.equals(shortcut)
        && !ManualReclaim.TILE_CONFIRM.equals(shortcut) && !MemoryWidget.OPEN.equals(shortcut)) return;
    intent.setAction(null);
    if (tab != 0) {
      tab = 0;
      draw();
    }
    if (MemoryWidget.OPEN.equals(shortcut)) {
      pageScroll.scrollTo(0, 0);
    } else if (WatchService.ACTION_CONFIGURE.equals(shortcut)) {
      openMonitor(null);
    } else if (ManualReclaim.TILE_CONFIRM.equals(shortcut)) {
      // Any caller of the exported activity must receive an interactive confirmation.
      confirmReclaim(ManualReclaim.FILES, true);
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (ThemePack.selected(this) != theme.design) onInterfaceThemeChanged();
    handler.removeCallbacks(poll);
    poll.run();
    continueMonitorRequest();
    if (returnToRanking) {
      returnToRanking = false;
      if (tab == 1 && StorageRanking.hasUsageAccess(this)) showRanking();
    }
  }

  @Override
  protected void onPause() {
    resumed = false;
    sampleGeneration++;
    trendSamples.trace.interrupt();
    handler.removeCallbacks(poll);
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    sampleReader.shutdownNow();
    clearMonitorRequest();
    for (AlertDialog dialog : new AlertDialog[] {
        watchDialog, manualDialog, appearanceDialog, extendedDialog, inspectionDialog, historyDialog}) {
      if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }
    super.onDestroy();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putInt("tab", tab);
    if (pendingTraceCsv != null) b.putString("pendingTraceCsv", pendingTraceCsv);
    b.putBoolean("rankByCache", rankByCache);
    b.putBoolean("returnToRanking", returnToRanking);
    if (appearanceDialog != null && appearanceDialog.isShowing()) {
      AppAppearance form = appearanceDialog.findViewById(R.id.appearance_form);
      b.putBundle("appearanceDraft", form.snapshot());
    }
    b.putBoolean("historyDialog", historyDialog != null && historyDialog.isShowing());
    b.putBoolean("extendedDialog", extendedDialog != null && extendedDialog.isShowing());
    b.putBoolean("inspectionDialog", inspectionDialog != null && inspectionDialog.isShowing());
    Bundle editor = WatchEditor.saveState(watchDialog);
    if (editor != null) b.putBundle("watchEditor", editor);
    if (manualDialog != null && manualDialog.isShowing()) {
      b.putInt("confirmMask", confirmMask);
      if (skipFileConfirmation != null) b.putBoolean("skipFileConfirmation", skipFileConfirmation.isChecked());
    }
    b.putString("monitorProcess", MONITOR_PROCESS);
    b.putBoolean("monitorPermissionInFlight", permissionInFlight);
    if (pendingMonitor != null && WatchService.isLatestRequest(monitorRequest)) {
      b.putLong("monitorRequest", monitorRequest);
      Bundle config = new Bundle();
      config.putBoolean("threshold", pendingMonitor.thresholdEnabled);
      config.putInt("used", pendingMonitor.usedPercent);
      config.putBoolean("interval", pendingMonitor.intervalEnabled);
      config.putInt("minutes", pendingMonitor.intervalMinutes);
      config.putBoolean("lowMemoryOnly", pendingMonitor.lowMemoryOnly);
      config.putBoolean(WatchConfig.PSI_ENABLED, pendingMonitor.pressureEnabled);
      config.putInt(WatchConfig.PSI_PERCENT, pendingMonitor.pressurePercent);
      config.putString("mode", pendingMonitor.mode.name());
      config.putInt("localScopes", pendingMonitor.localScopes);
      b.putBundle("pendingMonitor", config);
    }
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return trendSamples;
  }

  private int dp(float v) {
    return Math.round(getResources().getDisplayMetrics().density * v);
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  private void gap(LinearLayout l, int h) {
    l.addView(new View(this), 1, dp(h));
  }

  private void add(LinearLayout l, View v) {
    l.addView(v, new LinearLayout.LayoutParams(MATCH, WRAP));
  }

  private void flex(LinearLayout l, View v) {
    l.addView(v, new LinearLayout.LayoutParams(0, WRAP, 1));
  }

  private void line(LinearLayout l) {
    View bar = new View(this);
    bar.setBackgroundColor(uiColor(R.color.leaf_rule));
    l.addView(bar, MATCH, dp(1));
  }

  private GradientDrawable shape(int backgroundRes, int radius, int strokeRes) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(uiColor(backgroundRes));
    d.setCornerRadius(dp(radius));
    if (strokeRes != 0) d.setStroke(dp(1), uiColor(strokeRes));
    return d;
  }

  private TextView text(String s, int size, int colorRes, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextColor(uiColor(colorRes));
    t.setTextSize(size);
    t.setIncludeFontPadding(false);
    if (bold) t.setTypeface(theme.titleFace);
    return t;
  }

  private TextView button(String s, int backgroundRes, int textRes, View.OnClickListener cb) {
    TextView t = text(s, 15, textRes, true);
    t.setGravity(Gravity.CENTER);
    pad(t, 12, 8);
    t.setMinHeight(dp(48));
    t.setBackground(new RippleDrawable(getColorStateList(R.color.leaf_ripple), shape(backgroundRes, 14, 0), null));
    t.setAccessibilityDelegate(BUTTON_ROLE);
    t.setOnClickListener(cb);
    t.setFocusable(true);
    return t;
  }

  private LinearLayout card(int backgroundRes) {
    LinearLayout l = column();
    pad(l, 16, 16);
    l.setBackground(shape(backgroundRes, theme.radius, backgroundRes == R.color.leaf_surface ? R.color.leaf_rule : 0));
    return l;
  }

  private void draw() {
    LinearLayout screen = column();
    screen.setBackgroundColor(uiColor(R.color.leaf_background));
    LinearLayout header = row();
    pad(header, 20, 6);
    ImageView icon = new ImageView(this);
    icon.setImageResource(R.drawable.ic_leaf);
    header.addView(icon, dp(27), dp(27));
    TextView brand = text(getString(R.string.app_name), 20, R.color.leaf_text, true);
    pad(brand, 8, 0);
    flex(header, brand);
    rootButton = button("", R.color.leaf_soft, R.color.leaf_accent, v -> verifyRoot());

    TextView settings = button("设置", R.color.leaf_background, R.color.leaf_accent,
        v -> appearanceDialog = AppAppearance.show(this, null));
    float minimumHeaderWidth = dp(40 + 27 + 16 + 48)
        + brand.getPaint().measureText(brand.getText().toString())
        + rootButton.getPaint().measureText("Root 已验证") + settings.getPaint().measureText("设置");
    float windowWidth = getResources().getConfiguration().screenWidthDp
        * getResources().getDisplayMetrics().density;
    LinearLayout toolbar = header;
    if (windowWidth < minimumHeaderWidth) {
      toolbar = column();
      add(toolbar, header);
      LinearLayout actions = row();
      pad(actions, 12, 0);
      flex(actions, rootButton);
      flex(actions, settings);
      add(toolbar, actions);
    } else {
      header.addView(rootButton);
      header.addView(settings);
    }
    boolean shortWindow = getResources().getConfiguration().screenHeightDp < 400;
    if (!shortWindow) add(screen, toolbar);
    progress = text("", 13, R.color.leaf_accent, true);
    pad(progress, 20, 5);
    if (!shortWindow) add(screen, progress);
    ScrollView scroll = new ScrollView(this);
    pageScroll = scroll;
    scroll.setId(R.id.content_scroll);
    scroll.setFillViewport(false);
    pageHost = new FrameLayout(this);
    pages = new LinearLayout[TABS.length];
    visibleTab = -1;
    shownHistory = null;
    trend = null;
    dashboard = null;
    themeHome = null;
    runSelection = null;
    askBeforeReclaim = null;
    monitorNote = null;
    if (shortWindow) {
      LinearLayout content = column();
      add(content, toolbar);
      add(content, progress);
      add(content, pageHost);
      scroll.addView(content);
    } else {
      scroll.addView(pageHost);
    }
    screen.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
    drawPage();
    line(screen);
    nav = row();
    nav.setBackgroundColor(uiColor(R.color.leaf_surface));
    pad(nav, 12, 4);
    int[] selected = {android.R.attr.state_selected};
    int[] other = {};
    ColorStateList tabLabels = new ColorStateList(new int[][] {selected, other},
        new int[] {uiColor(R.color.leaf_accent), uiColor(R.color.leaf_secondary)});
    for (int i = 0; i < TABS.length; i++) {
      final int next = i;
      TextView n =
          button(
              TABS[i],
              i == tab ? R.color.leaf_soft : R.color.leaf_surface,
              i == tab ? R.color.leaf_accent : R.color.leaf_secondary,
              v -> {
                if (tab != next) {
                  nav.getChildAt(tab).setSelected(false);
                  tab = next;
                  v.setSelected(true);
                  drawPage();
                  scroll.scrollTo(0, 0);
                  update();
                }
              });
      StateListDrawable surface = new StateListDrawable();
      surface.addState(selected, shape(R.color.leaf_soft, 14, 0));
      surface.addState(other, shape(R.color.leaf_surface, 14, 0));
      n.setBackground(new RippleDrawable(getColorStateList(R.color.leaf_ripple), surface, null));
      n.setTextColor(tabLabels);
      n.setSelected(i == tab);
      flex(nav, n);
    }
    add(screen, nav);
    WindowLayout.setContent(this, screen, theme);
    update();
  }

  private void drawPage() {
    int previous = visibleTab;
    if (previous >= 0 && previous != tab) {
      pages[previous].setVisibility(View.GONE);
      if (previous == 0) {
        sampleGeneration++;
        trendSamples.trace.interrupt();
      }
    }
    visibleTab = tab;
    body = pages[tab];
    if (body == null) {
      body = column();
      pad(body, 18, 8);
      pages[tab] = body;
      pageHost.addView(body, new FrameLayout.LayoutParams(MATCH, WRAP));
      if (tab == 0) memoryPage();
      else if (tab == 1) storagePage();
      if (tab != 2) gap(body, 14);
    }
    body.setVisibility(View.VISIBLE);
    if (tab == 1) refreshStorage();
    if (tab == 2) refreshHistory();
    if (tab == 0) {
      updateSelection();
      askBeforeReclaim.setChecked(ManualReclaim.confirm(this));
      if (lastMemory != null && android.os.SystemClock.elapsedRealtime() - lastMemoryTime < 2000)
        renderMemory(lastMemory, false);
    }
    if (previous >= 0 && previous != tab) UiMotion.enter(body, tab - previous);
  }

  private void heading(String title) {
    gap(body, 8);
    TextView heading = text(title, 27, R.color.leaf_text, true);
    if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
    add(body, heading);
    gap(body, 13);
  }

  private void memoryPage() {
    themeHome = new ThemeHome(this, theme, trendSamples.homeReadings, false,
        "自动监控", () -> openMonitor(null), "操作记录", () -> nav.getChildAt(2).performClick());
    add(body, themeHome);
    gap(body, 12);
    dashboard = new MemoryDashboard(this, theme);
    add(body, dashboard);
    gap(body, 12);
    LinearLayout chart = card(R.color.leaf_surface);
    add(chart, text("可用运存趋势", 18, R.color.leaf_text, true));
    trend = new MemoryTrend(this, trendSamples, theme);
    add(chart, trend);
    addTraceControls(chart);
    rowAction(chart, "七天运存记录", "查看后台监控期间每天的可用运存范围，或导出样本。", v -> openMemoryHistory());
    add(body, chart);
    gap(body, 12);
    LinearLayout extras = card(R.color.leaf_surface);
    monitorNote = rowAction(extras, "自动监控", "", v -> openMonitor(null));
    line(extras);
    rowAction(extras, "添加桌面小组件", "可用运存与监控，或文件页与 Root 回收。", v -> MemoryWidget.choose(this));
    line(extras);
    rowAction(extras, "免 Root 运存诊断", "查看低内存阈值、换页和内存压力，比较操作前后。",
        v -> inspectionDialog = MemoryInspection.show(this));
    line(extras);
    rowAction(extras, "应用使用与后台管理", "按近期使用记录筛选应用，管理选定应用的后台进程。", v -> startActivity(new Intent(this, AppReviewActivity.class)));
    line(extras);
    rowAction(extras, "文件页与应用协作 · 免 Root", "定向处理选中文件或由资源所属应用释放内存。", v -> startActivity(new Intent(this, ScopeActivity.class).putExtra(ScopeActivity.ROOTLESS, true)));
    add(body, extras);
    gap(body, 12);
    LinearLayout tools = card(R.color.leaf_surface);
    add(tools, text("手动回收 · Root", 18, R.color.leaf_text, true));
    gap(tools, 10);
    LinearLayout commands = row();
    runSelection = button("", R.color.leaf_accent, R.color.leaf_on_accent, v -> confirmReclaim(ManualReclaim.selection(this), false));
    flex(commands, runSelection);
    TextView single = button("单项 ▾", R.color.leaf_soft, R.color.leaf_accent, this::singleMenu);
    commands.addView(single);
    add(tools, commands);
    updateSelection();
    rowAction(tools, "选择默认组合", "主按钮使用此组合，单项操作只执行一次。", v -> chooseRegions());
    askBeforeReclaim = new Switch(this);
    askBeforeReclaim.setText("手动回收前确认");
    askBeforeReclaim.setMinHeight(dp(48));
    askBeforeReclaim.setChecked(ManualReclaim.confirm(this));
    askBeforeReclaim.setOnCheckedChangeListener((widget, enabled) -> {
      if (ManualReclaim.confirm(this) != enabled) ManualReclaim.setConfirm(this, enabled);
    });
    add(tools, askBeforeReclaim);
    add(tools, text("涉及内核对象的操作始终提示可能的停顿。", 13, R.color.leaf_secondary, false));
    line(tools);
    rowAction(tools, "后台应用", "通知选定的缓存进程自行释放运存。", v -> chooseProcess());
    line(tools);
    rowAction(tools, "扩展回收范围", "原有回收开关、按应用回收和压缩池整理。", v -> openExtended());
    line(tools);
    rowAction(tools, "高级回收与设备复核", "选文件、分段回收、内核接口和应用协作。",
        v -> startActivity(new Intent(this, ScopeActivity.class)));
    add(body, tools);
  }

  private void openExtended() {
    if (extendedDialog == null || !extendedDialog.isShowing()) {
      extendedDialog = new ExtendedReclaimPanel(this).show();
      extendedDialog.setOnDismissListener(d -> updateSelection());
    }
  }

  private void openMemoryHistory() {
    if (historyDialog != null && historyDialog.isShowing()) return;
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(dp(20), dp(8), dp(20), dp(8));
    Switch enabled = new Switch(this);
    enabled.setText("记录后台监控的运存样本");
    enabled.setMinHeight(dp(48));
    enabled.setChecked(LongMemoryLog.enabled(this));
    enabled.setOnCheckedChangeListener((v, on) -> LongMemoryLog.setEnabled(this, on));
    content.addView(enabled);
    content.addView(text("只在自动监控运行时采集，每 15 分钟最多一条。休眠期间可能留有空档。最多保留最近七天的 672 个时段。", 14, R.color.leaf_secondary, false));
    TextView results = text("读取中…", 15, R.color.leaf_text, false);
    results.setTextIsSelectable(true);
    content.addView(results);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(content);
    historyDialog = new AlertDialog.Builder(this).setTitle("七天运存记录").setView(scroll)
        .setPositiveButton("关闭", null).setNeutralButton("导出 CSV", null)
        .setNegativeButton("清空记录", null).show();
    AlertDialog dialog = historyDialog;
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
      Intent doc = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
          .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "fallen-leaves-week-" + System.currentTimeMillis() + ".csv");
      try { startActivityForResult(doc, CREATE_HISTORY); }
      catch (android.content.ActivityNotFoundException | SecurityException unavailable) { toast("系统没有可用的文档保存入口"); }
    });
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v ->
        new AlertDialog.Builder(this).setMessage("清空本机的七天运存记录？记录开关会保留当前设置。")
            .setNegativeButton("取消", null).setPositiveButton("清空", (d, n) ->
                loadMemoryHistory(dialog, results, true)).show());
    loadMemoryHistory(dialog, results, false);
  }

  private void loadMemoryHistory(AlertDialog dialog, TextView results, boolean clear) {
    Context c = getApplicationContext();
    JOBS.execute(() -> {
      String summary;
      try {
        if (clear) LongMemoryLog.clear(c);
        summary = LongMemoryLog.read(c, false);
      } catch (RuntimeException error) { summary = "无法访问本机运存记录。"; }
      String message = summary;
      handler.post(() -> { if (dialog.isShowing()) results.setText(message); });
    });
  }

  private void addTraceControls(LinearLayout chart) {
    Switch toggle = new Switch(this);
    toggle.setText("记录最近两分钟的前台运存");
    toggle.setChecked(trendSamples.trace.recording);
    chart.addView(toggle);
    traceDetail = text("只在运存页记录，离开时留空档。停止后可导出，再次开启会新建记录。", 13, R.color.leaf_secondary, false);
    chart.addView(traceDetail);
    traceMark = new Button(this);
    traceMark.setText("标记新阶段");
    traceMark.setOnClickListener(v -> {
      trendSamples.trace.mark();
      toast("下一个样本将开始新阶段");
    });
    chart.addView(traceMark);
    traceExport = new Button(this);
    traceExport.setOnClickListener(v -> exportTrace());
    chart.addView(traceExport);
    toggle.setOnCheckedChangeListener((v, enabled) -> {
      trendSamples.trace.setRecording(enabled, android.os.SystemClock.elapsedRealtime());
      if (enabled && resumed) update();
      else updateTraceControls();
    });
    updateTraceControls();
  }

  private void updateTraceControls() {
    if (traceExport == null) return;
    int count = trendSamples.trace.count(android.os.SystemClock.elapsedRealtime());
    traceDetail.setVisibility(count > 0 || trendSamples.trace.recording ? View.VISIBLE : View.GONE);
    traceMark.setVisibility(trendSamples.trace.recording ? View.VISIBLE : View.GONE);
    traceExport.setVisibility(count > 0 || trendSamples.trace.recording ? View.VISIBLE : View.GONE);
    traceExport.setEnabled(count > 0 && pendingTraceCsv == null);
    String label = "导出 CSV（" + count + " 个样本）";
    if (!label.contentEquals(traceExport.getText())) traceExport.setText(label);
  }

  private void exportTrace() {
    pendingTraceCsv = trendSamples.trace.snapshot(android.os.SystemClock.elapsedRealtime());
    if (pendingTraceCsv == null) return;
    Intent select = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "fallen-leaves-memory-" + System.currentTimeMillis() + ".csv");
    try {
      startActivityForResult(select, CREATE_TRACE);
    } catch (android.content.ActivityNotFoundException | SecurityException error) {
      pendingTraceCsv = null;
      toast("系统没有可用的文档保存入口");
    }
    updateTraceControls();
  }

  @Override protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    boolean weekly = request == CREATE_HISTORY;
    if (!weekly && request != CREATE_TRACE) return;
    String csv = weekly ? null : pendingTraceCsv;
    if (!weekly) {
      pendingTraceCsv = null;
      updateTraceControls();
    }
    if (result != RESULT_OK || (!weekly && csv == null)) return;
    android.net.Uri uri = data == null ? null : data.getData();
    Context app = getApplicationContext();
    if (uri == null || !android.content.ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
        || checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
      toast("未取得所选文档的写入授权");
      return;
    }
    new Thread(() -> {
      String resultText;
      try {
        MemoryTrace.write(app.getContentResolver(), uri, weekly ? LongMemoryLog.read(app, true) : csv);
        resultText = "运存轨迹已导出";
      } catch (java.io.IOException | RuntimeException unavailable) {
        resultText = "文档写入未完成，请另选位置重试";
      }
      String message = resultText;
      new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, message, Toast.LENGTH_SHORT).show());
    }, "fallen-trace-export").start();
  }

  private void updateSelection() {
    if (runSelection == null) return;
    int mask = ManualReclaim.selection(this);
    try {
      LegacyScope.requireMemory(this, mask);
      runSelection.setText("回收" + ManualReclaim.label(mask));
    } catch (IllegalStateException e) {
      runSelection.setText("默认组合含已关闭范围");
    }
  }

  private void chooseRegions() {
    int current = ManualReclaim.selection(this);
    boolean[] checked = {(current & ManualReclaim.FILES) != 0, (current & ManualReclaim.OBJECTS) != 0};
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle("默认回收组合")
        .setMultiChoiceItems(new String[] {ManualReclaim.label(1), ManualReclaim.label(2)},
            checked, (d, which, enabled) -> {
              checked[which] = enabled;
              ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE)
                  .setEnabled(checked[0] || checked[1]);
            })
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          int mask = (checked[0] ? ManualReclaim.FILES : 0) | (checked[1] ? ManualReclaim.OBJECTS : 0);
          ManualReclaim.setSelection(this, mask);
          updateSelection();
        }).create();
    dialog.show();
  }

  private void singleMenu(View anchor) {
    PopupMenu menu = new PopupMenu(this, anchor);
    menu.getMenu().add(0, ManualReclaim.FILES, 0, ManualReclaim.label(ManualReclaim.FILES))
        .setEnabled(LegacyScope.enabled(this, LegacyScope.Scope.FILES));
    menu.getMenu().add(0, ManualReclaim.OBJECTS, 1, ManualReclaim.label(ManualReclaim.OBJECTS))
        .setEnabled(LegacyScope.enabled(this, LegacyScope.Scope.OBJECTS));
    menu.setOnMenuItemClickListener(item -> {
      confirmReclaim(item.getItemId(), false);
      return true;
    });
    menu.show();
  }

  private void scopeDisabled(String detail) {
    new AlertDialog.Builder(this).setTitle("清理范围已关闭")
        .setMessage(detail)
        .setNegativeButton("返回", null)
        .setPositiveButton("查看开关", (d, w) -> openExtended()).show();
  }

  private boolean allowed(LegacyScope.Scope scope) {
    try {
      LegacyScope.require(this, scope);
      return true;
    } catch (IllegalStateException e) {
      scopeDisabled(e.getMessage());
      return false;
    }
  }

  private void confirmReclaim(int mask, boolean alwaysAsk) {
    try {
      LegacyScope.requireMemory(this, mask);
    } catch (IllegalStateException e) {
      scopeDisabled(e.getMessage());
      return;
    }
    if (!alwaysAsk && mask == ManualReclaim.FILES && !ManualReclaim.confirm(this)) {
      reclaim(mask);
      return;
    }
    if (manualDialog != null && manualDialog.isShowing()) manualDialog.dismiss();
    confirmMask = mask;
    AlertDialog.Builder builder = new AlertDialog.Builder(this)
        .setTitle(mask == ManualReclaim.FILES ? "确认回收文件页？" : "此次回收可能造成停顿")
        .setMessage("本次范围：" + ManualReclaim.label(mask) + "。\n" + ManualReclaim.caution(mask))
        .setNegativeButton("取消", null);
    skipFileConfirmation = null;
    if (mask == ManualReclaim.FILES && ManualReclaim.confirm(this)) {
      LinearLayout options = new LinearLayout(builder.getContext());
      pad(options, 20, 0);
      skipFileConfirmation = new CheckBox(builder.getContext());
      skipFileConfirmation.setText("下次不再询问");
      skipFileConfirmation.setMinHeight(dp(48));
      add(options, skipFileConfirmation);
      builder.setView(options);
    }
    final CheckBox skip = skipFileConfirmation;
    manualDialog = builder.setPositiveButton("回收", (d, w) -> {
      if (skip != null && skip.isChecked()) {
        ManualReclaim.setConfirm(this, false);
        if (askBeforeReclaim != null) askBeforeReclaim.setChecked(false);
      }
      reclaim(mask);
    }).show();
  }

  private TextView rowAction(
      LinearLayout parent, String title, String sub, View.OnClickListener op) {
    LinearLayout r = row();
    pad(r, 1, 8);
    r.setMinimumHeight(dp(54));
    LinearLayout info = column();
    add(info, text(title, 16, R.color.leaf_text, true));
    gap(info, 4);
    TextView note = text(sub, 13, R.color.leaf_secondary, false);
    add(info, note);
    flex(r, info);
    info.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    boolean rtl = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    TextView arrow = text(rtl ? "‹" : "›", 23, R.color.leaf_accent, false);
    arrow.setTextDirection(View.TEXT_DIRECTION_LTR);
    arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    pad(arrow, 6, 0);
    r.addView(arrow);
    r.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    r.setAccessibilityDelegate(new View.AccessibilityDelegate() {
      @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(host, info);
        info.setClassName(Button.class.getName());
        CharSequence detail = note.getText();
        info.setContentDescription(detail.length() == 0 ? title : title + "，" + detail);
      }
    });
    r.setOnClickListener(op);
    r.setFocusable(true);
    r.setBackground(new RippleDrawable(getColorStateList(R.color.leaf_ripple), null, null));
    add(parent, r);
    return note;
  }

  private void update() {
    if (rootButton == null) return;
    ThemeHome.setTextIfChanged(rootButton, rootVerified ? "Root 已验证" : "检查 Root");
    progress.setVisibility(ACTIVE.get() ? View.VISIBLE : View.GONE);
    ThemeHome.setTextIfChanged(progress, jobName);
    if (tab == 2) {
      refreshHistory();
      return;
    }
    if (tab != 0 || dashboard == null || !resumed || samplePending) return;
    samplePending = true;
    long generation = sampleGeneration;
    Context app = getApplicationContext();
    sampleReader.execute(() -> {
      MemStats reading = MemStats.read(app);
      handler.post(() -> {
        samplePending = false;
        if (!resumed || isDestroyed() || tab != 0) return;
        if (generation != sampleGeneration) {
          update();
          return;
        }
        lastMemory = reading;
        lastMemoryTime = android.os.SystemClock.elapsedRealtime();
        renderMemory(reading, true);
      });
    });
  }

  private void renderMemory(MemStats m, boolean fresh) {
    dashboard.update(m);
    if (fresh) {
      trend.record(m);
      updateTraceControls();
    }
    String status;
    switch (WatchService.mode()) {
      case ALERT_ONLY: status = "仅提醒 · 运行中"; break;
      case LOCAL_RECLAIM: status = "自动回收落叶自身 · 运行中"; break;
      case ROOT_RECLAIM: status = "自动回收文件页 · 运行中"; break;
      default: status = "已关闭 · 可设置占用、内存压力和定时间隔";
    }
    if (pendingMonitor != null) {
      if (!WatchService.isLatestRequest(monitorRequest)) clearMonitorRequest();
      else status = (WatchService.isRunning() ? status + " · " : "")
          + (permissionInFlight ? "正在等待通知授权" : "正在准备启用监控");
    }
    if (!status.contentEquals(monitorNote.getText())) monitorNote.setText(status);
    double available = m.available < 0 ? Double.NaN : m.available / (double) (1L << 30);
    double pressure = m.psiSome < 0 ? Double.NaN : m.psiSome;
    if (fresh) trendSamples.homeReadings.add(System.currentTimeMillis(), available, pressure);
    if (theme.design == ThemePack.Design.JOURNAL) updateJournalEntry();
    themeHome.update(available, pressure, status,
        "文件页缓存  " + fmt(m.cached) + "    交换已用  " + fmt(m.usedSwap()), journalEntry);
  }

  private void updateJournalEntry() {
    String raw = getSharedPreferences("local", MODE_PRIVATE).getString("history", "[]");
    if (raw.equals(journalSource)) return;
    journalSource = raw;
    JSONObject entry = History.list(this).optJSONObject(0);
    journalEntry = entry == null ? "暂无操作记录" : DateFormat.getDateTimeInstance(
        DateFormat.SHORT, DateFormat.SHORT).format(new Date(entry.optLong("time")))
        + "  " + entry.optString("action");
  }

  static String fmt(long n) {
    if (n < 0) return "—";
    if (n >= (1L << 30)) return String.format(Locale.ROOT, "%.2f GiB", n / (double) (1L << 30));
    if (n >= (1L << 20)) return String.format(Locale.ROOT, "%.1f MiB", n / (double) (1L << 20));
    if (n >= 1024) return String.format(Locale.ROOT, "%.0f KiB", n / 1024.0);
    return n + " B";
  }

  private void storagePage() {
    heading("存储清理");
    LinearLayout hero = card(R.color.leaf_hero);
    add(hero, text("数据分区可用空间", 14, R.color.leaf_hero_label, true));
    gap(hero, 6);
    diskAvailable = text("", 32, R.color.leaf_hero_value, true);
    add(hero, diskAvailable);
    gap(hero, 6);
    diskTotal = text("", 13, R.color.leaf_hero_secondary, false);
    add(hero, diskTotal);
    add(body, hero);
    gap(body, 12);
    LinearLayout c = card(R.color.leaf_surface);
    if (Build.VERSION.SDK_INT >= 26) {
      rowAction(c, "应用占用排行", "按缓存或总占用排序，点选应用查看系统存储设置。", v -> showRanking());
      line(c);
    }
    rowAction(c, "授权目录清理", "查看所选本机目录，逐项选择过期的临时文件。", v -> startActivity(new Intent(this, StorageReviewActivity.class)));
    line(c);
    rowAction(c, "存储卷与空间管理", "查看各卷的容量和可用空间，打开系统空间管理。", v -> StorageVolumes.show(this));
    line(c);
    rowAction(c, "应用缓存", "直接选择应用，在系统存储页点“清除缓存”。", v -> chooseApp());
    line(c);
    rowAction(c, "历史诊断文件 · Root", "扫描满 7 天的崩溃记录、无响应追踪和指定厂商诊断日志。", v -> scanLogs());
    add(body, c);
    gap(body, 14);
    add(body, text("诊断扫描只访问指定的系统日志目录。下载、照片和聊天目录均不在扫描范围内。", 13, R.color.leaf_secondary, false));
  }

  private void refreshStorage() {
    StatFs disk = new StatFs(Environment.getDataDirectory().getAbsolutePath());
    ThemeHome.setTextIfChanged(diskAvailable, fmt(disk.getAvailableBytes()));
    ThemeHome.setTextIfChanged(diskTotal, "总容量  " + fmt(disk.getTotalBytes()));
  }

  private void refreshHistory() {
    String data = History.raw(this);
    if (data.equals(shownHistory)) return;
    shownHistory = data;
    body.removeAllViews();
    historyPage(History.parse(data));
    gap(body, 14);
  }

  private void historyPage(JSONArray entries) {
    heading("操作记录");
    if (entries.length() == 0) {
      LinearLayout c = card(R.color.leaf_surface);
      add(c, text("暂无操作记录", 17, R.color.leaf_text, true));
      gap(c, 6);
      add(c, text("手动回收、自动提醒或回收、诊断文件清理的记录会保存在本机。", 14, R.color.leaf_secondary, false));
      add(body, c);
      return;
    }
    LinearLayout c = card(R.color.leaf_surface);
    DateFormat clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    for (int i = 0; i < entries.length(); i++) {
      JSONObject j = entries.optJSONObject(i);
      if (j == null) continue;
      if (i > 0) {
        gap(c, 10);
        line(c);
        gap(c, 10);
      }
      add(
          c,
          text(
              clock.format(new Date(j.optLong("time"))),
              12,
              R.color.leaf_secondary,
              false));
      gap(c, 4);
      add(c, text(j.optString("action"), 16, R.color.leaf_text, true));
      gap(c, 3);
      add(c, text(j.optString("detail"), 14, R.color.leaf_secondary, false));
    }
    add(body, c);
  }

  void message(String title, String detail) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(detail)
        .setPositiveButton("完成", null)
        .show();
  }

  void resultMessage(String title, String detail) {
    if (AppAppearance.showResults(this)) message(title, detail);
  }

  private void verifyRoot() {
    work(
        "正在检查 Root",
        () -> Root.run("id -u", 20),
        v -> {
          rootVerified = "0".equals(v);
          update();
          message("Root 权限", rootVerified ? "当前授权可用。" : "未获取到 Root 权限。");
        });
  }

  private void reclaim(final int selected) {
    final Context app = getApplicationContext();
    work(
        "正在回收运存",
        () -> {
          MemStats a = MemStats.read(app);
          LegacyScope.requireMemory(app, selected);
          RamController.reclaim(selected);
          rootVerified = true;
          Thread.sleep(400);
          MemStats b = MemStats.read(app);
          String result =
              "可用运存  "
                  + fmt(a.available)
                  + " → "
                  + fmt(b.available)
                  + "\n文件页缓存  "
                  + fmt(a.cached)
                  + " → "
                  + fmt(b.cached)
                  + "\n可回收内核  "
                  + fmt(a.reclaimable)
                  + " → "
                  + fmt(b.reclaimable);
          History.add(app, "回收" + ManualReclaim.label(selected), result);
          MemoryWidget.refreshInstalled(app);
          return result;
        },
        v -> resultMessage("回收已执行", v));
  }

  private void openMonitor(Bundle editorState) {
    if (watchDialog != null && watchDialog.isShowing()) return;
    watchDialog = WatchEditor.show(this, new WatchEditor.Callback() {
      @Override public void onSave(WatchConfig config) {
        if (!config.hasTriggers()) {
          config.save(MainActivity.this);
          stopMonitor();
        } else {
          requestMonitor(config);
        }
      }

      @Override public void onStop() { stopMonitor(); }
    }, editorState, pendingMonitor != null && WatchService.isLatestRequest(monitorRequest) ? pendingMonitor : null);
  }

  private void clearMonitorRequest() {
    pendingMonitor = null;
    monitorRootReady = false;
    monitorFailure = null;
    if (monitorProbe != null) monitorProbe.cancel(true);
    monitorProbe = null;
  }

  private void stopMonitor() {
    clearMonitorRequest();
    try {
      WatchService.stop(this);
      handler.postDelayed(this::update, 300);
      toast("已请求停止监控");
    } catch (RuntimeException failure) {
      message("停止失败", reason(failure));
    }
  }

  private void requestMonitor(WatchConfig config) {
    clearMonitorRequest();
    monitorRequest = WatchService.beginUserRequest();
    pendingMonitor = config;
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      // The permission grant applies to the app. Coalesce another explicit selection while its
      // dialog is open, but always resolve it against the latest monitor request.
      if (!permissionInFlight) {
        permissionInFlight = true;
        try {
          requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, ALERT_PERMISSION);
        } catch (RuntimeException failure) {
          permissionInFlight = false;
          clearMonitorRequest();
          message("无法申请通知权限", reason(failure));
        }
      }
      return;
    }
    continueMonitorRequest();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(code, permissions, results);
    if (code != ALERT_PERMISSION) return;
    permissionInFlight = false;
    // The service may have been stopped from its notification while Settings was in front.
    // Read the current permission state when resumed; the callback may precede onResume.
    continueMonitorRequest();
  }

  private void notificationSettings() {
    new AlertDialog.Builder(this).setTitle("需要允许通知")
        .setMessage(Build.VERSION.SDK_INT >= 26 ? "在系统设置中启用落叶的通知以及对应的监控与提醒频道，然后重新开启监控。"
            : "请在系统应用信息中启用落叶的通知，然后重新开启监控。")
        .setNegativeButton("取消", null)
        .setPositiveButton("通知设置", (d, w) -> {
          if (Build.VERSION.SDK_INT >= 26) {
            try {
              startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                  .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
              return;
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
              // A vendor build can expose only the per-app settings page.
            }
          }
          try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", getPackageName(), null)));
          } catch (RuntimeException e) { message("无法打开设置", reason(e)); }
        }).show();
  }

  private void continueMonitorRequest() {
    if (pendingMonitor == null) return;
    if (!WatchService.isLatestRequest(monitorRequest)) {
      clearMonitorRequest();
      return;
    }
    if (!resumed || isFinishing() || isDestroyed() || permissionInFlight) return;
    if (monitorFailure != null) {
      String failure = monitorFailure;
      clearMonitorRequest();
      message("监控未启动", failure);
      return;
    }
    WatchConfig config = pendingMonitor;
    if (!WatchService.notificationsEnabled(this, config.mode)) {
      clearMonitorRequest();
      notificationSettings();
      return;
    }
    if (config.mode == WatchService.Mode.ROOT_RECLAIM) {
      if (!allowed(LegacyScope.Scope.FILES)) {
        clearMonitorRequest();
        return;
      }
      if (!monitorRootReady) {
        if (monitorProbe == null) checkMonitorRoot(monitorRequest);
        return;
      }
    }
    clearMonitorRequest();
    launchMonitor(config);
  }

  private void checkMonitorRoot(long request) {
    monitorProbe = MONITOR_AUTH.submit(() -> {
      String failure = null;
      try {
        if (!"0".equals(Root.run("id -u", 20))) failure = "自动回收需要 Root 授权。也可以选择仅通知提醒。";
      } catch (Exception e) {
        failure = reason(e);
      }
      final String result = failure;
      handler.post(() -> {
        if (isFinishing() || isDestroyed() || pendingMonitor == null
            || request != monitorRequest || !WatchService.isLatestRequest(request)) return;
        monitorProbe = null;
        monitorFailure = result;
        monitorRootReady = result == null;
        if (monitorRootReady) rootVerified = true;
        continueMonitorRequest();
      });
    });
  }

  private void launchMonitor(WatchConfig config) {
    try {
      WatchService.start(this, config);
      handler.postDelayed(this::update, 500);
      toast("已请求启动监控");
    } catch (RuntimeException e) { message("启动失败", reason(e)); }
  }

  private void chooseProcess() {
    if (!allowed(LegacyScope.Scope.TRIM)) return;
    work(
        "正在读取缓存进程",
        () -> ProcessTrim.list(getApplicationContext()),
        entries -> {
          if (entries.isEmpty()) {
            message("暂无可选进程", "当前未找到符合条件的用户应用缓存进程。");
            return;
          }
          String[] labels = new String[entries.size()];
          for (int i = 0; i < labels.length; i++) {
            ProcessTrim.Entry e = entries.get(i);
            labels[i] = e.label + " · " + fmt(e.rss) + " RSS\n" + e.process;
          }
          new AlertDialog.Builder(this)
              .setTitle("选择要通知的进程")
              .setItems(
                  labels,
                  (d, i) -> {
                    ProcessTrim.Entry e = entries.get(i);
                    work(
                        "正在请求应用释放运存",
                        () -> {
                          LegacyScope.require(getApplicationContext(), LegacyScope.Scope.TRIM);
                          String result = ProcessTrim.trim(getApplicationContext(), e);
                          History.add(
                              getApplicationContext(), "应用内存回收请求", e.process + "\n" + result);
                          return result;
                        },
                        v -> resultMessage("系统返回", v));
                  })
              .setNegativeButton("取消", null)
              .show();
        });
  }

  private void showRanking() {
    if (Build.VERSION.SDK_INT < 26) { chooseApp(); return; }
    if (!StorageRanking.hasUsageAccess(this)) {
      new AlertDialog.Builder(this).setTitle("允许读取应用占用")
          .setMessage("在系统的“使用情况访问权限”中允许落叶读取应用占用。排行在本机计算。也可以直接按名称选择应用。")
          .setPositiveButton("打开授权设置", (d, w) -> {
            try {
              returnToRanking = true;
              StorageRanking.openUsageAccessSettings(this);
            } catch (RuntimeException e) {
              returnToRanking = false;
              message("无法打开设置", reason(e));
            }
          }).setNeutralButton("按名称选择", (d, w) -> chooseApp()).setNegativeButton("取消", null).show();
      return;
    }
    work("正在统计应用占用", () -> StorageRanking.list(getApplicationContext()), this::displayRanking);
  }

  private void displayRanking(List<StorageRanking.Entry> entries) {
    if (entries.isEmpty()) {
      message("应用占用排行", "当前用户没有可列出的应用。");
      return;
    }
    StorageRanking.sort(entries, rankByCache);
    String[] rows = new String[entries.size()];
    for (int i = 0; i < entries.size(); i++) {
      StorageRanking.Entry e = entries.get(i);
      rows[i] = e.label + " · " + e.pkg + "\n" + (e.available
          ? "缓存 " + fmt(e.cacheBytes) + "　总占用 " + fmt(e.totalBytes)
          : "系统暂未提供占用统计");
    }
    new AlertDialog.Builder(this).setTitle(rankByCache ? "应用占用 · 按缓存排序" : "应用占用 · 按总占用排序")
        .setItems(rows, (d, i) -> {
          try {
            returnToRanking = true;
            StorageController.openSettings(this, entries.get(i).pkg);
          } catch (RuntimeException e) {
            returnToRanking = false;
            message("无法打开应用信息", reason(e));
          }
        }).setNeutralButton(rankByCache ? "按总占用排序" : "按缓存排序", (d, w) -> {
          rankByCache = !rankByCache;
          displayRanking(entries);
        }).setNegativeButton("关闭", null).show();
  }

  private void chooseApp() {
    work(
        "正在列出应用",
        () -> StorageController.list(getApplicationContext()),
        entries -> {
          if (entries.isEmpty()) {
            message("暂无可选应用", "未找到可打开存储设置的用户应用。");
            return;
          }
          String[] labels = new String[entries.size()];
          for (int i = 0; i < labels.length; i++)
            labels[i] = entries.get(i).label + "\n" + entries.get(i).pkg;
          new AlertDialog.Builder(this)
              .setTitle("选择应用")
              .setItems(
                  labels,
                  (d, i) -> {
                    try {
                      StorageController.openSettings(this, entries.get(i).pkg);
                    } catch (Exception e) {
                      message("无法打开应用信息", reason(e));
                    }
                  })
              .setNegativeButton("取消", null)
              .show();
        });
  }

  private void scanLogs() {
    work(
        "正在扫描历史诊断文件",
        Diagnostics::scan,
        items -> {
          if (items.isEmpty()) {
            message("扫描完成", "没有找到符合 7 天条件的诊断文件。");
            return;
          }
          String[] names = new String[items.size()];
          boolean[] chosen = new boolean[names.length];
          for (int i = 0; i < names.length; i++) {
            Diagnostics.Item f = items.get(i);
            names[i] =
                f.label()
                    + "\n"
                    + fmt(f.bytes)
                    + " · "
                    + DateFormat.getDateInstance().format(new Date(f.modified * 1000));
          }
          AlertDialog dialog =
              new AlertDialog.Builder(this)
                  .setTitle("选择诊断文件（" + names.length + "）")
                  .setMultiChoiceItems(names, chosen, (d, i, c) -> chosen[i] = c)
                  .setNeutralButton("全选", null)
                  .setNegativeButton("取消", null)
                  .setPositiveButton("继续", null)
                  .create();
          dialog.setOnShowListener(
              unused -> {
                dialog
                    .getButton(-3)
                    .setOnClickListener(
                        v -> {
                          for (int i = 0; i < chosen.length; i++) {
                            chosen[i] = true;
                            dialog.getListView().setItemChecked(i, true);
                          }
                        });
                dialog
                    .getButton(-1)
                    .setOnClickListener(
                        v -> {
                          if (!allowed(LegacyScope.Scope.DIAGNOSTICS)) return;
                          List<Diagnostics.Item> selection = new ArrayList<>();
                          long bytes = 0;
                          for (int i = 0; i < chosen.length; i++)
                            if (chosen[i]) {
                              selection.add(items.get(i));
                              bytes += items.get(i).bytes;
                            }
                          if (selection.isEmpty()) {
                            toast("请先选择文件");
                            return;
                          }
                          dialog.dismiss();
                          new AlertDialog.Builder(this)
                              .setTitle("删除所选诊断文件？")
                              .setMessage(selection.size() + " 个文件，占用 " + fmt(bytes) + "。删除后不可恢复。")
                              .setNegativeButton("取消", null)
                              .setPositiveButton("删除", (d, w) -> deleteLogs(selection))
                              .show();
                        });
              });
          dialog.show();
        });
  }

  private void deleteLogs(List<Diagnostics.Item> selection) {
    work(
        "正在清理选中的诊断文件",
        () -> {
          LegacyScope.require(getApplicationContext(), LegacyScope.Scope.DIAGNOSTICS);
          Diagnostics.Result result = Diagnostics.remove(selection);
          History.add(getApplicationContext(), "诊断文件清理", diagnosticReport(result));
          return result;
        },
        result -> {
          draw();
          String report = diagnosticReport(result);
          if (result.skipped > 0) message("有诊断文件未清理", report);
          else resultMessage("清理结果", report);
        });
  }

  private static String diagnosticReport(Diagnostics.Result result) {
    return "已删除 " + result.deleted + " 个，原占用 " + fmt(result.bytes)
        + "。跳过 " + result.skipped + " 个。";
  }

  private void toast(String msg) {
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
  }

  private static String reason(Throwable e) {
    return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
  }

  interface Done<T> {
    void accept(T value);
  }

  <T> void work(String title, Callable<T> task, Done<T> done) {
    if (!ACTIVE.compareAndSet(false, true)) {
      toast("请等待当前操作完成");
      return;
    }
    jobName = title;
    final AlertDialog panel = extendedDialog;
    if (panel != null && panel.isShowing()) panel.setTitle(title);
    update();
    final Context app = getApplicationContext();
    JOBS.execute(
        () -> {
          try {
            T value = task.call();
            handler.post(
                () -> {
                  if (!isFinishing() && !isDestroyed()) done.accept(value);
                });
          } catch (Exception e) {
            String msg = reason(e);
            History.add(app, title.replaceFirst("^正在", "") + "失败", msg);
            handler.post(
                () -> {
                  if (!isFinishing() && !isDestroyed()) message("操作未完成", msg);
                });
          } finally {
            ACTIVE.set(false);
            handler.post(
                () -> {
                  if (!isFinishing() && !isDestroyed()) {
                    if (panel != null && panel.isShowing()) panel.setTitle(ExtendedReclaimPanel.TITLE);
                    update();
                  }
                });
          }
        });
  }

}
