package dev.pagetrim.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.os.RemoteException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/** Binds a new non-daemon ADB worker only for one confirmed action. */
final class AppShell {
  static final String MEMORY = "shell_memory", END = "shell_background_exit";
  static final int PERMISSION = 7135;

  static IBinder gateway() {
    IBinder gate = Shizuku.getBinder();
    if (gate == null || !gate.pingBinder()) {
      throw new IllegalStateException("Shizuku 未连接。请安装并用 ADB 启动 Shizuku 后重试。");
    }
    if (Shizuku.isPreV11() || Shizuku.getVersion() < 13 || Shizuku.getUid() != 2000) {
      throw new IllegalStateException("此功能需要 Shizuku 13 或更高版本，以 ADB shell 身份启动。");
    }
    return gate;
  }

  private static boolean allowed(IBinder gate) throws RemoteException {
    // Query the live server on every action, including after a grant was revoked.
    return IShizukuService.Stub.asInterface(gate).checkSelfPermission();
  }

  static boolean authorize() throws RemoteException {
    if (allowed(gateway())) return true;
    if (Shizuku.shouldShowRequestPermissionRationale()) {
      throw new IllegalStateException("Shizuku 授权被拒绝，可在 Shizuku 的应用管理中授权。");
    }
    Shizuku.requestPermission(PERMISSION);
    return false;
  }

  static void requireScope(Context c, String scope) {
    if (Build.VERSION.SDK_INT < 26 || !(MEMORY.equals(scope) || END.equals(scope) || AppMeasurements.scope(scope))
        || !AppReview.enabled(c, scope)) throw new IllegalStateException("此 Shizuku 范围未启用。");
  }

  static String run(Context c, AppReview.Target target, String scope) throws Exception {
    return run(c, scope, service -> {
      AppReview.checkTarget(c, target);
      String report = MEMORY.equals(scope) ? service.memory(target.pkg, target.uid)
          : service.requestBackgroundExit(target.pkg, target.uid);
      return target.label + " · " + target.pkg + "\n" + report;
    });
  }

  static String measure(Context c, AppReview.Target target, AppMeasurements.Action action) throws Exception {
    return run(c, action.scope, service -> {
      AppReview.checkMeasurement(c, target, action.scope);
      return service.measure(target.pkg, target.uid, target.version, action.name());
    });
  }

  static String windowFrames(Context c, AppReview.Target target, String processName, long from, long until)
      throws Exception {
    return run(c, AppMeasurements.FRAMES, service -> {
      AppReview.checkMeasurement(c, target, AppMeasurements.FRAMES);
      return service.windowFrames(target.pkg, target.uid, processName, from, until);
    });
  }

  private interface Operation {
    String read(IAppShell service) throws Exception;
  }

  private static String run(Context c, String scope, Operation operation) throws Exception {
    requireScope(c, scope);
    IBinder gate = gateway();
    if (!allowed(gate)) throw new IllegalStateException("Shizuku 未授权。");
    CountDownLatch ready = new CountDownLatch(1);
    AtomicReference<IAppShell> remote = new AtomicReference<>();
    ServiceConnection conn = new ServiceConnection() {
      @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        remote.set(IAppShell.Stub.asInterface(binder));
        ready.countDown();
      }
      @Override public void onServiceDisconnected(ComponentName name) {
        remote.set(null);
        ready.countDown();
      }
    };
    Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(new ComponentName(c, AppShellService.class))
        .daemon(false).processNameSuffix("app_memory").version(3)
        .tag("memory_" + java.util.UUID.randomUUID().toString());
    boolean bound = false;
    try {
      Shizuku.bindUserService(args, conn);
      bound = true;
      if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Shizuku 委托连接超时。");
      IAppShell service = remote.get();
      if (service == null || !service.asBinder().pingBinder())
        throw new IllegalStateException("Shizuku 委托进程未能保持连接。");
      if (gate != gateway() || !allowed(gate)) {
        throw new IllegalStateException("Shizuku 权限或连接已变化，请重新选择。");
      }
      requireScope(c, scope);
      return operation.read(service);
    } catch (RemoteException lost) {
      throw new IllegalStateException("Shizuku 连接中断，本次执行结果未知。");
    } finally {
      if (bound) {
        // Detach our callback before removing the worker. Its delayed death notification must
        // never invalidate the connection used by the next measurement phase.
        try { Shizuku.unbindUserService(args, conn, false); }
        catch (RuntimeException disconnected) { /* The server may have exited. */ }
        try { Shizuku.unbindUserService(args, conn, true); }
        catch (RuntimeException disconnected) { /* A dead server already lost this connection. */ }
      }
    }
  }

  private AppShell() {}
}
