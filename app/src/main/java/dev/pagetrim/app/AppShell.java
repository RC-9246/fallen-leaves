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
    if (Build.VERSION.SDK_INT < 26 || !(MEMORY.equals(scope) || END.equals(scope))
        || !AppReview.enabled(c, scope)) throw new IllegalStateException("此 Shizuku 范围未启用。");
  }

  static String run(Context c, AppReview.Target target, String scope) throws Exception {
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
        .daemon(false).processNameSuffix("app_memory").version(1);
    boolean bound = false;
    try {
      Shizuku.bindUserService(args, conn);
      bound = true;
      if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Shizuku 委托连接超时。");
      IAppShell service = remote.get();
      if (service == null || gate != gateway() || !allowed(gate)) {
        throw new IllegalStateException("Shizuku 权限或连接已变化，请重新选择。");
      }
      requireScope(c, scope);
      AppReview.checkTarget(c, target);
      String report = MEMORY.equals(scope) ? service.memory(target.pkg, target.uid)
          : service.requestBackgroundExit(target.pkg, target.uid);
      return target.label + " · " + target.pkg + "\n" + report;
    } catch (RemoteException lost) {
      throw new IllegalStateException("Shizuku 连接中断，本次执行结果未知。");
    } finally {
      if (bound) {
        try { Shizuku.unbindUserService(args, conn, true); }
        catch (RuntimeException disconnected) { /* A dead server already lost this connection. */ }
      }
    }
  }

  private AppShell() {}
}
