package dev.pagetrim.app;

import android.os.Binder;
import android.os.Process;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Timer;
import java.util.TimerTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A short-lived Shizuku UserService. Its Binder exposes package-scoped operations. */
public final class AppShellService extends IAppShell.Stub {
  private static final String APP = "dev.pagetrim.app";
  private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
  private static final Pattern TOTALS = Pattern.compile("(?m)^\\s*TOTAL PSS:\\s*(\\d+)\\s+TOTAL RSS:\\s*(\\d+)");
  private static final Pattern OLD_TOTAL = Pattern.compile("(?m)^\\s*TOTAL:\\s*(\\d+)");
  private static final int MAX_PROCESSES = 8;

  private static String run(String... args) {
    return runTimed(5000, args);
  }

  private static String runTimed(int timeoutMs, String... args) {
    java.lang.Process child = null;
    Timer timeout = null;
    try {
      child = new ProcessBuilder(args).redirectErrorStream(true).start();
      java.lang.Process running = child;
      timeout = new Timer(true);
      timeout.schedule(new TimerTask() {
        @Override public void run() { running.destroyForcibly(); }
      }, timeoutMs);
      StringBuilder result = new StringBuilder();
      try (BufferedReader in = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
        char[] buffer = new char[2048];
        for (int n; (n = in.read(buffer)) != -1;) {
          if (result.length() + n > 512 * 1024) throw new IllegalStateException("设备返回的清单过大。");
          result.append(buffer, 0, n);
        }
      }
      if (child.waitFor() != 0) throw new IllegalStateException("系统命令失败或超时。");
      return result.toString().trim();
    } catch (IOException e) {
      throw new IllegalStateException("无法运行系统命令。");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("操作已中断。");
    } finally {
      if (timeout != null) timeout.cancel();
      if (child != null) child.destroyForcibly();
    }
  }

  private static String checkTarget(String pkg, int uid, boolean allowSelf) {
    int caller = Binder.getCallingUid();
    if (Process.myUid() != 2000 || pkg == null || pkg.length() > 255 || !PACKAGE.matcher(pkg).matches()
        || (!allowSelf && APP.equals(pkg)) || "moe.shizuku.privileged.api".equals(pkg)
        || uid < 10000 || uid % 100000 < 10000 || caller / 100000 != uid / 100000) {
      throw new SecurityException("目标或委托身份不符合要求。");
    }
    String user = Integer.toString(uid / 100000);
    String inventory = run("/system/bin/cmd", "package", "list", "packages", "-U", "--user", user);
    int owners = 0;
    boolean callerKnown = false, targetKnown = false;
    for (String line : inventory.split("\n")) {
      if (line.equals("package:" + APP + " uid:" + caller)) callerKnown = true;
      if (line.endsWith(" uid:" + uid)) {
        owners++;
        if (line.equals("package:" + pkg + " uid:" + uid)) targetKnown = true;
      }
    }
    String thirdParty = run("/system/bin/cmd", "package", "list", "packages", "-3", "-e", "-U", "--user", user, pkg);
    if (!callerKnown || owners != 1 || !targetKnown
        || !java.util.Arrays.asList(thirdParty.split("\n")).contains("package:" + pkg + " uid:" + uid)) {
      throw new SecurityException("应用身份已变化或不属于可选用户应用。");
    }
    return user;
  }

  private static Map<String,String> processes(String pkg, int uid) {
    Map<String,String> found = new LinkedHashMap<>();
    for (String line : run("/system/bin/ps", "-A", "-n", "-o", "PID,UID,NAME").split("\n")) {
      String[] fields = line.trim().split("\\s+", 3);
      if (fields.length == 3 && fields[0].matches("[1-9][0-9]{0,8}")
          && fields[1].equals(Integer.toString(uid))
          && (fields[2].equals(pkg) || fields[2].startsWith(pkg + ":"))) found.put(fields[0], fields[2]);
    }
    return found;
  }

  @Override public String memory(String pkg, int uid) {
    checkTarget(pkg, uid, false);
    Map<String,String> measured = new LinkedHashMap<>();
    Map<String,String> before = processes(pkg, uid);
    if (before.isEmpty()) return "未观察到该应用的主进程或包名开头的私有进程。";
    for (Map.Entry<String,String> entry : before.entrySet()) {
      if (measured.size() == MAX_PROCESSES) break;
      String dump = run("/system/bin/dumpsys", "-t", "2", "meminfo", "-s", entry.getKey());
      String reading = "系统未提供所需字段";
      if (dump.contains("** MEMINFO in pid " + entry.getKey() + " [" + entry.getValue() + "] **")) {
        Matcher totals = TOTALS.matcher(dump);
        Matcher legacy = OLD_TOTAL.matcher(dump);
        if (totals.find()) reading = "PSS " + totals.group(1) + " KiB · RSS " + totals.group(2) + " KiB";
        else if (legacy.find()) reading = "PSS " + legacy.group(1) + " KiB";
      }
      measured.put(entry.getKey(), reading);
    }
    Map<String,String> after = processes(pkg, uid);
    StringBuilder report = new StringBuilder("系统内存快照 · 同 UID 的主进程和私有进程");
    for (Map.Entry<String,String> entry : measured.entrySet()) {
      String pid = entry.getKey(), name = before.get(pid);
      report.append("\n").append(name).append(" (").append(pid).append(") · ")
          .append(name.equals(after.get(pid)) ? entry.getValue() : "采样期间进程已变更");
    }
    if (before.size() > MAX_PROCESSES) report.append("\n仅采样前 ").append(MAX_PROCESSES).append(" 个进程。");
    return report.toString();
  }

  @Override public String requestBackgroundExit(String pkg, int uid) {
    String user = checkTarget(pkg, uid, false);
    String output = run("/system/bin/am", "kill", "--user", user, pkg);
    if (!output.isEmpty()) throw new IllegalStateException("系统返回额外信息，无法确认是否接受了请求。");
    return "已向系统提交结束所选应用后台进程的请求。系统没有返回实际退出数量或释放字节数。";
  }

  @Override public String measure(String pkg, int uid, long version, String operation) {
    AppMeasurements.Action action = AppMeasurements.Action.valueOf(operation);
    checkTarget(pkg, uid, action.scope.equals(AppMeasurements.HISTORY));
    try {
      return AppMeasurements.run(args -> runTimed(args[0].equals("/system/bin/am") ? 22000 : 12000, args),
          action, pkg, uid, version);
    } catch (Exception failure) {
      throw new IllegalStateException(failure.getMessage() == null ? "测量未完成。" : failure.getMessage());
    }
  }

  @Override public String windowFrames(String pkg, int uid, String processName, long from, long until) {
    checkTarget(pkg, uid, false);
    if (from < 0 || until < from) throw new IllegalArgumentException("帧统计时间范围无效。");
    try {
      String command = DeviceReview.frameDumpCommand(uid, processName);
      String raw = runTimed(10000, "/system/bin/sh", "-c", command);
      return DeviceReview.frameReport(pkg, raw, from, until);
    } catch (IOException failed) {
      throw new IllegalStateException(failed.getMessage());
    }
  }

  @Override public void destroy() { System.exit(0); }
}
