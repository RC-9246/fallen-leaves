package dev.pagetrim.app;

/** Decide on release using travel as a fraction of the panel and speed in dp/s. */
final class PanelGesture {
  // Instantaneous velocity drops to zero during a pause. Keep the last deliberate
  // direction until another movement exceeds the jitter threshold.
  private float extreme, turnDistance;
  private boolean returning;

  void begin(float offset, float density, int slop) {
    extreme = offset;
    turnDistance = Math.max(2f * slop, 24f * density);
    returning = false;
  }

  void move(float offset) {
    if (returning ? offset < extreme : offset > extreme) {
      extreme = offset;
    } else if (Math.abs(offset - extreme) >= turnDistance) {
      returning = !returning;
      extreme = offset;
    }
  }

  boolean shouldClose(float offset, int height, float speed, float density) {
    return !returning && dismiss(offset, height, speed, density);
  }

  static boolean dismiss(float offset, int height, float speed, float density) {
    if (height <= 0 || density <= 0 || offset <= 0 || speed < -350 * density) return false;
    return offset >= height * .24f || (offset >= 40 * density && speed >= 850 * density);
  }
}
