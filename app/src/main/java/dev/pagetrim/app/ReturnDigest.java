package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.github.rootleaf.ui.ThemePack;
import java.text.DateFormat;
import java.util.Date;
import org.json.JSONArray;
import org.json.JSONObject;

/** A grouped list of completed return measurements. Newest first, one row per return. */
final class ReturnDigest extends LinearLayout implements SharedPreferences.OnSharedPreferenceChangeListener {
  private final SharedPreferences prefs;
  private final ThemePack theme;
  private final int limit;
  private final DateFormat clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
  private String rendered;

  ReturnDigest(Activity activity, ThemePack theme, int limit) {
    super(activity);
    this.theme = theme;
    this.limit = limit;
    prefs = ReturnStudy.prefs(activity);
    setOrientation(VERTICAL);
  }

  @Override protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    prefs.registerOnSharedPreferenceChangeListener(this);
    refresh();
  }

  @Override protected void onDetachedFromWindow() {
    prefs.unregisterOnSharedPreferenceChangeListener(this);
    super.onDetachedFromWindow();
  }

  @Override public void onSharedPreferenceChanged(SharedPreferences store, String key) {
    if (key == null || ReturnStudy.RETURNS.equals(key) || "timings".equals(key)) refresh();
  }

  private void refresh() {
    String data = ReturnStudy.recent(prefs);
    if (data.equals(rendered)) return;
    rendered = data;
    removeAllViews();
    JSONArray rows = History.parse(data);
    int shown = 0;
    for (int i = rows.length() - 1; i >= 0 && shown < limit; i--) {
      JSONObject item = rows.optJSONObject(i);
      if (item == null) continue;
      if (shown++ > 0) {
        View divider = new View(getContext());
        divider.setBackgroundColor(theme.rule);
        addView(divider, new LayoutParams(LayoutParams.MATCH_PARENT, dp(1)));
      }
      String label = item.optString("label");
      if (label.isEmpty()) label = item.optString("pkg", "所选应用");
      long time = item.optLong("time", 0);
      TextView meta = line(time > 0 ? label + "  ·  " + clock.format(new Date(time)) : label, 13, theme.muted);
      meta.setPadding(0, dp(10), 0, dp(3));
      TextView result = line(ReturnStudy.summaryLine(item), 17, theme.ink);
      result.setTypeface(theme.titleFace);
      result.setPadding(0, 0, 0, dp(10));
    }
    if (shown == 0) {
      TextView title = line("还没有切回记录", 17, theme.ink);
      title.setTypeface(theme.titleFace);
      title.setPadding(0, dp(8), 0, dp(4));
      line("在「应用使用与后台管理」里完成一次切回测量，就能在这里看到结果。", 14, theme.muted);
    }
  }

  private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

  private TextView line(String text, int size, int color) {
    TextView row = new TextView(getContext());
    row.setText(text);
    row.setTextSize(size);
    row.setTextColor(color);
    addView(row);
    return row;
  }

  static void showAll(Activity activity, ThemePack theme) {
    ReturnDigest list = new ReturnDigest(activity, theme, Integer.MAX_VALUE);
    int inset = list.dp(20);
    list.setPadding(inset, 0, inset, inset);
    list.setBackgroundColor(theme.surface);
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(list);
    new AlertDialog.Builder(activity).setTitle("切回记录").setView(scroll)
        .setPositiveButton("完成", null).show();
  }
}
