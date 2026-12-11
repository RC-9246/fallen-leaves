package dev.pagetrim.app;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

final class NotificationReview {
  static final class Draft {
    final String pkg, channel;
    final Map<String, Long> chosen = new HashMap<>();

    Draft(OrganizerNotifications.Group group) {
      pkg = group.pkg;
      channel = group.channelId;
    }

    boolean matches(OrganizerNotifications.Group group) {
      return pkg.equals(group.pkg) && Objects.equals(channel, group.channelId);
    }
  }

  private final AlertDialog dialog;
  private final Draft selection;
  private final OrganizerNotifications.Group group;
  private final ListView list;
  private final Button all;

  NotificationReview(
      OrganizerActivity host,
      EverydayStyle ui,
      OrganizerNotifications.Group group,
      Draft restored) {
    this.group = group;
    selection = new Draft(group);
    LinearLayout content = ui.column();
    ui.pad(content, 16, 4, 16, 0);
    all = new Button(host);
    all.setTextSize(15);
    all.setAllCaps(false);
    all.setMinHeight(ui.dp(48));
    all.setTextColor(ui.accent);
    all.setBackground(ui.touch(ui.tint, 12));
    all.setStateListAnimator(null);
    if (group.removable > 0) content.addView(all, ui.block(0));
    list = new ListView(host);
    list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
    DateFormat clock = android.text.format.DateFormat.getTimeFormat(host);
    String[] labels = new String[group.items.size()];
    for (int i = 0; i < labels.length; i++) {
      OrganizerNotifications.Item item = group.items.get(i);
      labels[i] =
          item.title + "\n" + clock.format(new Date(item.posted)) + (item.removable ? "" : " · 保留");
    }
    list.setAdapter(
        new ArrayAdapter<String>(host, android.R.layout.simple_list_item_multiple_choice, labels) {
          @Override
          public boolean areAllItemsEnabled() {
            return false;
          }

          @Override
          public boolean isEnabled(int position) {
            return group.items.get(position).removable;
          }

          @Override
          public View getView(int i, View recycled, ViewGroup parent) {
            View v = super.getView(i, recycled, parent);
            v.setEnabled(isEnabled(i));
            v.setAlpha(isEnabled(i) ? 1f : .65f);
            android.widget.TextView label = (android.widget.TextView) v;
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setTextSize(15);
            return v;
          }
        });
    if (restored != null)
      for (int i = 0; i < group.items.size(); i++) {
        OrganizerNotifications.Item item = group.items.get(i);
        if (item.removable && Long.valueOf(item.posted).equals(restored.chosen.get(item.key))) {
          list.setItemChecked(i, true);
          selection.chosen.put(item.key, item.posted);
        }
      }
    int screen = host.getResources().getDisplayMetrics().heightPixels;
    int row = ui.dp(64 * Math.max(1f, host.getResources().getConfiguration().fontScale));
    int height = (int) Math.min((long) row * labels.length, screen * .40f);
    content.addView(list, new LinearLayout.LayoutParams(-1, Math.max(ui.dp(52), height)));
    dialog =
        new AlertDialog.Builder(host)
            .setTitle(group.app + " · " + group.channel)
            .setView(content)
            .setNegativeButton("取消", null)
            .setNeutralButton("通知设置", (d, w) -> host.channelSettings(group))
            .setPositiveButton("清除已选", null)
            .create();
    dialog.show();
    list.setOnItemClickListener(
        (parent, v, i, id) -> {
          OrganizerNotifications.Item item = group.items.get(i);
          if (item.removable && list.isItemChecked(i)) selection.chosen.put(item.key, item.posted);
          else selection.chosen.remove(item.key);
          updateButtons();
        });
    all.setOnClickListener(
        v -> {
          boolean select = selection.chosen.size() != group.removable;
          selection.chosen.clear();
          for (int i = 0; i < group.items.size(); i++) {
            OrganizerNotifications.Item item = group.items.get(i);
            list.setItemChecked(i, select && item.removable);
            if (select && item.removable) selection.chosen.put(item.key, item.posted);
          }
          updateButtons();
        });
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              if (selection.chosen.isEmpty()) return;
              Map<String, Long> requested = new HashMap<>(selection.chosen);
              dialog.dismiss();
              host.dismissChosen(requested);
            });
    updateButtons();
  }

  private void updateButtons() {
    int count = selection.chosen.size();
    Button clear = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    clear.setText(count == 0 ? "清除已选" : "清除 " + count + " 条");
    clear.setEnabled(count > 0);
    all.setText(count == group.removable ? "取消全选" : "全选可清除项");
  }

  Draft draft() {
    return selection;
  }

  boolean showing() {
    return dialog.isShowing();
  }

  void close() {
    dialog.dismiss();
  }
}
