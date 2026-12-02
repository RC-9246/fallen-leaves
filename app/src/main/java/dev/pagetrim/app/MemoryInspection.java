package dev.pagetrim.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.pagetrim.app.PublicMemorySample.Section;

/** Reads diagnostics when the user opens, refreshes or changes the selection. */
final class MemoryInspection {
  private final Activity activity;
  private final AlertDialog dialog;
  private final TextView report;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final EnumMap<Section, Switch> switches = new EnumMap<>(Section.class);
  private final SharedPreferences preferences;

  static AlertDialog show(Activity activity) {
    MemoryInspection inspection = new MemoryInspection(activity);
    inspection.open();
    return inspection.dialog;
  }

  private MemoryInspection(Activity activity) {
    this.activity = activity;
    preferences = activity.getSharedPreferences(MonitorExitMarker.PREFS, Context.MODE_PRIVATE);
    ScrollView scroll = new ScrollView(activity);
    LinearLayout content = new LinearLayout(activity);
    content.setOrientation(LinearLayout.VERTICAL);
    int inset = Math.round(18 * activity.getResources().getDisplayMetrics().density);
    content.setPadding(inset, inset / 2, inset, inset);
    scroll.addView(content);
    for (Section section : Section.values()) {
      Switch toggle = new Switch(activity);
      toggle.setText(section.label);
      toggle.setEnabled(supported(section));
      toggle.setChecked(supported(section) && preferences.getBoolean(section.name(), section.defaultEnabled));
      content.addView(toggle);
      switches.put(section, toggle);
      if (section == Section.MONITOR_EXITS && supported(section)) {
        TextView note = new TextView(activity);
        note.setText("系统可为落叶的退出记录保留最后一次监控模式和标记时间。关闭后停止写入，已有记录由系统管理。");
        content.addView(note);
      }
    }
    report = new TextView(activity);
    report.setPadding(0, inset, 0, 0);
    report.setTextIsSelectable(true);
    report.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    content.addView(report);
    dialog = new AlertDialog.Builder(activity).setTitle("免 Root 运存诊断").setView(scroll)
        .setPositiveButton("刷新", null).setNeutralButton("设为起点", null)
        .setNegativeButton("关闭", null).create();
  }

  private void open() {
    dialog.setOnDismissListener(ignored -> worker.shutdownNow());
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> refresh(false));
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> refresh(true));
    for (Section section : Section.values()) {
      switches.get(section).setOnCheckedChangeListener((button, checked) -> {
        preferences.edit().putBoolean(section.name(), checked).apply();
        if (section == Section.MONITOR_EXITS
            && !MonitorExitMarker.publish(activity, checked ? WatchService.mode() : null))
          Toast.makeText(activity, checked ? "系统暂未接受监控模式标记。" : "记录已关闭，系统暂未清除当前进程的旧标记。",
              Toast.LENGTH_LONG).show();
        refresh(false);
      });
    }
    refresh(false);
  }

  private static boolean supported(Section section) {
    return section != Section.MONITOR_EXITS || Build.VERSION.SDK_INT >= 30;
  }

  private void refresh(boolean markStart) {
    EnumSet<Section> selected = EnumSet.noneOf(Section.class);
    for (Section section : Section.values()) {
      if (switches.get(section).isChecked()) selected.add(section);
    }
    Button refresh = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    Button mark = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
    refresh.setEnabled(false);
    mark.setEnabled(false);
    if (selected.isEmpty()) {
      report.setText("请开启要查看的项目。");
      return;
    }
    for (Switch toggle : switches.values()) toggle.setEnabled(false);
    report.setText("正在读取…");
    Context context = activity.getApplicationContext();
    worker.execute(() -> {
      PublicMemorySample sample = PublicMemorySample.read(context, selected);
      boolean monitorExits = selected.contains(Section.MONITOR_EXITS);
      String exits = monitorExits || selected.contains(Section.EXITS) ? exitsReport(context, monitorExits) : "";
      activity.runOnUiThread(() -> {
        if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
        if (markStart && !sample.values.isEmpty()) sample.saveBaseline(context);
        String result = sample.report(selected, sample.baseline(context));
        if (markStart) result = (sample.values.isEmpty() ? "本次未取得可比较的读数。" : "已设置比较起点。") + "\n" + result;
        if (!result.isEmpty() && !exits.isEmpty()) result += "\n\n";
        report.setText(result + exits);
        for (Section section : switches.keySet()) switches.get(section).setEnabled(supported(section));
        mark.setEnabled(!sample.values.isEmpty());
        refresh.setEnabled(true);
      });
    });
  }

  private static String exitsReport(Context context, boolean monitorExits) {
    if (Build.VERSION.SDK_INT < 30) return "落叶的进程退出记录需要 Android 11 或以上。";
    try {
      return Api30.readExits(context, monitorExits);
    } catch (RuntimeException unavailable) {
      return "系统暂未开放落叶的进程退出记录。";
    }
  }

  private static final class Api30 {
    static String readExits(Context context, boolean monitorExits) {
      ActivityManager manager = context.getSystemService(ActivityManager.class);
      if (manager == null) return "系统进程服务暂不可用。";
      List<ApplicationExitInfo> records = manager.getHistoricalProcessExitReasons(context.getPackageName(), 0,
          monitorExits ? 15 : 5);
      if (records == null || records.isEmpty()) return "系统没有留存落叶的进程退出记录。";
      DateFormat time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
      StringBuilder result = new StringBuilder("落叶最近的进程退出记录");
      int lowMemory = 0;
      for (ApplicationExitInfo record : records) {
        result.append("\n").append(time.format(new Date(record.getTimestamp()))).append("　")
            .append(reason(record));
        if (record.getReason() == ApplicationExitInfo.REASON_SIGNALED) result.append(" ").append(record.getStatus());
        long pss = record.getPss();
        if (pss > 0 && pss <= Long.MAX_VALUE / 1024)
          result.append("（最近采样 PSS ").append(MainActivity.fmt(pss * 1024)).append("）");
        if (monitorExits) {
          if (record.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY) lowMemory++;
          long rss = record.getRss();
          result.append("\n  ").append(record.getProcessName()).append(" · PID ").append(record.getPid())
              .append(" · ").append(importance(record.getImportance()));
          if (rss > 0 && rss <= Long.MAX_VALUE / 1024)
            result.append(" · 最近采样 RSS ").append(MainActivity.fmt(rss * 1024));
          String marker = MonitorExitMarker.describe(record.getProcessStateSummary(), time);
          result.append("\n  最近监控标记　").append(marker == null ? "未提供" : marker);
        }
      }
      if (monitorExits) result.append("\n最近查询到 ").append(records.size()).append(" 条，其中系统明确标记低内存终止 ")
          .append(lowMemory).append(" 条。监控模式与内存数值各有采集时点。");
      if (!ActivityManager.isLowMemoryKillReportSupported()) {
        result.append("\n这台设备不能单独标记所有低内存终止事件。");
      }
      return result.toString();
    }

    private static String importance(int value) {
      switch (value) {
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND: return "前台进程";
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE: return "前台服务";
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE: return "可见进程";
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE: return "用户可感知";
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE: return "后台服务";
        case ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED: return "缓存进程";
        default: return "系统重要性 " + value;
      }
    }

    private static String reason(ApplicationExitInfo record) {
      switch (record.getReason()) {
        case ApplicationExitInfo.REASON_LOW_MEMORY: return "系统低内存终止";
        case ApplicationExitInfo.REASON_SIGNALED: return "收到信号";
        case ApplicationExitInfo.REASON_EXIT_SELF: return "进程自行退出";
        case ApplicationExitInfo.REASON_CRASH: return "应用崩溃";
        case ApplicationExitInfo.REASON_CRASH_NATIVE: return "原生代码崩溃";
        case ApplicationExitInfo.REASON_ANR: return "应用无响应";
        case ApplicationExitInfo.REASON_USER_REQUESTED: return "按用户请求终止";
        case ApplicationExitInfo.REASON_USER_STOPPED: return "该 Android 用户已停止运行";
        case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "初始化失败";
        case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "权限已变更";
        case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "资源使用过多";
        case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "依赖进程已退出";
        case ApplicationExitInfo.REASON_FREEZER: return "Android 冻结器终止进程";
        case ApplicationExitInfo.REASON_PACKAGE_UPDATED: return "应用已更新";
        case ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE: return "应用状态已变更";
        case ApplicationExitInfo.REASON_MEMORY_LIMITER: return "超过系统分配的进程内存上限";
        case ApplicationExitInfo.REASON_ANOMALY: return "系统检测到应用异常行为";
        case ApplicationExitInfo.REASON_OTHER:
          String detail = record.getDescription();
          // Android 17 originally reported per-process limit hits through REASON_OTHER.
          return detail != null && detail.contains("MemoryLimiter:AnonSwap")
              ? "超过系统分配的进程内存上限" : "系统报告其他原因";
        default: return "系统未识别的原因（" + record.getReason() + "）";
      }
    }
  }
}
