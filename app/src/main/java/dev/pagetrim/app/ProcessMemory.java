package dev.pagetrim.app;

import android.os.Build;
import java.io.IOException;

final class ProcessMemory {
  static void purge() throws IOException {
    if (Build.VERSION.SDK_INT < 28) throw new IOException("本机 Android 版本未提供 M_PURGE 接口。");
    try {
      System.loadLibrary("fallenallocator");
      int accepted = purgeAllocator();
      if (accepted <= 0) throw new IOException("分配器未接受归还空闲页请求。");
    } catch (UnsatisfiedLinkError error) {
      throw new IOException("原生分配器接口无法加载。", error);
    }
  }

  private static native int purgeAllocator();

  private ProcessMemory() {}
}
