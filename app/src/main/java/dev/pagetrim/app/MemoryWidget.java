package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import io.github.rootleaf.ui.ThemePack;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

public class MemoryWidget extends AppWidgetProvider {
  private static final String REFRESH = "dev.pagetrim.app.widget.REFRESH";
  static final String OPEN = "dev.pagetrim.app.widget.MEMORY";

  protected boolean rootCard() { return false; }

  @Override public void onReceive(Context c, Intent intent) {
    if (REFRESH.equals(intent.getAction()) || ThemePack.APPEARANCE_CHANGED.equals(intent.getAction())) refresh(c);
    else super.onReceive(c, intent);
  }

  @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager manager, int id, Bundle options) {
    onUpdate(c, manager, new int[] {id});
  }

  @Override public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
    if (ids.length == 0) return;
    MemStats sample = MemStats.read(c);
    String headline = (rootCard() ? "文件页 " : "可用 ") + MainActivity.fmt(rootCard() ? sample.cached : sample.available);
    String status;
    switch (WatchService.mode()) {
      case ALERT_ONLY: status = "监控中 · 仅提醒"; break;
      case LOCAL_RECLAIM: status = "监控中 · 自身回收"; break;
      case ROOT_RECLAIM: status = "监控中 · Root 回收"; break;
      default: status = "监控已关闭";
    }
    String detail = rootCard() ? "可用 " + MainActivity.fmt(sample.available) : "总计 " + MainActivity.fmt(sample.total);
    String time = DateFormat.getTimeFormat(c).format(new Date());
    ThemePack palette = ThemePack.load(AppAppearance.widgetContext(c), false);
    RemoteViews full = layout(c, headline, detail + " · " + status, time, true, palette);
    RemoteViews compact = layout(c, headline, detail + " · " + status, time, false, palette);
    float scale = c.getResources().getConfiguration().fontScale;
    float width = 222 * scale, height = 68 + 56 * scale;
    if (Build.VERSION.SDK_INT >= 31) {
      Map<SizeF, RemoteViews> sizes = new LinkedHashMap<>();
      sizes.put(new SizeF(1, 1), compact);
      sizes.put(new SizeF(width, height), full);
      manager.updateAppWidget(ids, new RemoteViews(sizes));
      return;
    }
    for (int id : ids) {
      Bundle o = manager.getAppWidgetOptions(id);
      int w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
      int h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
      RemoteViews portrait = w >= width && h >= height ? full : compact;
      RemoteViews landscape = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) >= width
          && o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= height ? full : compact;
      manager.updateAppWidget(id, new RemoteViews(landscape, portrait));
    }
  }

  private RemoteViews layout(Context c, String headline, String detail, String time, boolean full, ThemePack palette) {
    RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.memory_widget);
    v.setInt(R.id.memory_background, "setColorFilter", palette.surface);
    v.setTextColor(R.id.memory_metric, palette.ink);
    v.setTextColor(R.id.memory_detail, palette.muted);
    v.setTextColor(R.id.memory_action, palette.accent);
    v.setTextColor(R.id.memory_refresh, palette.accent);
    v.setTextViewText(R.id.memory_metric, headline);
    v.setTextViewText(R.id.memory_detail, detail);
    v.setViewVisibility(R.id.memory_detail, full ? View.VISIBLE : View.GONE);
    v.setTextViewText(R.id.memory_refresh, full ? time + "  刷新" : "刷新");
    v.setContentDescription(R.id.memory_refresh, time + "，刷新运存读数");
    String action = rootCard() ? "回收文件页" : "监控设置";
    v.setTextViewText(R.id.memory_action, action);
    v.setContentDescription(R.id.memory_open, headline + "，" + detail + "，打开运存面板");
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    v.setOnClickPendingIntent(R.id.memory_open, activity(c, OPEN, flags));
    v.setOnClickPendingIntent(R.id.memory_action, activity(c,
        rootCard() ? ManualReclaim.TILE_CONFIRM : WatchService.ACTION_CONFIGURE, flags));
    v.setOnClickPendingIntent(R.id.memory_refresh, PendingIntent.getBroadcast(c, 0,
        new Intent(c, getClass()).setAction(REFRESH), flags));
    return v;
  }

  private static PendingIntent activity(Context c, String action, int flags) {
    Intent i = new Intent(c, MainActivity.class).setAction(action)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(c, 0, i, flags);
  }

  final void refresh(Context c) {
    AppWidgetManager m = AppWidgetManager.getInstance(c);
    if (m == null) return;
    int[] ids = m.getAppWidgetIds(new ComponentName(c, getClass()));
    onUpdate(c, m, ids);
  }

  static void refreshInstalled(Context c) {
    new MemoryWidget().refresh(c);
    new RootMemoryWidget().refresh(c);
  }

  static void choose(Activity a) {
    new AlertDialog.Builder(a).setTitle("添加桌面小组件")
        .setItems(new String[] {"可用运存与监控", "文件页与 Root 回收"}, (d, which) -> {
          AppWidgetManager m = AppWidgetManager.getInstance(a);
          Class<?> type = which == 0 ? MemoryWidget.class : RootMemoryWidget.class;
          if (Build.VERSION.SDK_INT >= 26 && m != null && m.isRequestPinAppWidgetSupported()
              && m.requestPinAppWidget(new ComponentName(a, type), null, null)) return;
          new AlertDialog.Builder(a).setMessage("长按桌面空白处，打开小组件列表，在「" + a.getString(R.string.app_name) + "」下选择所需小组件。")
              .setPositiveButton("知道了", null).show();
        }).show();
  }
}
