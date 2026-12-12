package dev.pagetrim.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import dev.pagetrim.app.MediaCatalog.Item;
import io.github.rootleaf.ui.SlidingSelection;
import io.github.rootleaf.ui.UiMotion;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Explicitly opened local album. No background indexing, automatic selection or permanent delete.
 */
public final class MediaReviewActivity extends Activity {
  private static final int REQUEST = 81, TRASH = 82, RECOVER = 83, MAX_SELECTION = 50;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final ExecutorService images = Executors.newFixedThreadPool(2);
  private final Handler main = new Handler(Looper.getMainLooper());
  private final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>(5 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
          return value.getAllocationByteCount();
        }
      };
  private List<Item> rows = Collections.emptyList();
  private final Set<String> checked = new HashSet<>();
  private final AlbumAdapter adapter = new AlbumAdapter();
  private TextView[] tabs;
  private boolean bin;
  private EverydayStyle ui;
  private SlidingSelection bar;
  private ListView list;
  private boolean compact;
  private TextView status, scope, action, filter, access, explanation, retry;
  private LinearLayout commands;
  private CancellationSignal scan, decoding;
  private MediaCatalog catalog;
  private int mode, pending, restoreIndex, restoreTop;
  private boolean active, confirming;
  private int requestedGroups;
  private String month = "", selectedVersion;
  private AlertDialog dialog;

  static void open(Context c) {
    open(c, MediaCatalog.SCREEN);
  }

  static void recovery(Activity c) {
    if (Build.VERSION.SDK_INT >= 30) open(c, MediaCatalog.BIN_IMAGES);
    else
      new AlertDialog.Builder(c)
          .setTitle("找回照片和视频")
          .setMessage("这台手机无法从落叶访问系统回收站。请打开原相册，到「最近删除」或「回收站」查找。普通文件的永久删除无法在这里恢复。")
          .setPositiveButton("知道了", null)
          .show();
  }

  static void open(Context c, int tab) {
    c.startActivity(new Intent(c, MediaReviewActivity.class).putExtra("entry_tab", tab));
  }

  private TextView button(String text, Runnable click) {
    TextView b = ui.text(text, 15, ui.accent, true);
    b.setGravity(Gravity.CENTER);
    b.setBackground(ui.touch(ui.surface, 15));
    b.setMinHeight(ui.dp(48));
    b.setFocusable(true);
    ui.pad(b, 9, 6, 9, 6);
    b.setOnClickListener(v -> click.run());
    return b;
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
    ui = new EverydayStyle(this);
    mode = getIntent().getIntExtra("entry_tab", MediaCatalog.SCREEN);
    if (saved != null) {
      mode = saved.getInt("tab");
      month = saved.getString("month", "");
      pending = saved.getInt("pending");
      selectedVersion = saved.getString("version");
      requestedGroups = saved.getInt("requestedGroups");
      restoreIndex = saved.getInt("index");
      restoreTop = saved.getInt("top");
      ArrayList<String> keys = saved.getStringArrayList("picked");
      if (keys != null && pending == 0) checked.addAll(keys);
    }
    bin = MediaCatalog.inBin(mode);
    if (bin && Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    LinearLayout root = ui.column();
    root.setBackgroundColor(ui.page);
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    LinearLayout page = ui.column();
    int margin = Math.max(16, (getResources().getConfiguration().screenWidthDp - 640) / 2);
    ui.pad(page, margin, 8, margin, 8);
    root.addView(page, new LinearLayout.LayoutParams(-1, -1));
    LinearLayout top = new LinearLayout(this);
    top.setGravity(Gravity.CENTER_VERTICAL);
    TextView back = button("‹ 返回", this::finish);
    back.setContentDescription("返回存储清理");
    top.addView(back);
    TextView title = ui.text(bin ? "相册回收站" : "相册整理", 22, ui.ink, true);
    ui.heading(title);
    ui.pad(title, 12, 0, 6, 0);
    top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    access = button("管理权限", this::request);
    top.addView(access);
    page.addView(top, ui.block(0));
    android.content.res.Configuration config = getResources().getConfiguration();
    compact = config.screenHeightDp < 540 || config.fontScale > 1.35f;
    LinearLayout controls = compact ? ui.column() : page;
    scope = ui.text("", 13, ui.quiet, false);
    controls.addView(scope, ui.block(10));
    bar = new SlidingSelection(this, ui.surface, 13, ColorStateList.valueOf(0x2277BB99));
    bar.setBackground(ui.shape(ui.tint, 16));
    ui.pad(bar, 3, 3, 3, 3);
    String[] names = bin ? new String[] {"照片", "视频"} : new String[] {"截图", "录屏", "相似照片", "大视频"};
    tabs = new TextView[names.length];
    for (int i = 0; i < tabs.length; i++) {
      int index = bin ? MediaCatalog.BIN_IMAGES + i : i;
      tabs[i] = button(names[i], () -> change(index));
      ui.pad(tabs[i], 2, 5, 2, 5);
      bar.addOption(tabs[i]);
    }
    controls.addView(bar, ui.block(12));
    highlight();
    LinearLayout info = new LinearLayout(this);
    info.setGravity(Gravity.CENTER_VERTICAL);
    status = ui.text("", 14, ui.ink, true);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    info.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
    filter = button("全部月份", this::months);
    info.addView(filter);
    controls.addView(info, ui.block(8));
    explanation = ui.text("", 13, ui.quiet, false);
    controls.addView(explanation, ui.block(7));
    retry = button("重新查看", this::load);
    controls.addView(retry, ui.block(12));
    list = new ListView(this);
    if (compact) list.addHeaderView(controls, null, false);
    list.setAdapter(adapter);
    list.setDivider(null);
    list.setVerticalScrollBarEnabled(false);
    list.setRecyclerListener(
        view -> {
          if (view instanceof Row) ((Row) view).cancel();
        });
    page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    commands = new LinearLayout(this);
    commands.addView(
        button(
            "取消选择",
            () -> {
              checked.clear();
              refreshSelection();
            }));
    action = button("移到回收站", this::confirm);
    action.setBackground(ui.touch(ui.tint, 15));
    LinearLayout.LayoutParams weight = new LinearLayout.LayoutParams(0, -2, 1);
    weight.setMarginStart(ui.dp(8));
    commands.addView(action, weight);
    page.addView(commands, ui.block(6));
    commands.setVisibility(View.GONE);
    setContentView(root);
  }

  private void highlight() {
    int index = bin ? mode - MediaCatalog.BIN_IMAGES : mode;
    bar.select(index);
    for (int i = 0; i < tabs.length; i++) tabs[i].setTextColor(i == index ? ui.accent : ui.quiet);
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("tab", mode);
    out.putString("month", month);
    out.putInt("pending", pending);
    out.putString("version", selectedVersion);
    out.putInt("requestedGroups", requestedGroups);
    out.putStringArrayList("picked", new ArrayList<>(checked));
    out.putInt("index", list.getChildCount() == 0 ? restoreIndex : list.getFirstVisiblePosition());
    out.putInt("top", list.getChildCount() == 0 ? restoreTop : list.getChildAt(0).getTop());
  }

  @Override
  protected void onResume() {
    super.onResume();
    EverydayRefresh.foreground(this);
    active = true;
    load();
  }

  @Override
  protected void onPause() {
    active = false;
    if (list.getChildCount() != 0) {
      restoreIndex = list.getFirstVisiblePosition();
      restoreTop = list.getChildAt(0).getTop();
    }
    if (dialog != null) {
      dialog.dismiss();
      dialog = null;
    }
    cancel();
    super.onPause();
  }

  @Override
  protected void onStop() {
    catalog = null;
    rows = Collections.emptyList();
    adapter.notifyDataSetChanged();
    cache.evictAll();
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    worker.shutdownNow();
    images.shutdownNow();
    main.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  private void cancel() {
    if (scan != null) scan.cancel();
    if (decoding != null) decoding.cancel();
    confirming = false;
  }

  private void change(int index) {
    if (index == mode || confirming) return;
    if (!checked.isEmpty()) {
      dialog =
          new AlertDialog.Builder(this)
              .setTitle("切换后清空勾选？")
              .setMessage("会保留全部文件。")
              .setNegativeButton("取消", null)
              .setPositiveButton(
                  "切换",
                  (d, w) -> {
                    checked.clear();
                    change(index);
                  })
              .show();
      return;
    }
    mode = index;
    month = "";
    checked.clear();
    restoreIndex = restoreTop = 0;
    highlight();
    load();
  }

  private boolean grant(String name) {
    return checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED;
  }

  private boolean full(boolean video) {
    if (Build.VERSION.SDK_INT < 33) return grant(Manifest.permission.READ_EXTERNAL_STORAGE);
    return grant(
        video ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_MEDIA_IMAGES);
  }

  private boolean partial() {
    return Build.VERSION.SDK_INT >= 34
        && grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
  }

  private int currentGroup() {
    return AlbumPolicy.permissionGroup(Build.VERSION.SDK_INT, MediaCatalog.videos(mode));
  }

  private boolean askedHere() {
    return (requestedGroups & currentGroup()) != 0;
  }

  private void request() {
    if (confirming) return;
    if (full(MediaCatalog.videos(mode)) || (askedHere() && !partial())) {
      try {
        startActivity(
            new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
      } catch (RuntimeException e) {
        toast("请在系统设置中管理落叶的媒体权限。");
      }
      return;
    }
    int group = currentGroup();
    String[] permissions =
        AlbumPolicy.requestedPermissions(
            Build.VERSION.SDK_INT,
            MediaCatalog.videos(mode),
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    try {
      requestedGroups |= group;
      requestPermissions(permissions, REQUEST);
    } catch (RuntimeException unavailable) {
      requestedGroups &= ~group;
      toast("无法打开权限申请，可以稍后重试或在系统设置中管理。");
    }
  }

  private void load() {
    if (!active || pending != 0) return;
    cache.evictAll();
    cancel();
    list.setEnabled(true);
    scan = new CancellationSignal();
    decoding = new CancellationSignal();
    catalog = null;
    rows = Collections.emptyList();
    adapter.notifyDataSetChanged();
    commands.setVisibility(View.GONE);
    retry.setVisibility(View.GONE);
    filter.setVisibility(View.GONE);
    boolean full = full(MediaCatalog.videos(mode)), part = partial();
    access.setText(full ? "管理权限" : part ? "重新选择" : askedHere() ? "去设置" : "允许访问");
    if (!full && !part) {
      checked.clear();
      scope.setText(
          Build.VERSION.SDK_INT < 33
              ? "在本机整理照片和视频"
              : MediaCatalog.videos(mode) ? "此页只申请视频访问权" : "此页只申请照片访问权");
      status.setText("由你决定落叶能看到哪些内容");
      explanation.setText(
          bin
              ? "允许访问后，只查看系统对落叶可见的回收站项目。也可以在原相册的「最近删除」里找回。"
              : "允许访问后，可按月整理截图、录屏和大视频，或在本机对比相似照片。不会上传或自动删除。也可以只选择一个文件夹。");
      retry.setText(bin ? "返回上页" : "只选择文件夹");
      retry.setOnClickListener(
          v -> {
            if (bin) finish();
            else FileToolsActivity.open(this);
          });
      retry.setVisibility(View.VISIBLE);
      return;
    }
    String device = Build.VERSION.SDK_INT >= 29 ? "主存储" : "本机";
    scope.setText(device + (full ? "" : " · 仅已允许的部分媒体") + "  ·  点缩略图预览");
    boolean groups = mode == MediaCatalog.SIMILAR;
    String hint =
        groups
            ? "比对最近加入的 240 张可见图片，每组至少留一张。"
            : mode == MediaCatalog.LARGE ? "至少 100 MiB 的可见视频，按大小排列。" : "根据名称和文件夹识别，按加入相册的月份整理。";
    explanation.setText(
        bin
            ? "只显示系统允许访问的项目，可能包括其他应用移入的内容。到期时间以系统为准。找不到时请查看原相册的「最近删除」。"
            : hint + (Build.VERSION.SDK_INT < 30 ? "请到系统相册处理。" : "跳过系统标记的收藏。"));
    CancellationSignal signal = scan;
    status.setText(groups ? "最近的照片" : "按月份查看");
    main.postDelayed(
        () -> {
          if (!signal.isCanceled() && catalog == null && retry.getVisibility() == View.GONE)
            status.setText(groups ? "正在本机对比…" : "正在读取…");
        },
        180);
    int tab = mode;
    worker.execute(
        () -> {
          if (signal.isCanceled()) return;
          try {
            MediaCatalog data = MediaCatalog.load(getApplicationContext(), tab, signal);
            main.post(
                () -> {
                  if (signal.isCanceled() || !active) return;
                  catalog = data;
                  populate();
                });
          } catch (IOException | RuntimeException unavailable) {
            main.post(
                () -> {
                  if (signal.isCanceled() || !active) return;
                  status.setText("读取失败，请检查授权或重试");
                  retry.setText("重新查看");
                  retry.setOnClickListener(v -> load());
                  retry.setVisibility(View.VISIBLE);
                });
          }
        });
  }

  private void populate() {
    if (!catalog.byMonth.containsKey(month)) month = "";
    rows = catalog.byMonth.get(month);
    long total = catalog.totals.get(month);
    if (!checked.isEmpty()) {
      int before = checked.size();
      if (catalog.version == null || !catalog.version.equals(selectedVersion)) checked.clear();
      else {
        Set<String> visible = new HashSet<>();
        for (Item item : rows) if (checked.contains(item.key())) visible.add(item.key());
        checked.retainAll(visible);
        if (!keepersRemain()) checked.clear();
      }
      if (checked.size() < before) toast("相册或访问范围有变化，已取消无法核对的勾选。");
    }
    selectedVersion = catalog.version;
    filter.setText(month.isEmpty() ? "全部月份" : month);
    filter.setVisibility(
        mode == MediaCatalog.SIMILAR || catalog.byMonth.size() < 2 ? View.GONE : View.VISIBLE);
    status.setText(
        (rows.isEmpty() ? "此范围内没有找到匹配项" : rows.size() + " 项  ·  " + ByteSize.binary(total))
            + (catalog.truncated ? "  ·  仅查前 " + catalog.inspected + " 项" : "")
            + (catalog.favorites == 0 ? "" : "  ·  保留收藏 " + catalog.favorites + " 项")
            + (catalog.missed == 0 ? "" : "  ·  跳过 " + catalog.missed + " 项"));
    refreshSelection();
    list.setSelectionFromTop(Math.min(restoreIndex, Math.max(0, rows.size() - 1)), restoreTop);
    restoreIndex = restoreTop = 0;
    if (!compact && !rows.isEmpty()) UiMotion.enter(list, 0);
  }

  private void months() {
    if (catalog == null || confirming) return;
    String[] choices = catalog.byMonth.keySet().toArray(new String[0]);
    choices[0] = "全部月份";
    dialog =
        new AlertDialog.Builder(this)
            .setTitle("按加入月份查看")
            .setItems(
                choices,
                (d, index) -> {
                  String next = index == 0 ? "" : choices[index];
                  if (month.equals(next)) return;
                  Runnable showMonth =
                      () -> {
                        month = next;
                        checked.clear();
                        populate();
                      };
                  if (checked.isEmpty()) showMonth.run();
                  else
                    dialog =
                        new AlertDialog.Builder(this)
                            .setTitle("更换月份并清空勾选？")
                            .setMessage("会保留全部文件。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("更换月份", (v, w) -> showMonth.run())
                            .show();
                })
            .show();
  }

  private boolean keepersRemain() {
    if (mode != MediaCatalog.SIMILAR || checked.isEmpty()) return true;
    Set<Integer> kept = new HashSet<>();
    for (Item item : rows) if (!checked.contains(item.key())) kept.add(item.group);
    for (Item item : rows) if (!kept.contains(item.group)) return false;
    return true;
  }

  private void toggle(Item item) {
    if (item == null || confirming || Build.VERSION.SDK_INT < 30) return;
    if (selectedVersion == null || item.generation < 0) {
      toast("暂时无法核对该媒体，请在系统相册中处理。");
      refreshSelection();
      return;
    }
    String key = item.key();
    if (!checked.remove(key)) {
      if (checked.size() >= MAX_SELECTION) toast("每次最多选 50 项");
      else {
        checked.add(key);
        if (!keepersRemain()) {
          checked.remove(key);
          toast("同组至少保留一张照片");
        }
      }
    }
    refreshSelection();
  }

  private void refreshSelection() {
    action.setText((bin ? "恢复到相册（" : "移到回收站（") + checked.size() + "）");
    UiMotion.disclose(commands, !checked.isEmpty());
    adapter.notifyDataSetChanged();
  }

  private void preview(Item item) {
    if (item == null || confirming) return;
    ImageView image = new ImageView(this);
    image.setAdjustViewBounds(true);
    image.setMaxHeight(ui.dp(380));
    image.setMinimumHeight(ui.dp(128));
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    image.setContentDescription(item.name);
    AlertDialog.Builder b =
        new AlertDialog.Builder(this)
            .setTitle(item.name)
            .setMessage(
                item.folder + "  " + ByteSize.binary(item.bytes) + (bin ? "\n" + item.expiry : ""))
            .setView(image)
            .setNegativeButton("关闭", null);
    if (!bin)
      b.setNeutralButton(
          item.video ? "其他应用播放" : "其他应用打开",
          (d, w) -> {
            try {
              startActivity(
                  new Intent(Intent.ACTION_VIEW)
                      .setDataAndType(item.uri, item.video ? "video/*" : "image/*")
                      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (RuntimeException unavailable) {
              toast("没有可用的查看器，或此项已不可读。");
            }
          });
    if (Build.VERSION.SDK_INT >= 30)
      b.setPositiveButton(checked.contains(item.key()) ? "取消勾选" : "勾选", (d, w) -> toggle(item));
    AlertDialog shown = dialog = b.show();
    CancellationSignal s = new CancellationSignal();
    shown.setOnDismissListener(v -> s.cancel());
    images.execute(
        () -> {
          try {
            Bitmap bitmap = MediaCatalog.thumbnail(getContentResolver(), item, 960, s);
            main.post(
                () -> {
                  if (!s.isCanceled() && shown.isShowing()) image.setImageBitmap(bitmap);
                });
          } catch (IOException | RuntimeException failure) {
            main.post(
                () -> {
                  if (!s.isCanceled()) toast("暂时无法预览");
                });
          }
        });
  }

  private final class Row extends LinearLayout {
    final ImageView thumb;
    final TextView name, detail;
    final CheckBox mark;
    Item bound;
    Future<?> task;

    Row() {
      super(MediaReviewActivity.this);
      setGravity(Gravity.CENTER_VERTICAL);
      ui.pad(this, 0, 7, 0, 7);
      thumb = new ImageView(getContext());
      thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
      thumb.setBackground(ui.shape(ui.tint, 12));
      thumb.setClipToOutline(true);
      thumb.setOnClickListener(v -> preview(bound));
      addView(thumb, new LayoutParams(ui.dp(68), ui.dp(68)));
      LinearLayout labels = ui.column();
      ui.pad(labels, 12, 6, 4, 6);
      labels.setMinimumHeight(ui.dp(56));
      labels.setGravity(Gravity.CENTER_VERTICAL);
      labels.setBackground(ui.touch(ui.page, 12));
      labels.setOnClickListener(v -> preview(bound));
      name = ui.text("", 15, ui.ink, true);
      name.setMaxLines(2);
      name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
      detail = ui.text("", 13, ui.quiet, false);
      labels.addView(name);
      labels.addView(detail, ui.block(5));
      addView(labels, new LayoutParams(0, -2, 1));
      mark = new CheckBox(getContext());
      mark.setVisibility(Build.VERSION.SDK_INT >= 30 ? VISIBLE : GONE);
      mark.setOnClickListener(v -> toggle(bound));
      addView(mark, new LayoutParams(ui.dp(48), ui.dp(52)));
    }

    void cancel() {
      if (task != null) task.cancel(false);
      bound = null;
      thumb.setImageDrawable(null);
    }

    void bind(Item item) {
      mark.setChecked(checked.contains(item.key()));
      if (bound == item) return;
      cancel();
      bound = item;
      name.setText(item.name);
      detail.setText(
          (item.group > 0 ? "第 " + item.group + " 组  ·  " : "")
              + (bin ? item.expiry : item.month)
              + "  ·  "
              + ByteSize.binary(item.bytes));
      mark.setContentDescription("选择 " + item.name);
      thumb.setContentDescription("预览 " + item.name);
      Bitmap ready = cache.get(item.key());
      if (ready != null) {
        thumb.setImageBitmap(ready);
        return;
      }
      CancellationSignal signal = decoding;
      int size = ui.dp(72);
      task =
          images.submit(
              () -> {
                if (signal.isCanceled()) return;
                try {
                  Bitmap b = MediaCatalog.thumbnail(getContentResolver(), item, size, signal);
                  if (b == null || signal.isCanceled()) return;
                  main.post(
                      () -> {
                        if (!active || signal.isCanceled()) return;
                        cache.put(item.key(), b);
                        if (bound == item) thumb.setImageBitmap(b);
                      });
                } catch (IOException | RuntimeException ignored) {
                  /* Missing thumbnails still allow opening. */
                }
              });
    }
  }

  private final class AlbumAdapter extends BaseAdapter {
    public int getCount() {
      return rows.size();
    }

    public Item getItem(int position) {
      return rows.get(position);
    }

    public long getItemId(int position) {
      return position;
    }

    public View getView(int position, View old, ViewGroup group) {
      Row row = old == null ? new Row() : (Row) old;

      row.bind(getItem(position));
      return row;
    }
  }

  private void confirm() {
    if (Build.VERSION.SDK_INT < 30 || confirming || checked.isEmpty() || !keepersRemain()) return;
    String message =
        bin
            ? "将请系统把所选 " + checked.size() + " 项恢复到相册。恢复后，其他有权限的应用也可以查看。"
            : "将 " + checked.size() + " 项移到系统回收站。可在系统规定的期限内恢复，空间可能不会立即释放。";
    List<String> names = new ArrayList<>();
    for (Item item : rows)
      if (checked.contains(item.key())) names.add(item.name + " · " + ByteSize.binary(item.bytes));
    dialog =
        new AlertDialog.Builder(this)
            .setTitle(bin ? "恢复所选内容？" : "核对所选内容")
            .setMessage(message + "\n\n" + android.text.TextUtils.join("\n", names))
            .setNegativeButton("取消", null)
            .setPositiveButton("交给系统确认", (d, w) -> prepareTrash())
            .show();
  }

  private void prepareTrash() {
    if (!active
        || confirming
        || pending != 0
        || checked.isEmpty()
        || !keepersRemain()
        || catalog == null) return;
    List<Item> targets = new ArrayList<>(), verify = new ArrayList<>();
    Set<Integer> groups = new HashSet<>();
    for (Item item : rows)
      if (checked.contains(item.key())) {
        groups.add(item.group);
        targets.add(item);
      }
    if (targets.size() != checked.size()) return;
    if (mode == MediaCatalog.SIMILAR)
      for (Item item : rows)
        if (!checked.contains(item.key()) && groups.remove(item.group)) verify.add(item);
    verify.addAll(0, targets);
    String version = selectedVersion;
    confirming = true;
    commands.setVisibility(View.GONE);
    status.setText("正在核对所选内容…");
    list.setEnabled(false);
    CancellationSignal signal = scan;
    worker.execute(
        () -> {
          try {
            for (Item item : verify) {
              signal.throwIfCanceled();
              if ((item.trashed == 1) != bin
                  || !MediaCatalog.unchanged(getContentResolver(), item, signal))
                throw new IOException();
            }
            List<Uri> uris = new ArrayList<>();
            for (Item item : targets) uris.add(item.uri);
            signal.throwIfCanceled();
            if (version == null || !version.equals(MediaCatalog.version(getApplicationContext())))
              throw new IOException();
            PendingIntent request = MediaStore.createTrashRequest(getContentResolver(), uris, !bin);
            main.post(
                () -> {
                  if (!active || signal.isCanceled()) return;
                  try {
                    pending = targets.size();
                    startIntentSenderForResult(
                        request.getIntentSender(), bin ? RECOVER : TRASH, null, 0, 0, 0);
                  } catch (IntentSender.SendIntentException | RuntimeException failure) {
                    stale();
                  }
                });
          } catch (IOException | RuntimeException failure) {
            main.post(
                () -> {
                  if (active && !signal.isCanceled()) stale();
                });
          }
        });
  }

  private void stale() {
    pending = 0;
    checked.clear();
    toast("文件或权限有变，或系统无法处理。请重新核对。");
    load();
  }

  @Override
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code != TRASH && code != RECOVER) return;
    int count = pending;
    pending = 0;
    if (result == RESULT_OK && count > 0) {
      checked.clear();
      Context app = getApplicationContext();
      if (code == TRASH) MemoryJournal.files(app, 0, count);
      else MemoryJournal.restored(app, count);
      String note = (code == TRASH ? "系统已确认移入回收站，共 " : "系统已确认恢复到相册，共 ") + count + " 项";
      FileFolders.invalidate(app);
      EverydaySession.get(app).worker.execute(() -> History.add(app, "相册整理", note));
      toast(note);
    } else toast(code == RECOVER ? "未恢复所选内容" : "未移入回收站");
  }

  private void toast(String message) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
  }
}
