package dev.pagetrim.app;

import android.app.AlertDialog;
import android.content.Context;

/** Filesystem capacity as seen by this user, with shared views reported separately. */
final class StorageVolumes {
  private StorageVolumes() {}

  static void show(MainActivity activity) {
    Context app = activity.getApplicationContext();
    activity.work("正在读取存储卷", () -> StorageSpace.describe(app), report ->
        new AlertDialog.Builder(activity).setTitle("存储卷与空间管理").setMessage(report)
            .setNegativeButton("返回", null)
            .setPositiveButton("系统空间管理", (dialog, which) -> {
              if (!StorageSpace.openManager(activity)) activity.message("存储管理", "本机未提供可打开的系统空间管理页面。");
            }).show());
  }

}
