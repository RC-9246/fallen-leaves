package dev.pagetrim.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** A bounded history of system readings from the existing monitoring worker. */
final class LongMemoryLog {
  static final long STEP = 15 * 60_000L;
  static final int SLOTS = 7 * 24 * 4;
  private static final String DB = "memory_samples.db";
  private static final String PREF = "memory_history_enabled";
  private static final String[] COLUMNS = {"observed","total","available","swap_used","psi"};
  private static Store store;
  private static long lastBucket = -1, retryAfter;
  private static boolean lastWriteFailed;

  private static final class Store extends SQLiteOpenHelper {
    Store(Context c) { super(c.getApplicationContext(), DB, null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
      db.execSQL("CREATE TABLE samples(bucket INTEGER PRIMARY KEY, observed INTEGER NOT NULL,"
          + "total INTEGER, available INTEGER, swap_used INTEGER, psi REAL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
      throw new IllegalStateException("不支持的运存记录格式");
    }
  }

  private static SQLiteDatabase db(Context c) {
    if (store == null) store = new Store(c);
    return store.getWritableDatabase();
  }

  static boolean enabled(Context c) {
    return c.getSharedPreferences("monitor_history", Context.MODE_PRIVATE).getBoolean(PREF, false);
  }

  static void setEnabled(Context c, boolean enabled) {
    c.getSharedPreferences("monitor_history", Context.MODE_PRIVATE).edit().putBoolean(PREF, enabled).apply();
  }

  // Called only on a monitoring worker. Wall-clock slots keep sleep gaps and survive process death.
  static synchronized void observe(Context c, long elapsed, MemStats existing) {
    if (!enabled(c) || elapsed < retryAfter) return;
    long wall = System.currentTimeMillis(), bucket = wall / STEP;
    if (lastBucket == bucket) return;
    try {
      MemStats s = existing == null ? MemStats.read(c) : existing;
      SQLiteDatabase db = db(c);
      db.beginTransaction();
      try {
        prune(db, bucket);
        ContentValues row = new ContentValues();
        row.put("bucket", bucket); row.put("observed", wall);
        if (s.total > 0) row.put("total", s.total);
        if (s.available >= 0) row.put("available", s.available);
        if (s.usedSwap() >= 0) row.put("swap_used", s.usedSwap());
        if (s.psiSome >= 0) row.put("psi", s.psiSome);
        // A service restart in the same quarter-hour keeps the original observation.
        if (android.database.DatabaseUtils.longForQuery(db,
            "SELECT count(*) FROM samples WHERE bucket=?", new String[]{Long.toString(bucket)}) == 0)
          db.insertOrThrow("samples", null, row);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      lastBucket = bucket;
      lastWriteFailed = false;
    } catch (RuntimeException unavailable) {
      lastWriteFailed = true;
      retryAfter = elapsed + 60_000L;
    }
  }

  private static void prune(SQLiteDatabase db, long bucket) {
    db.delete("samples", "bucket<=? OR bucket>?",
        new String[]{Long.toString(bucket - SLOTS), Long.toString(bucket)});
  }

  static synchronized void clear(Context c) {
    if (c.getDatabasePath(DB).exists()) db(c).delete("samples", null, null);
    lastBucket = -1;
    retryAfter = 0;
    lastWriteFailed = false;
  }

  static synchronized String read(Context c, boolean csv) {
    String header = "unix_time_ms,ram_total_bytes,ram_available_bytes,swap_used_logical_bytes,memory_psi_some_avg10_percent\n";
    String empty = csv ? header : "暂无样本。启用本项并运行自动监控后，首次检查时开始记录。";
    if (!c.getDatabasePath(DB).exists()) return !csv && lastWriteFailed ? "设备未能写入运存记录。" : empty;
    SQLiteDatabase db = db(c);
    prune(db, System.currentTimeMillis() / STEP);
    StringBuilder result = new StringBuilder(csv ? header : "");
    DateFormat day = DateFormat.getDateInstance(DateFormat.MEDIUM);
    String current = "";
    long min = Long.MAX_VALUE, max = -1;
    int count = 0;
    try (Cursor rows = db.query("samples", COLUMNS, null, null, null, null, "bucket ASC")) {
      while (rows.moveToNext()) {
        if (csv) {
          for (int i = 0; i < COLUMNS.length; i++) {
            if (i > 0) result.append(',');
            if (!rows.isNull(i)) result.append(rows.getString(i));
          }
          result.append('\n');
          continue;
        }
        String date = day.format(new Date(rows.getLong(0)));
        if (!current.equals(date)) {
          if (count > 0) appendDay(result, current, count, min, max);
          current = date; count = 0; min = Long.MAX_VALUE; max = -1;
        }
        count++;
        if (!rows.isNull(2)) {
          long n = rows.getLong(2);
          min = Math.min(min, n); max = Math.max(max, n);
        }
      }
    }
    if (csv) return result.toString();
    if (count == 0) return empty;
    appendDay(result, current, count, min, max);
    if (lastWriteFailed) result.append("\n最近一次采样写入失败。");
    return result.toString().trim();
  }

  private static void appendDay(StringBuilder out, String day, int count, long min, long max) {
    out.append(day).append(" · ").append(count).append(" 个样本\n");
    if (max < 0) out.append("可用运存未提供");
    else out.append(String.format(Locale.ROOT, "可用运存 %.1f 至 %.1f MiB", min / 1048576d, max / 1048576d));
    out.append("\n\n");
  }
}
