package dev.pagetrim.app;

import android.content.Context;
import android.content.SharedPreferences;

/** The saved choices govern the RAM button and the initial checkmarks in each new file review. */
final class CleanupPlan {
  static final int MEMORY = 1, TEMP = 2, CACHE = 4;
  static final int RECOMMENDED = MEMORY | TEMP;
  // Earlier releases cleaned this process and left every file unchecked.
  static final int MANUAL = MEMORY;
  static final String KEY = "cleanup_plan";

  static int read(Context context) {
    return EverydayMemory.prefs(context).getInt(KEY, MANUAL) & (MEMORY | TEMP | CACHE);
  }

  static boolean needsWelcome(Context context) {
    SharedPreferences prefs = EverydayMemory.prefs(context);
    if (prefs.contains(KEY)) return false;
    boolean alreadyUsed =
        prefs.contains("chosen_apps")
            || prefs.contains("history")
            || context.getSharedPreferences("folder", 0).contains("uri")
            || context.getSharedPreferences("local", 0).contains("history");
    // A device-wide install timestamp survives a data reset. Migrate only actual saved usage.
    if (alreadyUsed) prefs.edit().putInt(KEY, MANUAL).apply();
    return !alreadyUsed;
  }

  static boolean preselect(int plan, StorageReviewPolicy.Kind kind) {
    return (kind == StorageReviewPolicy.Kind.TEMP && (plan & TEMP) != 0)
        || (kind == StorageReviewPolicy.Kind.CACHE && (plan & CACHE) != 0);
  }

  private CleanupPlan() {}
}
