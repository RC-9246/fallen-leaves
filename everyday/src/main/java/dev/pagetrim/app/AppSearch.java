package dev.pagetrim.app;

import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

/** Shared in-memory filter. Only the current activity's saved state retains the input. */
final class AppSearch extends LinearLayout {
  private final EverydayStyle ui;
  private EditText input;
  private TextView clear;
  private String previous;
  private int start, end;
  private boolean channel;
  private final Runnable apply;
  private final ListView list;
  private final Runnable update = this::update;
  private AppSearchQuery query;
  private boolean scrolling, pending, restoreFocus, restoreIme;
  private Runnable deferred;

  AppSearch(EverydayStyle ui, ListView list, LinearLayout header, Bundle saved, Runnable apply) {
    super(ui.context);
    this.list = list;
    this.apply = apply;
    this.ui = ui;
    setVisibility(GONE);
    previous = saved == null ? "" : saved.getString("appSearch", "");
    start = saved == null ? 0 : saved.getInt("appSearchStart", previous.length());
    end = saved == null ? 0 : saved.getInt("appSearchEnd", previous.length());
    restoreFocus = saved != null && saved.getBoolean("appSearchFocused");
    restoreIme = saved != null && saved.getBoolean("appSearchIme");
    query = new AppSearchQuery(previous);
    header.addView(this, ui.block(10));
    // Keep the list available for keyboard navigation and the header editable on touch.
    list.setItemsCanFocus(true);
    list.setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);
    if (Build.VERSION.SDK_INT < 35)
      ui.context.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    list.addOnLayoutChangeListener(
        (v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
          if (input != null && input.isFocused() && b - t < oldB - oldT) input.post(this::reveal);
        });
    list.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          @Override
          public void onScroll(AbsListView view, int first, int count, int total) {}

          @Override
          public void onScrollStateChanged(AbsListView view, int state) {
            scrolling = state != SCROLL_STATE_IDLE;
            if (state == SCROLL_STATE_TOUCH_SCROLL) dismissKeyboard();
            if (!scrolling && deferred != null) {
              Runnable action = deferred;
              deferred = null;
              list.post(action);
            }
          }
        });
  }

  private void ensureInput() {
    if (input != null) return;
    setGravity(Gravity.CENTER_VERTICAL);
    setBackground(ui.shape(ui.surface, 15));
    input = new EditText(getContext());
    input.setSingleLine(true);
    input.setFocusableInTouchMode(true);
    withChannel(channel);
    input.setHintTextColor(ui.quiet);
    input.setTextColor(ui.ink);
    input.setTextSize(16);
    input.setBackground(null);
    input.setMinHeight(ui.dp(48));
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    input.setImeOptions(
        EditorInfo.IME_ACTION_SEARCH
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | EditorInfo.IME_FLAG_NO_FULLSCREEN
            | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(AppSearchQuery.MAX_CHARS)});
    if (Build.VERSION.SDK_INT >= 26) input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    if (Build.VERSION.SDK_INT >= 30)
      input.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
    ui.pad(input, 14, 9, 4, 9);
    addView(input, new LayoutParams(0, -2, 1));
    clear = ui.text("×", 22, ui.quiet, false);
    clear.setContentDescription("清空搜索");
    clear.setGravity(Gravity.CENTER);
    clear.setBackground(ui.touch(ui.surface, 15));
    clear.setFocusable(true);
    clear.setOnClickListener(v -> input.setText(""));
    addView(clear, new LayoutParams(ui.dp(48), ui.dp(48)));

    input.setText(previous);
    input.setSelection(cursor(start), cursor(end));
    previous = null;
    input.addOnLayoutChangeListener(
        (v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
          if (restoreFocus && input.isShown()) {
            restoreFocus = false;
            input.post(this::resumeEditing);
          }
        });
    clear.setVisibility(input.length() == 0 ? INVISIBLE : VISIBLE);
    input.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence text, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable text) {
            clear.setVisibility(text.length() == 0 ? INVISIBLE : VISIBLE);
            list.removeCallbacks(update);
            pending = true;
            list.postOnAnimation(update);
          }
        });
    input.setOnEditorActionListener(
        (v, id, event) -> {
          if (id != EditorInfo.IME_ACTION_SEARCH) return false;
          update();
          dismissKeyboard();
          return true;
        });
  }

  private int cursor(int index) {
    return Math.max(0, Math.min(input.length(), index));
  }

  private void reveal() {
    if (!input.isFocused() || !input.isShown() || list.getHeight() == 0) return;
    // Keep the first match above the IME as well as the text caret.
    int extra = Math.round(150 * getResources().getDisplayMetrics().density);
    int visible = Math.min(list.getHeight(), input.getHeight() + extra);
    input.requestRectangleOnScreen(new Rect(0, 0, input.getWidth(), visible), true);
  }

  private void resumeEditing() {
    if (!input.isShown() || !input.requestFocus()) return;
    reveal();
    if (!restoreIme) return;
    InputMethodManager keyboard = getContext().getSystemService(InputMethodManager.class);
    if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
  }

  void dismissKeyboard() {
    if (input == null || !input.isFocused()) return;
    InputMethodManager keyboard = getContext().getSystemService(InputMethodManager.class);
    if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(), 0);
    input.clearFocus();
  }

  boolean ready() {
    return !pending;
  }

  private void update() {
    list.removeCallbacks(update);
    pending = false;
    query = new AppSearchQuery(input.getText().toString());
    apply.run();
    if (input.isFocused()) input.post(this::reveal);
  }

  void whileIdle(Runnable refresh) {
    if (scrolling) deferred = refresh;
    else refresh.run();
  }

  void pause() {
    list.removeCallbacks(update);
    if (input != null) query = new AppSearchQuery(input.getText().toString());
    deferred = null;
    pending = false;
    scrolling = false;
  }

  void save(Bundle out) {
    if (input == null) {
      out.putString("appSearch", previous);
      out.putInt("appSearchStart", start);
      out.putInt("appSearchEnd", end);
      out.putBoolean("appSearchFocused", restoreFocus);
      out.putBoolean("appSearchIme", restoreIme);
      return;
    }
    out.putString("appSearch", input.getText().toString());
    out.putInt("appSearchStart", input.getSelectionStart());
    out.putInt("appSearchEnd", input.getSelectionEnd());
    out.putBoolean("appSearchFocused", input.isFocused() || restoreFocus);
    if (Build.VERSION.SDK_INT >= 30 && input.getRootWindowInsets() != null)
      out.putBoolean(
          "appSearchIme", input.getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
  }

  void withChannel(boolean channel) {
    this.channel = channel;
    if (input == null) return;
    String hint = channel ? "搜索应用、包名或通知类别" : "搜索应用名或包名";
    if (!android.text.TextUtils.equals(hint, input.getHint())) input.setHint(hint);
  }

  void show(boolean available) {
    if (available) ensureInput();
    else dismissKeyboard();
    setVisibility(available ? VISIBLE : GONE);
  }

  boolean matches(String index) {
    return query.matches(index);
  }

  boolean filtering() {
    return !query.empty();
  }

  String detail(String pkg, String caption) {
    return filtering() ? caption + "\n" + pkg : caption;
  }
}
