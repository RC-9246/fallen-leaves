package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Sparse foreground readings. No interpolation across periods when the app wasn't open. */
public final class MemoryInsightsActivity extends Activity {
  private final SimpleDateFormat clock = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA);
  private EverydayStyle ui;
  private TextView latest, when, comparison, pair, week, totals, coverage, warning;
  private Button refresh, records, export;
  private static final int CREATE_CSV = 701;
  private ExportState request;

  /** Keep the exact preview across rotation without saving any readings to the OS state bundle. */
  private static final class ExportState {
    MemoryInsightsActivity owner;
    MemoryJournal.Review snapshot;
    boolean writing;
  }

  private Plot plot;
  private TextView dayInfo;
  private long focusedDate = -1;
  private AlertDialog openDialog;
  private final SimpleDateFormat dateLabel = new SimpleDateFormat("M月d日", Locale.CHINA);
  private MemoryJournal.Review displayed;
  private int generation;
  private static int handoff;
  private static MemoryJournal.Review prepared;

  // Start the bounded history read on tap, overlapping the system's window launch.
  // Only the first resume may consume it. Never hold the source Activity.
  static void prepare(Activity host) {
    int ticket = ++handoff;
    prepared = null;
    MemoryJournal.read(
        host.getApplicationContext(),
        false,
        result -> {
          if (ticket == handoff) prepared = result;
        });
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    MemoryJournal.install(getApplication());
    request = (ExportState) getLastNonConfigurationInstance();
    if (request == null) request = new ExportState();
    request.owner = this;
    ui = new EverydayStyle(this);
    ScrollView scroll = new ScrollView(this);
    scroll.setId(1083);
    scroll.setBackgroundColor(ui.page);
    if (Build.VERSION.SDK_INT >= 35) {
      scroll.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    }
    LinearLayout page = ui.pageContent(scroll);
    LinearLayout nav = new LinearLayout(this);
    nav.setGravity(Gravity.CENTER_VERTICAL);
    Button back = button("‹  运行内存", this::finish);
    back.setContentDescription("返回运行内存");
    nav.addView(back, new LinearLayout.LayoutParams(0, -2, 1));
    back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    refresh = button("记录一次", () -> load(true));
    nav.addView(refresh);
    page.addView(nav, ui.block(0));
    TextView title = ui.text("运存趋势", 31, ui.ink, true);
    ui.heading(title);
    page.addView(title, ui.block(12));
    warning = ui.text("", 14, ui.quiet, false);
    warning.setVisibility(View.GONE);
    page.addView(warning, ui.block(8));

    LinearLayout trend = section(page, "近 7 天 · 整机可用运存");
    latest = ui.text("—", 33, ui.ink, true);
    latest.setFontFeatureSettings("tnum");
    trend.addView(latest, ui.block(7));
    when = ui.text("正在读取最近记录…", 14, ui.quiet, false);
    when.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    trend.addView(when, ui.block(5));
    if (state != null) focusedDate = state.getLong("day", -1);
    plot = new Plot(ui);
    LinearLayout.LayoutParams graph = new LinearLayout.LayoutParams(-1, ui.dp(150));
    graph.topMargin = ui.dp(14);
    trend.addView(plot, graph);
    dayInfo = ui.text("", 13, ui.quiet, false);
    dayInfo.setMinLines(2);
    dayInfo.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    trend.addView(dayInfo, ui.block(9));
    records = button("查看每次读数", this::records);
    records.setEnabled(false);
    records.setBackground(ui.touch(ui.tint, 14));
    export = button("导出 CSV", this::chooseDestination);
    export.setBackground(ui.touch(ui.tint, 14));
    export.setEnabled(false);
    android.content.res.Configuration config = getResources().getConfiguration();
    if (config.screenWidthDp < 350 || config.fontScale > 1.2f) {
      trend.addView(records, ui.block(12));
      trend.addView(export, ui.block(8));
    } else {
      LinearLayout tools = new LinearLayout(this);
      LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
      left.setMarginEnd(ui.dp(8));
      tools.addView(records, left);
      tools.addView(export, new LinearLayout.LayoutParams(0, -2, 1));
      trend.addView(tools, ui.block(12));
    }

    LinearLayout compare = section(page, "最近一次切换");
    comparison = ui.text("正在读取…", 19, ui.ink, true);
    pair = ui.text("", 14, ui.quiet, false);
    compare.addView(comparison, ui.block(9));
    compare.addView(pair, ui.block(7));

    LinearLayout recap = section(page, "本周回顾");
    week = ui.text("", 14, ui.quiet, false);
    recap.addView(week, ui.block(6));
    totals = ui.text("正在统计…", 16, ui.ink, true);
    totals.setLineSpacing(ui.dp(5), 1);
    recap.addView(totals, ui.block(10));
    coverage = ui.text("", 14, ui.quiet, false);
    recap.addView(coverage, ui.block(9));
    page.addView(
        ui.text("仅在本机记录，最近 7 天每天最多显示 24 次读数。整机运存会随其他应用的活动变化。", 13, ui.quiet, false), ui.block(14));
    setContentView(scroll);
  }

  private Button button(String text, Runnable action) {
    Button b = new Button(this);
    b.setText(text);
    b.setTextColor(ui.accent);
    b.setTextSize(16);
    b.setMinHeight(ui.dp(48));
    b.setMinimumHeight(ui.dp(48));
    b.setMinWidth(0);
    b.setStateListAnimator(null);
    b.setAllCaps(false);
    ui.pad(b, 8, 0, 8, 0);
    b.setBackground(ui.touch(ui.page, 14));
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private LinearLayout section(LinearLayout page, String heading) {
    LinearLayout card = ui.column();
    card.setBackground(ui.shape(ui.surface, 21));
    ui.pad(card, 17, 16, 17, 16);
    TextView label = ui.text(heading, 16, ui.accent, true);
    ui.heading(label);
    card.addView(label);
    page.addView(card, ui.block(14));
    return card;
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
  }

  @Override
  protected void onPostResume() {
    super.onPostResume();
    MemoryJournal.Review data = prepared;
    prepared = null;
    handoff++;
    long age = data == null ? -1 : System.currentTimeMillis() - data.window.now;
    if (generation == 0 && data != null && data.current() && age >= 0 && age < 750) {
      generation++;
      showReview(data, false);
    } else load(false);
  }

  @Override
  protected void onStop() {
    generation++;
    super.onStop();
  }

  private void load(boolean manual) {
    int token = ++generation;
    refresh.setEnabled(false);
    MemoryJournal.read(
        this,
        manual,
        data -> {
          if (token != generation || isDestroyed() || isFinishing()) return;
          showReview(data, manual);
        });
  }

  private void showReview(MemoryJournal.Review data, boolean manual) {
    refresh.setEnabled(true);
    displayed = data;
    warning.setVisibility(data.failed ? View.VISIBLE : View.GONE);
    if (data.failed) warning.setText("部分读数或记录缺失，以下只列出已记录的内容。");
    int size = data.samples.size();
    records.setEnabled(size != 0);
    updateExport();
    if (size != 0) {
      MemoryJournal.Sample last = data.samples.get(size - 1);
      EverydayStyle.amount(latest, EverydayMemory.size(last.available));
      when.setText(clock.format(new Date(last.at)) + (last.low ? " · 系统提示偏低" : " · 最近记录"));
      if (manual) UiMotion.enter(latest, 0);
    } else {
      latest.setText("—");
      when.setText("暂时没有记录，可点右上角试试。");
    }
    if (manual) focusedDate = -1;
    plot.show(data);
    if (data.left == null) {
      comparison.setText(MemoryJournal.automatic() ? "等待下一次切换" : "已暂停记录切换");
      pair.setText(
          MemoryJournal.automatic() ? "切出落叶，在 24 小时内回来，就能对比两次可用运存。" : "自动记录已关闭。可在「设置与隐私」开启。");
    } else {
      long delta = data.returned.available - data.left.available;
      comparison.setText(
          delta == 0
              ? "两次读数相同"
              : (delta > 0 ? "整机可用增加 " : "整机可用减少 ") + EverydayMemory.size(Math.abs(delta)));
      pair.setText(
          point("离开", data.left) + "\n" + point("返回", data.returned) + "\n两次读数的差值无法归因于某个应用。");
    }
    int monday = data.window.monday;
    SimpleDateFormat date = new SimpleDateFormat("M月d日", Locale.CHINA);
    week.setText(date.format(new Date(data.window.starts[monday])) + " 至今");
    int days = 0;
    for (int i = monday; i < MemoryReview.DAYS; i++) if (data.plotted[i] > 0) days++;
    totals.setText(
        "运存整理操作  "
            + data.checks
            + " 次"
            + "\n系统提示偏低  "
            + (data.visits > 0 ? data.lows + " 次" : "暂无读数")
            + "\n已删除  "
            + data.deleted
            + " 个文件"
            + "\n移到回收站  "
            + data.trashed
            + " 项"
            + (data.restored > 0 ? "\n已从回收站恢复  " + data.restored + " 项" : ""));
    String first = data.first > 0 ? "从 " + clock.format(new Date(data.first)) + " 起，" : "";
    coverage.setText(first + days + " 天有读数，共 " + data.visits + " 次。偏低次数只按采样时的提示统计。仅计入落叶内已确认的文件操作。");
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return request;
  }

  @Override
  protected void onDestroy() {
    if (openDialog != null) openDialog.dismiss();
    if (request.owner == this) request.owner = null;
    super.onDestroy();
  }

  private void updateExport() {
    boolean enabled =
        displayed != null
            && displayed.current()
            && !displayed.samples.isEmpty()
            && request.snapshot == null
            && !request.writing;
    export.setEnabled(enabled);
    export.setAlpha(enabled ? 1f : .6f);
    EverydayStyle.set(export, request.writing ? "正在导出…" : "导出 CSV");
  }

  private void chooseDestination() {
    if (!export.isEnabled() || !displayed.current()) return;
    request.snapshot = displayed;
    updateExport();
    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
    Intent picker =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(Intent.EXTRA_TITLE, "memory-" + stamp + ".csv");
    try {
      startActivityForResult(picker, CREATE_CSV);
    } catch (RuntimeException unavailable) {
      request.snapshot = null;
      updateExport();
      Toast.makeText(this, "系统暂时无法打开文件保存页面。", Toast.LENGTH_SHORT).show();
    }
  }

  @Override
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code != CREATE_CSV) return;
    MemoryJournal.Review snapshot = request.snapshot;
    request.snapshot = null;
    Uri uri = data == null ? null : data.getData();
    String error = null;
    if (result == RESULT_CANCELED) error = "已取消导出";
    else if (snapshot == null || !snapshot.current()) error = "记录已更新，请重新选择导出。";
    else if (result != RESULT_OK
        || uri == null
        || !"content".equals(uri.getScheme())
        || uri.getAuthority() == null
        || (data.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0)
      error = "没有获得保存授权，请重新选择位置。";
    if (error != null) {
      updateExport();
      Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
      return;
    }
    ExportState state = request;
    state.writing = true;
    updateExport();
    Context app = getApplicationContext();
    int count = snapshot.samples.size();
    MemoryJournal.exportCsv(
        app,
        uri,
        snapshot,
        success -> {
          state.writing = false;
          if (state.owner != null) state.owner.updateExport();
          String note = success ? "已导出 " + count + " 条读数" : "未能写入完整文件，请重新导出。";
          Toast.makeText(app, note, Toast.LENGTH_SHORT).show();
        });
  }

  private String point(String verb, MemoryJournal.Sample s) {
    return verb + "  " + clock.format(new Date(s.at)) + "  ·  " + EverydayMemory.size(s.available);
  }

  private void records() {
    if (displayed == null || !displayed.current() || displayed.samples.isEmpty()) return;
    records(null);
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putLong("day", focusedDate);
  }

  private void records(MemoryJournal.Sample first) {
    MemoryJournal.Review review = displayed;
    if (review == null || !review.current() || review.samples.isEmpty()) return;
    SampleRows choices = new SampleRows(review, first);
    openDialog =
        new AlertDialog.Builder(this)
            .setTitle(first == null ? "每次读数 · 点开可对比" : "选择另一条读数")
            .setAdapter(
                choices,
                (d, i) -> {
                  if (review != displayed || !review.current()) return;
                  MemoryJournal.Sample sample = choices.getItem(i);
                  if (first == null) {
                    AlertDialog.Builder detail =
                        new AlertDialog.Builder(this)
                            .setTitle("这次的整机读数")
                            .setMessage(
                                precise(sample) + "\n总运存  " + EverydayMemory.size(sample.total))
                            .setNegativeButton("返回列表", (v, w) -> records());
                    if (choices.getCount() > 1)
                      detail.setPositiveButton("对比另一条", (v, w) -> records(sample));
                    openDialog = detail.show();
                  } else {
                    MemoryJournal.Sample a = sample.at < first.at ? sample : first,
                        b = a == sample ? first : sample;
                    String delta;
                    if (a.total != b.total) delta = "总运存不同，仅列出读数";
                    else if (a.at == b.at) delta = "时间相同，仅列出读数";
                    else if (a.available == b.available) delta = "两次可用运存相同";
                    else
                      delta =
                          (a.available < b.available ? "整机可用增加 " : "整机可用减少 ")
                              + EverydayMemory.size(Math.abs(a.available - b.available));
                    openDialog =
                        new AlertDialog.Builder(this)
                            .setTitle(delta)
                            .setMessage(
                                precise(a)
                                    + "\n\n"
                                    + precise(b)
                                    + "\n\n两次读数会受系统和其他应用影响，差值不能当作清理释放量。")
                            .setNegativeButton("重新选择", (v, w) -> records())
                            .setPositiveButton("完成", null)
                            .show();
                  }
                })
            .setPositiveButton("关闭", null)
            .show();
  }

  private String precise(MemoryJournal.Sample sample) {
    return new SimpleDateFormat("M月d日 HH:mm:ss.SSS", Locale.CHINA).format(new Date(sample.at))
        + "\n可用  "
        + EverydayMemory.size(sample.available)
        + "  ·  "
        + String.format(Locale.CHINA, "%,.2f MiB", sample.available / 1048576d)
        + (sample.low ? " · 系统提示偏低" : "");
  }

  /** Only format visible rows, including when many foreground readings have accumulated. */
  private final class SampleRows extends android.widget.BaseAdapter {
    final MemoryJournal.Review review;
    final SimpleDateFormat time = new SimpleDateFormat("M/d HH:mm:ss.SSS", Locale.CHINA);

    final MemoryJournal.Sample exclude;

    SampleRows(MemoryJournal.Review review, MemoryJournal.Sample exclude) {
      this.exclude = exclude;
      this.review = review;
    }

    public int getCount() {
      return review.samples.size();
    }

    public MemoryJournal.Sample getItem(int i) {
      return review.samples.get(getCount() - 1 - i);
    }

    public long getItemId(int i) {
      return i;
    }

    public boolean isEnabled(int i) {
      return getItem(i) != exclude;
    }

    public boolean areAllItemsEnabled() {
      return exclude == null;
    }

    public View getView(int i, View recycled, android.view.ViewGroup parent) {
      TextView row = (TextView) recycled;
      if (row == null) {
        row = ui.text("", 15, ui.ink, false);
        ui.pad(row, 22, 14, 22, 14);
        row.setFontFeatureSettings("tnum");
      }
      MemoryJournal.Sample s = getItem(i);
      row.setMinHeight(ui.dp(50));
      row.setTextColor(s == exclude ? ui.quiet : ui.ink);
      row.setText(
          time.format(new Date(s.at))
              + "   "
              + EverydayMemory.size(s.available)
              + (s.low ? " · 偏低" : "")
              + (s == exclude ? " · 已选" : ""));
      return row;
    }
  }

  /** Daily groups keep missing days empty and preserve each individual observed value. */
  private final class Plot extends View {
    private final int slop;
    private float startX, startY;
    private boolean sliding;
    private int focusDay = -1;
    private final String[] daily = new String[MemoryReview.DAYS];
    final EverydayStyle ui;
    final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    final String[] days = new String[MemoryReview.DAYS];
    final String[] labels = {"100%", "50%", "0%"};
    final int[] seen = new int[MemoryReview.DAYS];
    MemoryJournal.Review data;

    Plot(EverydayStyle ui) {
      super(ui.context);
      this.ui = ui;
      slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
      setFocusable(true);
      setOnClickListener(
          v -> {
            if (data == null || !data.current()) return;
            String[] labels = new String[days.length + 1];
            labels[0] = "近 7 天";
            for (int i = 0; i < days.length; i++) labels[i + 1] = description(i);
            openDialog =
                new AlertDialog.Builder(getContext())
                    .setTitle("按天查看")
                    .setItems(labels, (d, index) -> focus(index - 1))
                    .setNegativeButton("取消", null)
                    .show();
          });
      pen.setTextSize(ui.dp(12));
      pen.setStrokeWidth(Math.max(1, ui.dp(.5f)));
    }

    void show(MemoryJournal.Review review) {
      data = review;
      SimpleDateFormat day = new SimpleDateFormat("d", Locale.CHINA);
      for (int i = 0; i < days.length; i++) {
        days[i] = i + 1 == days.length ? "今" : day.format(new Date(data.window.starts[i]));
      }
      java.util.Arrays.fill(daily, null);
      int dayIndex = data.window.index(focusedDate);
      focus(dayIndex >= 0 && focusedDate == data.window.starts[dayIndex] ? dayIndex : -1);
    }

    private String description(int d) {
      if (daily[d] != null) return daily[d];
      MemoryReview.Day profile = data.days[d];
      String label = dateLabel.format(new Date(data.window.starts[d]));
      return daily[d] =
          label
              + (profile.count == 0
                  ? " · 没有保留的读数"
                  : " · "
                      + profile.count
                      + " 条 · 偏低 "
                      + profile.lows
                      + " 次\n"
                      + (profile.count == 1
                          ? "可用 " + EverydayMemory.size(profile.min)
                          : "最低 "
                              + EverydayMemory.size(profile.min)
                              + "  ·  最高 "
                              + EverydayMemory.size(profile.max)));
    }

    private void focus(int day) {
      if (data == null || !data.current()) return;
      focusDay = day;
      focusedDate = day < 0 ? -1 : data.window.starts[day];
      String summary =
          day < 0
              ? (MemoryJournal.automatic() ? "" : "自动记录已关闭。")
                  + "轻点或横滑查看每天的读数，再点当天返回。方块表示系统提示偏低，空白处没有记录。"
              : description(day);
      EverydayStyle.set(dayInfo, summary);
      setContentDescription(
          day < 0 ? "近 7 天整机可用运存占比，共 " + data.samples.size() + " 条。按天查看。" : "整机可用运存，" + summary);
      invalidate();
    }

    private int adjacent(boolean next) {
      if (focusDay < 0) return next ? 0 : days.length - 1;
      return focusDay + (next ? 1 : -1);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
      super.onInitializeAccessibilityNodeInfo(info);
      if (data == null || !data.current()) return;
      if (adjacent(false) >= 0)
        info.addAction(new AccessibilityAction(R.id.trend_previous, focusDay < 0 ? "查看今天" : "前一天"));
      if (adjacent(true) < days.length)
        info.addAction(new AccessibilityAction(R.id.trend_next, focusDay < 0 ? "查看第一天" : "后一天"));
      if (focusDay >= 0) info.addAction(new AccessibilityAction(R.id.trend_overview, "返回近 7 天"));
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
      if (action != R.id.trend_previous
          && action != R.id.trend_next
          && action != R.id.trend_overview) return super.performAccessibilityAction(action, args);
      if (data == null || !data.current()) return false;
      if (action == R.id.trend_overview) {
        if (focusDay < 0) return false;
        focus(-1);
      } else {
        int target = adjacent(action == R.id.trend_next);
        if (target < 0 || target >= days.length) return false;
        focus(target);
      }
      return true;
    }

    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
      if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
        focus(
            focusDay < 0
                ? days.length - 1
                : Math.max(
                    0,
                    Math.min(
                        days.length - 1, focusDay + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1))));
        return true;
      }
      return super.onKeyDown(key, e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      if (data == null || !data.current()) return false;
      float x = e.getX(), y = e.getY();
      float left = pen.measureText(labels[0]) + ui.dp(7);
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          startX = x;
          startY = y;
          sliding = false;
          return true;
        case MotionEvent.ACTION_MOVE:
          if (!sliding
              && Math.abs(x - startX) > slop
              && Math.abs(x - startX) > Math.abs(y - startY)) {
            sliding = true;
            getParent().requestDisallowInterceptTouchEvent(true);
          }
          if (sliding) {
            int column =
                MemoryReview.column(Math.max(left, Math.min(x, getWidth())), left, getWidth());
            if (column != focusDay) focus(column);
          }
          return true;
        case MotionEvent.ACTION_UP:
          if (!sliding && Math.abs(y - startY) <= slop) {
            int col = MemoryReview.column(x, left, getWidth());
            if (col >= 0) focus(col == focusDay ? -1 : col);
            else performClick();
          }
          sliding = false;
          return true;
        case MotionEvent.ACTION_CANCEL:
          sliding = false;
          return true;
        default:
          return true;
      }
    }

    protected void onDraw(Canvas canvas) {
      if (data == null) return;
      float left = pen.measureText(labels[0]) + ui.dp(7);
      float step = (getWidth() - left) / days.length;
      if (step <= 0) return;
      float y0 = ui.dp(8), y1 = getHeight() - ui.dp(25);
      if (focusDay >= 0) {
        pen.setColor(ui.tint);
        float x = left + focusDay * step;
        canvas.drawRoundRect(x, 0, x + step, getHeight(), ui.dp(8), ui.dp(8), pen);
      }
      pen.setTextAlign(Paint.Align.LEFT);
      for (int i = 0; i < labels.length; i++) {
        float y = y0 + i * .5f * (y1 - y0);
        pen.setColor(ui.line);
        canvas.drawLine(left, y, getWidth(), y, pen);
        pen.setColor(ui.quiet);
        canvas.drawText(labels[i], 0, y + ui.dp(4), pen);
      }
      pen.setTextAlign(Paint.Align.CENTER);
      for (int i = 0; i < days.length; i++) {
        seen[i] = 0;
        pen.setColor(i + 1 == days.length ? ui.accent : ui.quiet);
        canvas.drawText(days[i], left + (i + .5f) * step, getHeight() - ui.dp(4), pen);
      }
      float radius = Math.min(ui.dp(3), step / 8);
      for (int i = 0; i < data.samples.size(); i++) {
        MemoryJournal.Sample s = data.samples.get(i);
        int d = data.window.index(s.at);
        if (d < 0) continue;
        int count = data.plotted[d];
        float offset = (.5f + seen[d]++) / Math.max(count, 1);
        float x = left + (d + .15f + .7f * offset) * step;
        float y = y1 - (y1 - y0) * ((float) s.available / s.total);
        pen.setColor(s.low ? ui.ink : ui.accent);
        if (s.low) canvas.drawRect(x - radius, y - radius, x + radius, y + radius, pen);
        else canvas.drawCircle(x, y, radius, pen);
      }
    }
  }
}
