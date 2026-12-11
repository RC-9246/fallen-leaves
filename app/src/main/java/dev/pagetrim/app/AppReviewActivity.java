package dev.pagetrim.app;

import io.github.rootleaf.ui.ThemePack;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class AppReviewActivity extends Activity {
  private ThemePack theme;
  private static final int DETAILS = 510;
  static final String OPEN_RETURN_STUDY = "dev.pagetrim.app.OPEN_RETURN_STUDY";
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private LinearLayout body;
  private TextView status;
  private Bundle pending;
  private boolean busy, visible, waitingForGrant, returningFromDetails, finishingMeasurement;

  private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shellPermission = (code, grant) -> {
    if (code == AppShell.PERMISSION && !isFinishing() && !isDestroyed()) status.setText(
        grant == android.content.pm.PackageManager.PERMISSION_GRANTED
            ? "已获得 Shizuku 授权，请选择本次操作和应用。" : "Shizuku 授权被拒绝。");
  };

  @Override protected void attachBaseContext(Context base) {
    super.attachBaseContext(base);
    AppAppearance.applyThemeOverride(this, base);
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    theme = ThemePack.load(this, false);
    setTitle("应用使用与后台管理");
    ScrollView scroll = new ScrollView(this);
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(getResources().getDisplayMetrics().density * 16);
    body.setPadding(pad, pad, pad, pad);
    scroll.addView(body);
    WindowLayout.setContent(this, scroll, theme);
    Button back = new Button(this);
    back.setText("返回运存");
    back.setOnClickListener(v -> finish());
    body.addView(back);
    TextView title = new TextView(this);
    title.setText(getTitle());
    title.setTextSize(24);
    title.setTextColor(theme.ink);
    title.setTypeface(theme.titleFace);
    body.addView(title);
    control(AppReview.REVIEW, "应用使用记录", Build.VERSION.SDK_INT < 26
        ? "查看最近 90 天的应用使用记录。此系统可在应用信息中查看存储占用。"
        : "比较最近 90 天的应用使用记录和缓存占用。从系统应用信息返回后可查看缓存变化。",
        Build.VERSION.SDK_INT < 26 ? "查看使用记录" : "查看使用与缓存", true, this::review);
    boolean supported = Build.VERSION.SDK_INT < 34;
    control(AppReview.END, "请求结束所选应用后台进程", supported
        ? "Android 决定哪些后台进程可以结束。若有进程结束，下次使用可能冷启动。"
        : "Android 14 起，普通应用只能请求结束自己的后台进程。",
        "选择一个应用", supported, this::selectTarget);
    boolean shellSupported = Build.VERSION.SDK_INT >= 26;
    control(AppShell.MEMORY, "Shizuku · 读取所选应用运存", "Android 8 起，通过 Shizuku 的 ADB 授权，读取一个用户应用的主进程和私有进程内存快照。",
        "选择应用读取运存", shellSupported, () -> chooseShell(AppShell.MEMORY));
    control(AppShell.END, "Shizuku · 请求结束所选应用后台进程", "Android 8 起，仅手动执行。由系统判断哪些后台进程可结束，下次打开应用可能需要冷启动。",
        "选择应用请求退出", shellSupported, () -> chooseShell(AppShell.END));
    control(AppMeasurements.BREAKDOWN, "查看进程内存构成", "落叶自身可直接查看。通过 Root 或 Shizuku 可查看选定应用的主进程和私有进程。",
        "选择应用和读取权限", true, () -> measurement(AppMeasurements.BREAKDOWN));
    control(AppMeasurements.HISTORY, "查看指定应用历史内存", "读取 Android 为当前应用版本积累的 PSS、USS、RSS 和采样数。",
        "查看系统历史样本", true, () -> measurement(AppMeasurements.HISTORY));
    Switch returnStudy = control(AppMeasurements.RETURN, "测量指定应用切回代价", "对照三阶段包名主进程的内存与缺页次数。可选择从桌面入口切回应用并记录启动计时。",
        "开始或继续对照", true, () -> measurement(AppMeasurements.RETURN));
    control(AppMeasurements.FRAMES, "查看应用 HWUI 帧时长",
        "按主进程查看系统留存的窗口帧、中位数和 P95。可先标记起点，再切换到目标应用操作。",
        "选择应用查看帧时长", true, () -> measurement(AppMeasurements.FRAMES));
    status = new TextView(this);
    status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
    body.addView(status);
    rikka.shizuku.Shizuku.addRequestPermissionResultListener(shellPermission);
    if (state != null) {
      pending = state.getBundle("pending");
      waitingForGrant = state.getBoolean("waiting");
      returningFromDetails = state.getBoolean("returning");
      status.setText(state.getString("status", ""));
    } else if (OPEN_RETURN_STUDY.equals(getIntent().getAction())) {
      scroll.post(() -> {
        if (isFinishing() || isDestroyed()) return;
        scroll.scrollTo(0, returnStudy.getTop());
        if (returnStudy.isChecked()) measurement(AppMeasurements.RETURN);
      });
    }
  }

  private Switch control(String key, String title, String note, String action, boolean supported, Runnable callback) {
    Switch toggle = new Switch(this);
    toggle.setText(title);
    toggle.setChecked(supported && AppReview.enabled(this, key));
    toggle.setEnabled(supported);
    body.addView(toggle);
    TextView help = new TextView(this);
    help.setText(note);
    body.addView(help);
    Button button = new Button(this);
    button.setText(action);
    button.setEnabled(toggle.isChecked());
    body.addView(button);
    button.setOnClickListener(v -> callback.run());
    toggle.setOnCheckedChangeListener((v, on) -> {
      getSharedPreferences(AppReview.PREFS, MODE_PRIVATE).edit().putBoolean(key, on).apply();
      button.setEnabled(on);
    });
    return toggle;
  }

  @Override protected void onResume() {
    super.onResume();
    visible = true;
    if (returningFromDetails) compare();
    if (waitingForGrant) {
      waitingForGrant = false;
      if (AppReview.enabled(this, AppReview.REVIEW) && StorageRanking.hasUsageAccess(this)) review();
    }
  }

  @Override protected void onPause() {
    visible = false;
    super.onPause();
  }

  @Override protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putBundle("pending", pending);
    out.putBoolean("waiting", waitingForGrant);
    out.putBoolean("returning", returningFromDetails);
    out.putString("status", busy ? "" : status.getText().toString());
  }

  @Override protected void onDestroy() {
    rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shellPermission);
    if (finishingMeasurement) worker.shutdown(); else worker.shutdownNow();
    super.onDestroy();
  }

  private <T> void task(String progress, Callable<T> read, Consumer<T> finish) {
    task(progress, read, finish, false);
  }

  private <T> void task(String progress, Callable<T> read, Consumer<T> finish, boolean keepReport) {
    if (busy) return;
    busy = true;
    finishingMeasurement = keepReport;
    status.setText(progress);
    worker.execute(() -> {
      try {
        T value = read.call();
        runOnUiThread(() -> {
          if (isDestroyed() || isFinishing()) return;
          busy = false;
          finishingMeasurement = false;
          status.setText("");
          if (visible || keepReport) {
            try { finish.accept(value); } catch (RuntimeException e) { failure(e); }
          }
        });
      } catch (Exception e) {
        runOnUiThread(() -> {
          if (isDestroyed() || isFinishing()) return;
          busy = false;
          finishingMeasurement = false;
          failure(e);
        });
      }
    });
  }

  private void failure(Exception e) {
    status.setText(e.getMessage() == null ? "操作未完成，请刷新后重试。" : e.getMessage());
  }

  private void review() {
    if (!StorageRanking.hasUsageAccess(this)) {
      new AlertDialog.Builder(this).setTitle("允许读取使用记录与缓存")
          .setMessage("仅在打开此页并请求查询时，读取当前用户的应用使用时间和存储统计。")
          .setPositiveButton("打开授权设置", (d,w) -> {
            try {
              waitingForGrant = true;
              StorageRanking.openUsageAccessSettings(this);
            } catch (RuntimeException e) {
              waitingForGrant = false;
              failure(e);
            }
          }).setNegativeButton("取消", null).show();
      return;
    }
    task("正在读取应用使用与缓存统计…", () -> AppReview.review(this), rows -> showRecords(rows, 0));
  }

  private void showRecords(List<AppReview.Record> all, int filter) {
    AppReview.requireReview(this);
    long now = System.currentTimeMillis();
    List<AppReview.Record> filtered = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    DateFormat date = DateFormat.getDateInstance();
    for (AppReview.Record row : all) {
      if (!AppReview.matches(row.lastUsed, now, filter)) continue;
      filtered.add(row);
      String used = row.lastUsed > 0 ? "上次使用 " + date.format(new Date(row.lastUsed)) : "90 天内无可读使用记录";
      labels.add(row.storage.label + " · " + row.storage.pkg + "\n" + used + "　"
          + (row.storage.available ? "缓存 " + MainActivity.fmt(row.storage.cacheBytes) : "缓存未知"));
    }
    String[] titles = {"全部应用", "至少 7 天前使用", "至少 30 天前使用", "90 天内无记录"};
    int[] values = {0, 7, 30, -1};
    int selected = filter == 7 ? 1 : filter == 30 ? 2 : filter == -1 ? 3 : 0;
    AlertDialog.Builder list = new AlertDialog.Builder(this).setTitle(titles[selected] + (Build.VERSION.SDK_INT < 26 ? " · 按名称" : " · 按缓存大小"))
        .setNeutralButton("筛选", (d,w) -> new AlertDialog.Builder(this).setTitle("按上次使用时间筛选")
            .setItems(titles, (dlg,i) -> {
              if (StorageRanking.hasUsageAccess(this)) showRecords(all, values[i]);
              else review();
            }).setNegativeButton("取消",null).show())
        .setNegativeButton("关闭", null);
    if (filtered.isEmpty()) list.setMessage("当前筛选没有匹配项。");
    else list.setItems(labels.toArray(new String[0]), (d,i) -> inspect(filtered.get(i)));
    list.show();
  }

  private void inspect(AppReview.Record row) {
    if (!StorageRanking.hasUsageAccess(this)) { review(); return; }
    StorageRanking.Entry s = row.storage;
    new AlertDialog.Builder(this).setTitle(s.label)
        .setMessage(s.pkg + "\n" + (s.available ? "应用 " + MainActivity.fmt(s.appBytes)
            + "　数据（扣除缓存） " + MainActivity.fmt(s.dataBytes) + "　缓存 " + MainActivity.fmt(s.cacheBytes)
            : "存储统计暂不可用") + "\n可在系统应用信息中选择存储并管理缓存。")
        .setPositiveButton("打开系统应用信息", (d,w) -> openDetails(s))
        .setNegativeButton("取消", null).show();
  }

  private void openDetails(StorageRanking.Entry app) {
    if (Build.VERSION.SDK_INT < 26) {
      try { startActivity(StorageController.settingsIntent(this, app.pkg)); }
      catch (RuntimeException unavailable) { status.setText("无法打开该应用的系统信息。"); }
      return;
    }
    task("正在记录当前缓存…", () -> {
      AppReview.requireReview(this);
      PackageInfo info = StorageController.checkedPackage(this, app.pkg);
      Bundle baseline = new Bundle();
      baseline.putString("pkg", app.pkg);
      baseline.putString("label", app.label);
      baseline.putInt("uid", info.applicationInfo.uid);
      baseline.putLong("installed", info.firstInstallTime);
      baseline.putLong("updated", info.lastUpdateTime);
      try { baseline.putLong("bytes", StorageRanking.cacheBytes(this, app.pkg)); }
      catch (java.io.IOException ignored) { /* The system page still works without a reading. */ }
      return baseline;
    }, baseline -> {
      AppReview.requireReview(this);
      Intent details = StorageController.settingsIntent(this, app.pkg);
      startActivityForResult(details, DETAILS);
      pending = baseline;
    });
  }

  @Override protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != DETAILS || pending == null) return;
    returningFromDetails = true;
    if (visible) compare();
  }

  private void compare() {
    returningFromDetails = false;
    Bundle baseline = pending;
    if (baseline == null) return;
    pending = null;
    task("正在复查缓存占用…", () -> {
      AppReview.requireReview(this);
      String pkg = baseline.getString("pkg");
      PackageInfo info = StorageController.checkedPackage(this, pkg);
      if (baseline.getInt("uid") != info.applicationInfo.uid || baseline.getLong("installed") != info.firstInstallTime
          || baseline.getLong("updated") != info.lastUpdateTime) throw new IllegalStateException("应用已更换或更新，请重新查询。");
      long after = StorageRanking.cacheBytes(this, pkg);
      String summary = baseline.getString("label") + " · " + pkg + "\n当前缓存 " + MainActivity.fmt(after);
      if (baseline.containsKey("bytes")) {
        long before = baseline.getLong("bytes");
        String change = before >= after ? "减少 " + MainActivity.fmt(before - after) : "增加 " + MainActivity.fmt(after - before);
        summary = baseline.getString("label") + " · " + pkg + "\n缓存 " + MainActivity.fmt(before)
            + " → " + MainActivity.fmt(after) + "（" + change + "）";
      }
      AppReview.requireReview(this);
      return summary;
    }, status::setText);
  }

  private void chooseShell(String scope) {
    try {
      AppShell.requireScope(this, scope);
      if (!AppShell.authorize()) {
        status.setText("等待 Shizuku 授权，授权后请再次选择应用。");
        return;
      }
    } catch (RuntimeException | android.os.RemoteException unavailable) {
      failure(unavailable);
      return;
    }
    boolean memory = AppShell.MEMORY.equals(scope);
    task("正在列出可选用户应用…", () -> AppReview.eligibleTargets(this), targets -> {
      AppShell.requireScope(this, scope);
      if (targets.isEmpty()) { status.setText("没有符合条件的用户应用。"); return; }
      String[] names = new String[targets.size()];
      for (int i = 0; i < names.length; i++) names[i] = targets.get(i).label + "\n" + targets.get(i).pkg;
      new AlertDialog.Builder(this).setTitle(memory ? "选择应用读取运存" : "选择应用请求退出")
          .setItems(names, (d,i) -> {
            AppReview.Target target = targets.get(i);
            new AlertDialog.Builder(this).setTitle(memory ? "读取这个应用的运存？" : "请求结束这个应用的后台进程？")
                .setMessage(target.label + "\n" + target.pkg + (memory
                    ? "\n只读取当前用户、同 UID 的最多八个进程，显示系统提供的内存统计。"
                    : "\n系统可能结束它的后台进程。下次启动可能变慢，尚未保存的内存状态可能丢失。"))
                .setPositiveButton(memory ? "读取" : "接受并请求", (dlg,w) -> task("正在等待系统…", () -> {
                  String result = AppShell.run(this, target, scope);
                  if (!memory) History.add(this, "Shizuku 后台退出请求", result);
                  return result;
                }, status::setText))
                .setNegativeButton("取消", null).show();
          }).setNegativeButton("取消", null).show();
    });
  }

  private void measurement(String scope) {
    if (!AppReview.enabled(this, scope)) return;
    List<String> choices = new ArrayList<>();
    if (AppMeasurements.BREAKDOWN.equals(scope)) choices.add("查看落叶自身 · 普通权限");
    if (AppMeasurements.RETURN.equals(scope)) choices.add("查看本机保存的对照结果");
    if (Build.VERSION.SDK_INT >= 26) choices.add("Shizuku · 选择应用");
    choices.add("Root · 选择应用");
    new AlertDialog.Builder(this).setTitle("选择测量方式")
        .setItems(choices.toArray(new String[0]), (dialog, i) -> {
          if (!AppReview.enabled(this, scope)) return;
          String choice = choices.get(i);
          if (choice.startsWith("查看")) {
            task("正在读取…", () -> {
              if (!AppReview.enabled(this, scope)) throw new IllegalStateException("测量已关闭。");
              return scope.equals(AppMeasurements.RETURN) ? ReturnStudy.current(this) : AppMeasurements.local();
            }, this::showMeasurement);
            return;
          }
          boolean root = choice.startsWith("Root");
          try {
            if (!root && !AppShell.authorize()) {
              status.setText("等待 Shizuku 授权，授权后请再次选择应用。"); return;
            }
          } catch (Exception unavailable) { failure(unavailable); return; }
          task("正在列出可测量的应用…", () -> {
            List<AppReview.Target> targets = AppReview.eligibleTargets(this);
            if (scope.equals(AppMeasurements.HISTORY)) targets.add(0, AppReview.self(this));
            return targets;
          }, targets -> {
            if (!AppReview.enabled(this, scope)) return;
            if (targets.isEmpty()) { status.setText("没有符合条件的用户应用。"); return; }
            String[] names = new String[targets.size()];
            for (int j = 0; j < names.length; j++)
              names[j] = targets.get(j).label + " · " + targets.get(j).pkg;
            new AlertDialog.Builder(this).setTitle("选择要测量的应用").setItems(names,
                (d, j) -> measurementOptions(scope, targets.get(j), root)).setNegativeButton("取消", null).show();
          });
        }).setNegativeButton("取消", null).show();
  }

  private void measurementOptions(String scope, AppReview.Target target, boolean root) {
    if (!AppReview.enabled(this, scope)) return;
    if (scope.equals(AppMeasurements.RETURN)) {
      String[] choices = {"动作前 · 开始对照组（不回收）", "动作前 · 开始回收组（自行执行所选回收）",
          "动作后 · 保存第二次采样", "切回后 · 只读当前状态", "切回并计时 · 打开目标应用"};
      new AlertDialog.Builder(this).setTitle(target.label + " · 选择阶段").setItems(choices, (d, i) -> {
        Runnable measure = () -> task("正在采集，结果将保存到本机…", () ->
            ReturnStudy.take(getApplicationContext(), target, root, i < 2 ? 0 : i == 2 ? 1 : 2,
                i == 4, i == 1), this::showMeasurement, true);
        if (i < 2 || i == 4) {
          new AlertDialog.Builder(this).setTitle(choices[i])
              .setMessage(target.pkg + (i < 2 ? "\n本次采样将作为新一组的起点，替换当前进行中的对照。"
                  : "\n将通过桌面入口切回应用，采样完成后可返回落叶看结果。"))
              .setPositiveButton("继续", (dlg, w) -> measure.run()).setNegativeButton("取消", null).show();
        } else measure.run();
      }).setNegativeButton("取消", null).show();
    } else if (scope.equals(AppMeasurements.FRAMES)) {
      new AlertDialog.Builder(this).setTitle(target.label + " · 窗口帧时长")
          .setItems(new String[]{"查看近期帧", "标记本次起点", "查看起点后的新帧"}, (dialog, choice) ->
              task("正在读取帧统计…", () -> {
                AppReview.checkMeasurement(this, target, scope);
                if (choice == 1) return DeviceReview.markFrames(this, target.pkg, !root);
                if (root) return choice == 2 ? DeviceReview.frameStatsSince(this, target.pkg)
                    : DeviceReview.frameStats(this, target.pkg);
                String result = DeviceReview.frameStats(this, target.pkg, choice == 2, true,
                    (app, from, until) -> AppShell.windowFrames(this, target,
                        app.applicationInfo.processName, from, until));
                AppReview.checkMeasurement(this, target, scope);
                return result;
              }, this::showMeasurement))
          .setNegativeButton("取消", null).show();
    } else if (scope.equals(AppMeasurements.HISTORY)) {
      new AlertDialog.Builder(this).setTitle(target.label + " · 查询时间")
          .setItems(new String[]{"最近 3 小时", "最近 24 小时"}, (d, i) -> readMeasurement(target, root,
              i == 0 ? AppMeasurements.Action.THREE_HOURS : AppMeasurements.Action.DAY))
          .setNegativeButton("取消", null).show();
    } else readMeasurement(target, root, AppMeasurements.Action.CATEGORIES);
  }

  private void readMeasurement(AppReview.Target target, boolean root, AppMeasurements.Action action) {
    task("正在读取选定应用…", () -> {
      AppReview.checkMeasurement(this, target, action.scope);
      String result = root ? AppMeasurements.run(AppMeasurements::rootRead, action, target.pkg, target.uid, target.version)
          : AppShell.measure(this, target, action);
      AppReview.checkMeasurement(this, target, action.scope);
      return target.label + " · " + target.pkg + "\n" + result;
    }, this::showMeasurement);
  }

  private void showMeasurement(String result) {
    status.setText(result);
    if (visible) new AlertDialog.Builder(this).setTitle("测量结果").setMessage(result)
        .setPositiveButton("完成", null).show();
  }

  private void selectTarget() {
    task("正在列出可选用户应用…", () -> AppReview.targets(this), targets -> {
      if (!AppReview.enabled(this, AppReview.END)) return;
      if (targets.isEmpty()) { status.setText("没有符合条件的用户应用。"); return; }
      String[] names = new String[targets.size()];
      for (int i=0; i<names.length; i++) names[i] = targets.get(i).label + "\n" + targets.get(i).pkg;
      new AlertDialog.Builder(this).setTitle("选择应用 · 运行状态未知").setItems(names, (d,i) -> {
        AppReview.Target target = targets.get(i);
        new AlertDialog.Builder(this).setTitle("请求结束后台进程？")
            .setMessage(target.label + "\n" + target.pkg + "\n如果系统结束其后台进程，下次打开可能需要冷启动，未保存的内存状态可能丢失。")
            .setPositiveButton("接受并请求", (dlg,w) -> task("正在提交请求…", () -> AppReview.requestEnd(this,target), status::setText))
            .setNegativeButton("取消", null).show();
      }).setNegativeButton("取消", null).show();
    });
  }
}
