package dev.pagetrim.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.List;

/** Only navigates to a tool. Running cleanup still requires the normal explicit action. */
public final class ToolFinderActivity extends Activity {
  static final int PICK = 824;
  static final String RESULT = "tool";
  private EverydayStyle ui;
  private ListView list;
  private EditText input;
  private TextView clear, status;
  private ToolCatalog pinned, firstOnOpen;
  private boolean compact;
  private List<ToolCatalog> matches;
  private final Rows rows = new Rows();

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    ui = new EverydayStyle(this);
    pinned = ToolCatalog.named(EverydayMemory.prefs(this).getString(ToolCatalog.PIN, ""));
    // Keep row order stable through pin changes, rotation and editing the query.
    firstOnOpen = state == null ? pinned : ToolCatalog.named(state.getString("initialPin"));
    LinearLayout root = ui.column();
    root.setBackgroundColor(ui.page);
    if (Build.VERSION.SDK_INT >= 35)
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            android.graphics.Insets b =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return insets;
          });
    else getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    LinearLayout page = ui.column();
    ui.pad(page, 16, 12, 16, 0);
    LinearLayout.LayoutParams bounds =
        new LinearLayout.LayoutParams(
            getResources().getConfiguration().screenWidthDp > 600 ? ui.dp(600) : -1, -1);
    bounds.gravity = Gravity.CENTER_HORIZONTAL;
    root.addView(page, bounds);
    LinearLayout search = new LinearLayout(this);
    search.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout field = new LinearLayout(this);
    field.setBackground(ui.shape(ui.surface, 17));
    field.setGravity(Gravity.CENTER_VERTICAL);
    input = new EditText(this);
    input.setTextSize(17);
    input.setSingleLine();
    input.setBackground(null);
    input.setTextColor(ui.ink);
    input.setHintTextColor(ui.quiet);
    input.setHint("查找功能");
    input.setMinHeight(ui.dp(50));
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(AppSearchQuery.MAX_CHARS)});
    input.setImeOptions(
        EditorInfo.IME_ACTION_SEARCH
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            | EditorInfo.IME_FLAG_NO_FULLSCREEN
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    if (Build.VERSION.SDK_INT >= 26) input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    if (Build.VERSION.SDK_INT >= 30)
      input.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
    ui.pad(input, 14, 5, 0, 5);
    field.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
    clear = action("×");
    clear.setTextSize(23);
    clear.setContentDescription("清空查找");
    clear.setOnClickListener(v -> input.setText(""));
    field.addView(clear, new LinearLayout.LayoutParams(ui.dp(48), -2));
    search.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
    TextView cancel = action("取消");
    cancel.setOnClickListener(v -> finish());
    search.addView(cancel);
    page.addView(search);
    status = ui.text("", 14, ui.quiet, false);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    ui.pad(status, 4, 12, 4, 10);
    page.addView(status);
    list = new ListView(this);
    list.setItemsCanFocus(true);
    list.setDivider(null);
    list.setDividerHeight(ui.dp(6));
    list.setSelector(android.R.color.transparent);
    list.setClipToPadding(false);
    list.setPadding(0, 0, 0, ui.dp(12));
    list.setOnScrollListener(
        new android.widget.AbsListView.OnScrollListener() {
          public void onScroll(android.widget.AbsListView v, int a, int b, int c) {}

          public void onScrollStateChanged(android.widget.AbsListView v, int next) {
            if (next == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard();
          }
        });
    page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    if (state != null) {
      input.setText(state.getString("text", ""));
      input.setSelection(Math.max(0, Math.min(input.length(), state.getInt("cursor"))));
    }
    input.setOnEditorActionListener(
        (v, id, e) -> {
          if (id != EditorInfo.IME_ACTION_SEARCH) return false;
          hideKeyboard();
          if (matches.size() == 1) choose(matches.get(0));
          return true;
        });
    input.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void afterTextChanged(Editable text) {
            filter();
          }

          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}
        });
    filter();
    list.setAdapter(rows);
    if (state != null) list.setSelectionFromTop(state.getInt("first"), state.getInt("top"));
    // On a short landscape display the keyboard may leave only a search box and one row.
    page.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          boolean shortWindow = b > t && b - t < ui.dp(220);
          if (shortWindow == compact) return;
          compact = shortWindow;
          ui.pad(page, 16, compact ? 0 : 12, 16, 0);
          message();
          rows.notifyDataSetChanged();
        });
    setContentView(root);
  }

  @Override
  protected void onStart() {
    super.onStart();
    EverydayRefresh.foreground(this);
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("initialPin", firstOnOpen == null ? "" : firstOnOpen.name());
    state.putString("text", input.getText().toString());
    state.putInt("cursor", input.getSelectionStart());
    state.putInt("first", list.getFirstVisiblePosition());
    if (list.getChildCount() > 0) state.putInt("top", list.getChildAt(0).getTop());
  }

  private void hideKeyboard() {
    InputMethodManager keyboard = getSystemService(InputMethodManager.class);
    if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
  }

  private TextView action(String name) {
    return action(name, false);
  }

  private TextView action(String name, boolean pinButton) {
    TextView button = ui.text(name, pinButton ? 14 : 15, ui.accent, true);
    ui.pad(button, 9, 6, 9, 6);
    if (!pinButton) button.setBackground(ui.touch(ui.page, 14));
    button.setGravity(Gravity.CENTER);
    button.setMinWidth(ui.dp(48));
    button.setMinHeight(ui.dp(48));
    button.setFocusable(true);
    return button;
  }

  private void filter() {
    matches = ToolCatalog.results(input.getText().toString(), firstOnOpen);
    clear.setVisibility(input.length() == 0 ? View.INVISIBLE : View.VISIBLE);
    message();
    rows.notifyDataSetChanged();
    list.setSelection(0);
  }

  private void message() {
    String summary =
        matches.isEmpty()
            ? "没有找到工具。试试“照片”“缓存”或“通知”。"
            : input.length() > 0
                ? "找到 " + matches.size() + " 项功能"
                : pinned == null ? "全部功能 · 可固定一项到运行内存首页" : "已固定「" + pinned.title + "」到运行内存首页";
    EverydayStyle.set(status, summary);
    status.setVisibility(compact && !matches.isEmpty() ? View.GONE : View.VISIBLE);
  }

  private void choose(ToolCatalog item) {
    if (isFinishing() || !matches.contains(item)) return;
    setResult(RESULT_OK, new Intent().putExtra(RESULT, item.name()));
    finish();
  }

  private final class Row extends LinearLayout {
    final TextView title, path, pin;
    final LinearLayout labels;
    ToolCatalog item;

    Row() {
      super(ToolFinderActivity.this);
      setGravity(Gravity.CENTER_VERTICAL);
      setBackground(ui.shape(ui.surface, 18));
      labels = ui.column();
      labels.setMinimumHeight(ui.dp(48));
      labels.setFocusable(true);
      labels.setBackground(ui.touch(ui.surface, 18));
      title = ui.text("", 16, ui.ink, true);
      path = ui.text("", 13, ui.quiet, false);
      labels.addView(title);
      labels.addView(path, ui.block(5));
      labels.setOnClickListener(v -> choose(item));
      addView(labels, new LayoutParams(0, -2, 1));
      pin = action("", true);
      LayoutParams side = new LayoutParams(-2, -2);
      side.setMarginEnd(ui.dp(10));
      addView(pin, side);
      pin.setOnClickListener(
          v -> {
            if (!matches.contains(item)) return;
            ToolCatalog previous = pinned;
            pinned = pinned == item ? null : item;
            EverydayMemory.prefs(getContext())
                .edit()
                .putString(ToolCatalog.PIN, pinned == null ? "" : pinned.name())
                .apply();
            message();
            for (int i = 0; i < list.getChildCount(); i++) {
              Row row = (Row) list.getChildAt(i);
              if (row.item == previous || row.item == pinned) row.bindPin();
            }
          });
    }

    void bind(ToolCatalog entry) {
      item = entry;
      EverydayStyle.set(title, entry.title);
      EverydayStyle.set(path, entry.path);
      path.setVisibility(compact ? View.GONE : View.VISIBLE);
      ui.pad(labels, 16, compact ? 7 : 15, 6, compact ? 7 : 15);
      bindPin();
    }

    private void bindPin() {
      boolean current = item == pinned;
      if (pin.getBackground() == null || current != pin.isSelected()) {
        pin.setBackground(ui.touch(current ? ui.tint : ui.surface, 14));
        pin.setText(current ? "已固定" : "固定");
        pin.setSelected(current);
      }
      pin.setContentDescription((current ? "取消固定" : "固定") + item.title);
    }
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return matches.size();
    }

    @Override
    public ToolCatalog getItem(int i) {
      return matches.get(i);
    }

    @Override
    public long getItemId(int i) {
      return getItem(i).ordinal();
    }

    @Override
    public boolean hasStableIds() {
      return true;
    }

    @Override
    public View getView(int i, View recycled, ViewGroup parent) {
      Row r = recycled instanceof Row ? (Row) recycled : new Row();
      r.bind(getItem(i));
      return r;
    }
  }
}
