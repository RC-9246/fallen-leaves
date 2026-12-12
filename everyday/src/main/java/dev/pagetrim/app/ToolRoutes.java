package dev.pagetrim.app;

import android.app.AlertDialog;
import android.content.Intent;
import dev.pagetrim.app.EverydayStorageActivity.Page;

/** A closed set of app-internal routes shared by lookup and the optional home shortcut. */
final class ToolRoutes {
  private ToolRoutes() {}

  static void open(EverydayActivity host, ToolCatalog tool) {
    switch (tool) {
      case SCOPE:
        host.openMemoryPanel("scope");
        break;
      case LOG:
        host.openMemoryPanel("history");
        break;
      case TREND:
        host.insights();
        break;
      case OVERVIEW:
        EverydayStorageActivity.open(host, Page.ANALYSIS);
        break;
      case TEMP:
        EverydayStorageActivity.open(host, Page.FILES);
        break;
      case FILES:
        FileToolsActivity.open(host);
        break;
      case DUPLICATES:
        FileToolsActivity.openMode(host, FileInventory.Mode.COPIES);
        break;
      case ARCHIVE:
        FileToolsActivity.openMode(host, FileInventory.Mode.PACKAGES);
        break;
      case GOAL:
        FileToolsActivity.openAdvice(host, true);
        break;
      case ALBUM:
        MediaReviewActivity.open(host);
        break;
      case VIDEO:
        MediaReviewActivity.open(host, MediaCatalog.VIDEO);
        break;
      case BIG_VIDEO:
        MediaReviewActivity.open(host, MediaCatalog.LARGE);
        break;
      case RECOVER:
        MediaReviewActivity.recovery(host);
        break;
      case SIMILAR:
        MediaReviewActivity.open(host, MediaCatalog.SIMILAR);
        break;
      case PROTECT:
        FileToolsActivity.openProtection(host);
        break;
      case CACHE:
        EverydayStorageActivity.open(host, Page.APPS);
        break;
      case STORAGE:
        EverydayStorageActivity.open(host, Page.SPACE);
        break;
      case NOTICES:
        OrganizerActivity.open(host, OrganizerActivity.Page.NOTICES);
        break;
      case IDLE:
        OrganizerActivity.open(host, OrganizerActivity.Page.IDLE);
        break;
      case GRANTS:
        OrganizerActivity.open(host, OrganizerActivity.Page.GRANTS);
        break;
      case GROWTH:
        InsightActivity.open(host, "growth");
        break;
      case LARGE_IDLE:
        InsightActivity.open(host, "idle");
        break;
      case REBOUND:
        InsightActivity.open(host, "cache");
        break;
      case RANK:
        NotificationStatsActivity.open(host);
        break;
      case REVIEW:
        InsightActivity.open(host, "grants");
        break;
      case SETTINGS:
        host.startActivity(new Intent(host, ControlsActivity.class));
        break;
      case FILE_LOG:
        host.showFileHistory();
        break;
      case WIDGET:
        new AlertDialog.Builder(host)
            .setTitle("添加桌面小组件")
            .setItems(new String[] {"运行内存", "存储清理"}, (d, i) -> HomeWidget.pin(host, i == 1))
            .setNegativeButton("取消", null)
            .show();
        break;
    }
  }
}
