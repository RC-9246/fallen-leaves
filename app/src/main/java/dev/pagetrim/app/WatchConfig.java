package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;

public final class WatchConfig {
  static final String PSI_ENABLED = "psi_enabled", PSI_PERCENT = "psi_percent";
  static final int DEFAULT_PSI_PERCENT = 10;
  public final boolean thresholdEnabled, intervalEnabled, pressureEnabled, lowMemoryOnly;
  public final int usedPercent, intervalMinutes, localScopes, pressurePercent;
  public final WatchService.Mode mode;

  public WatchConfig(boolean thresholdEnabled, int usedPercent, boolean intervalEnabled,
      int intervalMinutes, WatchService.Mode mode) {
    this(thresholdEnabled, usedPercent, intervalEnabled, intervalMinutes, mode, false);
  }

  public WatchConfig(boolean thresholdEnabled, int usedPercent, boolean intervalEnabled,
      int intervalMinutes, WatchService.Mode mode, boolean lowMemoryOnly) {
    this(thresholdEnabled, usedPercent, intervalEnabled, intervalMinutes, mode, lowMemoryOnly, 0);
  }

  public WatchConfig(boolean thresholdEnabled, int usedPercent, boolean intervalEnabled,
      int intervalMinutes, WatchService.Mode mode, boolean lowMemoryOnly, int localScopes) {
    this(thresholdEnabled, usedPercent, intervalEnabled, intervalMinutes, mode, lowMemoryOnly,
        localScopes, false, DEFAULT_PSI_PERCENT);
  }

  WatchConfig(boolean thresholdEnabled, int usedPercent, boolean intervalEnabled, int intervalMinutes,
      WatchService.Mode mode, boolean lowMemoryOnly, int localScopes, boolean pressureEnabled, int pressurePercent) {
    if (pressurePercent < 1 || pressurePercent > 99)
      throw new IllegalArgumentException("内存压力阈值须为 1–99%。");
    this.pressureEnabled = pressureEnabled;
    this.pressurePercent = pressurePercent;
    if ((localScopes & ~LocalMemory.ALL) != 0 || (mode == WatchService.Mode.LOCAL_RECLAIM
        && (thresholdEnabled || intervalEnabled || pressureEnabled) && localScopes == 0))
      throw new IllegalArgumentException("请至少选择一种要回收的落叶自身资源。");
    this.localScopes = localScopes;
    if (usedPercent < 1 || usedPercent > 99 || intervalMinutes < 1 || intervalMinutes > 1440)
      throw new IllegalArgumentException("已用运存须为 1–99%，间隔须为 1–1440 分钟。");
    if (mode == null || mode == WatchService.Mode.OFF)
      throw new IllegalArgumentException("请选择提醒或回收模式。");
    this.thresholdEnabled = thresholdEnabled;
    this.usedPercent = usedPercent;
    this.intervalEnabled = intervalEnabled;
    this.intervalMinutes = intervalMinutes;
    this.mode = mode;
    this.lowMemoryOnly = lowMemoryOnly;
  }

  public boolean hasTriggers() {
    return thresholdEnabled || intervalEnabled || pressureEnabled;
  }

  boolean sameSettings(WatchConfig other) {
    return thresholdEnabled == other.thresholdEnabled && usedPercent == other.usedPercent
        && intervalEnabled == other.intervalEnabled && intervalMinutes == other.intervalMinutes
        && pressureEnabled == other.pressureEnabled && pressurePercent == other.pressurePercent
        && mode == other.mode && lowMemoryOnly == other.lowMemoryOnly && localScopes == other.localScopes;
  }

  public static WatchConfig load(Context context) {
    SharedPreferences p = context.getSharedPreferences("memory_watch", Context.MODE_PRIVATE);
    // Previous releases persisted cooldowns only. Never infer consent from a previous attempt.
    WatchService.Mode mode = WatchService.Mode.fromPreference(p.getString("action_mode", ""));
    int scopes = p.getInt("local_scopes", 0) & LocalMemory.ALL;
    if (mode == WatchService.Mode.LOCAL_RECLAIM && scopes == 0) mode = WatchService.Mode.ALERT_ONLY;
    return new WatchConfig(
        p.getBoolean("threshold_enabled", false), clamp(p.getInt("used_percent", 90), 1, 99),
        p.getBoolean("interval_enabled", false), clamp(p.getInt("interval_minutes", 30), 1, 1440),
        mode, p.getBoolean("low_memory_only", false), scopes, p.getBoolean(PSI_ENABLED, false),
        clamp(p.getInt(PSI_PERCENT, DEFAULT_PSI_PERCENT), 1, 99));
  }

  public void save(Context context) {
    write(context.getSharedPreferences("memory_watch", Context.MODE_PRIVATE).edit()).apply();
  }

  SharedPreferences.Editor write(SharedPreferences.Editor editor) {
    if (pressureEnabled) editor.putBoolean(PSI_ENABLED, true);
    else editor.remove(PSI_ENABLED);
    if (pressurePercent != DEFAULT_PSI_PERCENT) editor.putInt(PSI_PERCENT, pressurePercent);
    else editor.remove(PSI_PERCENT);
    return editor
        .putBoolean("threshold_enabled", thresholdEnabled).putInt("used_percent", usedPercent)
        .putBoolean("interval_enabled", intervalEnabled).putInt("interval_minutes", intervalMinutes)
        .putInt("local_scopes", localScopes).putString("action_mode", mode.name()).putBoolean("low_memory_only", lowMemoryOnly);
  }

  private static int clamp(int value, int low, int high) {
    return Math.max(low, Math.min(high, value));
  }
}
