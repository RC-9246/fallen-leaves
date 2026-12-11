package dev.pagetrim.app;

import android.app.Activity;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Display;
import android.view.WindowManager;

/** Use a same-resolution foreground mode. Android retains the final refresh-rate decision. */
final class EverydayRefresh {
  static void foreground(Activity activity) {
    PowerManager power = activity.getSystemService(PowerManager.class);
    Display display = activity.getWindowManager().getDefaultDisplay();
    if (display == null) return;
    Display.Mode current = display.getMode(), best = current;
    float cap =
        Settings.System.getFloat(
            activity.getContentResolver(), "peak_refresh_rate", Float.MAX_VALUE);
    if (cap <= 0) cap = Float.MAX_VALUE;
    int requested = 0;
    if (power != null && !power.isPowerSaveMode() && current.getRefreshRate() <= cap + .5f) {
      for (Display.Mode mode : display.getSupportedModes()) {
        if (mode.getPhysicalHeight() == current.getPhysicalHeight()
            && mode.getPhysicalWidth() == current.getPhysicalWidth()
            && mode.getRefreshRate() > best.getRefreshRate()
            && mode.getRefreshRate() <= cap + .5f) best = mode;
      }
      if (best.getRefreshRate() > 60.5f) requested = best.getModeId();
    }
    WindowManager.LayoutParams params = activity.getWindow().getAttributes();
    if (params.preferredDisplayModeId != requested) {
      params.preferredDisplayModeId = requested;
      activity.getWindow().setAttributes(params);
    }
  }

  private EverydayRefresh() {}
}
