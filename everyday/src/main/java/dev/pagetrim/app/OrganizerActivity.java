package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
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
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class OrganizerActivity extends Activity {
  enum Page {
    NOTICES("通知整理", "按应用和类别查看，勾选要清除的通知", R.drawable.mark_bell),
    IDLE("闲置应用", "查看上次使用时间，决定保留哪些应用", R.drawable.mark_clock),
    GRANTS("权限管理", "查看位置、相机等授权，前往系统调整", R.drawable.mark_shield);
    final String title, summary;
    final int icon;

    Page(String title, String summary, int icon) {
      this.title = title;
      this.summary = summary;
      this.icon = icon;
    }
  }

  static void open(Activity host, Page page) {
    host.startActivity(new Intent(host, OrganizerActivity.class).putExtra("page", page.name()));
  }

  static ScrollView menu(EverydayStyle ui) {
    ScrollView scroll = new ScrollView(ui.context);
    scroll.setId(1004);
    LinearLayout body = ui.pageContent(scroll);
    body.addView(ui.brand(null), ui.block(0));
    TextView title = ui.text("应用整理", 34, ui.ink, true);
    ui.heading(title);
    body.addView(title, ui.block(17));
    LinearLayout group = ui.column();
    group.setBackground(ui.shape(ui.surface, 21));
    group.setClipToOutline(true);
    for (Page page : Page.values()) {
      if (group.getChildCount() > 0) ui.divider(group);
      ui.row(
          group,
          page.icon,
          page.title,
          page.summary,
          () -> open(ui.context, page));
    }
    body.addView(group, ui.block(18));
    TextView changes = ui.text("最近变化", 20, ui.ink, true);
    ui.heading(changes);
    body.addView(changes, ui.block(24));
    LinearLayout review = ui.column();
    review.setBackground(ui.shape(ui.surface, 21));
    review.setClipToOutline(true);
    ui.row(
        review,
        R.drawable.mark_apps,
        "空间变化榜",
        "查看占用增长、缓存回涨和闲置大应用",
        () -> InsightActivity.open(ui.context, "growth"));
    ui.divider(review);
    ui.row(
        review,
        R.drawable.mark_bell,
        "通知排行",
        "看看最近 7 天哪些应用发来的通知多",
        () -> NotificationStatsActivity.open(ui.context));
    ui.divider(review);
    ui.row(
        review,
        R.drawable.mark_shield,
        "权限复查",
        "对比上次授权，复查长期不用的应用",
        () -> InsightActivity.open(ui.context, "grants"));
    body.addView(review, ui.block(10));
    return scroll;
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Future<?> scan;
  private int generation;
  private boolean active, loading, queued, again, canRead;
  private final Runnable tick =
      () -> {
        queued = false;
        refreshNotices();
      };
  private final Runnable onNotices =
      () -> {
        if (active && !queued) {
          queued = true;
          main.postDelayed(tick, 140);
        }
      };
  private EverydayStyle ui;
  private Page page;
  private ListView list;
  private Rows adapter;
  private AppSearch search;
  private TextView state, feedback;
  private Button access, filter;
  private String groupFilter = "";
  private OrganizerApps.Filter idleFilter = OrganizerApps.Filter.MONTH;
  private List<OrganizerApps.App> apps = Collections.emptyList();
  private List<OrganizerNotifications.Group> groups = Collections.emptyList();
  private final List<Row> rows = new ArrayList<>(), source = new ArrayList<>();
  private int savedIndex, savedOffset;
  private boolean restorePosition;
  private NotificationReview review;
  private NotificationReview.Draft draft;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    String name = getIntent().getStringExtra("page");
    try {
      page = Page.valueOf(name == null ? "" : name);
    } catch (IllegalArgumentException invalid) {
      finish();
      return;
    }
    if (saved != null) {
      idleFilter = OrganizerApps.Filter.values()[saved.getInt("idleFilter", 0)];
      groupFilter = saved.getString("groupFilter", "");
      savedIndex = saved.getInt("first");
      savedOffset = saved.getInt("offset");
      restorePosition = true;
    }
    if (page == Page.NOTICES && Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
    draft = (NotificationReview.Draft) getLastNonConfigurationInstance();
    ui = new EverydayStyle(this);
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(ui.page);
    list = new ListView(this);
    list.setDivider(null);
    list.setVerticalScrollBarEnabled(false);
    list.setClipToPadding(false);
    ui.pad(list, 18, 8, 18, 22);
    LinearLayout header = ui.column();
    LinearLayout nav = new LinearLayout(this);
    nav.setGravity(Gravity.CENTER_VERTICAL);
    Button back = link("‹  应用整理", this::finish);
    back.setContentDescription("返回应用整理");
    nav.addView(back, new LinearLayout.LayoutParams(-2, -2));
    nav.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
    nav.addView(link("刷新", this::refresh), new LinearLayout.LayoutParams(-2, -2));
    header.addView(nav);
    TextView title = ui.text(page.title, 31, ui.ink, true);
    ui.heading(title);
    header.addView(title, ui.block(10));
    String hint =
        page == Page.NOTICES
            ? "选择来源，勾选通知后点「清除」。通知内容仅在本机查看。"
            : page == Page.IDLE
                ? "根据系统近一年的使用记录整理。缺少记录的应用可以在「全部应用」里查看。"
                : "查看桌面应用申请的敏感权限。点应用可核对每项授权，再到系统设置修改。";
    header.addView(ui.text(hint, 15, ui.quiet, false), ui.block(9));
    access = control("", this::openAccess);
    header.addView(access, ui.block(14));
    filter = control("", this::chooseFilter);
    header.addView(filter, ui.block(8));
    String more = page == Page.NOTICES ? "通知排行" : page == Page.IDLE ? "闲置大应用" : "权限复查";
    header.addView(
        link(
            more + "  ›",
            () -> {
              if (page == Page.NOTICES) NotificationStatsActivity.open(this);
              else InsightActivity.open(this, page == Page.IDLE ? "idle" : "grants");
            }),
        ui.block(4));
    search = new AppSearch(ui, list, header, saved, this::applySearch);
    search.withChannel(page == Page.NOTICES);
    state = ui.text("", 15, ui.quiet, true);
    state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    header.addView(state, ui.block(14));
    feedback = ui.text("", 14, ui.accent, false);
    feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    feedback.setVisibility(View.GONE);
    header.addView(feedback, ui.block(7));
    ui.pad(header, 0, 0, 0, 12);
    list.addHeaderView(header, null, false);
    adapter = new Rows();
    list.setAdapter(adapter);
    list.setOnItemClickListener(
        (parent, view, position, id) -> {
          int idx = position - list.getHeaderViewsCount();
          if (search.ready() && idx >= 0 && idx < rows.size() && view.getTag() == rows.get(idx))
            rows.get(idx).open.run();
        });
    int width = getResources().getConfiguration().screenWidthDp > 600 ? ui.dp(600) : -1;
    root.addView(list, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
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
    setContentView(root);
    controls(false);
    state.setText("正在读取…");
  }

  private Button link(String title, Runnable click) {
    Button b = new Button(this);
    b.setText(title);
    b.setTextColor(ui.accent);
    b.setTextSize(16);
    b.setAllCaps(false);
    b.setMinHeight(ui.dp(48));
    b.setMinimumHeight(ui.dp(48));
    b.setMinWidth(0);
    ui.pad(b, 8, 0, 8, 0);
    b.setStateListAnimator(null);
    b.setBackground(ui.touch(ui.page, 12));
    b.setOnClickListener(v -> click.run());
    return b;
  }

  private Button control(String title, Runnable click) {
    Button b = link(title, click);
    b.setBackground(ui.touch(ui.tint, 14));
    return b;
  }

  private void controls(boolean granted) {
    canRead = granted;
    search.show(granted);
    String text =
        page == Page.NOTICES
            ? granted ? "管理通知使用权" : "开启通知使用权"
            : page == Page.IDLE ? granted ? "管理使用情况访问权限" : "开启使用情况访问权限" : "系统权限设置";
    EverydayStyle.set(access, text);
    filter.setVisibility(page != Page.NOTICES && granted ? View.VISIBLE : View.GONE);
    EverydayStyle.set(
        filter,
        page == Page.IDLE
            ? "显示 · " + idleFilter.label
            : "权限类别 · " + (groupFilter.isEmpty() ? "全部" : groupFilter));
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (ui != null) EverydayRefresh.foreground(this);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (ui == null) return;
    active = true;
    if (page == Page.NOTICES) OrganizerNotifications.observe(onNotices);
    refresh();
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (active && hasFocus && canRead && !allowed()) load();
  }

  private void refresh() {
    if (page == Page.NOTICES) {
      try {
        OrganizerNotifications.reconnect(this);
      } catch (RuntimeException unavailable) {
        message("系统暂未连接通知服务。");
      }
    }
    load();
  }

  @Override
  protected void onPause() {
    active = false;
    rememberPosition();
    if (search != null) search.pause();
    OrganizerNotifications.stopObserving(onNotices);
    main.removeCallbacks(tick);
    queued = false;
    again = false;
    loading = false;
    generation++;
    if (scan != null) scan.cancel(true);
    super.onPause();
  }

  @Override
  protected void onStop() {
    super.onStop();
    if (page == Page.NOTICES) {
      if (review != null && review.showing()) {
        if (isChangingConfigurations()) draft = review.draft();
        review.close();
      }
      review = null;
      if (!isChangingConfigurations()) draft = null;
      groups = Collections.emptyList();
    }
    apps = Collections.emptyList();
    rows.clear();
    source.clear();
    if (adapter != null) adapter.notifyDataSetChanged();
  }

  private void rememberPosition() {
    if (list == null || list.getChildCount() == 0 || restorePosition) return;
    savedIndex = list.getFirstVisiblePosition();
    savedOffset = list.getChildAt(0).getTop() - list.getPaddingTop();
    restorePosition = true;
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return review != null && review.showing() ? review.draft() : draft;
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("idleFilter", idleFilter.ordinal());
    out.putString("groupFilter", groupFilter);
    if (search != null) search.save(out);
    rememberPosition();
    out.putInt("first", savedIndex);
    out.putInt("offset", savedOffset);
  }

  @Override
  protected void onDestroy() {
    worker.shutdown();
    super.onDestroy();
  }

  private void refreshNotices() {
    if (!active) return;
    if (page == Page.NOTICES && OrganizerNotifications.listener() != null && allowed())
      search.whileIdle(this::load);
    else load();
  }

  private boolean allowed() {
    try {
      return page == Page.GRANTS
          || (page == Page.NOTICES
              ? OrganizerNotifications.allowed(this)
              : StorageRanking.hasUsageAccess(this));
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  private void load() {
    if (!active) return;
    boolean granted = allowed();
    controls(granted);
    if (!granted) {
      again = false;
      generation++;
      loading = false;
      if (scan != null) scan.cancel(true);
      if (review != null) review.close();
      review = null;
      draft = null;
      groups = Collections.emptyList();
      apps = Collections.emptyList();
      rows.clear();
      source.clear();
      restorePosition = false;
      feedback.setVisibility(View.GONE);
      adapter.notifyDataSetChanged();
      state.setText(page == Page.NOTICES ? "开启通知使用权后，可以查看当前通知。" : "开启使用情况访问权限后，可以查看应用上次使用的时间。");
      return;
    }
    if (loading) {
      again = true;
      return;
    }
    loading = true;
    int ticket = ++generation;
    scan =
        worker.submit(
            () -> {
              List<OrganizerNotifications.Group> notices = null;
              List<OrganizerApps.App> result = Collections.emptyList();
              String error = null;
              try {
                if (page == Page.NOTICES)
                  notices = OrganizerNotifications.snapshot(getApplicationContext());
                else
                  result =
                      page == Page.IDLE
                          ? OrganizerApps.idle(getApplicationContext())
                          : OrganizerApps.permissions(getApplicationContext());
              } catch (SecurityException denied) {
                error = "系统访问权限已变化，可重新授权后刷新。";
              } catch (RuntimeException failure) {
                error = "这次未能读取，请点刷新重试。";
              }
              final List<OrganizerNotifications.Group> batch = notices;
              final List<OrganizerApps.App> records = result;
              final String problem = error;
              main.post(
                  () -> {
                    if (!active || ticket != generation) return;
                    loading = false;
                    if (!allowed()) {
                      load();
                      return;
                    }
                    groups = batch == null ? Collections.emptyList() : batch;
                    apps = records;
                    present();
                    if (page == Page.NOTICES && batch == null) {
                      if (review != null) review.close();
                      review = null;
                      state.setText("正在等待系统连接通知服务，可点刷新重试。");
                    }
                    if (problem != null) state.setText(problem);
                    if (page == Page.NOTICES && batch != null && draft != null) {
                      NotificationReview.Draft pending = draft;
                      draft = null;
                      for (OrganizerNotifications.Group group : groups)
                        if (pending.matches(group)) {
                          showGroup(group, pending);
                          break;
                        }
                    }
                    if (again) {
                      again = false;
                      onNotices.run();
                    }
                  });
            });
  }

  private void present() {
    source.clear();
    if (page == Page.NOTICES) {
      for (OrganizerNotifications.Group group : groups) {
        String info =
            group.channel + " · " + group.items.size() + " 条，" + group.removable + " 条可清除";
        source.add(
            new Row(
                group.app,
                group.pkg,
                group.searchable,
                group.items.size(),
                info,
                () -> showGroup(group, null)));
      }
    } else if (page == Page.IDLE) {
      Set<String> kept = OrganizerApps.kept(this);
      long now = System.currentTimeMillis();
      DateFormat date = DateFormat.getDateInstance(DateFormat.MEDIUM);
      for (OrganizerApps.App app : apps) {
        boolean keep = kept.contains(app.key);
        if (!idleFilter.matches(app.last, now, keep)) continue;
        String when = app.last > 0 ? "上次使用  " + date.format(new Date(app.last)) : "近一年暂无可读使用记录";
        String detail = (keep ? "已保留 · " : "") + when;
        source.add(
            new Row(
                app.label,
                app.pkg,
                app.searchable,
                1,
                detail,
                () -> idleDetails(app, detail, keep)));
      }
    } else {
      for (OrganizerApps.App app : apps) {
        int requested = 0, allowed = 0;
        Set<String> categories = new java.util.LinkedHashSet<>();
        for (OrganizerApps.Grant grant : app.grants) {
          if (!groupFilter.isEmpty() && !groupFilter.equals(grant.group)) continue;
          requested++;
          if (grant.state == 1) allowed++;
          categories.add(grant.group);
        }
        if (requested == 0) continue;
        String detail =
            "已允许 "
                + allowed
                + " / "
                + requested
                + " 项 · "
                + android.text.TextUtils.join("、", categories);
        source.add(
            new Row(app.label, app.pkg, app.searchable, 1, detail, () -> permissionDetails(app)));
      }
    }
    applySearch();
  }

  private void applySearch() {
    if (!active || !canRead) return;
    rows.clear();
    int count = 0;
    for (Row row : source) {
      if (!search.matches(row.searchable)) continue;
      rows.add(row);
      count += row.count;
    }
    if (rows.isEmpty() && search.filtering())
      state.setText(page == Page.NOTICES ? "没有匹配的通知来源。" : "当前筛选下没有匹配的应用。");
    else if (page == Page.NOTICES)
      state.setText(
          count == 0
              ? "通知栏目前没有可查看的通知。"
              : (search.filtering() ? "匹配通知  " : "当前通知  ") + count + " 条");
    else if (page == Page.IDLE)
      state.setText(rows.isEmpty() ? "没有符合当前筛选的应用。" : "符合筛选  " + count + " 个应用");
    else state.setText(rows.isEmpty() ? "没有可列出的应用权限。" : "可查看  " + count + " 个应用");
    adapter.notifyDataSetChanged();
    if (restorePosition) {
      list.setSelectionFromTop(Math.min(savedIndex, rows.size()), savedOffset);
      restorePosition = false;
    }
  }

  private void chooseFilter() {
    if (!canRead) return;
    List<String> choices = new ArrayList<>();
    if (page == Page.IDLE)
      for (OrganizerApps.Filter f : OrganizerApps.Filter.values()) choices.add(f.label);
    else {
      choices.add("全部");
      Set<String> categories = new TreeSet<>();
      for (OrganizerApps.App app : apps)
        for (OrganizerApps.Grant g : app.grants) categories.add(g.group);
      choices.addAll(categories);
    }
    int idx = page == Page.IDLE ? idleFilter.ordinal() : Math.max(0, choices.indexOf(groupFilter));
    new AlertDialog.Builder(this)
        .setTitle(page == Page.IDLE ? "显示哪些应用" : "选择权限类别")
        .setSingleChoiceItems(
            choices.toArray(new String[0]),
            idx,
            (dialog, which) -> {
              if (page == Page.IDLE) idleFilter = OrganizerApps.Filter.values()[which];
              else groupFilter = which == 0 ? "" : choices.get(which);
              dialog.dismiss();
              controls(true);
              present();
              list.setSelection(0);
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void idleDetails(OrganizerApps.App app, String when, boolean kept) {
    new AlertDialog.Builder(this)
        .setTitle(app.label)
        .setMessage(when + "\n" + app.pkg + "\n\n可在系统应用详情中卸载应用，或在落叶中将它标为保留。")
        .setPositiveButton("系统应用详情", (d, w) -> appSettings(app))
        .setNeutralButton(
            kept ? "取消保留" : "保留此应用",
            (d, w) -> {
              try {
                OrganizerApps.keep(this, app, !kept);
                present();
                message(kept ? "已取消保留。" : "已加入「已保留」。");
              } catch (IllegalStateException changed) {
                message(changed.getMessage());
                load();
              }
            })
        .setNegativeButton("查看权限", (d, w) -> idlePermissions(app))
        .show();
  }

  private void idlePermissions(OrganizerApps.App app) {
    AlertDialog dialog = permissionDialog(app, "正在读取当前授权…");
    worker.execute(
        () -> {
          String detail;
          try {
            detail =
                permissionText(app.pkg, OrganizerApps.permissionsFor(getApplicationContext(), app));
          } catch (android.content.pm.PackageManager.NameNotFoundException
              | RuntimeException changed) {
            detail = "应用状态已改变，请刷新后重试。";
          }
          String text = detail;
          main.post(
              () -> {
                if (active && dialog.isShowing()) dialog.setMessage(text);
              });
        });
  }

  private void permissionDetails(OrganizerApps.App app) {
    permissionDialog(app, permissionText(app.pkg, app.grants));
  }

  private String permissionText(String pkg, List<OrganizerApps.Grant> grants) {
    StringBuilder detail = new StringBuilder(pkg).append("\n\n在系统应用详情中点「权限」可修改授权。");
    if (grants.isEmpty()) detail.append("\n\n暂无可查看的敏感权限。");
    String last = null;
    for (OrganizerApps.Grant g : grants) {
      if (!groupFilter.isEmpty() && !groupFilter.equals(g.group)) continue;
      if (!g.group.equals(last)) {
        detail.append("\n\n").append(g.group);
        last = g.group;
      }
      detail
          .append("\n")
          .append(g.state < 0 ? "状态未知" : g.state == 1 ? "已允许" : "未授权")
          .append(" · ")
          .append(g.label);
    }
    return detail.toString();
  }

  private AlertDialog permissionDialog(OrganizerApps.App app, String detail) {
    return new AlertDialog.Builder(this)
        .setTitle(app.label)
        .setMessage(detail)
        .setPositiveButton("去系统修改", (d, w) -> appSettings(app))
        .setNegativeButton("关闭", null)
        .show();
  }

  private void appSettings(OrganizerApps.App app) {
    if (!app.current(this)) {
      message("应用已变更，请刷新。");
      load();
      return;
    }
    if (!system(details(app.pkg))) message("可在系统设置的应用列表中打开「" + app.label + "」。");
  }

  private static Intent details(String pkg) {
    return new Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null));
  }

  private boolean system(Intent intent) {
    try {
      if (StorageController.systemPage(this, intent)) {
        startActivity(intent);
        return true;
      }
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      /* Try the next system page. */
    }
    return false;
  }

  private void openAccess() {
    if (page == Page.IDLE) {
      try {
        StorageRanking.openUsageAccessSettings(this);
      } catch (IllegalStateException missing) {
        message(missing.getMessage());
      }
    } else if (page == Page.NOTICES) {
      if (Build.VERSION.SDK_INT >= 30
          && system(
              new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                  .putExtra(
                      Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                      OrganizerNotifications.component(this).flattenToString()))) return;
      if (!system(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
        message("请在系统设置中搜索「通知使用权」并选择落叶。");
    } else if (!system(new Intent(Settings.ACTION_PRIVACY_SETTINGS))
        && !system(new Intent(Settings.ACTION_APPLICATION_SETTINGS))) message("请在系统设置中打开「权限管理」。");
  }

  void channelSettings(OrganizerNotifications.Group group) {
    if (Build.VERSION.SDK_INT >= 26) {
      if (group.channelId != null
          && system(
              new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                  .putExtra(Settings.EXTRA_APP_PACKAGE, group.pkg)
                  .putExtra(Settings.EXTRA_CHANNEL_ID, group.channelId))) return;
      if (system(
          new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
              .putExtra(Settings.EXTRA_APP_PACKAGE, group.pkg))) return;
    }
    if (!system(details(group.pkg))) message("请在系统通知设置中选择「" + group.app + "」。");
  }

  private void showGroup(OrganizerNotifications.Group group, NotificationReview.Draft selected) {
    if (review != null && review.showing()) return;
    review = new NotificationReview(this, ui, group, selected);
  }

  void dismissChosen(Map<String, Long> chosen) {
    worker.execute(
        () -> {
          String result;
          try {
            int count = OrganizerNotifications.dismiss(getApplicationContext(), chosen);
            result =
                count == 0
                    ? "所选通知已更新或移除，请重新查看。"
                    : "已请求清除 " + count + " 条通知。" + (count < chosen.size() ? "已跳过状态变化的通知。" : "");
          } catch (RuntimeException unavailable) {
            result = "系统未能完成清除，请检查通知使用权后重试。";
          }
          String report = result;
          main.post(
              () -> {
                if (active) {
                  message(report);
                  load();
                }
              });
        });
  }

  private void message(String text) {
    feedback.setText(text);
    feedback.setVisibility(View.VISIBLE);
  }

  private static final class Row {
    final String title, detail, pkg, searchable;
    final int count;
    final Runnable open;

    Row(String title, String pkg, String searchable, int count, String detail, Runnable open) {
      this.pkg = pkg;
      this.searchable = searchable;
      this.count = count;
      this.title = title;
      this.detail = detail;
      this.open = open;
    }
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return rows.size();
    }

    @Override
    public Row getItem(int i) {
      return rows.get(i);
    }

    @Override
    public long getItemId(int i) {
      return i;
    }

    @Override
    public View getView(int index, View recycled, ViewGroup parent) {
      EntryView v = recycled == null ? new EntryView() : (EntryView) recycled;
      Row row = getItem(index);
      v.setTag(row);
      v.title.setText(row.title);
      v.detail.setText(search.detail(row.pkg, row.detail));
      return v;
    }
  }

  private final class EntryView extends LinearLayout {
    final TextView title, detail;

    EntryView() {
      super(OrganizerActivity.this);
      setOrientation(VERTICAL);
      setLayoutParams(new AbsListView.LayoutParams(-1, -2));
      ui.pad(this, 0, 0, 0, 5);
      LinearLayout card = ui.column();
      card.setBackground(ui.touch(ui.surface, 16));
      ui.pad(card, 16, 12, 16, 12);
      card.setMinimumHeight(ui.dp(66));
      card.setGravity(Gravity.CENTER_VERTICAL);
      title = ui.text("", 17, ui.ink, true);
      detail = ui.text("", 14, ui.quiet, false);
      card.addView(title);
      card.addView(detail, ui.block(4));
      addView(card);
    }
  }
}
