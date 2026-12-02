package dev.pagetrim.app;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import java.nio.ByteBuffer;
import java.text.DateFormat;
import java.util.Date;

/** A versioned, 13-byte annotation for Android's own process-exit records. */
final class MonitorExitMarker {
  static final String PREFS = "public_memory_sections";
  private static final int FORMAT = 0x464c5701;
  private static WatchService.Mode published;

  // Called on the main thread. Reconfiguring the same mode does not write again.
  static void changed(Context context, WatchService.Mode mode) {
    if (Build.VERSION.SDK_INT >= 30 && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(PublicMemorySample.Section.MONITOR_EXITS.name(), false)) publish(context, mode);
  }

  static boolean publish(Context context, WatchService.Mode mode) {
    if (Build.VERSION.SDK_INT < 30 || published == mode) return true;
    try {
      ActivityManager manager = context.getSystemService(ActivityManager.class);
      if (manager == null) return false;
      manager.setProcessStateSummary(mode == null ? null : encode(mode, System.currentTimeMillis()));
      published = mode;
      return true;
    } catch (RuntimeException unavailable) {
      // Android may throttle updates. The last accepted marker retains its own timestamp.
      return false;
    }
  }

  static byte[] encode(WatchService.Mode mode, long time) {
    int code;
    switch (mode) {
      case OFF: code = 0; break;
      case ALERT_ONLY: code = 1; break;
      case LOCAL_RECLAIM: code = 2; break;
      case ROOT_RECLAIM: code = 3; break;
      default: throw new IllegalArgumentException("未知监控模式");
    }
    return ByteBuffer.allocate(13).putInt(FORMAT).put((byte) code).putLong(time).array();
  }

  static String describe(byte[] data, DateFormat format) {
    if (data == null || data.length != 13) return null;
    ByteBuffer state = ByteBuffer.wrap(data);
    if (state.getInt() != FORMAT) return null;
    String mode;
    switch (state.get()) {
      case 0: mode = "监控已停止"; break;
      case 1: mode = "仅提醒"; break;
      case 2: mode = "回收落叶自身"; break;
      case 3: mode = "Root 回收"; break;
      default: return null;
    }
    long time = state.getLong();
    return time > 0 ? mode + "（" + format.format(new Date(time)) + "）" : null;
  }
}
