package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import dev.pagetrim.app.NotificationStats.Report;
import dev.pagetrim.app.NotificationStats.Row;
import io.github.rootleaf.ui.SlidingSelection;
import io.github.rootleaf.ui.UiMotion;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Opt-in aggregate counts are independent from the notification review and its selections. */
public final class NotificationStatsActivity extends Activity {
  private EverydayStyle ui;
  private ListView list;
  private static final String[] PERIODS = {"近 7 天", "今天", "昨天"};
  private SlidingSelection tabs, periods;
  private LinearLayout header;
  private int period;
  private boolean retried;
  private AlertDialog confirm;
  private TextView retryRead, toggle, access, coverage, total, hint, result;
  private AppSearch search;
  private final List<Row> visible = new ArrayList<>();
  private int first, offset;
  private boolean restore;
  private final Rows rows = new Rows();
  private Report report;
  private boolean active, pending, channels;
  private int generation;
  private final Runnable onChange =
      () -> {
        if (!active || pending) return;
        if (OrganizerNotifications.listener() == null) refresh();
        else search.whileIdle(this::refresh);
      };

  private final Runnable midnight = () -> onChange.run();

  static void open(Context c) {
    c.startActivity(new Intent(c, NotificationStatsActivity.class));
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ui = new EverydayStyle(this);
    channels = saved != null && saved.getBoolean("channels");
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(ui.page);
    list = new ListView(this);
    if (saved != null) {
      period = saved.getInt("period");
      if (period < 0 || period >= PERIODS.length) period = 0;
      first = saved.getInt("first");
      offset = saved.getInt("offset");
      restore = true;
    }
    list.setDivider(null);
    list.setClipToPadding(false);
    ui.pad(list, 20, 8, 20, 20);
    int width = getResources().getConfiguration().screenWidthDp > 600 ? ui.dp(600) : -1;
    root.addView(list, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
    header = ui.column();
    TextView back = button("‹  应用整理", ui.page, this::finish);
    back.setGravity(Gravity.CENTER_VERTICAL);
    back.setContentDescription("返回应用整理");
    header.addView(back);
    TextView title = ui.text("通知排行", 31, ui.ink, true);
    ui.heading(title);
    header.addView(title, ui.block(8));
    total = ui.text("正在读取…", 20, ui.ink, true);
    header.addView(total, ui.block(16));
    coverage = ui.text("", 14, ui.quiet, false);
    header.addView(coverage, ui.block(6));
    retryRead =
        button(
            "重试统计",
            ui.tint,
            () -> {
              if (active && !pending) load(null, true);
            });
    retryRead.setVisibility(View.GONE);
    header.addView(retryRead, ui.block(8));
    hint = ui.text("", 14, ui.quiet, false);
    header.addView(hint, ui.block(5));
    access = button("允许通知访问", ui.tint, this::settings);
    access.setVisibility(View.GONE);
    header.addView(access, ui.block(12));
    toggle =
        button(
            "",
            ui.surface,
            () -> {
              if (report == null || pending) return;
              if (report.enabled || report.error) confirmStop();
              else load(true);
            });
    toggle.setVisibility(View.GONE);
    header.addView(toggle, ui.block(10));
    search = new AppSearch(ui, list, header, saved, this::applySearch);
    search.show(false);
    result = ui.text("", 14, ui.quiet, true);
    result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    result.setVisibility(View.GONE);
    header.addView(result, ui.block(8));
    ui.pad(header, 0, 0, 0, 12);
    list.addHeaderView(header, null, false);
    list.setAdapter(rows);
    list.setOnItemClickListener(
        (parent, view, position, id) -> {
          int index = position - list.getHeaderViewsCount();
          if (!pending
              && search.ready()
              && report != null
              && report.allowed
              && report.period == period
              && report.byChannel == channels
              && index >= 0
              && index < rows.getCount()
              && view.getTag() == rows.getItem(index)) settings(rows.getItem(index));
        });
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (view, insets) -> {
            android.graphics.Insets edge =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            view.setPadding(edge.left, edge.top, edge.right, edge.bottom);
            return insets;
          });
    setContentView(root);
  }

  private void confirmStop() {
    if (confirm != null || !active) return;
    confirm =
        new AlertDialog.Builder(this)
            .setTitle("停用并清空统计？")
            .setMessage("本机保存的通知排行会被删除，无法恢复。通知栏里的消息会保留，系统授权也不会改变。")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "确认清空",
                (dialog, which) -> {
                  if (active && !pending) load(false);
                })
            .setOnDismissListener(d -> confirm = null)
            .show();
  }

  private void showChannels(boolean show) {
    if (show && tabs == null) {
      tabs = new SlidingSelection(this, ui.surface, 12, ColorStateList.valueOf(0x337CAA8D));
      tabs.setBackground(ui.shape(ui.tint, 15));
      ui.pad(tabs, 3, 3, 3, 3);
      for (int i = 0; i < 2; i++) {
        boolean byChannel = i == 1;
        TextView tab =
            button(
                byChannel ? "按类别" : "按应用",
                ui.tint,
                () -> {
                  if (pending || channels == byChannel) return;
                  channels = byChannel;
                  tabs.select(channels ? 1 : 0);
                  load(null);
                });
        tabs.addOption(tab);
      }
      header.addView(tabs, header.indexOfChild(search), ui.block(16));
    }
    if (tabs != null) {
      tabs.setVisibility(show ? View.VISIBLE : View.GONE);
      if (show) tabs.select(channels ? 1 : 0);
    }
  }

  private void showPeriods(boolean show) {
    if (show && periods == null) {
      periods = new SlidingSelection(this, ui.surface, 12, ColorStateList.valueOf(0x337CAA8D));
      periods.setBackground(ui.shape(ui.tint, 15));
      ui.pad(periods, 3, 3, 3, 3);
      for (int i = 0; i < PERIODS.length; i++) {
        int target = i;
        periods.addOption(
            button(
                PERIODS[i],
                ui.tint,
                () -> {
                  if (pending || period == target || !active) return;
                  period = target;
                  periods.select(target);
                  load(null);
                }));
      }
      header.addView(periods, header.indexOfChild(total), ui.block(14));
    }
    if (periods != null) {
      periods.setVisibility(show ? View.VISIBLE : View.GONE);
      if (show) periods.select(period);
    }
  }

  @Override
  protected void onDestroy() {
    if (confirm != null) confirm.dismiss();
    super.onDestroy();
  }

  private TextView button(String title, int fill, Runnable action) {
    TextView b = ui.text(title, 16, ui.accent, true);
    b.setGravity(Gravity.CENTER);
    b.setBackground(ui.touch(fill, 14));
    b.setMinHeight(ui.dp(48));
    b.setFocusable(true);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void refresh() {
    if (!active || pending) return;
    hideIfRevoked();
    load(null);
  }

  private boolean allowed() {
    try {
      return OrganizerNotifications.allowed(this);
    } catch (RuntimeException denied) {
      return false;
    }
  }

  private void hideIfRevoked() {
    if (report == null || !report.enabled || !report.allowed || allowed()) return;
    report.allowed = false;
    report.rows.clear();
    report.total = 0;
    search.show(false);
    showPeriods(false);
    showChannels(false);
    EverydayStyle.set(total, "通知访问权限已关闭");
    EverydayStyle.set(coverage, coverage(report));
    EverydayStyle.set(hint, "重新授权后可以继续记录，也可选择停用并清空。");
    EverydayStyle.set(access, "允许通知访问");
    applySearch();
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (active && focused) hideIfRevoked();
  }

  private void applySearch() {
    visible.clear();
    long count = 0;
    if (report != null && report.enabled && report.allowed) {
      for (Row row : report.rows)
        if (search.matches(row.searchable)) {
          visible.add(row);
          count += row.count;
        }
    }
    boolean filtering = search.filtering();
    result.setVisibility(
        report != null && report.enabled && report.allowed && (filtering || visible.isEmpty())
            ? View.VISIBLE
            : View.GONE);
    String empty = report != null && report.connected ? "正在等待新通知。" : "暂无可查看的记录。";
    if (report != null && report.period == NotificationStatsHistory.YESTERDAY)
      empty = report.covered ? "昨天没有记录到新通知。" : "开启统计后，从明天起可以回看前一天。";
    EverydayStyle.set(
        result,
        visible.isEmpty()
            ? filtering ? "当前筛选下没有匹配的来源。" : empty
            : "匹配 " + visible.size() + " 个来源，合计 " + count + " 条");
    rows.notifyDataSetChanged();
  }

  private void load(Boolean enabled) {
    load(enabled, false);
  }

  private void load(Boolean enabled, boolean retry) {
    int seen = ++generation;
    if (retry) {
      pending = true;
      retryRead.setEnabled(false);
      toggle.setEnabled(false);
    } else if (enabled != null) {
      pending = true;
      toggle.setEnabled(false);
      EverydayStyle.set(toggle, enabled ? "正在开启…" : "正在清空…");
    }
    boolean byChannel = channels;
    NotificationStats.load(
        this,
        enabled,
        byChannel,
        period,
        retry,
        next -> {
          if (!active || seen != generation) return;
          pending = false;
          toggle.setEnabled(true);
          retryRead.setEnabled(true);
          retryRead.setVisibility(
              next.error && (next.enabled || next.unreadable) ? View.VISIBLE : View.GONE);
          boolean transition = report == null || next.enabled != report.enabled;
          report = next;
          if (next.allowed && !allowed()) {
            next.allowed = false;
            next.rows.clear();
            next.total = 0;
          }
          list.removeCallbacks(midnight);
          if (next.enabled) {
            java.util.Calendar tomorrow = java.util.Calendar.getInstance();
            tomorrow.add(java.util.Calendar.DAY_OF_MONTH, 1);
            tomorrow.set(java.util.Calendar.HOUR_OF_DAY, 0);
            tomorrow.set(java.util.Calendar.MINUTE, 0);
            tomorrow.set(java.util.Calendar.SECOND, 0);
            list.postDelayed(
                midnight, Math.max(1000, tomorrow.getTimeInMillis() - System.currentTimeMillis()));
          }
          showPeriods(next.enabled && next.allowed);
          EverydayStyle.set(
              total,
              next.unreadable
                  ? "暂时无法读取通知统计"
                  : !next.enabled
                      ? "了解哪些应用经常发通知"
                      : !next.allowed
                          ? "通知访问权限已关闭"
                          : !next.covered
                              ? "昨天尚未开启统计"
                              : PERIODS[next.period] + " · 新通知 " + next.total + " 条");
          if (!next.enabled || !next.allowed || next.connected) retried = false;
          EverydayStyle.set(coverage, coverage(next));
          EverydayStyle.set(
              hint,
              next.enabled && !next.allowed
                  ? "重新授权后可以继续记录，也可选择停用并清空。"
                  : next.enabled
                      ? "同一通知更新时不重复计数，跳过分组摘要。点来源可调整系统通知设置。"
                      : "授权后仍需手动开启。仅在本机按天保存应用包名、类别 ID 和数量。每次读取或计数时保留最近 7 个自然日。不保存标题、正文和通知标识。");
          access.setVisibility(View.VISIBLE);
          EverydayStyle.set(
              access,
              !next.allowed
                  ? "允许通知访问"
                  : next.enabled && !next.connected
                      ? (retried ? "前往通知使用权设置" : "重新连接通知服务")
                      : "管理通知使用权");
          toggle.setVisibility(
              next.allowed || next.enabled || next.error ? View.VISIBLE : View.GONE);
          EverydayStyle.set(toggle, next.enabled || next.error ? "停用并清空统计" : "从现在开始统计");
          showChannels(next.enabled && next.allowed && Build.VERSION.SDK_INT >= 26);
          search.withChannel(next.byChannel);
          search.show(next.enabled && next.allowed);
          applySearch();
          if (restore) {
            list.setSelectionFromTop(Math.min(first, visible.size()), offset);
            restore = false;
          }
          if (transition) UiMotion.enter(list, 0);
        });
  }

  private String coverage(Report result) {
    if (result.unreadable) return "已暂停计数，原记录会保留。可重试读取，确认不再需要后再清空。";
    if (result.error) return "部分统计未能读取或保存，请重试。";
    if (!result.enabled) return "默认关闭。开启前已有的通知不计入排行，停用后会清空记录。";
    DateFormat fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    String label =
        result.partial ? "从 " + fmt.format(new Date(result.started)) + " 开始统计" : "包括今天在内的 7 个自然日";
    if (result.period != NotificationStatsHistory.WEEK && !result.partial)
      label = result.period == NotificationStatsHistory.TODAY ? "今天零点起的记录" : "昨天全天的记录";
    if (!result.allowed) return "已隐藏本机历史记录，关闭权限期间不会统计新通知。";
    if (!result.connected)
      return label + (retried ? "。服务仍未连接，请在系统设置中关闭再开启落叶的通知使用权。" : "。服务暂未连接，可能缺少数据。");
    if (result.overflow) return label + "。超过统计上限，部分数据缺失。";
    if (result.gap > 0) label += "。最近可能漏记的时间为 " + fmt.format(new Date(result.gap));
    return label + "。";
  }

  private boolean system(Intent intent) {
    try {
      if (!StorageController.systemPage(this, intent)) return false;
      startActivity(intent);
      return true;
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  private void settings() {
    if (report != null && report.allowed && report.enabled && !report.connected && !retried) {
      retried = true;
      reconnect();
      list.postDelayed(onChange, 900);
      return;
    }
    if (Build.VERSION.SDK_INT >= 30
        && system(
            new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    OrganizerNotifications.component(this).flattenToString()))) return;
    if (!system(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
      Toast.makeText(this, "请在系统设置中搜索「通知使用权」。", Toast.LENGTH_LONG).show();
  }

  private void settings(Row row) {
    String pkg = row.source.pkg;
    if (Build.VERSION.SDK_INT >= 26) {
      if (!row.source.channel.isEmpty()
          && system(
              new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                  .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                  .putExtra(Settings.EXTRA_CHANNEL_ID, row.source.channel))) return;
      if (system(
          new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
              .putExtra(Settings.EXTRA_APP_PACKAGE, pkg))) return;
    }
    if (!system(
        new Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))))
      Toast.makeText(this, "可在系统通知设置里查找这个应用。", Toast.LENGTH_SHORT).show();
  }

  private final class ItemView extends LinearLayout {
    final TextView name = ui.text("", 16, ui.ink, true);
    final TextView count = ui.text("", 17, ui.accent, true);
    final TextView detail = ui.text("", 13, ui.quiet, false);

    ItemView() {
      super(NotificationStatsActivity.this);
      setGravity(Gravity.CENTER_VERTICAL);
      ui.pad(this, 14, 12, 14, 12);
      setBackground(ui.touch(ui.surface, 15));
      LinearLayout labels = ui.column();
      labels.addView(name);
      labels.addView(detail, ui.block(5));
      addView(labels, new LayoutParams(0, -2, 1));
      ui.pad(count, 8, 0, 0, 0);
      addView(count);
    }
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return visible.size();
    }

    @Override
    public Row getItem(int n) {
      return visible.get(n);
    }

    @Override
    public long getItemId(int n) {
      return n;
    }

    @Override
    public View getView(int n, View old, ViewGroup group) {
      ItemView row = old == null ? new ItemView() : (ItemView) old;
      Row data = getItem(n);
      row.setTag(data);
      EverydayStyle.set(row.name, data.label);
      EverydayStyle.set(
          row.detail, search.detail(data.source.pkg, report.byChannel ? data.category : "应用通知设置"));
      EverydayStyle.set(row.count, data.count + " 条");
      return row;
    }
  }

  private void reconnect() {
    try {
      OrganizerNotifications.reconnect(this);
    } catch (RuntimeException ignored) {
      // The status includes the access and connection state.
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("period", period);
    out.putBoolean("channels", channels);
    search.save(out);
    if (list.getChildCount() != 0 && !restore) {
      first = list.getFirstVisiblePosition();
      offset = list.getChildAt(0).getTop() - list.getPaddingTop();
    }
    out.putInt("first", first);
    out.putInt("offset", offset);
  }

  @Override
  protected void onResume() {
    super.onResume();
    EverydayRefresh.foreground(this);
    active = true;
    pending = false;
    hideIfRevoked();
    NotificationStats.observe(onChange);
    reconnect();
    load(null);
  }

  @Override
  protected void onPause() {
    active = false;
    if (confirm != null) confirm.dismiss();
    search.pause();
    generation++;
    NotificationStats.stop(onChange);
    list.removeCallbacks(onChange);
    list.removeCallbacks(midnight);
    super.onPause();
  }
}
