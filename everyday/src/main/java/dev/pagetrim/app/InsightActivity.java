package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.rootleaf.ui.SlidingSelection;
import io.github.rootleaf.ui.UiMotion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class InsightActivity extends Activity {
  static void open(Context c) {
    open(c, "auto");
  }

  static void open(Context c, String mode) {
    Intent intent = new Intent(c, InsightActivity.class).putExtra("mode", mode);
    if (!(c instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    c.startActivity(intent);
  }

  static String recommend(Context c) {
    return InsightHistory.recommendation(c);
  }

  private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
  private static final String[] LABELS = {"占用变化", "闲置大应用", "缓存回涨"};
  private final Rows adapter = new Rows();
  private final Button[] tabs = new Button[LABELS.length];
  private SlidingSelection selector;
  private AppSearch search;
  private EverydayStyle ui;
  private TextView status, explanation;
  private Button access;
  private ListView list;
  private boolean permissions, active, loading;
  private int mode, generation, first, offset;
  private Future<?> request;
  private InsightHistory report;
  private List<InsightHistory.Row> rows = Collections.emptyList();

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ui = new EverydayStyle(this);
    String entry = getIntent().getStringExtra("mode");
    permissions = "grants".equals(entry);
    if ("auto".equals(entry)) entry = InsightHistory.prefs(this).getString("tipMode", "idle");
    mode = "idle".equals(entry) ? 1 : "cache".equals(entry) ? 2 : 0;
    if (saved != null) {
      mode = saved.getInt("mode", mode);
      first = saved.getInt("first");
      offset = saved.getInt("offset");
    }
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(ui.page);
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    list = new ListView(this);
    list.setDivider(null);
    list.setClipToPadding(false);
    list.setVerticalScrollBarEnabled(false);
    ui.pad(list, 16, 8, 16, 20);
    LinearLayout header = ui.column();
    LinearLayout nav = new LinearLayout(this);
    nav.setGravity(Gravity.CENTER_VERTICAL);
    nav.addView(button("‹ 返回", this::finish));
    nav.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    nav.addView(button("记录", this::manage));
    nav.addView(
        button(
            "复查",
            () -> {
              if (!loading) load();
            }));
    header.addView(nav);
    TextView title = ui.text(permissions ? "权限复查" : "空间变化榜", 30, ui.ink, true);
    ui.heading(title);
    header.addView(title, ui.block(9));
    if (!permissions) {
      selector = new SlidingSelection(this, ui.surface, 12, ColorStateList.valueOf(0x337CAA8D));
      selector.setBackground(ui.shape(ui.tint, 15));
      ui.pad(selector, 3, 3, 3, 3);
      for (int i = 0; i < LABELS.length; i++) {
        int next = i;
        tabs[i] = button(LABELS[i], () -> switchMode(next));
        tabs[i].setTextSize(14);
        ui.pad(tabs[i], 1, 6, 1, 6);
        selector.addOption(tabs[i]);
      }
      header.addView(selector, ui.block(16));
    }
    explanation = ui.text("", 14, ui.quiet, false);
    header.addView(explanation, ui.block(12));
    access = button("开启使用情况访问权限", this::usageSettings);
    access.setBackground(ui.touch(ui.tint, 14));
    access.setVisibility(View.GONE);
    header.addView(access, ui.block(10));
    if (!permissions) {
      Button guide = button("聊天与视频整理指南  ›", this::guide);
      guide.setBackground(ui.touch(ui.surface, 14));
      header.addView(guide, ui.block(6));
    }
    search = new AppSearch(ui, list, header, saved, this::present);
    status = ui.text("", 15, ui.ink, true);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    header.addView(status, ui.block(14));
    ui.pad(header, 0, 0, 0, 10);
    list.addHeaderView(header, null, false);
    list.setAdapter(adapter);
    list.setOnItemClickListener(
        (a, v, position, id) -> {
          int i = position - list.getHeaderViewsCount();
          if (!loading && search.ready() && i >= 0 && i < rows.size() && v.getTag() == rows.get(i))
            details(rows.get(i));
        });
    int width = getResources().getConfiguration().screenWidthDp > 600 ? ui.dp(600) : -1;
    root.addView(list, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
    setContentView(root);
    if (saved == null && "guide".equals(entry)) guide();
  }

  private Button button(String text, Runnable click) {
    Button b = new Button(this);
    b.setText(text);
    b.setTextSize(16);
    b.setAllCaps(false);
    b.setTextColor(ui.accent);
    b.setBackground(ui.touch(ui.page, 13));
    b.setStateListAnimator(null);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setMinHeight(ui.dp(48));
    b.setMinimumHeight(ui.dp(48));
    ui.pad(b, 10, 4, 10, 4);
    b.setOnClickListener(v -> click.run());
    return b;
  }

  @Override
  protected void onResume() {
    super.onResume();
    active = true;
    EverydayRefresh.foreground(this);
    load();
  }

  private boolean usageRevoked(InsightHistory data) {
    if (data == null || !data.usage) return false;
    try {
      return !StorageRanking.hasUsageAccess(this);
    } catch (RuntimeException unavailable) {
      return true;
    }
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (active && hasFocus && !loading && usageRevoked(report)) load();
  }

  private void rememberPosition() {
    if (report != null && list.getChildCount() > 0) {
      first = list.getFirstVisiblePosition();
      offset = list.getChildAt(0).getTop() - list.getPaddingTop();
    }
  }

  @Override
  protected void onPause() {
    rememberPosition();
    search.pause();
    active = false;
    generation++;
    if (request != null) request.cancel(true);
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    rememberPosition();
    search.save(out);
    out.putInt("mode", mode);
    out.putInt("first", first);
    out.putInt("offset", offset);
  }

  private void load() {
    if (!active) return;
    rememberPosition();
    if (request != null) request.cancel(true);
    int ticket = ++generation;
    loading = true;
    report = null;
    present();
    Context c = getApplicationContext();
    boolean grants = permissions;
    request =
        WORK.submit(
            () -> {
              InsightHistory data = null;
              String error = null;
              try {
                data = grants ? InsightHistory.permissions(c) : InsightHistory.sizes(c);
              } catch (SecurityException unavailable) {
                error = "系统访问权限有变化，请检查设置后复查。";
              } catch (RuntimeException | org.json.JSONException unavailable) {
                error = "暂时读不到完整记录，请稍后复查。";
              }
              InsightHistory result = data;
              String warning = error;
              runOnUiThread(
                  () -> {
                    if (!active || ticket != generation) return;
                    loading = false;
                    if (usageRevoked(result)) {
                      report = null;
                      present();
                      status.setText("使用情况访问权限已关闭，请重新复查。");
                      return;
                    }
                    report = result;
                    present();
                    if (warning != null) status.setText(warning);
                    if (report != null && (first > 0 || offset < 0)) {
                      list.setSelectionFromTop(Math.min(first, rows.size()), offset);
                      first = offset = 0;
                    }
                  });
            });
  }

  private void switchMode(int next) {
    if (next == mode) return;
    int direction = next - mode;
    mode = next;
    first = offset = 0;
    present();
    list.setSelection(0);
    if (list.getChildCount() > 1) {
      for (int i = 1; i < list.getChildCount(); i++) UiMotion.enter(list.getChildAt(i), direction);
    }
  }

  private void present() {
    if (!permissions) {
      selector.select(mode);
      for (int i = 0; i < tabs.length; i++) tabs[i].setTextColor(i == mode ? ui.accent : ui.quiet);
    }
    boolean usage = report != null && report.usage;
    boolean supported = permissions || Build.VERSION.SDK_INT >= 26;
    access.setVisibility(!loading && !usage && supported ? View.VISIBLE : View.GONE);
    String hint =
        permissions
            ? "复查近 24 小时发现的新增授权。开启使用情况访问权限后，也会列出 30 天未用但仍有授权的应用。授权不代表实际调用。"
            : mode == 0
                ? "对比本机记录的应用本体、其他数据和缓存。首次只记录占用。已保留的应用不参与建议。"
                : mode == 1
                    ? "上次使用距今至少 30 天、占用至少 100 MiB。已保留或使用时间未知的应用会跳过。"
                    : "从这里打开应用或设置，返回时若测到缓存减少，之后可复查 30 天内的回涨。";
    if (!permissions && !usage && !loading && supported) hint += " 需要使用情况访问权限才能读取各应用占用。";
    EverydayStyle.set(explanation, hint);
    search.show(report != null && (usage || permissions));
    rows =
        report == null
            ? Collections.emptyList()
            : permissions
                ? report.grants
                : mode == 0 ? report.growth : mode == 1 ? report.idle : report.cache;
    if (search.filtering() && !rows.isEmpty()) {
      List<InsightHistory.Row> matches = new ArrayList<>();
      for (InsightHistory.Row row : rows) if (search.matches(row.app.searchable)) matches.add(row);
      rows = matches;
    }
    String summary;
    if (!supported) summary = "逐应用占用统计需要 Android 8.0 或更高版本。";
    else if (loading) summary = permissions ? "正在比对授权…" : "正在核对应用占用…";
    else if (report == null || (!usage && !permissions)) summary = "授权后返回即可查看。";
    else {
      if (report.scanned == 0) summary = "暂无可读取的应用。";
      else if (!rows.isEmpty()) summary = (permissions ? "建议复查 " : "当前列表 ") + rows.size() + " 个应用";
      else if (search.filtering()) summary = "当前筛选下没有匹配的应用。";
      else if (permissions) summary = report.compared == 0 ? "已建立授权记录，下次复查可对比。" : "暂无需要复查的授权。";
      else summary = mode == 1 ? "暂无符合条件的闲置大应用。" : mode == 2 ? "还没有观察到缓存下降。" : "暂无需要复查的应用。";
      if (report.missing > 0) summary += " · 跳过 " + report.missing + " 个读数不全的应用";
      if (report.truncated) summary += " · 仅分析前 " + InsightPolicy.LIMIT + " 个";
      if (!report.saved) summary += "\n本次记录未能保存。";
    }
    EverydayStyle.set(status, summary);
    adapter.notifyDataSetChanged();
  }

  private void usageSettings() {
    try {
      StorageRanking.openUsageAccessSettings(this);
    } catch (RuntimeException unavailable) {
      toast("请在系统设置中查找使用情况访问权限。");
    }
  }

  private void manage() {
    new AlertDialog.Builder(this)
        .setTitle("本机记录")
        .setMessage("只在打开相关页面时对比，记录最多 512 个应用，超过 30 天的旧读数不再参与比较。可清空占用、缓存与授权对比记录，保留偏好不变。")
        .setPositiveButton("清空记录", (dialog, which) -> clear())
        .setNeutralButton("使用情况访问权限", (dialog, which) -> usageSettings())
        .setNegativeButton("取消", null)
        .show();
  }

  /** Same executor as the scans, so an earlier scan cannot resurrect cleared history. */
  static void clearHistory(Context context, Consumer<Boolean> done) {
    Context app = context.getApplicationContext();
    WORK.execute(
        () -> {
          boolean saved;
          try {
            saved = InsightHistory.prefs(app).edit().clear().commit();
          } catch (RuntimeException unavailable) {
            saved = false;
          }
          boolean success = saved;
          new Handler(Looper.getMainLooper()).post(() -> done.accept(success));
        });
  }

  private void clear() {
    generation++;
    if (request != null) request.cancel(true);
    clearHistory(
        this,
        cleared -> {
          if (!active) return;
          toast(cleared ? "已清空本机对比记录。" : "未能清空，请重试。");
          if (cleared) finish();
          else load();
        });
  }

  private void details(InsightHistory.Row row) {
    String note = permissions ? "可在应用信息中调整权限。" : "总占用包含应用及个人数据。请仔细区分「清除缓存」和「清除数据」。";
    if (!permissions && row.idle && Build.VERSION.SDK_INT >= 35)
      note += "\n\n若应用信息中有「归档」，可保留数据并移除应用本体。恢复时需应用商店仍提供该应用。";
    AlertDialog.Builder d =
        new AlertDialog.Builder(this)
            .setTitle(row.app.label)
            .setMessage(row.detail + "\n\n" + note + "\n" + row.app.pkg)
            .setPositiveButton(
                permissions ? "调整权限" : "系统应用信息", (dialog, which) -> launch(row, false))
            .setNegativeButton("关闭", null);
    if (!permissions) {
      d.setNeutralButton(
          "保留此应用",
          (dialog, which) -> {
            try {
              OrganizerApps.keep(this, row.app, true);
              toast("已保留，可在闲置应用里取消。");
            } catch (RuntimeException changed) {
              toast("应用已变化，请复查。");
            }
            load();
          });
    }
    d.show();
  }

  private void launch(InsightHistory.Row row, boolean app) {
    try {
      if (!row.app.current(this)) throw new IllegalStateException();
      Intent intent;
      if (app) {
        intent = getPackageManager().getLaunchIntentForPackage(row.app.pkg);
        if (intent == null) throw new IllegalStateException();
      } else {
        intent =
            new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", row.app.pkg, null));
        if (!StorageController.systemPage(this, intent)) throw new IllegalStateException();
      }
      startActivity(intent);
      if (!permissions)
        InsightHistory.prefs(this)
            .edit()
            .putString("visitKey", row.app.key)
            .putLong("visitAt", System.currentTimeMillis())
            .apply();
    } catch (RuntimeException missing) {
      toast("应用或入口已变化，可在系统设置中查看。");
    }
  }

  private void guide() {
    String[] names = {"微信", "QQ", "腾讯视频", "其他视频应用"};
    String[] paths = {
      "我 → 设置 → 通用 → 存储空间",
      "头像 → 设置 → 通用 → 存储空间",
      "我的 → 设置 → 清除缓存。下载的剧集可在「离线缓存」中管理。",
      "在应用的下载或离线缓存页，逐集检查已看完的视频。"
    };
    String[] packages = {"com.tencent.mm", "com.tencent.mobileqq", "com.tencent.qqlive", ""};
    new AlertDialog.Builder(this)
        .setTitle("聊天与视频整理指南")
        .setItems(
            names,
            (d, index) -> {
              InsightHistory.Row found = null;
              if (report != null)
                for (InsightHistory.Row row : report.growth)
                  if (row.app.pkg.equals(packages[index])) found = row;
              InsightHistory.Row target = found;
              String body =
                  paths[index]
                      + "\n\n"
                      + (index < 2 ? "建议先检查缓存。聊天文件或消息删除后可能无法恢复，请先备份重要内容。" : "删除离线视频后可能需要重新下载。")
                      + "\n\n不同版本的入口可能有变化。返回落叶后可复查占用。";
              if (target != null) body += "\n\n" + target.summary;
              AlertDialog.Builder details =
                  new AlertDialog.Builder(this)
                      .setTitle(names[index])
                      .setMessage(body)
                      .setNegativeButton("知道了", null);
              if (target != null)
                details.setPositiveButton("打开应用", (dialog, which) -> launch(target, true));
              details.show();
            })
        .setNegativeButton("关闭", null)
        .show();
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return rows.size();
    }

    @Override
    public InsightHistory.Row getItem(int i) {
      return rows.get(i);
    }

    @Override
    public long getItemId(int i) {
      return i;
    }

    @Override
    public View getView(int i, View recycled, ViewGroup parent) {
      Cell cell = recycled == null ? new Cell() : (Cell) recycled;
      InsightHistory.Row row = getItem(i);
      cell.setTag(row);
      cell.title.setText(row.app.label);
      cell.detail.setText(search.detail(row.app.pkg, row.summary));
      return cell;
    }
  }

  private final class Cell extends LinearLayout {
    final TextView title, detail;

    Cell() {
      super(InsightActivity.this);
      setOrientation(VERTICAL);
      ui.pad(this, 0, 0, 0, 6);
      LinearLayout card = ui.column();
      card.setBackground(ui.touch(ui.surface, 16));
      ui.pad(card, 16, 13, 16, 13);
      title = ui.text("", 17, ui.ink, true);
      detail = ui.text("", 14, ui.quiet, false);
      card.addView(title);
      card.addView(detail, ui.block(5));
      addView(card);
    }
  }
}
