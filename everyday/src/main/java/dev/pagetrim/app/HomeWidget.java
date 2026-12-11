package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.RelativeSizeSpan;
import android.util.DisplayMetrics;
import android.util.SizeF;
import android.util.TypedValue;
import android.widget.RemoteViews;
import dev.pagetrim.everyday.R;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public abstract class HomeWidget extends AppWidgetProvider {
  private static final String ENTRY = "dev.pagetrim.app.WidgetEntry";
  private static final String REFRESH = "dev.pagetrim.everyday.widget.REFRESH";
  private static final int FLAGS = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
  private static final Executor worker = Executors.newSingleThreadExecutor();

  enum Destination {
    MEMORY, STORAGE, CLEAN, ANALYSIS;

    boolean storage() {
      return this == STORAGE || this == ANALYSIS;
    }

    static Destination named(String name) {
      for (Destination target : values()) if (target.name().equals(name)) return target;
      return null;
    }
  }

  public static final class Memory extends HomeWidget {
    public Memory() { super(false); }
  }

  public static final class Storage extends HomeWidget {
    public Storage() { super(true); }
  }

  private final boolean storage;

  private HomeWidget(boolean storage) {
    this.storage = storage;
  }

  static Destination destination(Context context, Intent intent) {
    if (intent == null || (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        || !new ComponentName(context, ENTRY).equals(intent.getComponent())) return null;
    return Destination.named(intent.getAction());
  }

  private static PendingIntent open(Context c, Destination destination) {
    Intent intent = new Intent(destination.name()).setComponent(new ComponentName(c, ENTRY))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(c, 0, intent, FLAGS);
  }

  private static ComponentName provider(Context c, boolean storage) {
    return new ComponentName(c, storage ? Storage.class : Memory.class);
  }

  private static Intent refreshIntent(Context c, boolean storage) {
    return new Intent(REFRESH).setComponent(provider(c, storage));
  }

  static void refreshInstalled(Context c, boolean storage) {
    c.sendBroadcast(refreshIntent(c, storage));
  }

  static void pin(Activity activity, boolean storage) {
    AppWidgetManager manager = activity.getSystemService(AppWidgetManager.class);
    if (Build.VERSION.SDK_INT >= 26 && manager != null) {
      try {
        if (manager.isRequestPinAppWidgetSupported()
            && manager.requestPinAppWidget(provider(activity, storage), null, null)) return;
      } catch (IllegalStateException | SecurityException unavailable) {
        // Some launchers only expose their widget picker.
      }
    }
    String name = activity.getString(storage ? R.string.widget_storage_name : R.string.widget_memory_name);
    new AlertDialog.Builder(activity).setTitle(R.string.widget_add)
        .setMessage(activity.getString(R.string.widget_manual, name))
        .setPositiveButton("知道了", null).show();
  }

  @Override public void onReceive(Context context, Intent intent) {
    if (REFRESH.equals(intent.getAction())) schedule(context, null);
    else super.onReceive(context, intent);
  }

  @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
    schedule(context, ids);
  }

  @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle options) {
    schedule(c, new int[] {id});
  }

  private void schedule(Context context, int[] requested) {
    Context app = context.getApplicationContext();
    PendingResult pending = goAsync();
    worker.execute(() -> {
      try {
        AppWidgetManager manager = app.getSystemService(AppWidgetManager.class);
        if (manager == null) return;
        int[] ids = requested == null ? manager.getAppWidgetIds(provider(app, storage)) : requested;
        if (ids.length > 0) update(app, manager, ids);
      } finally {
        if (pending != null) pending.finish();
      }
    });
  }

  private void update(Context c, AppWidgetManager manager, int[] ids) {
    long available = -1, total = -1;
    if (storage) {
      StorageSpace.Capacity space = StorageSpace.capacity(c.getFilesDir());
      if (space != null) {
        available = space.available;
        total = space.total;
      }
    } else {
      MemStats memory = MemStats.read(c);
      available = memory.available;
      total = memory.total;
    }
    String time = DateFormat.getTimeFormat(c).format(new Date());
    float scale = c.getResources().getConfiguration().fontScale;
    float width = 218 * Math.max(1f, scale), height = 61 + 69 * Math.max(1f, scale);
    int action = storage ? R.string.widget_analyze : R.string.widget_clean;
    if (!storage && (CleanupPlan.read(c) & CleanupPlan.MEMORY) == 0
        && EverydayMemory.selection(c).isEmpty()) action = R.string.widget_choose;
    RemoteViews compact = layout(c, available, total, time, action, false);
    RemoteViews wide = layout(c, available, total, time, action, true);
    if (Build.VERSION.SDK_INT >= 31) {
      Map<SizeF, RemoteViews> sizes = new LinkedHashMap<>();
      sizes.put(new SizeF(1, 1), compact);
      sizes.put(new SizeF(width, height), wide);
      manager.updateAppWidget(ids, new RemoteViews(sizes));
    } else {
      for (int id : ids) {
        Bundle opts = manager.getAppWidgetOptions(id);
        RemoteViews portrait = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) >= width
            && opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) >= height ? wide : compact;
        RemoteViews landscape = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) >= width
            && opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= height ? wide : compact;
        manager.updateAppWidget(id, new RemoteViews(landscape, portrait));
      }
    }
  }

  private RemoteViews layout(Context c, long available, long total, String time, int action, boolean wide) {
    RemoteViews view = new RemoteViews(c.getPackageName(), storage ? R.layout.widget_storage : R.layout.widget_memory);
    String value = ByteSize.binary(available);
    SpannableString amount = new SpannableString(value);
    int unit = value.lastIndexOf(' ');
    if (unit > 0)
      amount.setSpan(new RelativeSizeSpan(.62f), unit, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    view.setTextViewText(R.id.widget_value, amount);
    if (wide) {
      view.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, 14);
      view.setTextViewTextSize(R.id.widget_value, TypedValue.COMPLEX_UNIT_SP, 30);
      view.setTextViewTextSize(R.id.widget_detail, TypedValue.COMPLEX_UNIT_SP, 11);
      view.setTextViewTextSize(R.id.widget_action, TypedValue.COMPLEX_UNIT_SP, 15);
    } else {
      fitCompact(c, view, value, unit);
    }
    view.setTextViewText(R.id.widget_action, c.getText(action));
    String detail = available < 0 ? c.getString(R.string.widget_unavailable)
        : wide && total > 0 ? c.getString(R.string.widget_capacity, ByteSize.binary(total), time)
        : c.getString(R.string.widget_updated, time);
    view.setTextViewText(R.id.widget_detail, detail);
    String heading = c.getString(storage ? R.string.widget_storage_label : R.string.widget_memory_label);
    view.setContentDescription(R.id.widget_open, heading + "，" + value + "，" + detail);
    view.setOnClickPendingIntent(R.id.widget_open, open(c, storage ? Destination.STORAGE : Destination.MEMORY));
    view.setOnClickPendingIntent(R.id.widget_action, open(c, storage ? Destination.ANALYSIS : Destination.CLEAN));
    view.setContentDescription(R.id.widget_refresh, c.getString(R.string.widget_refresh) + "，" + detail);
    view.setOnClickPendingIntent(R.id.widget_refresh,
        PendingIntent.getBroadcast(c, 0, refreshIntent(c, storage), FLAGS));
    return view;
  }

  private static void fitCompact(Context c, RemoteViews view, String value, int unit) {
    // The compact card must fit the provider's minimum 128 dp width, including both insets.
    DisplayMetrics metrics = c.getResources().getDisplayMetrics();
    Paint type = new Paint(Paint.ANTI_ALIAS_FLAG);
    type.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    type.setTextSize(24f);
    float width = unit < 0 ? type.measureText(value)
        : type.measureText(value, 0, unit) + .62f * type.measureText(value, unit, value.length());
    float valueDp = Math.min(24f, 24f * 104f / Math.max(1f, width));
    compactSize(view, R.id.widget_value, 24, valueDp, metrics);
    compactSize(view, R.id.widget_title, 14, 14, metrics);
    compactSize(view, R.id.widget_detail, 11, 10.5f, metrics);
    compactSize(view, R.id.widget_action, 15, 16, metrics);
  }

  private static void compactSize(RemoteViews view, int id, float sp, float maxDp, DisplayMetrics metrics) {
    float px = Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics),
        maxDp * metrics.density);
    view.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, px);
  }
}
