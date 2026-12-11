package dev.pagetrim.app;

import android.app.Activity;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/** Loaded only on Android 13 and newer. */
final class ModernBack {
  static Runnable bind(Activity activity, Runnable action) {
    OnBackInvokedDispatcher dispatcher = activity.getOnBackInvokedDispatcher();
    OnBackInvokedCallback callback = action::run;
    dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
    return () -> dispatcher.unregisterOnBackInvokedCallback(callback);
  }

  private ModernBack() {}
}
