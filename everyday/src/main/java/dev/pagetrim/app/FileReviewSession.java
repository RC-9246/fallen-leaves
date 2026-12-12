package dev.pagetrim.app;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import android.os.Process;
import android.os.SystemClock;
import dev.pagetrim.app.FileInventory.Filter;
import dev.pagetrim.app.FileInventory.Item;
import dev.pagetrim.app.FileInventory.Mode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * State survives configuration changes. Workers capture this session, never the launching window.
 */
final class FileReviewSession {
  private final Context app;
  private final ExecutorService worker =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t =
                new Thread(
                    () -> {
                      Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                      r.run();
                    },
                    "directory-review");
            return t;
          });
  private final Handler main = new Handler(Looper.getMainLooper());
  private CancellationSignal active;
  private boolean editing, verifyAfterWork;
  private int accessCheck;
  boolean showProgress;
  FileToolsActivity owner;
  final Map<Item, FileIntegrity.Proof> checked = new LinkedHashMap<>();
  FileInventory data;
  Filter filter = new Filter(Mode.BROWSE);
  List<Item> visible = Collections.emptyList();
  private List<Item> base = Collections.emptyList();
  private Set<Item> outside = Collections.emptySet();

  int outsideCount() {
    int count = 0;
    for (Item item : outside) if (checked.containsKey(item)) count++;
    return count;
  }

  private final Runnable searchTask = this::searchNow;
  private CancellationSignal searchRun;
  boolean searchOpen, filtering, openProtection;
  String query = "";
  List<String> months = Collections.emptyList();
  String status = "", report = "";
  int requested;
  long start = -1, goal, current = -1;
  private long lastProgress;

  FileReviewSession(Context context) {
    app = context.getApplicationContext();
  }

  boolean busy() {
    return active != null;
  }

  boolean editing() {
    return editing;
  }

  boolean reached() {
    return FileToolsPolicy.reached(goal, start, current);
  }

  boolean missingCapacity() {
    return goal > 0 && (start < 0 || current < 0);
  }

  // Keep the previous rows painted until the last query has finished. No choices
  // or confirmations are accepted against that snapshot while filtering.
  private void cancelSearch() {
    main.removeCallbacks(searchTask);
    if (searchRun != null) searchRun.cancel();
    searchRun = null;
    filtering = false;
  }

  void search(String text) {
    query = text;
    cancelSearch();
    if (busy() || data == null) return;
    if (text.trim().isEmpty()) {
      outside = Collections.emptySet();
      visible = base;
      draw(true);
      return;
    }
    filtering = true;
    main.postDelayed(searchTask, 75);
  }

  private static List<Item> matches(List<Item> source, String query, CancellationSignal stop) {
    String[] terms = FileToolsPolicy.terms(query);
    if (terms.length == 0) return source;
    List<Item> found = new ArrayList<>();
    for (Item item : source) {
      stop.throwIfCanceled();
      if (FileToolsPolicy.matches(item.searchKey, terms)) found.add(item);
    }
    stop.throwIfCanceled();
    return FileToolsPolicy.indexed(found);
  }

  private void searchNow() {
    CancellationSignal run = new CancellationSignal();
    searchRun = run;
    List<Item> items = base;
    String text = query;
    Set<Item> hidden = new HashSet<>(checked.keySet());
    worker.execute(
        () -> {
          try {
            List<Item> found = matches(items, text, run);
            // Only track the small selection. Do not drop it when the user refines the query.
            if (!hidden.isEmpty())
              for (Item item : found) {
                run.throwIfCanceled();
                hidden.remove(item);
                if (hidden.isEmpty()) break;
              }
            main.post(
                () -> {
                  if (searchRun != run || run.isCanceled() || base != items) return;
                  filtering = false;
                  searchRun = null;
                  visible = found;
                  outside = hidden;
                  draw(true);
                });
          } catch (OperationCanceledException superseded) {
            // The next query or scan owns the UI.
          }
        });
  }

  private boolean eligible(Item item) {
    return data != null
        && !filtering
        && !reached()
        && !missingCapacity()
        && visible.contains(item)
        && filter.includes(item, data.at);
  }

  private void draw(boolean move) {
    if (owner != null) owner.render(move);
  }

  String total() {
    long sum = 0;
    for (Item f : checked.keySet()) sum = FileToolsPolicy.plus(sum, f.size);
    return ByteSize.binary(sum);
  }

  void cancel() {
    if (active == null) return;
    active.cancel();
    status = "正在停止…";
    draw(false);
  }

  void close() {
    cancelSearch();
    if (active != null) active.cancel();
    worker.shutdown();
  }

  private void progress(CancellationSignal run, String message) {
    long now = SystemClock.elapsedRealtime();
    if (now - lastProgress < 190) return;
    lastProgress = now;
    main.post(
        () -> {
          if (active != run || run.isCanceled()) return;
          status = message;
          if (owner != null) owner.updateFooter();
        });
  }

  private void finish(CancellationSignal run, String message, Runnable update, boolean move) {
    main.post(
        () -> {
          if (active != run) return;
          active = null;
          editing = false;
          status = "";
          if (!run.isCanceled()) update.run();
          else if (move) {
            // A cancelled filter must never leave the previous mode's items actionable.
            data = null;
            visible = Collections.emptyList();
          }
          report = run.isCanceled() && message.isEmpty() ? "已停止，可重新检查。" : message;
          if (verifyAfterWork && owner != null && owner.interactive()) onResume();
          draw(move);
        });
  }

  private CancellationSignal begin(boolean exclusive, String text, boolean move) {
    if (active != null) active.cancel();
    CancellationSignal run = new CancellationSignal();
    active = run;
    editing = exclusive;
    status = text;
    report = "";
    showProgress = false;
    draw(move);
    // Avoid a spurious footer/re-layout on quick filter changes and small file checks.
    main.postDelayed(
        () -> {
          if (active != run) return;
          showProgress = true;
          if (owner != null) owner.updateFooter();
        },
        160);
    return run;
  }

  void switchTo(Filter next, long desired) {
    if (editing) return;
    filter = next;
    checked.clear();
    start = current = -1;
    goal = next.mode == Mode.GOAL ? desired : 0;
    boolean check = data == null || next.mode.verifies() && !data.verified;
    load(check, null, 0, false);
  }

  void scan() {
    load(true, null, 0, false);
  }

  void put(Uri tree, int flags) {
    load(true, tree, flags, false);
  }

  void forget(Uri tree) {
    load(true, tree, 0, false);
  }

  void remove() {
    if (checked.isEmpty() || busy() || filtering || outsideCount() != 0) return;
    for (Item item : checked.keySet()) {
      if (!eligible(item)) {
        checked.clear();
        report = "清单或目标已变化，请重新检查。";
        draw(true);
        return;
      }
    }
    load(true, null, 0, true);
  }

  void protect(String id, boolean add) {
    if (!busy()) load(true, null, 0, false, id, add);
  }

  private void load(boolean refresh, Uri tree, int flags, boolean remove) {
    load(refresh, tree, flags, remove, null, false);
  }

  private void load(
      boolean refresh, Uri tree, int flags, boolean remove, String protection, boolean add) {
    if (editing) return;
    cancelSearch();
    String text = query;
    Map<Item, FileIntegrity.Proof> approved = remove ? new LinkedHashMap<>(checked) : null;
    checked.clear();
    Filter spec = filter;
    long target = goal, initial = start;
    outside = Collections.emptySet();
    base = visible = Collections.emptyList();
    months = Collections.emptyList();
    FileInventory source = refresh ? null : data;
    data = source;
    CancellationSignal run =
        begin(
            remove || tree != null || protection != null,
            remove ? "正在复核清单…" : refresh ? "正在检查文件夹…" : "正在筛选…",
            true);
    worker.execute(
        () -> {
          String note = "";
          try {
            if (protection != null) {
              FileProtection.change(app, protection, add, run);
              note = add ? "已加入保护清单。该位置不会参与目录清理。" : "已解除此位置的保护。";
            }
            if (tree != null) {
              if (flags == 0) FileFolders.forget(app, tree);
              else FileFolders.add(app, tree, flags);
            }
            long baseline = initial < 0 && target > 0 ? FileIntegrity.available(app) : initial;
            if (remove)
              note =
                  FileIntegrity.remove(app, approved, target, initial, run, m -> progress(run, m));
            run.throwIfCanceled();
            FileInventory result =
                source != null
                    ? source
                    : FileInventory.scan(app, spec.mode.verifies(), run, m -> progress(run, m));
            List<Item> all = FileToolsPolicy.indexed(result.list(spec, run));
            List<Item> rows = matches(all, text, run);
            List<String> choices = new ArrayList<>();
            if (spec.mode == Mode.CAPTURES || spec.mode == Mode.PACKAGES) {
              List<Item> byMonth = result.list(new Filter(spec.mode), run);
              String prev = null;
              for (Item f : byMonth) {
                if (!f.month.equals(prev)) choices.add(f.month);
                prev = f.month;
              }
            }
            long reading = target > 0 ? FileIntegrity.available(app) : -1;
            finish(
                run,
                note,
                () -> {
                  start = baseline;
                  current = reading;
                  data = result;
                  base = all;
                  visible = rows;
                  months = choices;
                },
                true);
          } catch (OperationCanceledException e) {
            finish(run, note, () -> {}, true);
          } catch (IOException | RuntimeException e) {
            String reason = e instanceof IOException ? e.getMessage() : "无法完成，请复查授权后重试。";
            finish(run, note + reason, () -> {}, true);
          }
        });
  }

  void suggest(FileInventory source, boolean newest) {
    if (source == null
        || data != source
        || filter.mode != Mode.COPIES
        || busy()
        || filtering
        || !checked.isEmpty()
        || searchOpen
        || !query.isEmpty()
        || visible != base) return;
    List<Item> plan = newest ? data.keepNewest : data.keepOldest;
    for (Item item : plan) checked.put(item, item.match);
    draw(false);
    if (owner != null)
      owner.notice(
          checked.isEmpty() ? "没有可预选的副本，请检查授权或逐项选择。" : "已预选 " + checked.size() + " 项，请核对保留位置。");
  }

  void select(Item item) {
    if (busy() || !eligible(item)) return;
    if (checked.remove(item) != null) {
      draw(false);
      return;
    }
    if (!item.writable
        || checked.size() >= FileIntegrity.MAX_CHOICES
        || item.copies != null && FileIntegrity.keeper(item, checked) == null) {
      owner.notice(
          !item.writable
              ? "只读文件或时间不可核实。可从文件夹管理重新授权。"
              : checked.size() >= FileIntegrity.MAX_CHOICES ? "每次最多核对 50 个文件。" : "每组必须保留一份。");
      return;
    }
    if (item.match != null) {
      checked.put(item, item.match);
      draw(false);
      return;
    }
    CancellationSignal run = begin(true, "正在核对文件内容…", false);
    worker.execute(
        () -> {
          try {
            FileIntegrity.Proof proof = FileIntegrity.read(app, item, run);
            finish(run, "", () -> checked.put(item, proof), false);
          } catch (IOException | RuntimeException e) {
            finish(run, "文件已变化或无法读取，请重新检查。", () -> {}, false);
          }
        });
  }

  void pauseAccessCheck() {
    accessCheck++;
    verifyAfterWork = false;
    if (owner != null && data != null) owner.verifyingAccess(true);
  }

  void onResume() {
    int request = ++accessCheck;
    verifyAfterWork = busy();
    if (data == null) {
      owner.verifyingAccess(false);
      return;
    }
    owner.verifyingAccess(true);
    if (verifyAfterWork) return;
    long requestedGoal = goal;
    FileInventory snapshot = data;
    worker.execute(
        () -> {
          boolean permitted = snapshot.currentAccess(app);
          long now = requestedGoal > 0 ? FileIntegrity.available(app) : -1;
          main.post(
              () -> {
                if (owner == null || !owner.interactive() || request != accessCheck) return;
                if (busy() || data != snapshot || goal != requestedGoal) {
                  onResume();
                  return;
                }
                if (!permitted) {
                  scan();
                  owner.verifyingAccess(false);
                  return;
                }
                owner.verifyingAccess(false);
                if (current == now) return;
                current = now;
                if (reached() || missingCapacity()) checked.clear();
                draw(false);
              });
        });
  }
}
