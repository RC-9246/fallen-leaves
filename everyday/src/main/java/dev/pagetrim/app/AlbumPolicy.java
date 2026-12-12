package dev.pagetrim.app;

/** Shared by the album scan and the final check of each user-selected item. */
final class AlbumPolicy {
  static final long LARGE_VIDEO = 100L << 20;

  static int permissionGroup(int sdk, boolean video) {
    return sdk < 33 ? 1 : video ? 4 : 2;
  }

  static String[] requestedPermissions(
      int sdk, boolean video, String legacy, String photos, String movies, String limited) {
    if (sdk < 33) return new String[] {legacy};
    String kind = video ? movies : photos;
    return sdk < 34 ? new String[] {kind} : new String[] {kind, limited};
  }

  static boolean visible(boolean recovery, int trashed, int favorite, int pending) {
    return pending == 0 && (recovery ? trashed == 1 : trashed == 0 && favorite == 0);
  }

  static boolean large(long bytes) {
    return bytes >= LARGE_VIDEO;
  }

  static long expiresAt(long seconds) {
    return seconds > 0 && seconds <= Long.MAX_VALUE / 1000 ? seconds * 1000 : -1;
  }

  private AlbumPolicy() {}
}
