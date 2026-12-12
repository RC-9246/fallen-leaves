package dev.pagetrim.app;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** All journal reads and writes are serialized off the UI thread. No timer or service. */
final class MemoryJournal implements Application.ActivityLifecycleCallbacks {
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static MemoryJournal instance;
  private static volatile long revision;
  private final Application app;
  private final Set<Activity> visible = new HashSet<>();
  private Activity leaving;
  private boolean automatic = true;

  static boolean automatic() {
    return instance == null || instance.automatic;
  }

  static void setAutomatic(boolean enabled) {
    MemoryJournal tracker = instance;
    if (tracker == null || tracker.automatic == enabled) return;
    tracker.automatic = enabled;
    if (!enabled) {
      MAIN.removeCallbacks(tracker.stageExit);
      tracker.leaving = null;
      tracker.staged = false;
      WORKER.execute(
          () -> {
            tracker.paused = null;
            prefs(tracker.app).edit().remove("left").commit();
          });
    }
  }

  private boolean rotating, staged;
  private Sample paused;
  private final Runnable stageExit =
      () -> {
        // Some launchers delay onStop for seconds. Stage a user-initiated exit in
        // case the process dies first, without writing to disk on routine navigation.
        if (leaving != null) {
          staged = true;
          WORKER.execute(this::persistExit);
        }
      };

  static void install(Application app) {
    if (instance != null) return;
    instance = new MemoryJournal(app);
    app.registerActivityLifecycleCallbacks(instance);
  }

  static void userLeaving(Activity activity) {
    if (instance != null && instance.automatic) instance.leaving = activity;
  }

  private MemoryJournal(Application app) {
    this.app = app;
  }

  static final class Sample {
    final long at, available, total;
    final boolean low;

    Sample(long at, long available, long total, boolean low) {
      this.at = at;
      this.available = available;
      this.total = total;
      this.low = low;
    }

    JSONArray save() {
      return new JSONArray().put(at).put(available).put(total).put(low);
    }

    static Sample load(JSONArray row) {
      if (row == null || row.length() != 4) return null;
      Sample s = new Sample(row.optLong(0), row.optLong(1, -1), row.optLong(2), row.optBoolean(3));
      return MemoryReview.validReading(s.at, s.available, s.total) ? s : null;
    }
  }

  static final class Review {
    final MemoryReview.Window window;
    private final long ticket;
    final List<Sample> samples = new ArrayList<>();
    final int[] plotted = new int[MemoryReview.DAYS];
    final MemoryReview.Day[] days = new MemoryReview.Day[MemoryReview.DAYS];
    long checks, lows, deleted, trashed, restored, visits;
    Sample left, returned;
    long first;
    boolean failed;

    Review(long now, long ticket) {
      window = new MemoryReview.Window(now);
      for (int i = 0; i < days.length; i++) days[i] = new MemoryReview.Day();
      this.ticket = ticket;
    }

    boolean current() {
      return ticket == revision;
    }
  }

  interface Listener {
    void ready(Review review);
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("memory_journal", Context.MODE_PRIVATE);
  }

  private static Sample measure(Context c) {
    try {
      EverydayMemory.Reading r = EverydayMemory.read(c);
      return new Sample(System.currentTimeMillis(), r.available, r.total, r.low);
    } catch (RuntimeException unavailable) {
      return null;
    }
  }

  @Override
  public void onActivityStarted(Activity activity) {
    if (!visible.add(activity) || visible.size() != 1) return;
    if (rotating) {
      rotating = false;
      return;
    }
    if (automatic) WORKER.execute(() -> record(app, measure(app), true, null, 0, 0, 0));
  }

  @Override
  public void onActivityPaused(Activity activity) {
    if (!automatic) return;
    WORKER.execute(() -> paused = measure(app));
    if (leaving == activity) MAIN.postDelayed(stageExit, 200);
  }

  private void persistExit() {
    SharedPreferences.Editor edit = prefs(app).edit();
    if (paused != null) edit.putString("left", paused.save().toString());
    else edit.remove("left");
    edit.commit();
    paused = null;
  }

  private boolean finishHint(boolean leavingApp) {
    MAIN.removeCallbacks(stageExit);
    boolean saved = staged;
    if (saved && !leavingApp) WORKER.execute(() -> prefs(app).edit().remove("left").commit());
    leaving = null;
    staged = false;
    return saved;
  }

  @Override
  public void onActivityStopped(Activity activity) {
    if (!visible.remove(activity)) return;
    boolean exit = visible.isEmpty() && !activity.isChangingConfigurations();
    boolean saved = leaving == activity && finishHint(exit);
    if (!visible.isEmpty()) return;
    rotating = activity.isChangingConfigurations();
    if (automatic && exit && !saved) WORKER.execute(this::persistExit);
  }

  @Override
  public void onActivityResumed(Activity activity) {
    // A quick home/return can resume the same activity without ever calling onStop.
    // Ignore internal navigation, rotations and system prompts that lack a leave hint.
    if (leaving == null) return;
    boolean quickReturn = leaving == activity;
    finishHint(quickReturn);
    if (quickReturn)
      WORKER.execute(
          () -> {
            record(app, measure(app), true, paused, 0, 0, 0);
            paused = null;
          });
  }

  @Override
  public void onActivityCreated(Activity a, Bundle b) {}

  @Override
  public void onActivitySaveInstanceState(Activity a, Bundle b) {}

  @Override
  public void onActivityDestroyed(Activity a) {}

  /** Invalidate pending views and picker snapshots, then erase after all older writes. */
  static void clearHistory(Context context, Consumer<Boolean> done) {
    Context app = context.getApplicationContext();
    if (Looper.myLooper() != Looper.getMainLooper()) {
      MAIN.post(() -> clearHistory(app, done));
      return;
    }
    revision++;
    MemoryJournal tracker = instance;
    if (tracker != null) {
      MAIN.removeCallbacks(tracker.stageExit);
      tracker.leaving = null;
      tracker.staged = false;
    }
    WORKER.execute(
        () -> {
          if (tracker != null) tracker.paused = null;
          boolean saved;
          try {
            saved = prefs(app).edit().clear().commit();
          } catch (RuntimeException unavailable) {
            saved = false;
          }
          boolean ok = saved;
          MAIN.post(() -> done.accept(ok));
        });
  }

  /** Export precisely the selected snapshot, never readings from the file picker round trip. */
  static void exportCsv(Context context, Uri destination, Review data, Consumer<Boolean> done) {
    Context app = context.getApplicationContext();
    WORKER.execute(
        () -> {
          boolean saved = false;
          try {
            if (data.current() && "content".equals(destination.getScheme())) {
              MemoryReview.Csv csv = new MemoryReview.Csv();
              for (Sample s : data.samples) csv.add(s.at, s.available, s.total, s.low);
              byte[] bytes = csv.bytes();
              if (data.current()) {
                try (OutputStream out =
                    app.getContentResolver().openOutputStream(destination, "wt")) {
                  if (out == null || !data.current()) throw new IOException();
                  out.write(bytes);
                }
                saved = true;
              }
            }
          } catch (IOException | RuntimeException unavailable) {
            // The user may revoke this one-time grant or the volume may disappear.
          }
          boolean ok = saved;
          MAIN.post(() -> done.accept(ok));
        });
  }

  static void files(Context context, int deletedCount, int trashedCount) {
    if (deletedCount < 0 || trashedCount < 0 || (deletedCount == 0 && trashedCount == 0)) return;
    Context app = context.getApplicationContext();
    WORKER.execute(() -> record(app, null, false, null, 0, deletedCount, trashedCount));
  }

  static void restored(Context context, int count) {
    if (count <= 0) return;
    Context app = context.getApplicationContext();
    WORKER.execute(() -> record(app, null, false, null, 0, 0, 0, count));
  }

  static void cleaned(Context context) {
    Context app = context.getApplicationContext();
    WORKER.execute(() -> record(app, null, false, null, 1, 0, 0));
  }

  private static JSONObject day(SharedPreferences prefs, long start) {
    try {
      return new JSONObject(prefs.getString(Long.toString(start), "{}"));
    } catch (JSONException broken) {
      JSONObject empty = new JSONObject();
      try {
        empty.put("incomplete", true);
      } catch (JSONException ignored) {
      }
      return empty;
    }
  }

  private static Sample sample(SharedPreferences prefs, String key) {
    try {
      return Sample.load(new JSONArray(prefs.getString(key, "[]")));
    } catch (JSONException broken) {
      return null;
    }
  }

  private static void record(
      Context c, Sample s, boolean opened, Sample quickExit, int checks, int deleted, int trashed) {
    record(c, s, opened, quickExit, checks, deleted, trashed, 0);
  }

  private static void record(
      Context c,
      Sample s,
      boolean opened,
      Sample quickExit,
      int checks,
      int deleted,
      int trashed,
      int restored) {
    try {
      SharedPreferences store = prefs(c);
      MemoryReview.Window window = new MemoryReview.Window(System.currentTimeMillis());
      long start = window.starts[MemoryReview.DAYS - 1];
      SharedPreferences.Editor edit = store.edit();
      for (String key : store.getAll().keySet()) {
        if (key.isEmpty() || !Character.isDigit(key.charAt(0))) continue;
        long date = Long.parseLong(key);
        if (date < window.starts[0] || date > window.now) edit.remove(key);
      }
      JSONObject today = day(store, start);
      if (!today.has("first")) today.put("first", window.now);
      if (opened && s == null) today.put("incomplete", true);
      if (s != null && s.at >= start) {
        JSONArray points = today.optJSONArray("points");
        if (points == null) points = new JSONArray();
        while (points.length() >= MemoryReview.SAMPLES_PER_DAY) points.remove(0);
        today.put("points", points.put(s.save()));
        today.put("visits", today.optInt("visits") + 1);
        if (s.low) today.put("lows", today.optInt("lows") + 1);
      }
      today.put("checks", today.optInt("checks") + checks);
      today.put("deleted", today.optInt("deleted") + deleted);
      today.put("trashed", today.optInt("trashed") + trashed);
      today.put("restored", today.optInt("restored") + restored);
      edit.putString(Long.toString(start), today.toString());
      if (opened) {
        Sample left = quickExit != null ? quickExit : sample(store, "left");
        edit.remove("left").remove("before").remove("after");
        if (left != null
            && s != null
            && s.at - left.at <= SystemClock.elapsedRealtime()
            && MemoryReview.canCompare(left.at, s.at, left.total, s.total)) {
          edit.putString("before", left.save().toString());
          edit.putString("after", s.save().toString());
        }
      }
      if (!edit.commit()) store.edit().putLong("lastError", window.now).apply();
    } catch (RuntimeException | JSONException unavailable) {
      // Recording a summary must not interfere with the outcome of a cleanup.
    }
  }

  static void read(Context context, boolean refresh, Listener listener) {
    Context app = context.getApplicationContext();
    long ticket = revision;
    WORKER.execute(
        () -> {
          if (ticket != revision) return;
          Sample manual = refresh ? measure(app) : null;
          if (manual != null) record(app, manual, false, null, 0, 0, 0);
          Review review = new Review(System.currentTimeMillis(), ticket);
          try {
            SharedPreferences store = prefs(app);
            review.failed =
                (refresh && manual == null)
                    || review.window.index(store.getLong("lastError", 0)) >= 0;
            for (int i = 0; i < MemoryReview.DAYS; i++) {
              JSONObject data = day(store, review.window.starts[i]);
              review.failed |= data.optBoolean("incomplete");
              JSONArray points = data.optJSONArray("points");
              int visibleLows = 0;
              if (points != null) {
                int first = Math.max(0, points.length() - MemoryReview.SAMPLES_PER_DAY);
                if (first != 0) review.failed = true;
                for (int j = first; j < points.length(); j++) {
                  Sample s = Sample.load(points.optJSONArray(j));
                  if (s != null && review.window.index(s.at) == i) {
                    review.samples.add(s);
                    review.plotted[i]++;
                    review.days[i].observe(s.available, s.low);
                    if (s.low) visibleLows++;
                  } else review.failed = true;
                }
              }
              if (i < review.window.monday) continue;
              long first = data.optLong("first");
              if (review.first == 0 && review.window.index(first) == i) review.first = first;
              int visits = data.optInt("visits"), lows = data.optInt("lows");
              // The chart is capped per day, but the weekly summary includes every sample.
              // Only trust larger totals if they agree with the retained observations.
              if (Math.min(visits, MemoryReview.SAMPLES_PER_DAY) != review.plotted[i]
                  || lows < visibleLows
                  || lows - visibleLows > visits - review.plotted[i]) {
                review.failed = true;
                visits = review.plotted[i];
                lows = visibleLows;
              }
              review.visits += visits;
              review.lows += lows;
              int checks = data.optInt("checks"),
                  deleted = data.optInt("deleted"),
                  trashed = data.optInt("trashed");
              if (checks < 0 || deleted < 0 || trashed < 0) review.failed = true;
              review.checks += Math.max(0, checks);
              review.deleted += Math.max(0, deleted);
              review.trashed += Math.max(0, trashed);
              int restored = data.optInt("restored");
              if (restored < 0) review.failed = true;
              review.restored += Math.max(0, restored);
            }
            Sample a = sample(store, "before"), b = sample(store, "after");
            if (a != null
                && b != null
                && b.at <= review.window.now
                && MemoryReview.canCompare(a.at, b.at, a.total, b.total)) {
              review.left = a;
              review.returned = b;
            }
          } catch (RuntimeException unavailable) {
            review.failed = true;
          }
          MAIN.post(
              () -> {
                if (review.current()) listener.ready(review);
              });
        });
  }
}
