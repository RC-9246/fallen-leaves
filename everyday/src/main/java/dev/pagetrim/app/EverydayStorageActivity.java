package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class EverydayStorageActivity extends Activity {
  private static final int PICK = 18;
  private static final String DETAIL = "storage_detail";

  enum Page {
    FILES("临时文件"),
    ANALYSIS("存储分析"),
    LARGE("大文件"),
    APPS("应用缓存与占用"),
    SPACE("空间管理");

    final String title;

    Page(String title) {
      this.title = title;
    }

    static Page restore(String name) {
      for (Page page : values()) if (page.name().equals(name)) return page;
      return null;
    }
  }

  static void open(Activity host, Page page) {
    host.startActivity(
        new Intent(host, EverydayStorageActivity.class).putExtra(DETAIL, page.name()));
  }

  private static final class FileChoice {
    final StorageReview.Item file;
    final boolean checked;

    FileChoice(StorageReview.Item file, boolean checked) {
      this.file = file;
      this.checked = checked;
    }
  }

  private static final class State {
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final Handler main = new Handler(Looper.getMainLooper());
    final Set<String> selected = new HashSet<>();
    final Map<String, FileChoice> fileChoices = new HashMap<>();
    EverydayStorageActivity owner;
    Page page;
    Uri tree;
    CancellationSignal operation;
    StorageReview.Scan scan;
    Set<String> protection = new HashSet<>();
    int excluded;
    FolderAnalysis.Report analysis;
    List<StorageRanking.Entry> apps;
    String report = "", space = "";
    boolean sortingCache = true, returningFromSettings, temporaryTree;
    int generation;

    void render() {
      if (owner != null) owner.render();
    }

    void selectFiles(StorageReview.Scan result, int plan) {
      Set<String> unchanged = new HashSet<>();
      for (StorageReview.Item file : result.candidates) {
        FileChoice prior = fileChoices.get(file.id);
        boolean checked = CleanupPlan.preselect(plan, file.kind);
        if (prior != null && StorageReview.sameFile(prior.file.identity, file.identity)) {
          checked = prior.checked;
          unchanged.add(file.id);
        }
        if (checked) selected.add(file.id);
      }
      fileChoices.keySet().retainAll(unchanged);
    }
  }

  private EverydayStyle ui;
  private State state;
  private LinearLayout body;
  private Runnable unregisterLegacyBack;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ui = new EverydayStyle(this);
    state = (State) getLastNonConfigurationInstance();
    boolean firstLaunch = state == null && saved == null;
    if (state == null) {
      state = new State();
      String entry = getIntent().getStringExtra(DETAIL);
      state.page = Page.restore(saved == null ? entry : saved.getString("page", entry));
      if (state.page == null) {
        // The previous release could leave its storage menu on the system's activity stack.
        openStorageRoot();
        return;
      }
      state.returningFromSettings = saved != null && saved.getBoolean("settings");
      state.tree = FolderAnalysis.savedTree(this, state.page == Page.ANALYSIS);
      if (state.page == Page.ANALYSIS) state.analysis = FolderAnalysis.cached(this, state.tree);
    }
    state.owner = this;
    ScrollView scroll = new ScrollView(this);
    scroll.setId(1003);
    scroll.setBackgroundColor(ui.page);
    scroll.setFillViewport(false);
    body = ui.pageContent(scroll);
    setContentView(scroll);
    if (Build.VERSION.SDK_INT >= 35) {
      scroll.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    }
    if (Build.VERSION.SDK_INT >= 33 && !getIntent().hasExtra(DETAIL))
      unregisterLegacyBack = ModernBack.bind(this, this::openStorageRoot);
    render();
    if (state.operation == null) {
      if (state.page == Page.APPS && state.apps == null && !state.returningFromSettings) readApps();
      else if (state.page == Page.SPACE && state.space.isEmpty()) readSpace();
      else if (firstLaunch && state.page == Page.ANALYSIS && state.tree == null) pick();
      else if (folderPage()
          && state.tree != null
          && state.scan == null
          && (state.page != Page.ANALYSIS || state.analysis == null)) scan(null);
    }
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return state;
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    if (state.page != null) out.putString("page", state.page.name());
    out.putBoolean("settings", state.returningFromSettings);
  }

  @Override
  protected void onDestroy() {
    if (unregisterLegacyBack != null) unregisterLegacyBack.run();
    if (state.owner == this) state.owner = null;
    if (!isChangingConfigurations()) {
      if (state.operation != null) state.operation.cancel();
      state.worker.shutdown();
    }
    super.onDestroy();
  }

  @Override
  protected void onResume() {
    super.onResume();
    EverydayRefresh.foreground(this);
    if (state.page == Page.ANALYSIS
        && state.tree != null
        && checkUriPermission(
                state.tree, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            != PackageManager.PERMISSION_GRANTED) {
      state.generation++;
      if (state.operation != null) state.operation.cancel();
      state.operation = null;
      state.tree = null;
      state.analysis = null;
      state.scan = null;
      message("文件夹授权已失效，请重新选择。");
    }
    if (state.page == Page.FILES && state.tree != null && state.scan != null
        && state.operation == null && !state.protection.equals(FileProtection.rules(this))) {
      scan(null);
    }
    if (state != null && state.returningFromSettings && state.page == Page.APPS) {
      state.returningFromSettings = false;
      readApps();
    }
  }

  private boolean folderPage() {
    return state.page == Page.FILES || state.page == Page.LARGE || state.page == Page.ANALYSIS;
  }

  private void openStorageRoot() {
    startActivity(
        new Intent(this, EverydayActivity.class)
            .putExtra(EverydayActivity.OPEN_STORAGE, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    finish();
  }

  @Override
  public void onBackPressed() {
    if (getIntent().hasExtra(DETAIL)) finish();
    else openStorageRoot();
  }

  private void label(String value, int size, boolean strong) {
    body.addView(ui.text(value, size, strong ? ui.ink : ui.quiet, strong), ui.block(12));
  }

  private Button action(String text, Runnable onClick, boolean enabled) {
    Button b = button(text, onClick, enabled);
    body.addView(b, ui.block(10));
    return b;
  }

  private Button button(String text, Runnable onClick, boolean enabled) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(text);
    b.setTextSize(16);
    b.setTextColor(ui.accent);
    b.setStateListAnimator(null);
    b.setEnabled(enabled);
    b.setAlpha(enabled ? 1f : .5f);
    b.setMinHeight(ui.dp(48));
    b.setBackground(ui.touch(ui.tint, 14));
    b.setOnClickListener(v -> onClick.run());
    return b;
  }

  private void render() {
    body.removeAllViews();
    TextView back = ui.text("‹  存储清理", 16, ui.accent, true);
    back.setContentDescription("返回存储清理");
    back.setMinHeight(ui.dp(48));
    back.setGravity(Gravity.CENTER_VERTICAL);
    back.setFocusable(true);
    back.setOnClickListener(v -> onBackPressed());
    body.addView(back, ui.block(0));
    TextView title = ui.text(state.page.title, 31, ui.ink, true);
    ui.heading(title);
    body.addView(title, ui.block(9));
    if (!state.report.isEmpty()) label(state.report, 15, false);
    if (state.temporaryTree && state.tree != null) label("这个文件夹的授权仅在本次打开期间有效。", 14, false);
    switch (state.page) {
      case ANALYSIS:
        analysis();
        break;
      case FILES:
      case LARGE:
        folder();
        break;
      case APPS:
        label("选一个应用，在系统的存储页面清除缓存。", 15, false);
        if (Build.VERSION.SDK_INT >= 26 && !StorageRanking.hasUsageAccess(this))
          action(
              "允许查看各应用占用",
              () -> {
                try {
                  state.returningFromSettings = true;
                  StorageRanking.openUsageAccessSettings(this);
                } catch (RuntimeException e) {
                  state.returningFromSettings = false;
                  message(e.getMessage());
                }
              },
              true);
        if (state.apps == null) label("正在读取应用列表…", 15, false);
        else if (state.apps.isEmpty()) label("当前没有可列出的应用。", 15, false);
        else {
          action("选择应用（" + state.apps.size() + "）", this::chooseApp, true);
          if (Build.VERSION.SDK_INT >= 26 && StorageRanking.hasUsageAccess(this))
            action(
                state.sortingCache ? "按总占用排序" : "按缓存大小排序",
                () -> {
                  state.sortingCache = !state.sortingCache;
                  StorageRanking.sort(state.apps, state.sortingCache);
                  chooseApp();
                },
                true);
        }
        break;
      case SPACE:
        label(state.space.isEmpty() ? "正在读取容量…" : state.space, 16, false);
        action(
            "打开系统空间管理",
            () -> {
              if (!StorageSpace.openManager(this)) message("本机没有提供这个系统页面。");
            },
            true);
        break;
    }
  }

  private void analysis() {
    if (state.tree == null) {
      label("选择一个文件夹，查看里面的文件类型和占用空间。", 16, false);
      action("选择分析文件夹", this::pick, true);
      return;
    }
    label("当前文件夹  " + FolderAnalysis.folderPath(state.tree), 15, false);
    if (state.analysis != null) StorageAnalysisUi.overview(ui, body, state.analysis);
    boolean idle = state.operation == null;
    LinearLayout controls = new LinearLayout(this);
    boolean stack = getResources().getConfiguration().fontScale > 1.35f;
    controls.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    controls.addView(
        button(idle ? "重新分析" : "正在分析…", () -> scan(null), idle),
        stack ? ui.block(0) : new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout.LayoutParams second =
        stack ? ui.block(6) : new LinearLayout.LayoutParams(0, -2, 1);
    if (!stack) second.setMarginStart(ui.dp(8));
    controls.addView(button("更换分析文件夹", this::pick, idle), second);
    body.addView(controls, ui.block(12));
    if (state.analysis != null) StorageAnalysisUi.details(ui, body, state.analysis);
  }

  private void message(String message) {
    state.report = message == null ? "这项操作暂时无法完成。" : message;
    render();
  }

  private void readApps() {
    State s = state;
    int generation = ++s.generation;
    Context app = getApplicationContext();
    s.worker.execute(
        () -> {
          List<StorageRanking.Entry> items = null;
          try {
            items = StorageRanking.list(app);
          } catch (RuntimeException unavailable) {
          }
          List<StorageRanking.Entry> found = items;
          s.main.post(
              () -> {
                if (generation != s.generation) return;
                s.apps = found == null ? new ArrayList<>() : found;
                if (found == null) s.report = "暂时读不到应用列表。";
                StorageRanking.sort(s.apps, s.sortingCache);
                s.render();
              });
        });
  }

  private void chooseApp() {
    List<StorageRanking.Entry> items = new ArrayList<>(state.apps);
    String[] names = new String[items.size()];
    for (int i = 0; i < names.length; i++) {
      StorageRanking.Entry app = items.get(i);
      names[i] =
          app.label
              + (app.available
                  ? "\n缓存 "
                      + ByteSize.binary(app.cacheBytes)
                      + "  ·  共 "
                      + ByteSize.binary(app.totalBytes)
                  : "");
    }
    new AlertDialog.Builder(this)
        .setTitle("选择应用")
        .setItems(
            names,
            (d, i) -> {
              try {
                state.returningFromSettings = true;
                StorageController.openSettings(this, items.get(i).pkg);
              } catch (RuntimeException changed) {
                state.returningFromSettings = false;
                message(changed.getMessage());
              }
            })
        .setNegativeButton("返回", null)
        .show();
  }

  private void readSpace() {
    State s = state;
    int generation = ++s.generation;
    Context app = getApplicationContext();
    s.worker.execute(
        () -> {
          String text;
          try {
            text = StorageSpace.describe(app);
          } catch (RuntimeException e) {
            text = "暂时读不到存储容量。";
          }
          String report = text;
          s.main.post(
              () -> {
                if (generation == s.generation) {
                  s.space = report;
                  s.render();
                }
              });
        });
  }

  private void folder() {
    boolean idle = state.operation == null;
    label(
        state.page == Page.LARGE
            ? "列出所选文件夹里最大的 5 个文件。"
            : "检查所选文件夹中至少 7 天未改动的临时文件和缓存。可以逐项核对，再决定是否删除。",
        15,
        false);
    action(state.tree == null ? "选择文件夹" : "更换文件夹", this::pick, idle);
    if (state.page == Page.FILES)
      action("保护清单", () -> FileToolsActivity.openProtection(this), idle);
    if (state.tree == null) return;
    label("当前文件夹  " + FolderAnalysis.folderPath(state.tree), 14, false);
    action(idle ? "重新检查" : "正在处理…", () -> scan(null), idle);
    StorageReview.Scan scan = state.scan;
    if (scan == null || !idle) return;
    label("已检查 " + scan.files + " 个文件", 17, true);
    if (state.page == Page.FILES && state.excluded > 0)
      label("保护清单已排除 " + state.excluded + " 个候选文件。", 14, false);
    if (scan.limited || scan.unavailable > 0 || scan.unknownSize > 0)
      label("本次只列出已读到的部分。", 14, false);
    if (state.page == Page.LARGE) {
      if (scan.largest.isEmpty()) label("没有读到有大小记录的文件。", 15, false);
      for (StorageReview.Item i : scan.largest)
        label(ByteSize.binary(i.size) + "  ·  " + relative(i), 15, false);
    } else if (scan.candidates.isEmpty()) label("没有找到符合条件的临时文件。", 15, false);
    else {
      label(
          state.selected.isEmpty()
              ? "打开清单可逐项勾选。"
              : "当前勾选了 " + state.selected.size() + " 个文件，可在清单里调整。",
          15,
          false);
      action("查看可清理项（" + scan.candidates.size() + "）", this::review, true);
    }
  }

  private String relative(StorageReview.Item i) {
    return i.id.substring(DocumentsContract.getTreeDocumentId(state.tree).length() + 1);
  }

  private void pick() {
    int access = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    if (state.page != Page.ANALYSIS) access |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    Intent intent =
        new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .addFlags(access | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    if (Build.VERSION.SDK_INT >= 26 && state.tree != null) {
      String id = DocumentsContract.getTreeDocumentId(state.tree);
      int slash = id.lastIndexOf('/');
      String parent = id.substring(0, slash < 0 ? id.indexOf(':') + 1 : slash);
      intent.putExtra(
          DocumentsContract.EXTRA_INITIAL_URI,
          DocumentsContract.buildDocumentUri(StorageReview.AUTHORITY, parent));
    }
    try {
      startActivityForResult(intent, PICK);
    } catch (ActivityNotFoundException e) {
      message("本机没有可用的系统文件夹选择器。");
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
    Uri tree = data.getData();
    if (!FolderAnalysis.localTree(tree)) {
      message("请选择本机存储里的具体文件夹。");
      return;
    }
    int flags =
        data.getFlags()
            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    boolean analysis = state.page == Page.ANALYSIS;
    if (analysis) flags &= Intent.FLAG_GRANT_READ_URI_PERMISSION;
    if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
      message("文件夹的读取权限暂不可用。");
      return;
    }
    state.temporaryTree = !FolderAnalysis.rememberTree(this, tree, flags, analysis);
    state.tree = tree;
    state.selected.clear();
    state.fileChoices.clear();
    state.scan = null;
    state.analysis = null;
    state.report = "";
    scan(null);
  }

  private void scan(List<StorageReview.Item> toRemove) {
    State s = state;
    if (s.operation != null || s.tree == null) return;
    Uri tree = s.tree;
    Context app = getApplicationContext();
    boolean review = s.page == Page.FILES;
    long order = FolderAnalysis.nextScan();
    int generation = ++s.generation;
    CancellationSignal signal = new CancellationSignal();
    s.operation = signal;
    s.scan = null;
    s.selected.clear();
    s.render();
    s.worker.execute(
        () -> {
          StorageReview.Scan found = null;
          StorageBreakdown usage = new StorageBreakdown();
          String note = "";
          try {
            if (toRemove != null) {
              StorageReview.Removed removed;
              int protectedFiles;
              synchronized (StorageReview.class) {
                List<StorageReview.Item> allowed = new ArrayList<>(toRemove);
                protectedFiles = FileProtection.exclude(allowed, FileProtection.rules(app));
                removed = StorageReview.remove(app, tree, allowed, signal);
              }
              note = removed.summary()
                  + (protectedFiles == 0 ? "" : "另有 " + protectedFiles + " 个已保护，未删除。");
              if (removed.deleted > 0) {
                FileFolders.invalidate(app);
                MemoryJournal.files(app, removed.deleted, 0);
              }
              HomeWidget.refreshInstalled(app, true);
              History.add(app, "文件清理", note);
            }
            if (!signal.isCanceled())
              found =
                  StorageReview.scan(
                      app,
                      tree,
                      review
                          ? EnumSet.allOf(StorageReviewPolicy.Kind.class)
                          : EnumSet.noneOf(StorageReviewPolicy.Kind.class),
                      signal,
                      usage);
          } catch (Exception e) {
            if (!signal.isCanceled())
              note +=
                  (note.isEmpty() ? "" : "\n")
                      + (e.getMessage() == null ? "未能读取这个文件夹。" : e.getMessage());
          }
          StorageReview.Scan result = found;
          FolderAnalysis.Report analysis =
              result == null
                  ? null
                  : FolderAnalysis.fromScan(tree, System.currentTimeMillis(), usage, result);
          String status = note;
          s.main.post(
              () -> {
                if (generation != s.generation || signal.isCanceled()) return;
                s.operation = null;
                s.scan = result;
                if (review && result != null) {
                  s.protection = FileProtection.rules(app);
                  s.excluded = FileProtection.exclude(result.candidates, s.protection);
                  s.fileChoices.keySet().removeIf(id -> FileToolsPolicy.protectedPath(s.protection, id));
                }
                if (analysis != null) {
                  s.analysis = analysis;
                  FolderAnalysis.save(app, analysis, order);
                  if (review) s.selectFiles(result, CleanupPlan.read(app));
                }
                s.report = status;
                s.render();
              });
        });
  }

  private void review() {
    if (state.scan == null || state.operation != null) return;
    if (!state.protection.equals(FileProtection.rules(this))) {
      scan(null);
      return;
    }
    List<StorageReview.Item> items = new ArrayList<>(state.scan.candidates);
    String[] labels = new String[items.size()];
    boolean[] checked = new boolean[items.size()];
    for (int i = 0; i < items.size(); i++) {
      StorageReview.Item file = items.get(i);
      labels[i] = relative(file) + "  ·  " + ByteSize.binary(file.size);
      checked[i] = state.selected.contains(file.id);
    }
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("选择要清理的文件")
            .setMultiChoiceItems(
                labels,
                checked,
                (d, n, on) -> {
                  StorageReview.Item file = items.get(n);
                  state.fileChoices.put(file.id, new FileChoice(file, on));
                  if (on) state.selected.add(file.id);
                  else state.selected.remove(file.id);
                  ((AlertDialog) d)
                      .getButton(AlertDialog.BUTTON_POSITIVE)
                      .setEnabled(!state.selected.isEmpty());
                })
            .setNegativeButton("返回", null)
            .setPositiveButton(
                "下一步",
                (d, w) -> {
                  if (!state.protection.equals(FileProtection.rules(this))) {
                    scan(null);
                    return;
                  }
                  List<StorageReview.Item> picked = new ArrayList<>();
                  long bytes = 0;
                  for (StorageReview.Item item : items)
                    if (state.selected.contains(item.id)) {
                      picked.add(item);
                      bytes += item.size;
                    }
                  if (!picked.isEmpty())
                    new AlertDialog.Builder(this)
                        .setTitle("删除所选文件？")
                        .setMessage(
                            "共 "
                                + picked.size()
                                + " 个，合计 "
                                + ByteSize.binary(bytes)
                                + "。删除后无法在落叶中撤销。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (confirm, which) -> scan(picked))
                        .show();
                })
            .create();
    dialog.setOnDismissListener(
        d -> {
          if (!isDestroyed() && !isFinishing()) render();
        });
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!state.selected.isEmpty());
  }
}
