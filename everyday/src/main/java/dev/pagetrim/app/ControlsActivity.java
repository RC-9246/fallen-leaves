package dev.pagetrim.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import dev.pagetrim.everyday.R;
import io.github.rootleaf.ui.UiMotion;
import java.util.ArrayList;
import java.util.List;

/** Local preferences. Merely opening this page never starts a scan or requests a grant. */
public final class ControlsActivity extends Activity {
  static final String TIPS = "home_tips", REDUCE = "reduced_motion", SAMPLES = "auto_samples";
  private EverydayStyle ui;
  private LocalData data;
  private TextView usage, notices, album, dirs, protection, records;
  private List<LocalData.Access> folders;
  private int turn;
  private boolean active;
  private final Runnable readSettings = this::refresh;
  private LinearLayout page;
  private AlertDialog floating;
  private TextView footer;
  private Snapshot snapshot;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    MemoryJournal.install(getApplication());
    ui = new EverydayStyle(this);
    data = (LocalData) getLastNonConfigurationInstance();
    if (data == null) data = new LocalData(this);
    ScrollView scroll = new ScrollView(this);
    scroll.setId(1124);
    scroll.setBackgroundColor(ui.page);
    if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
    if (Build.VERSION.SDK_INT >= 35)
      scroll.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    page = ui.pageContent(scroll);
    TextView back = ui.text("‹  运行内存", 17, ui.accent, true);
    back.setContentDescription("返回运行内存");
    back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    back.setMinHeight(ui.dp(48));
    back.setFocusable(true);
    back.setBackground(ui.touch(ui.page, 14));
    back.setOnClickListener(v -> finish());
    ui.pad(back, 6, 0, 12, 0);
    page.addView(back, new LinearLayout.LayoutParams(-2, -2));
    TextView title = ui.text("设置与隐私", 32, ui.ink, true);
    ui.heading(title);
    page.addView(title, ui.block(9));
    LinearLayout habits = section("使用偏好");
    toggle(habits, "首页建议", "有合适的建议时，在智能清理下方显示一条。", TIPS, true);
    ui.divider(habits);
    toggle(habits, "自动记录运存", "打开和切回落叶时记录整机读数。关闭后仍可手动记录。", SAMPLES, true);
    ui.divider(habits);
    toggle(habits, "减弱动态效果", "跳过落叶内的滑动和展开动画。", REDUCE, false);
    LinearLayout access = section("访问权限");
    usage = ui.row(access, R.drawable.mark_apps, "使用情况访问权限", "正在检查…", this::usageSettings);
    ui.divider(access);
    notices = ui.row(access, R.drawable.mark_bell, "通知使用权", "正在检查…", this::noticeSettings);
    ui.divider(access);
    album = ui.row(access, R.drawable.mark_folder, "照片和视频", "正在检查…", this::details);
    ui.divider(access);
    dirs = ui.row(access, R.drawable.mark_scope, "文件夹授权", "正在检查…", this::manageFolders);
    page.addView(ui.text("按需授权。更改系统设置后返回，这里会重新检查。", 13, ui.quiet, false), ui.block(8));
    // On a phone the remaining two sections are below the fold. Construct those
    // after the first traversal. Recreate the full hierarchy before restoring scroll.
    if (saved == null && getResources().getConfiguration().screenHeightDp <= 870) {
      page.addOnLayoutChangeListener(
          new View.OnLayoutChangeListener() {
            public void onLayoutChange(
                View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
              v.removeOnLayoutChangeListener(this);
              v.post(
                  () -> {
                    if (!isDestroyed() && !isFinishing()) buildDetails();
                  });
            }
          });
    } else buildDetails();
    setContentView(scroll);
  }

  private void buildDetails() {
    LinearLayout device = section("本机数据");
    protection =
        ui.row(
            device,
            R.drawable.mark_shield,
            "保护清单",
            "查看受保护的文件和文件夹",
            () -> FileToolsActivity.openProtection(this));
    ui.divider(device);
    records =
        ui.row(device, R.drawable.mark_history, "清空本机记录", "按类别选择，保留清理设置和保护清单", this::pickRecords);
    ui.divider(device);
    ui.row(
        device,
        R.drawable.mark_clock,
        "导出运存读数",
        "前往运存趋势，选择 CSV 保存位置",
        () -> startActivity(new Intent(this, MemoryInsightsActivity.class)));
    LinearLayout help = section("关于落叶");
    ui.row(help, R.drawable.mark_spark, "使用帮助", "运存、删除与恢复、应用权限", this::guide);
    footer = ui.text("落叶   ·   本机处理，无需联网", 13, ui.quiet, false);
    footer.setGravity(Gravity.CENTER);
    page.addView(footer, ui.block(20));
    updateDetails();
  }

  private void updateDetails() {
    if (records == null) return;
    EverydayStyle.set(records, data.busy() ? "正在处理…" : "按类别选择，保留清理设置和保护清单");
    if (snapshot == null) return;
    EverydayStyle.set(footer, "落叶 " + snapshot.version + "   ·   本机处理，无需联网");
    EverydayStyle.set(
        protection,
        snapshot.protectedCount < 0
            ? "查看受保护的文件和文件夹"
            : snapshot.protectedCount + " 个位置 · 适用于文件整理和临时文件");
  }

  private LinearLayout section(String name) {
    TextView heading = ui.text(name, 19, ui.ink, true);
    ui.heading(heading);
    page.addView(heading, ui.block(23));
    LinearLayout group = ui.column();
    group.setBackground(ui.shape(ui.surface, 21));
    group.setClipToOutline(true);
    page.addView(group, ui.block(10));
    return group;
  }

  private void toggle(LinearLayout parent, String name, String info, String key, boolean initial) {
    SharedPreferences prefs = EverydayMemory.prefs(this);
    LinearLayout row = new LinearLayout(this);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(ui.touch(ui.surface, 18));
    ui.pad(row, 16, 11, 14, 11);
    LinearLayout labels = ui.column();
    labels.addView(ui.text(name, 16, ui.ink, true));
    labels.addView(ui.text(info, 13, ui.quiet, false), ui.block(5));
    labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    ui.pad(labels, 0, 0, 12, 0);
    row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
    Switch control = new Switch(this);
    control.setContentDescription(name + "。" + info);
    control.setMinHeight(ui.dp(48));
    control.setChecked(prefs.getBoolean(key, initial));
    control.setOnCheckedChangeListener(
        (button, on) -> {
          prefs.edit().putBoolean(key, on).apply();
          if (REDUCE.equals(key)) UiMotion.setReducedMotion(on);
          if (SAMPLES.equals(key)) MemoryJournal.setAutomatic(on);
          if (TIPS.equals(key) && on) getSharedPreferences("home_advice", 0).edit().clear().apply();
        });
    row.addView(control);
    row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    row.setOnClickListener(v -> control.performClick());
    row.setFocusable(false);
    parent.addView(row, ui.block(0));
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return data;
  }

  @Override
  protected void onStart() {
    super.onStart();
    EverydayRefresh.foreground(this);
    data.listen(this::refresh);
  }

  @Override
  protected void onResume() {
    super.onResume();
    active = true;
    // Avoid a second layout with permission labels while the first view is being drawn.
    if (page.isLaidOut()) refresh();
    else page.post(readSettings);
  }

  @Override
  protected void onPause() {
    active = false;
    page.removeCallbacks(readSettings);
    turn++;
    super.onPause();
  }

  @Override
  protected void onStop() {
    data.listen(null);
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    if (floating != null) floating.dismiss();
    super.onDestroy();
  }

  @Override
  protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    MemoryJournal.userLeaving(this);
  }

  private void refresh() {
    if (!active) return;
    int request = ++turn;
    folders = null;
    updateDetails();
    Context app = getApplicationContext();
    EverydaySession worker = EverydaySession.get(app);
    worker.worker.execute(
        () -> {
          Snapshot snapshot = new Snapshot(app);
          worker.main.post(
              () -> {
                if (!active || turn != request || isDestroyed() || isFinishing()) return;
                folders = snapshot.folders;
                EverydayStyle.set(usage, snapshot.usage + " · 闲置应用和占用分析");
                EverydayStyle.set(notices, snapshot.notifications + " · 整理通知，排行需单独开启");
                EverydayStyle.set(album, snapshot.media + " · 用于相册整理");
                EverydayStyle.set(
                    dirs,
                    folders == null
                        ? "暂时无法读取，请稍后再试"
                        : folders.isEmpty() ? "没有已保存的位置" : folders.size() + " 个位置 · 管理或移除授权");
                ControlsActivity.this.snapshot = snapshot;
                updateDetails();
              });
        });
  }

  private static final class Snapshot {
    String usage = "无法核实", notifications = "无法核实", media = "无法核实";
    List<LocalData.Access> folders;
    int protectedCount = -1;

    String version = "";

    Snapshot(Context app) {
      try {
        version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
      } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
      }
      try {
        usage = StorageRanking.hasUsageAccess(app) ? "已开启" : "未开启";
      } catch (RuntimeException ignored) {
      }
      try {
        notifications = OrganizerNotifications.allowed(app) ? "已开启" : "未开启";
      } catch (RuntimeException ignored) {
      }
      try {
        media = photos(app);
      } catch (RuntimeException ignored) {
      }
      try {
        folders = LocalData.folders(app);
      } catch (RuntimeException ignored) {
      }
      try {
        protectedCount = FileProtection.paths(app).size();
      } catch (RuntimeException ignored) {
      }
    }

    private static boolean has(Context app, String name) {
      return app.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED;
    }

    private static String photos(Context app) {
      if (Build.VERSION.SDK_INT < 33)
        return has(app, Manifest.permission.READ_EXTERNAL_STORAGE) ? "已允许读取" : "未授权";
      boolean photos = has(app, Manifest.permission.READ_MEDIA_IMAGES),
          videos = has(app, Manifest.permission.READ_MEDIA_VIDEO);
      if (photos && videos) return "照片和视频均已授权";
      if (Build.VERSION.SDK_INT >= 34
          && has(app, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) return "允许访问部分媒体";
      return photos ? "仅照片" : videos ? "仅视频" : "未授权";
    }
  }

  private void usageSettings() {
    try {
      StorageRanking.openUsageAccessSettings(this);
    } catch (RuntimeException missing) {
      toast("请在系统设置里查找使用情况访问权限。");
    }
  }

  private boolean system(Intent intent) {
    try {
      if (!StorageController.systemPage(this, intent)) return false;
      startActivity(intent);
      return true;
    } catch (RuntimeException missing) {
      return false;
    }
  }

  private void noticeSettings() {
    if (Build.VERSION.SDK_INT >= 30
        && system(
            new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    OrganizerNotifications.component(this).flattenToString()))) return;
    if (!system(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
      toast("请在系统设置里查找通知使用权。");
  }

  private void details() {
    if (!system(
        new Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", getPackageName(), null)))) toast("请在系统设置中打开落叶的应用信息。");
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
  }

  private boolean working() {
    if (!data.busy()) return false;
    toast("正在处理，请稍候。");
    return true;
  }

  private void manageFolders() {
    if (working()) return;
    if (folders == null) {
      refresh();
      toast("正在重新读取文件夹授权。");
      return;
    }
    List<LocalData.Access> shown = folders;
    AlertDialog.Builder chooser =
        new AlertDialog.Builder(this).setTitle("文件夹授权").setNegativeButton("关闭", null);
    if (shown.isEmpty()) {
      chooser
          .setMessage("还没有保存位置。可在文件整理中选择想查看的文件夹。")
          .setPositiveButton("前往文件整理", (d, i) -> FileToolsActivity.open(this));
    } else {
      String[] labels = new String[shown.size()];
      for (int i = 0; i < labels.length; i++)
        labels[i] = shown.get(i).name + "\n" + shown.get(i).detail;
      chooser.setItems(labels, (d, i) -> confirmFolder(shown.get(i)));
    }
    floating = chooser.show();
  }

  private void confirmFolder(LocalData.Access folder) {
    floating =
        new AlertDialog.Builder(this)
            .setTitle("移除这个位置的授权？")
            .setMessage(folder.name + "\n\n将从存储分析、临时文件和文件整理中移除此位置。原文件和保护清单会保留，其他已授权目录仍可访问。")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "移除授权",
                (d, i) -> {
                  if (!working()) {
                    data.forget(folder);
                    refresh();
                  }
                })
            .show();
  }

  private void pickRecords() {
    if (working()) return;
    LocalData.Kind[] kinds = LocalData.Kind.values();
    String[] labels = new String[kinds.length];
    for (int i = 0; i < kinds.length; i++) labels[i] = kinds[i].label;
    boolean[] checked = new boolean[kinds.length];
    AlertDialog choices =
        new AlertDialog.Builder(this)
            .setTitle("选择要清空的记录")
            .setMultiChoiceItems(labels, checked, null)
            .setPositiveButton(
                "下一步",
                (d, which) -> {
                  List<LocalData.Kind> selection = new ArrayList<>();
                  for (int i = 0; i < checked.length; i++) if (checked[i]) selection.add(kinds[i]);
                  if (!selection.isEmpty()) confirm(selection);
                })
            .setNegativeButton("取消", null)
            .create();
    choices.setOnShowListener(
        d -> {
          choices.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
          choices
              .getListView()
              .setOnItemClickListener(
                  (parent, v, index, id) -> {
                    checked[index] = choices.getListView().isItemChecked(index);
                    choices
                        .getButton(AlertDialog.BUTTON_POSITIVE)
                        .setEnabled(choices.getListView().getCheckedItemCount() > 0);
                  });
        });
    floating = choices;
    choices.show();
  }

  private void confirm(List<LocalData.Kind> selection) {
    StringBuilder message = new StringBuilder();
    for (LocalData.Kind kind : selection) message.append("• ").append(kind.label).append("\n");
    message.append("\n清空后无法撤销。原文件、已导出的 CSV、保护清单、系统授权和清理设置会保留。");
    floating =
        new AlertDialog.Builder(this)
            .setTitle("清空所选记录？")
            .setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "确认清空",
                (d, i) -> {
                  if (!working()) {
                    data.clear(selection);
                    refresh();
                  }
                })
            .show();
  }

  private void guide() {
    String[] questions = {"整理后可用运存为什么会变？", "如何留住重要文件？", "删掉的文件能找回吗？", "为什么看不到某些应用？", "如何停止记录？"};
    String[] answers = {
      "可用运存是整台手机的即时读数。Android 会用空闲空间缓存常用内容，数值下降很常见。系统没有提示偏低时，一般无需反复清理。"
          + (Build.VERSION.SDK_INT >= 34 ? "本机由 Android 管理其他应用进程。" : "对其他应用只能提交整理请求，系统决定实际回收量。"),
      "到保护清单添加文件夹，或在文件详情保护单个文件。两种文件清理入口都会跳过它。移动、改名后请重新保护。相册单独管理，请逐张核对。",
      "普通文件夹里确认永久删除的文件无法在落叶中找回。Android 11 起可在「存储清理 →"
          + " 相册回收站」选择照片和视频，交给系统确认恢复。找不到时请查看原相册的「最近删除」。期限由系统决定。",
      "落叶只显示系统允许查看的应用，重要系统服务会被排除。闲置判断还需要使用情况访问权限和有效的最近使用时间。使用情况未知时，不会猜测为闲置。",
      "关闭自动记录后，运存读数仍可手动记录。清空通知排行会同时停用计数。清理操作仍会保存本机记录，可随时按类别清空。"
    };
    floating =
        new AlertDialog.Builder(this)
            .setTitle("使用帮助")
            .setItems(
                questions,
                (d, i) ->
                    floating =
                        new AlertDialog.Builder(this)
                            .setTitle(questions[i])
                            .setMessage(answers[i])
                            .setPositiveButton("知道了", null)
                            .setNegativeButton("返回帮助", (dialog, id) -> guide())
                            .show())
            .setNegativeButton("关闭", null)
            .show();
  }
}
