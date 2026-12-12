package dev.pagetrim.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import dev.pagetrim.app.FileInventory.Filter;
import dev.pagetrim.app.FileInventory.Item;
import dev.pagetrim.app.FileInventory.Mode;
import io.github.rootleaf.ui.SlidingSelection;
import io.github.rootleaf.ui.UiMotion;
import java.util.ArrayList;
import java.util.List;

/** A single recyclable list for folder-based review. No new storage permission. */
public final class FileToolsActivity extends Activity {
  private static final int PICK = 39, PICK_PROTECTION = 40;
  private static final String ACTION = "file_view";
  private static final long[] SIZES = {0, 10, 50, 100, 500, 1024};
  private static final long[] AGES = {0, 7, 30, 90, 180, 365};
  private static final long[] TARGETS = {100, 500, 1024, 2048, 3072, 5120, 10240};
  private EverydayStyle ui;
  private FileReviewSession session;
  private ListView list;
  private SlidingSelection modes;
  private TextView hint, result, report, progress;
  private Button manage, filter, check, review, clear;
  private LinearLayout content, bar, searchBox, mainHeader;
  private EditText search;
  private TextView searchStatus, protectButton, findButton;
  private Runnable unbindSearch;
  private boolean changingQuery;
  private final Rows rows = new Rows();
  private AlertDialog dialog;
  private boolean resumed;
  private TextView validating;
  private final Runnable showValidation =
      () -> {
        if (resumed && content.getVisibility() == View.INVISIBLE)
          validating.setVisibility(View.VISIBLE);
      };

  void verifyingAccess(boolean checking) {
    content.removeCallbacks(showValidation);
    if (checking && validating == null) {
      validating = ui.text("正在核对文件夹授权…", 16, ui.quiet, true);
      validating.setGravity(Gravity.CENTER);
      ((FrameLayout) content.getParent())
          .addView(validating, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
    }
    if (validating != null) validating.setVisibility(View.GONE);
    content.setVisibility(checking ? View.INVISIBLE : View.VISIBLE);
    if (checking) content.postDelayed(showValidation, 160);
  }

  private final class WindowBuilder extends AlertDialog.Builder {
    WindowBuilder() {
      super(FileToolsActivity.this);
    }

    @Override
    public AlertDialog show() {
      dialog = super.show();
      return dialog;
    }
  }

  void present(AlertDialog preview) {
    dialog = preview;
    preview.show();
  }

  boolean interactive() {
    return resumed && !isFinishing() && !isDestroyed();
  }

  static void open(Context c) {
    c.startActivity(new Intent(c, FileToolsActivity.class));
  }

  static void openMode(Context c, Mode mode) {
    c.startActivity(new Intent(c, FileToolsActivity.class).putExtra(ACTION, mode.name()));
  }

  static void openProtection(Context c) {
    c.startActivity(new Intent(c, FileToolsActivity.class).putExtra(ACTION, "protect"));
  }

  static void openAdvice(Context c, boolean goal) {
    c.startActivity(
        new Intent(c, FileToolsActivity.class).putExtra(ACTION, goal ? "goal" : "hint"));
  }

  static String recommend(Context c) {
    return FileFolders.hint(c);
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ui = new EverydayStyle(this);
    session = (FileReviewSession) getLastNonConfigurationInstance();
    boolean fresh = session == null;
    boolean promptGoal = false;
    if (fresh) {
      session = new FileReviewSession(this);
      String entry = getIntent().getStringExtra(ACTION);
      if (saved != null) {
        session.requested = saved.getInt("requested");
        String modeName = saved.getString("view", "BROWSE");
        String kind = saved.getString("kind");
        session.filter =
            new Filter(
                Mode.valueOf(modeName),
                kind == null ? null : StorageBreakdown.Type.valueOf(kind),
                saved.getLong("min"),
                saved.getLong("age"),
                saved.getString("month"));
        session.searchOpen = saved.getBoolean("searchOpen");
        session.query = saved.getString("query", "");
        session.goal = saved.getLong("goal");
        session.start = saved.getLong("start", -1);
      } else if (Mode.COPIES.name().equals(entry) || Mode.PACKAGES.name().equals(entry)) {
        session.filter = new Filter(Mode.valueOf(entry));
      } else if ("hint".equals(entry)) {
        if (FileFolders.prefs(this).contains("hint"))
          session.filter =
              new Filter(
                  FileFolders.prefs(this).getBoolean("duplicateHint", false)
                      ? Mode.COPIES
                      : Mode.PACKAGES);
      } else {
        promptGoal = "goal".equals(entry);
        session.openProtection = "protect".equals(entry);
      }
    }
    session.owner = this;
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(ui.page);
    content = ui.column();
    int width = getResources().getConfiguration().screenWidthDp > 600 ? ui.dp(600) : -1;
    root.addView(content, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
    content.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (searchBox == null) return;
          boolean shortWindow = b > t && b - t < ui.dp(220);
          ui.pad(searchBox, 16, shortWindow ? 0 : 12, 16, shortWindow ? 2 : 8);
          searchStatus.setVisibility(
              shortWindow && !session.visible.isEmpty() ? View.GONE : View.VISIBLE);
        });
    list = new ListView(this);
    list.setId(1046);
    list.setDivider(null);
    list.setCacheColorHint(0);
    list.setSelector(android.R.color.transparent);
    list.setClipToPadding(false);
    ui.pad(list, 16, 0, 16, 16);
    content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    header();
    list.setAdapter(rows);
    bar = new LinearLayout(this);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    ui.pad(bar, 12, 6, 12, 8);
    clear =
        button(
            "取消",
            () -> {
              if (session.busy()) session.cancel();
              else discard(false);
            });
    progress = ui.text("", 14, ui.quiet, false);
    ui.pad(progress, 10, 0, 4, 0);
    bar.addView(progress, weighted());
    review = button("", this::review);
    bar.addView(review, weighted());
    bar.addView(clear);
    content.addView(bar, ui.block(0));
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (view, insets) -> {
            android.graphics.Insets edge =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            view.setPadding(edge.left, edge.top, edge.right, edge.bottom);
            return insets;
          });
    getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    setContentView(root);
    configureSearch(false);
    if (fresh) session.scan();
    else render(false);
    if (promptGoal) chooseGoal();
  }

  private LinearLayout.LayoutParams weighted() {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
    p.setMarginEnd(ui.dp(6));
    return p;
  }

  private Button button(String title, Runnable action) {
    Button b = new Button(this);
    b.setText(title);
    b.setAllCaps(false);
    b.setTextSize(15);
    b.setTextColor(ui.accent);
    b.setStateListAnimator(null);
    b.setMinHeight(ui.dp(48));
    b.setMinimumWidth(0);
    b.setMinWidth(0);
    ui.pad(b, 12, 6, 12, 6);
    b.setBackground(ui.touch(ui.tint, 15));
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void header() {
    LinearLayout header = mainHeader = ui.column();
    ui.pad(header, 0, 10, 0, 10);
    TextView back = ui.text("‹  存储清理", 16, ui.accent, true);
    back.setMinHeight(ui.dp(48));
    back.setGravity(Gravity.CENTER_VERTICAL);
    back.setContentDescription("返回存储清理");
    back.setFocusable(true);
    back.setOnClickListener(v -> leave());
    LinearLayout navigation = new LinearLayout(this);
    navigation.setGravity(Gravity.CENTER_VERTICAL);
    navigation.addView(back, weighted());
    findButton = toolbar("搜索", this::openSearch);
    protectButton = toolbar("保护清单", this::protection);
    navigation.addView(findButton);
    navigation.addView(protectButton);
    header.addView(navigation);
    TextView title = ui.text("文件整理", 31, ui.ink, true);
    ui.heading(title);
    header.addView(title, ui.block(6));
    modes = new SlidingSelection(this, ui.surface, 12, ColorStateList.valueOf(0x337CAA8D));
    modes.setBackground(ui.shape(ui.tint, 15));
    ui.pad(modes, 3, 3, 3, 3);
    String[] labels = {"大文件", "重复", "旧安装包", "截屏录屏", "目标"};
    for (Mode mode : Mode.values()) {
      TextView label = ui.text(labels[mode.ordinal()], 13, ui.ink, true);
      label.setGravity(Gravity.CENTER);
      label.setContentDescription(mode.label);
      label.setMinHeight(ui.dp(46));
      label.setFocusable(true);
      label.setOnClickListener(
          v -> {
            if (session.editing()) return;
            if (mode == Mode.GOAL) chooseGoal();
            else if (mode != session.filter.mode)
              confirmChange(() -> session.switchTo(new Filter(mode), 0));
          });
      modes.addOption(label);
    }
    header.addView(modes, ui.block(14));
    hint = ui.text("", 15, ui.quiet, false);
    header.addView(hint, ui.block(12));
    LinearLayout tools = new LinearLayout(this);
    manage = button("", this::folders);
    check = button("复查", () -> confirmChange(session::scan));
    filter =
        button(
            "筛选",
            () -> {
              if (session.filter.mode == Mode.COPIES) suggest();
              else if (session.filter.mode == Mode.GOAL) chooseGoal();
              else filters();
            });
    tools.addView(manage, weighted());
    tools.addView(filter, weighted());
    tools.addView(check);
    header.addView(tools, ui.block(12));
    result = ui.text("", 16, ui.ink, true);
    header.addView(result, ui.block(16));
    report = ui.text("", 14, ui.accent, false);
    report.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    header.addView(report, ui.block(6));
    FrameLayout frame = new FrameLayout(this);
    frame.addView(header, new FrameLayout.LayoutParams(-1, -2));
    list.addHeaderView(frame, null, false);
  }

  private TextView toolbar(String label, Runnable action) {
    TextView v = ui.text(label, 15, ui.accent, true);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(ui.dp(48));
    ui.pad(v, 9, 0, 9, 0);
    v.setFocusable(true);
    v.setBackground(ui.touch(ui.page, 14));
    v.setOnClickListener(ignored -> action.run());
    return v;
  }

  private LinearLayout searchControls() {
    LinearLayout panel = ui.column();
    ui.pad(panel, 16, 12, 16, 8);
    LinearLayout field = new LinearLayout(this);
    field.setGravity(Gravity.CENTER_VERTICAL);
    search = new EditText(this);
    search.setSingleLine(true);
    search.setHint("搜索文件名或路径");
    search.setSaveEnabled(false);
    search.setTextSize(16);
    search.setTextColor(ui.ink);
    search.setHintTextColor(ui.quiet);
    search.setBackground(ui.shape(ui.surface, 15));
    search.setMinHeight(ui.dp(48));
    search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    search.setImeOptions(
        EditorInfo.IME_ACTION_SEARCH
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | EditorInfo.IME_FLAG_NO_FULLSCREEN
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    if (Build.VERSION.SDK_INT >= 26) search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    if (Build.VERSION.SDK_INT >= 30)
      search.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
    search.setFilters(new InputFilter[] {new InputFilter.LengthFilter(180)});
    ui.pad(search, 12, 2, 12, 2);
    search.setText(session.query);
    search.setSelection(search.length());
    search.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable value) {
            if (!changingQuery && session.searchOpen && !session.busy()) {
              session.search(value.toString());
              if (session.filtering) {
                EverydayStyle.set(searchStatus, "正在搜索…");
                updateFooter();
              }
            }
          }
        });
    search.setOnEditorActionListener(
        (v, action, event) -> {
          if (action != EditorInfo.IME_ACTION_SEARCH) return false;
          keyboard(false);
          return true;
        });
    field.addView(search, weighted());
    field.addView(toolbar("取消", this::closeSearch));
    panel.addView(field);
    searchStatus = ui.text("", 14, ui.quiet, false);
    panel.addView(searchStatus, ui.block(8));
    return panel;
  }

  private void keyboard(boolean visible) {
    if (search == null) return;
    InputMethodManager ime = getSystemService(InputMethodManager.class);
    if (ime == null) return;
    if (visible) {
      search.requestFocus();
      ime.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
    } else ime.hideSoftInputFromWindow(search.getWindowToken(), 0);
  }

  private void configureSearch(boolean animate) {
    boolean active = session.searchOpen;
    if (active && searchBox == null) {
      searchBox = searchControls();
      content.addView(searchBox, 0, ui.block(0));
    }
    if (searchBox != null) searchBox.setVisibility(active ? View.VISIBLE : View.GONE);
    mainHeader.setVisibility(active ? View.GONE : View.VISIBLE);
    syncBack();
    if (animate) UiMotion.enter(active ? searchBox : mainHeader, 0);
  }

  private void openSearch() {
    if (session.busy()) return;
    session.searchOpen = true;
    configureSearch(true);
    render(true);
    search.post(
        () -> {
          if (session.searchOpen && interactive()) keyboard(true);
        });
  }

  private void closeSearch() {
    keyboard(false);
    if (session.busy()) {
      notice("请先停止当前检查。");
      return;
    }
    changingQuery = true;
    search.setText("");
    changingQuery = false;
    session.searchOpen = false;
    configureSearch(true);
    session.search("");
    render(true);
  }

  private void syncBack() {
    if (Build.VERSION.SDK_INT < 33) return;
    boolean intercept = session.searchOpen || !session.checked.isEmpty() || session.editing();
    if (intercept && unbindSearch == null) unbindSearch = ModernBack.bind(this, this::leave);
    else if (!intercept && unbindSearch != null) {
      unbindSearch.run();
      unbindSearch = null;
    }
  }

  private void leave() {
    if (session.searchOpen) {
      closeSearch();
      return;
    }
    if (session.editing()) {
      notice("正在处理文件，请先等待完成或点「停止」。");
      return;
    }
    if (session.checked.isEmpty()) finish();
    else discard(true);
  }

  private void discard(boolean exit) {
    if (session.checked.isEmpty() || session.busy()) return;
    new WindowBuilder()
        .setTitle(exit ? "退出并放弃勾选？" : "取消全部勾选？")
        .setMessage("共勾选了 " + session.checked.size() + " 个文件，仅取消勾选，原文件会保留。")
        .setNegativeButton("继续整理", null)
        .setPositiveButton(
            exit ? "放弃并退出" : "取消全部",
            (d, i) -> {
              if (!interactive() || session.busy()) return;
              session.checked.clear();
              if (exit) finish();
              else render(false);
            })
        .show();
  }

  @Override
  public void onBackPressed() {
    leave();
  }

  private String purpose(Mode mode) {
    switch (mode) {
      case COPIES:
        return "比对大小和完整内容。每组至少留一份，永久删除前会逐字节复核。";
      case PACKAGES:
        return "30 天前的安装包和压缩包，按修改时间排列。请保留备份和仍要使用的版本。";
      case CAPTURES:
        return "按路径和名称识别可能的截图与录屏。按修改月份筛选，点开可预览。";
      case GOAL:
        if (!session.busy() && session.missingCapacity()) return "可用空间暂时无法核实。请重新检查，恢复读数后再选择文件。";
        long gained = FileToolsPolicy.gained(session.start, session.current);
        String delta = gained < 0 ? "尚未取得读数" : "可用空间增加 " + ByteSize.binary(gained);
        return "目标腾出 "
            + ByteSize.binary(session.goal)
            + " · "
            + delta
            + "。"
            + (session.reached() ? "已达到目标，停止推荐。" : "只看内部存储，优先核对重复文件。按整机可用空间变化复核。");
      default:
        return "按大小排列，点开可查看详情。只检查你选择的本机文件夹，默认不选中任何文件。";
    }
  }

  void render(boolean move) {
    if (isFinishing() || isDestroyed()) return;
    Mode mode = session.filter.mode;
    modes.select(mode.ordinal());
    EverydayStyle.set(hint, purpose(mode));
    FileInventory data = session.data;
    int folders = data == null ? 0 : data.folders.size();
    boolean idle = !session.busy();
    boolean done = session.reached();
    if (search != null) search.setEnabled(idle);
    findButton.setEnabled(idle && folders > 0 && !done);
    findButton.setAlpha(findButton.isEnabled() ? 1f : .5f);
    protectButton.setEnabled(idle);
    protectButton.setAlpha(idle ? 1f : .5f);
    if (session.searchOpen) {
      String text =
          !idle
              ? session.status
              : session.filtering
                  ? "正在搜索…"
                  : done
                      ? "已达到目标"
                      : session.visible.isEmpty()
                          ? "当前范围内没有匹配的文件"
                          : mode.label + " · " + session.visible.size() + " 个文件";
      EverydayStyle.set(
          searchStatus, session.report.isEmpty() ? text : text + " · " + session.report);
    }
    EverydayStyle.set(manage, folders == 0 ? "添加文件夹" : "文件夹 · " + folders);
    boolean copies = mode == Mode.COPIES;
    EverydayStyle.set(
        filter, copies ? "推荐勾选" : mode == Mode.GOAL ? "更改目标" : session.filter.detail());
    filter.setVisibility(
        (folders == 0 && mode != Mode.GOAL || copies && session.visible.isEmpty())
            ? View.GONE
            : View.VISIBLE);
    check.setVisibility(data != null && folders == 0 ? View.GONE : View.VISIBLE);
    for (Button b : new Button[] {manage, filter, check}) {
      b.setEnabled(
          idle && (b != filter || !copies || session.checked.isEmpty() && !session.filtering));
      b.setAlpha(b.isEnabled() ? 1 : .55f);
    }
    String line =
        data == null
            ? (idle ? "请重新检查" : "正在检查…")
            : folders == 0
                ? "尚未添加文件夹"
                : done ? "可在上方更改目标" : data.summary(mode, session.visible.size());
    EverydayStyle.set(result, line);
    EverydayStyle.set(report, session.report);
    report.setVisibility(session.report.isEmpty() ? View.GONE : View.VISIBLE);
    rows.notifyDataSetChanged();
    if (move) list.setSelection(0);
    updateFooter();
    if (idle && session.openProtection && resumed) {
      session.openProtection = false;
      protection();
    }
  }

  void updateFooter() {
    syncBack();
    boolean busy = session.busy(), selected = !session.checked.isEmpty();
    if (busy && !session.showProgress) {
      bar.setVisibility(selected ? View.VISIBLE : View.GONE);
      return;
    }
    int was = bar.getVisibility();
    bar.setVisibility(busy || selected ? View.VISIBLE : View.GONE);
    progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    review.setVisibility(busy ? View.GONE : View.VISIBLE);
    EverydayStyle.set(progress, session.status);
    EverydayStyle.set(clear, busy ? "停止" : "取消勾选");
    review.setEnabled(!session.filtering);
    if (!busy && selected) {
      int hidden = session.outsideCount();
      EverydayStyle.set(
          review,
          session.filtering
              ? "正在搜索…"
              : hidden > 0
                  ? "查看全部已选 · " + hidden + " 个未显示"
                  : "核对 " + session.checked.size() + " 个 · " + session.total());
    }
    if (was == View.GONE && bar.getVisibility() == View.VISIBLE) UiMotion.enter(bar, 0);
  }

  void notice(String text) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
  }

  private void confirmChange(Runnable action) {
    if (session.checked.isEmpty()) action.run();
    else
      new WindowBuilder()
          .setTitle("清空本次选择？")
          .setMessage("更换范围或复查会重置清单，文件会保留。")
          .setNegativeButton("取消", null)
          .setPositiveButton("继续", (d, i) -> action.run())
          .show();
  }

  private void protection() {
    if (session.busy()) return;
    List<String> paths = new ArrayList<>(FileProtection.paths(this));
    paths.sort(String.CASE_INSENSITIVE_ORDER);
    List<String> labels = new ArrayList<>();
    for (String path : paths) labels.add(FileToolsPolicy.path(path));
    AlertDialog.Builder box =
        new WindowBuilder()
            .setTitle("保护清单")
            .setNegativeButton("返回", null)
            .setPositiveButton("保护文件夹", (d, i) -> chooseProtectedFolder());
    if (paths.isEmpty()) {
      box.setMessage("点开文件详情可保护单个文件或所在目录。也可直接选择文件夹。受保护位置将从文件整理、临时文件清单中排除。相册整理单独管理。");
    } else {
      box.setTitle("保护清单 · 点一项可解除");
      box.setItems(labels.toArray(new String[0]), (d, i) -> confirmProtection(paths.get(i), false));
    }
    box.show();
  }

  private void chooseProtectedFolder() {
    Intent pick =
        new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try {
      startActivityForResult(pick, PICK_PROTECTION);
    } catch (RuntimeException unavailable) {
      notice("当前没有可用的文件夹选择器。");
    }
  }

  void protectItem(Item item) {
    if (session.busy() || session.filtering || !session.visible.contains(item)) return;
    List<String> ids = new ArrayList<>();
    List<String> choices = new ArrayList<>();
    String id = item.id;
    String root = FileFolders.root(item.tree);
    while (id.equals(root) || id.startsWith(root + "/")) {
      ids.add(id);
      choices.add((ids.size() == 1 ? "文件 · " : "文件夹 · ") + FileToolsPolicy.path(id));
      if (id.equals(root)) break;
      id = id.substring(0, id.lastIndexOf('/'));
    }
    if (!ids.isEmpty())
      new WindowBuilder()
          .setTitle("选择要保护的位置")
          .setItems(choices.toArray(new String[0]), (d, i) -> confirmProtection(ids.get(i), true))
          .setNegativeButton("取消", null)
          .show();
  }

  private void confirmProtection(String id, boolean add) {
    String note =
        add
            ? "此路径和下级文件将从文件整理和临时文件候选中排除，即使移出复查目录也保留保护。改名或移动后请重新设置。相册整理单独管理。"
            : "解除后，下次检查可重新列出此位置的文件。其他保护规则仍生效。";
    if (!session.checked.isEmpty()) note += " 本次勾选会清空。";
    new WindowBuilder()
        .setTitle(add ? "保护这个位置？" : "解除保护？")
        .setMessage(FileToolsPolicy.path(id) + "\n\n" + note)
        .setNegativeButton("取消", null)
        .setPositiveButton(add ? "加入保护" : "解除保护", (d, i) -> session.protect(id, add))
        .show();
  }

  private void folders() {
    if (session.busy()) return;
    FileInventory data = session.data;
    if (data == null || data.folders.isEmpty()) {
      add(null);
      return;
    }
    List<String> names = new ArrayList<>();
    for (FileInventory.Folder folder : data.folders)
      names.add(FileFolders.title(folder.tree) + "\n" + folder.summary);
    new WindowBuilder()
        .setTitle("复查的文件夹")
        .setItems(names.toArray(new String[0]), (d, i) -> editFolder(data.folders.get(i).tree))
        .setNegativeButton("返回", null)
        .setPositiveButton("添加文件夹", (d, i) -> confirmChange(() -> add(null)))
        .show();
  }

  private void editFolder(Uri tree) {
    new WindowBuilder()
        .setTitle(FileFolders.title(tree))
        .setMessage("移出后不再复查，文件保留。在其他页面单独授予的权限不受影响。")
        .setNeutralButton("重新授权", (d, i) -> confirmChange(() -> add(tree)))
        .setPositiveButton("移出", (d, i) -> confirmChange(() -> session.forget(tree)))
        .setNegativeButton("取消", null)
        .show();
  }

  private void add(Uri tree) {
    new WindowBuilder()
        .setTitle("选择访问范围")
        .setMessage("仅查看可分析和预览。允许整理还可在逐项选择、核对清单并确认后永久删除。随时可从这里移出文件夹。")
        .setNeutralButton("仅查看", (d, i) -> pick(tree, FileFolders.READ))
        .setPositiveButton("允许整理", (d, i) -> pick(tree, FileFolders.READ | FileFolders.WRITE))
        .setNegativeButton("取消", null)
        .show();
  }

  private void pick(Uri target, int flags) {
    session.requested = flags;
    Intent intent =
        new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .addFlags(flags | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    if (target != null && Build.VERSION.SDK_INT >= 26)
      intent.putExtra(
          DocumentsContract.EXTRA_INITIAL_URI,
          DocumentsContract.buildDocumentUriUsingTree(target, FileFolders.root(target)));
    try {
      startActivityForResult(intent, PICK);
    } catch (RuntimeException e) {
      session.requested = 0;
      notice("当前没有可用的文件夹选择器。");
    }
  }

  @Override
  protected void onActivityResult(int request, int code, Intent data) {
    super.onActivityResult(request, code, data);
    if (request == PICK_PROTECTION) {
      if (code == RESULT_OK && data != null && data.getData() != null) {
        Uri tree = data.getData();
        if (FolderAnalysis.localTree(tree)) confirmProtection(FileFolders.root(tree), true);
        else notice("请选择本机共享存储里的具体文件夹。");
      }
      return;
    }
    if (request != PICK) return;
    int requestFlags = session.requested;
    session.requested = 0;
    if (code != RESULT_OK || data == null || data.getData() == null) return;
    int flags = requestFlags & data.getFlags();
    if ((flags & FileFolders.READ) == 0) notice("没有获得读取授权，请重新选择。");
    else session.put(data.getData(), flags);
  }

  private void chooseGoal() {
    String[] labels = new String[TARGETS.length];
    for (int i = 0; i < labels.length; i++)
      labels[i] = "再腾出 " + ByteSize.binary(TARGETS[i] * FileToolsPolicy.MIB);
    new WindowBuilder()
        .setTitle("想为内部存储腾出多少空间？")
        .setItems(
            labels,
            (d, n) ->
                confirmChange(
                    () ->
                        session.switchTo(new Filter(Mode.GOAL), TARGETS[n] * FileToolsPolicy.MIB)))
        .setNegativeButton("取消", null)
        .show();
  }

  private Spinner spinner(LinearLayout box, String title, List<String> items, int initial) {
    box.addView(ui.text(title, 14, ui.quiet, true), ui.block(10));
    Spinner choices = new Spinner(this);
    choices.setPrompt(title);
    choices.setMinimumHeight(ui.dp(48));
    choices.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
    choices.setSelection(Math.max(0, initial));
    box.addView(choices, ui.block(0));
    return choices;
  }

  private void filters() {
    Filter f = session.filter;
    ScrollView scroll = new ScrollView(this);
    LinearLayout box = ui.column();
    ui.pad(box, 18, 4, 18, 0);
    scroll.addView(box);
    List<String> types = new ArrayList<>();
    types.add("全部类型");
    for (StorageBreakdown.Type t : StorageBreakdown.Type.values()) types.add(t.label);
    Spinner type =
        f.mode == Mode.PACKAGES
            ? null
            : spinner(box, "类型", types, f.type == null ? 0 : f.type.ordinal() + 1);
    List<String> sizes = new ArrayList<>(), ages = new ArrayList<>();
    int si = 0, ai = 0;
    for (long size : SIZES) {
      if (size * FileToolsPolicy.MIB == f.minBytes) si = sizes.size();
      sizes.add(size == 0 ? "不限大小" : "至少 " + ByteSize.binary(size * FileToolsPolicy.MIB));
    }
    for (long age : AGES) {
      if (age == f.ageDays) ai = ages.size();
      ages.add(age == 0 ? "不限时间" : age + " 天前");
    }
    Spinner size = spinner(box, "文件大小", sizes, si);
    Spinner age = f.mode == Mode.BROWSE ? spinner(box, "最后修改", ages, ai) : null;
    List<String> months = new ArrayList<>();
    months.add("全部月份");
    months.addAll(session.months);
    Spinner month = age == null ? spinner(box, "修改月份", months, months.indexOf(f.month)) : null;
    new WindowBuilder()
        .setTitle("筛选" + f.mode.label)
        .setView(scroll)
        .setNegativeButton("取消", null)
        .setNeutralButton(
            "重置", (d, i) -> confirmChange(() -> session.switchTo(new Filter(f.mode), 0)))
        .setPositiveButton(
            "应用",
            (d, i) -> {
              int pos = type == null ? 0 : type.getSelectedItemPosition();
              StorageBreakdown.Type kind =
                  pos == 0 ? null : StorageBreakdown.Type.values()[pos - 1];
              Filter next =
                  new Filter(
                      f.mode,
                      kind,
                      SIZES[size.getSelectedItemPosition()] * FileToolsPolicy.MIB,
                      age == null ? 0 : AGES[age.getSelectedItemPosition()],
                      month == null || month.getSelectedItemPosition() == 0
                          ? null
                          : (String) month.getSelectedItem());
              confirmChange(() -> session.switchTo(next, 0));
            })
        .show();
  }

  private void suggest() {
    FileInventory source = session.data;
    if (source == null || session.busy() || !session.checked.isEmpty()) return;
    int old = source.keepOldest.size(), recent = source.keepNewest.size();
    if (old == 0 && recent == 0) {
      notice("只读文件或单组副本过多，请检查文件夹授权或逐项选择。");
      return;
    }
    WindowBuilder options = new WindowBuilder();
    options
        .setTitle("每组保留哪一份？")
        .setMessage("按最后修改时间保留一份，只勾选可整理的多余副本。时间相同按路径排序。每次最多 50 项，放不下的组会跳过。\n\n勾选后可调整。核对清单和确认前不会删除。")
        .setNegativeButton("取消", null);
    if (old > 0)
      options.setNeutralButton("留最早 · 选 " + old + " 项", (d, i) -> session.suggest(source, false));
    if (recent > 0)
      options.setPositiveButton(
          "留最新 · 选 " + recent + " 项", (d, i) -> session.suggest(source, true));
    options.show();
  }

  private void review() {
    if (session.busy() || session.filtering || session.checked.isEmpty() || session.reached())
      return;
    if (session.outsideCount() > 0) {
      closeSearch();
      notice("已退出搜索，核对时会列出全部已选文件。");
      return;
    }
    List<String> names = new ArrayList<>();
    for (Item item : session.checked.keySet()) {
      Item keep = FileIntegrity.keeper(item, session.checked);
      String note =
          !FileToolsPolicy.display(item.id).equals(item.id)
                  || (keep != null && !FileToolsPolicy.display(keep.id).equals(keep.id))
              ? "\n路径含特殊字符，已用转义显示。请核对文件后缀。"
              : "";
      names.add(
          "将删除 "
              + item.path()
              + "\n"
              + item.sizeText
              + (keep == null ? "" : "\n保留 " + keep.path())
              + note);
    }
    java.util.Map<Item, FileIntegrity.Proof> reviewed =
        new java.util.LinkedHashMap<>(session.checked);
    List<Item> marked = new ArrayList<>(reviewed.keySet());
    ArrayAdapter<String> preview =
        new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
          @Override
          public View getView(int n, View recycle, ViewGroup parent) {
            TextView label = (TextView) super.getView(n, recycle, parent);
            label.setSingleLine(false);
            label.setEllipsize(null);
            label.setTextSize(15);
            ui.pad(label, 22, 10, 22, 10);
            return label;
          }
        };
    new WindowBuilder()
        .setTitle("核对清单 · 点一项可移出")
        .setAdapter(preview, (d, n) -> session.select(marked.get(n)))
        .setNegativeButton("返回", null)
        .setPositiveButton(
            "下一步",
            (d, n) -> {
              if (!interactive() || !session.checked.equals(reviewed)) return;
              new WindowBuilder()
                  .setTitle("永久删除所选文件？")
                  .setMessage(
                      session.checked.size()
                          + " 个文件，共 "
                          + session.total()
                          + "。不会移入回收站，落叶无法撤销。文件或保留副本有变化会跳过。"
                          + (session.goal > 0 ? "达到目标会停止。" : ""))
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "永久删除",
                      (confirm, which) -> {
                        if (interactive() && session.checked.equals(reviewed)) session.remove();
                      })
                  .show();
            })
        .show();
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return session.reached() ? 0 : session.visible.size();
    }

    @Override
    public Item getItem(int n) {
      return session.visible.get(n);
    }

    @Override
    public long getItemId(int n) {
      return n;
    }

    @Override
    public View getView(int n, View recycled, ViewGroup parent) {
      FileRow row = recycled == null ? new FileRow() : (FileRow) recycled;
      row.bind(getItem(n));
      return row;
    }
  }

  private final class FileRow extends LinearLayout {
    final TextView label = ui.text("", 16, ui.ink, true);
    final TextView details = ui.text("", 14, ui.accent, true);
    final TextView path = ui.text("", 13, ui.quiet, false);
    final CheckBox toggle = new CheckBox(FileToolsActivity.this);
    Item item;

    FileRow() {
      super(FileToolsActivity.this);
      setGravity(Gravity.CENTER_VERTICAL);
      setBackground(ui.touch(ui.surface, 14));
      ui.pad(this, 14, 10, 6, 10);
      LinearLayout info = ui.column();
      label.setMaxLines(1);
      label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
      path.setMaxLines(2);
      path.setEllipsize(TextUtils.TruncateAt.END);
      info.addView(label);
      info.addView(details, ui.block(5));
      info.addView(path, ui.block(3));
      addView(info, weighted());
      toggle.setGravity(Gravity.CENTER);
      toggle.setButtonTintList(ColorStateList.valueOf(ui.accent));
      addView(toggle, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
      setFocusable(true);
      setOnClickListener(
          v -> {
            if (!session.busy() && !session.filtering) {
              if (session.searchOpen) keyboard(false);
              FilePreview.show(FileToolsActivity.this, ui, session, item);
            }
          });
      toggle.setOnClickListener(
          v -> {
            toggle.setChecked(session.checked.containsKey(item));
            if (!session.busy()) session.select(item);
          });
    }

    void bind(Item value) {
      if (item != value) {
        item = value;
        String shown = FileToolsPolicy.display(value.name);
        label.setText(shown);
        details.setText(value.note() + " · " + value.sizeText);
        path.setText(value.date + " · " + value.path());
        toggle.setContentDescription("选择 " + shown);
      }
      toggle.setChecked(session.checked.containsKey(value));
      toggle.setEnabled(value.writable && !session.busy() && !session.missingCapacity());
      toggle.setAlpha(value.writable && !session.missingCapacity() ? 1 : .3f);
    }
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return session;
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putInt("requested", session.requested);
    out.putString("view", session.filter.mode.name());
    if (session.filter.type != null) out.putString("kind", session.filter.type.name());
    out.putLong("min", session.filter.minBytes);
    out.putLong("age", session.filter.ageDays);
    out.putString("month", session.filter.month);
    out.putBoolean("searchOpen", session.searchOpen);
    out.putString("query", session.query);
    out.putLong("goal", session.goal);
    out.putLong("start", session.start);
  }

  @Override
  protected void onResume() {
    super.onResume();
    EverydayRefresh.foreground(this);
    resumed = true;
    session.onResume();
    if (session.openProtection && !session.busy()) render(false);
  }

  @Override
  protected void onPause() {
    resumed = false;
    session.pauseAccessCheck();
    if (dialog != null && dialog.isShowing()) dialog.dismiss();
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    content.removeCallbacks(showValidation);
    if (unbindSearch != null) unbindSearch.run();
    if (dialog != null) dialog.dismiss();
    if (session.owner == this) session.owner = null;
    if (!isChangingConfigurations()) session.close();
    super.onDestroy();
  }
}
