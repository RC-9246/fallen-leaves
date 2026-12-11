package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import java.text.DateFormat;
import java.util.Date;
import org.json.JSONArray;
import org.json.JSONObject;

final class StorageHome extends ScrollView
    implements SharedPreferences.OnSharedPreferenceChangeListener {
  private final EverydayStyle ui;
  private final TextView amount, capacityLabel;
  private final FrameLayout track;
  private final View fill;
  private final LinearLayout history, analysisCard;
  private final SharedPreferences logPrefs, folderPrefs;
  private String lastHistory;
  private Uri lastFolder;
  private long lastAnalysis = -1;
  private boolean loading, requestedAgain;

  StorageHome(EverydayStyle ui) {
    super(ui.context);
    this.ui = ui;
    logPrefs = getContext().getSharedPreferences("local", Context.MODE_PRIVATE);
    folderPrefs = getContext().getSharedPreferences(FolderAnalysis.FOLDER, Context.MODE_PRIVATE);
    setId(1002);
    LinearLayout page = ui.pageContent(this);
    page.addView(ui.brand(null), ui.block(0));
    TextView title = ui.text("存储清理", 34, ui.ink, true);
    title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    ui.heading(title);
    page.addView(title, ui.block(17));

    LinearLayout hero = ui.column();
    GradientDrawable backdrop =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {0xFF163E48, 0xFF245256, 0xFF34635F});
    backdrop.setCornerRadius(ui.dp(26));
    hero.setBackground(backdrop);
    ui.pad(hero, 20, 20, 20, 17);
    page.addView(hero, ui.block(14));
    LinearLayout top = new LinearLayout(getContext());
    top.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout reading = ui.column();
    reading.addView(ui.text("内部存储可用", 15, 0xFFD0E6DB, true));
    amount = ui.text("—", 46, 0xFFF4FAF5, true);
    amount.setFontFeatureSettings("tnum");
    amount.setLetterSpacing(-.025f);
    reading.addView(amount, ui.block(4));
    top.addView(reading, new LinearLayout.LayoutParams(0, -2, 1));
    if (getResources().getConfiguration().screenWidthDp >= 360
        && getResources().getConfiguration().fontScale < 1.3f) {
      ImageView folders = new ImageView(getContext());
      folders.setImageResource(R.drawable.storage_folders);
      folders.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
      top.addView(folders, new LinearLayout.LayoutParams(ui.dp(76), ui.dp(68)));
    }
    hero.addView(top, ui.block(0));
    capacityLabel = ui.text("正在读取存储空间", 14, 0xFFD0E6DB, false);
    hero.addView(capacityLabel, ui.block(5));
    track = new FrameLayout(getContext());
    track.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    track.setBackground(ui.shape(0x557FA9A5, 3));
    track.setClipToOutline(true);
    fill = new View(getContext());
    fill.setBackground(ui.shape(0xFFB2DECE, 3));
    fill.setPivotX(0);
    fill.setScaleX(0);
    track.addView(fill, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1, ui.dp(5));
    rule.topMargin = ui.dp(13);
    hero.addView(track, rule);
    Button inspect = new Button(getContext());
    inspect.setText("检查临时文件");
    inspect.setTextSize(18);
    inspect.setTextColor(0xFF163E3C);
    inspect.setAllCaps(false);
    inspect.setMinHeight(ui.dp(55));
    inspect.setStateListAnimator(null);
    inspect.setBackground(ui.touch(0xFFD7F0E2, 17));
    inspect.setOnClickListener(v -> open(EverydayStorageActivity.Page.FILES));
    hero.addView(inspect, ui.block(20));

    TextView analysis = ui.text("存储分析", 20, ui.ink, true);
    ui.heading(analysis);
    page.addView(analysis, ui.block(23));
    analysisCard = ui.column();
    analysisCard.setFocusable(true);
    analysisCard.setBackground(ui.touch(ui.surface, 21));
    ui.pad(analysisCard, 16, 14, 16, 14);
    analysisCard.setOnClickListener(v -> open(EverydayStorageActivity.Page.ANALYSIS));
    StorageAnalysisUi.home(ui, analysisCard, null, null);
    page.addView(analysisCard, ui.block(10));

    TextView tools = ui.text("存储工具", 20, ui.ink, true);
    ui.heading(tools);
    page.addView(tools, ui.block(23));
    LinearLayout group = ui.column();
    group.setBackground(ui.shape(ui.surface, 21));
    group.setClipToOutline(true);
    ui.row(
        group,
        R.drawable.mark_scope,
        "大文件",
        "查看所选文件夹里最大的 5 个文件",
        () -> open(EverydayStorageActivity.Page.LARGE));
    ui.divider(group);
    ui.row(
        group,
        R.drawable.mark_spark,
        "应用缓存与占用",
        "查看应用大小，前往系统清理缓存",
        () -> open(EverydayStorageActivity.Page.APPS));
    ui.divider(group);
    ui.row(
        group,
        R.drawable.mark_folder,
        "空间管理",
        "查看存储设备和系统清理工具",
        () -> open(EverydayStorageActivity.Page.SPACE));
    ui.divider(group);
    ui.row(group, R.drawable.mark_widget, ui.context.getString(R.string.widget_add),
        "在桌面查看剩余空间、打开存储分析", () -> HomeWidget.pin(ui.context, true));
    page.addView(group, ui.block(10));
    history = ui.column();
    history.setVisibility(GONE);
    page.addView(history, ui.block(22));
  }

  private void open(EverydayStorageActivity.Page page) {
    EverydayStorageActivity.open(ui.context, page);
  }

  void refresh() {
    if (loading) {
      requestedAgain = true;
      return;
    }
    loading = true;
    Context app = getContext().getApplicationContext();
    EverydaySession session = EverydaySession.get(app);
    session.worker.execute(
        () -> {
          StorageSpace.Capacity space = StorageSpace.capacity(app.getFilesDir());
          String recent = History.raw(app);
          Uri folder = FolderAnalysis.savedTree(app, true);
          FolderAnalysis.Report report = FolderAnalysis.cached(app, folder);
          session.main.post(
              () -> {
                loading = false;
                if (ui.context.isDestroyed() || ui.context.isFinishing()) return;
                EverydayStyle.amount(
                    amount, space == null ? "—" : ByteSize.binary(space.available));
                if (space == null) {
                  EverydayStyle.set(capacityLabel, "暂时读不到存储容量");
                  track.setVisibility(INVISIBLE);
                } else {
                  double fraction = (double) space.available / space.total;
                  EverydayStyle.set(
                      capacityLabel,
                      "共 "
                          + ByteSize.binary(space.total)
                          + (space.used >= 0 ? "  ·  已用 " + ByteSize.binary(space.used) : "")
                          + "  ·  可用 "
                          + Math.round(100 * fraction)
                          + "%");
                  track.setVisibility(VISIBLE);
                  fill.setScaleX((float) fraction);
                }
                if (!recent.equals(lastHistory)) {
                  lastHistory = recent;
                  showHistory(History.parse(recent));
                }
                long at = report == null ? 0 : report.at;
                if (at != lastAnalysis || !java.util.Objects.equals(folder, lastFolder)) {
                  lastFolder = folder;
                  lastAnalysis = at;
                  StorageAnalysisUi.home(ui, analysisCard, folder, report);
                }
                if (requestedAgain) {
                  requestedAgain = false;
                  if (isShown()) refresh();
                }
              });
        });
  }

  private void showHistory(JSONArray log) {
    history.removeAllViews();
    history.setVisibility(log.length() == 0 ? GONE : VISIBLE);
    if (log.length() == 0) return;
    TextView heading = ui.text("最近的文件清理", 20, ui.ink, true);
    ui.heading(heading);
    history.addView(heading);
    LinearLayout records = ui.column();
    records.setBackground(ui.shape(ui.surface, 20));
    ui.pad(records, 16, 2, 16, 14);
    history.addView(records, ui.block(10));
    DateFormat clock = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
    for (int i = 0; i < Math.min(3, log.length()); i++) {
      JSONObject row = log.optJSONObject(i);
      if (row == null) continue;
      long time = row.optLong("time");
      if (time > 0)
        records.addView(ui.text(clock.format(new Date(time)), 13, ui.quiet, false), ui.block(12));
      records.addView(ui.text(row.optString("detail"), 15, ui.ink, false), ui.block(5));
    }
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    logPrefs.registerOnSharedPreferenceChangeListener(this);
    folderPrefs.registerOnSharedPreferenceChangeListener(this);
  }

  @Override
  protected void onDetachedFromWindow() {
    logPrefs.unregisterOnSharedPreferenceChangeListener(this);
    folderPrefs.unregisterOnSharedPreferenceChangeListener(this);
    super.onDetachedFromWindow();
  }

  @Override
  public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
    if (isShown() && (prefs == folderPrefs || "history".equals(key) || key == null)) refresh();
  }
}
