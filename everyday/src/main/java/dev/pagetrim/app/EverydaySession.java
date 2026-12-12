package dev.pagetrim.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One explicitly requested cleanup per process, including while its screen is recreated. */
final class EverydaySession {
  interface Listener {
    void changed();
  }

  private static EverydaySession instance;

  static EverydaySession get(Context c) {
    if (instance == null) instance = new EverydaySession(c.getApplicationContext());
    return instance;
  }

  private final Context app;
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final Handler main = new Handler(Looper.getMainLooper());
  final List<EverydayMemory.Result> history = new ArrayList<>();
  EverydayMemory.Reading reading;
  Listener listener;
  boolean busy, unavailable;
  private boolean refreshing, loaded;
  String notice = "";
  long completed;
  private long lastRequest = -1000;

  private EverydaySession(Context app) {
    this.app = app;
  }

  private void update() {
    if (listener != null) listener.changed();
  }

  void refresh() {
    if (refreshing || busy) return;
    refreshing = true;
    boolean needsHistory = !loaded;
    worker.execute(
        () -> {
          EverydayMemory.Reading now = null;
          try {
            now = EverydayMemory.read(app);
          } catch (RuntimeException error) {
            // The live home readout will switch to an unavailable state.
          }
          List<EverydayMemory.Result> saved = needsHistory ? EverydayMemory.history(app) : null;
          EverydayMemory.Reading result = now;
          main.post(
              () -> {
                refreshing = false;
                reading = result;
                if (saved != null) {
                  history.clear();
                  history.addAll(saved);
                  loaded = true;
                }
                unavailable = result == null;
                update();
              });
        });
  }

  // Queue behind both the first history load and any cleanup that is finishing.
  void clearResults(java.util.function.Consumer<Boolean> done) {
    worker.execute(
        () -> {
          boolean cleared;
          try {
            cleared = EverydayMemory.prefs(app).edit().remove("history").commit();
          } catch (RuntimeException unavailable) {
            cleared = false;
          }
          boolean saved = cleared;
          main.post(
              () -> {
                history.clear();
                loaded = saved;
                notice = "";
                update();
                done.accept(saved);
              });
        });
  }

  void clean(boolean own, Set<String> chosen) {
    long now = SystemClock.uptimeMillis();
    if (busy || (!own && chosen.isEmpty()) || now - lastRequest < 850) return;
    lastRequest = now;
    Set<String> skip = EverydayMemory.skipping(app, chosen);
    long revision = EverydayMemory.prefs(app).getLong("skip_revision", 0);
    Set<String> targets = new HashSet<>(chosen);
    targets.removeAll(skip);
    busy = true;
    notice = "";
    update();
    worker.execute(
        () -> {
          EverydayMemory.Result result = null;
          String message = "";
          try {
            result = EverydayMemory.clean(app, own, targets);
            result.intentional = skip.size();
            if (own || result.requested > 0) MemoryJournal.cleaned(app);
            if (!EverydayMemory.remember(app, result)) message = "本次结果未能保存。";
          } catch (Exception unavailable) {
            message = result == null ? "这次未能完成整理，可以再试一次。" : "本次结果未能保存。";
          }
          EverydayMemory.Result done = result;
          String feedback = message;
          main.post(
              () -> {
                busy = false;
                notice = feedback;
                if (done != null) {
                  // A new skip selection made during this operation belongs to the next one.
                  if (!skip.isEmpty() && EverydayMemory.prefs(app).getLong("skip_revision", 0) == revision)
                    EverydayMemory.prefs(app).edit().remove("skip_once").apply();
                  history.add(0, done);
                  if (history.size() > EverydayMemory.HISTORY_LIMIT)
                    history.remove(history.size() - 1);
                  completed++;
                  HomeWidget.refreshInstalled(app, false);
                }
                update();
                refresh();
              });
        });
  }
}
