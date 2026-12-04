package dev.pagetrim.app;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Opens the same monitor settings as the notification's Adjust button. */
public final class MonitorTile extends TileService {
  @Override public void onStartListening() {
    super.onStartListening();
    Tile tile = getQsTile();
    if (tile == null) return;
    boolean running = WatchService.isRunning();
    String status = running ? "监控中" : "未开启";
    tile.setLabel("运存监控");
    tile.setState(running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
    tile.setContentDescription("运存监控，" + status + "，打开监控设置");
    if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(status);
    tile.updateTile();
  }

  @Override public void onClick() {
    super.onClick();
    if (isLocked()) unlockAndRun(this::openSettings);
    else openSettings();
  }

  private void openSettings() {
    Intent intent = new Intent(this, MainActivity.class).setAction(WatchService.ACTION_CONFIGURE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    if (Build.VERSION.SDK_INT >= 34) {
      startActivityAndCollapse(PendingIntent.getActivity(this, 9, intent,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    } else {
      startActivityAndCollapse(intent);
    }
  }
}
