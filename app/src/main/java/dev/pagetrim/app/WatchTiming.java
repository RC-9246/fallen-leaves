package dev.pagetrim.app;

/** One serial sampling session using elapsed time; missed ticks are never replayed. */
final class WatchTiming {
  static final int THRESHOLD = 1, INTERVAL = 2, PRESSURE = 4;
  static final long SAMPLE_MS = 30_000, COOLDOWN_MS = 30 * 60_000L;
  private final Threshold usage, pressure;
  private final long intervalMs;
  private long nextSample, nextInterval;

  private static final class Threshold {
    final boolean enabled;
    final int limit;
    final double recovery;
    int consecutive;
    boolean armed = true;

    Threshold(boolean enabled, int limit, double recovery) {
      this.enabled = enabled;
      this.limit = limit;
      this.recovery = recovery;
    }

    boolean triggered(double value, boolean allowed) {
      if (!enabled || !(value >= 0 && value <= 100)) {
        consecutive = 0;
        return false;
      }
      if (value < limit) {
        consecutive = 0;
        if (value <= recovery) armed = true;
      } else if (armed) {
        consecutive = Math.min(3, consecutive + 1);
        if (consecutive == 3 && allowed) {
          armed = false;
          consecutive = 0;
          return true;
        }
      }
      return false;
    }
  }

  WatchTiming(boolean thresholdEnabled, int limit, boolean intervalEnabled, int minutes, long now) {
    this(thresholdEnabled, limit, intervalEnabled, minutes, false, 10, now);
  }

  WatchTiming(boolean thresholdEnabled, int limit, boolean intervalEnabled, int minutes,
      boolean pressureEnabled, int pressurePercent, long now) {
    // For legacy usage thresholds of 1–3%, any below-threshold value rearms.
    usage = new Threshold(thresholdEnabled, limit, limit <= 3 ? limit : limit - 3);
    pressure = new Threshold(pressureEnabled, pressurePercent, pressurePercent / 2.0);
    intervalMs = intervalEnabled ? minutes * 60_000L : 0;
    nextSample = now + SAMPLE_MS;
    nextInterval = intervalEnabled ? now + intervalMs : Long.MAX_VALUE;
  }

  void resume(long deadline, boolean wasArmed, boolean pressureArmed) {
    if (intervalMs > 0 && deadline > 0) nextInterval = deadline;
    usage.armed = wasArmed;
    pressure.armed = pressureArmed;
  }

  long intervalDeadline() { return nextInterval; }
  boolean sampleDue(long now) { return now >= nextSample; }
  long delay(long now) { return Math.max(1L, Math.min(nextInterval, nextSample) - now); }
  boolean isArmed() { return usage.armed; }
  boolean isPressureArmed() { return pressure.armed; }
  boolean intervalDue(long now) { return intervalMs > 0 && now >= nextInterval; }

  int tick(long now, double used, long lastThreshold) {
    return tick(now, used, lastThreshold, true);
  }

  int tick(long now, double used, long lastThreshold, boolean thresholdAllowed) {
    return tick(now, used, Double.NaN, lastThreshold, thresholdAllowed);
  }

  int tick(long now, double used, double psiSome, long lastThreshold, boolean thresholdAllowed) {
    int reasons = 0;
    if (intervalDue(now)) {
      reasons |= INTERVAL;
      nextInterval = now + intervalMs - (now - nextInterval) % intervalMs;
    }
    if (!sampleDue(now)) return reasons;
    // Avoid combining observations across a missed pressure sample, e.g. after deep sleep.
    if (now - nextSample >= SAMPLE_MS) pressure.consecutive = 0;
    nextSample = now + SAMPLE_MS;
    long cooldownStart = lastThreshold > now ? 0 : lastThreshold;
    boolean allowed = thresholdAllowed && (lastThreshold < 0 || now - cooldownStart >= COOLDOWN_MS);
    if (usage.triggered(used, allowed)) reasons |= THRESHOLD;
    if (pressure.triggered(psiSome, allowed)) reasons |= PRESSURE;
    return reasons;
  }
}
