package dev.pagetrim.app;

import android.app.AlertDialog;
import android.content.Context;
import android.os.SystemClock;
import android.widget.Toast;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** One user-started observation. Reads the compositor ring without starting or resetting any global trace. */
final class GameFrames {
  private static final String TITLE = "游戏图层呈现间隔";
  private static final int MAX_LAYERS = 4;
  private static final AtomicBoolean BUSY = new AtomicBoolean();

  static void open(ScopeActivity activity, BooleanSupplier enabled) {
    if (!enabled.getAsBoolean()) return;
    if (!BUSY.compareAndSet(false, true)) {
      Toast.makeText(activity, "游戏图层测量正在进行", Toast.LENGTH_SHORT).show();
      return;
    }
    Context context = activity.getApplicationContext();
    new Thread(() -> {
      try {
        List<AppReview.Target> targets = AppReview.eligibleTargets(context);
        activity.runOnUiThread(() -> {
          if (activity.isFinishing() || activity.isDestroyed() || !enabled.getAsBoolean()) return;
          if (targets.isEmpty()) { message(activity, "没有可选的用户应用。"); return; }
          String[] items = new String[targets.size()];
          for (int i = 0; i < items.length; i++) {
            items[i] = targets.get(i).label + " · " + targets.get(i).pkg;
          }
          new AlertDialog.Builder(activity).setTitle("选择要测量的游戏或应用")
              .setItems(items, (d, i) -> confirm(activity, enabled, targets.get(i)))
              .setNegativeButton("取消", null).show();
        });
      } catch (RuntimeException unavailable) {
        activity.runOnUiThread(() -> message(activity, "无法取得可选应用清单。"));
      } finally {
        BUSY.set(false);
      }
    }, "leaf-game-apps").start();
  }

  private static void confirm(ScopeActivity activity, BooleanSupplier enabled, AppReview.Target target) {
    if (!enabled.getAsBoolean()) return;
    new AlertDialog.Builder(activity).setTitle(TITLE + " · " + target.label)
        .setMessage("点开始后，请在 15 秒内切到目标应用，并连续操作约 5 秒。落叶通过 Root 读取前台目标最多四个图层的实际呈现时间戳，完成后可返回选择图层查看。结果也保存在操作记录。")
        .setNegativeButton("取消", null).setPositiveButton("开始", (dialog, which) -> {
          if (!enabled.getAsBoolean()) return;
          if (!BUSY.compareAndSet(false, true)) {
            Toast.makeText(activity, "请等待上一次测量完成", Toast.LENGTH_SHORT).show();
            return;
          }
          Toast.makeText(activity, "请切到 " + target.label + " 并操作约 5 秒", Toast.LENGTH_LONG).show();
          Context context = activity.getApplicationContext();
          new Thread(() -> {
            try {
              Map<String, GameFrameIntervals> layers = capture(context, target, enabled);
              require(enabled);
              StringBuilder report = new StringBuilder(target.pkg);
              for (Map.Entry<String, GameFrameIntervals> layer : layers.entrySet())
                report.append("\n\n").append(layer.getKey()).append("\n").append(layer.getValue().report());
              History.add(context, TITLE, report.toString());
              activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || !enabled.getAsBoolean()) return;
                String[] names = layers.keySet().toArray(new String[0]);
                new AlertDialog.Builder(activity).setTitle("选择已采样图层 · " + target.label)
                    .setItems(names, (d, i) -> message(activity, names[i] + "\n\n" + layers.get(names[i]).report()
                        + "\n\n只计同一图层中相邻的实际呈现记录。采样中断或环形记录被覆盖的区间不计入。"))
                    .setNegativeButton("完成", null).show();
              });
            } catch (Exception failure) {
              if (enabled.getAsBoolean()) {
                String reason = failure.getMessage() == null ? "系统未提供有效的图层记录。" : failure.getMessage();
                History.add(context, TITLE, target.pkg + "\n" + reason);
                activity.runOnUiThread(() -> message(activity, reason));
              }
            } finally {
              BUSY.set(false);
            }
          }, "leaf-game-frames").start();
        }).show();
  }

  private static void message(ScopeActivity activity, String text) {
    if (!activity.isFinishing() && !activity.isDestroyed())
      new AlertDialog.Builder(activity).setTitle(TITLE).setMessage(text).setPositiveButton("完成", null).show();
  }

  private static void require(BooleanSupplier enabled) throws IOException {
    if (!enabled.getAsBoolean()) throw new IOException("游戏图层测量已关闭。");
  }

  static String foregroundCommand(String pkg, int user) {
    // A second resumed application (e.g. split screen or another user) makes layer attribution ambiguous.
    return "{ dumpsys -t 2 activity activities && echo LEAF_DUMP_DONE; } | awk -v p='" + pkg
        + "/' -v u='u" + user + "' '/(mResumedActivity|topResumedActivity|ResumedActivity)[:=]/ && /ActivityRecord[{]/ "
        + "{for(i=1;i<NF;i++) if($i~/^u[0-9]+$/){if($i==u && index($(i+1),p)==1)seen=1;else other=1;break}} "
        + "$0==\"LEAF_DUMP_DONE\"{ok=1} END{if(!ok)exit 1;print (seen&&!other)?1:0}'";
  }

  static String listCommand(String pkg) {
    return "{ dumpsys -t 2 SurfaceFlinger --list && echo LEAF_DUMP_DONE; } | awk -v p='" + pkg
        + "/' 'index($0,p) && length($0)<=384 {if(++hits<=96)print} "
        + "$0==\"LEAF_DUMP_DONE\"{ok=1} END{if(!ok || hits>96)exit 1}'";
  }

  static String latencyCommand(String layer) {
    // This method receives only layer names accepted by GameFrameIntervals.layers.
    // Quote as one literal argument even if the compositor supplies shell punctuation.
    String literal = "'" + layer.replace("'", "'\\''") + "'";
    return "{ dumpsys -t 2 SurfaceFlinger --latency " + literal + " && echo LEAF_DUMP_DONE; } | "
        + "awk 'NF==1 && $1~/^[0-9]+$/{print $1;next} "
        + "NF==3 && $1~/^-?[0-9]+$/ && $2~/^-?[0-9]+$/ && $3~/^-?[0-9]+$/{print $1,$2,$3} "
        + "$0==\"LEAF_DUMP_DONE\"{ok=1} END{if(!ok)exit 1}'";
  }

  private static Map<String, GameFrameIntervals> capture(Context c, AppReview.Target target, BooleanSupplier enabled)
      throws Exception {
    require(enabled);
    AppReview.checkTarget(c, target);
    if (!target.pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))
      throw new IOException("无法核对应用包名。");
    String foreground = foregroundCommand(target.pkg, target.uid / 100000);
    String list = listCommand(target.pkg);
    long deadline = SystemClock.elapsedRealtime() + 15_000;
    while (true) {
      require(enabled);
      if (SystemClock.elapsedRealtime() >= deadline) throw new IOException("15 秒内未核验到所选应用处于前台。");
      if ("1".equals(Root.run(foreground, 4))) break;
      Thread.sleep(450);
    }
    long startNs = System.nanoTime();
    deadline = SystemClock.elapsedRealtime() + 5000;
    Map<String, GameFrameIntervals> results = new LinkedHashMap<>();
    do {
      require(enabled);
      List<String> names = GameFrameIntervals.layers(Root.run(list, 4), target.pkg);
      Map<String, String> batch = new LinkedHashMap<>();
      int distinct = results.size();
      for (String name : names) {
        if (SystemClock.elapsedRealtime() >= deadline) break;
        if (!results.containsKey(name)) {
          if (distinct >= MAX_LAYERS) continue;
          distinct++;
        }
        require(enabled);
        batch.put(name, Root.run(latencyCommand(name), 4));
      }
      long endNs = Math.min(System.nanoTime(), startNs + 5_000_000_000L);
      require(enabled);
      if (!"1".equals(Root.run(foreground, 4))) break;
      for (Map.Entry<String, String> item : batch.entrySet()) {
        GameFrameIntervals samples = results.get(item.getKey());
        if (samples == null) results.put(item.getKey(), samples = new GameFrameIntervals());
        samples.add(item.getValue(), startNs, endNs);
      }
      Thread.sleep(450);
    } while (SystemClock.elapsedRealtime() < deadline);
    require(enabled);
    AppReview.checkTarget(c, target);
    if (results.isEmpty()) throw new IOException("未取得可归属到前台应用的图层。系统可能隐藏或采用其他格式的图层名称。");
    if (results.values().stream().noneMatch(layer -> layer.count() > 0))
      throw new IOException("已找到目标图层，但没有相邻的有效呈现时间戳。请在游戏持续绘制时重测；部分系统不提供此接口。");
    return results;
  }

  private GameFrames() {}
}
