#!/usr/bin/env python3
"""Exercise journal ordering, snapshot invalidation and CSV write failures without a device."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
sources = root / "everyday/src/main/java/dev/pagetrim/app"
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
android = sdk / "platforms/android-37.2/android.jar"

# The main-thread queue and a blocked destination make the clear/export race deterministic.
fixtures = {
    "JournalTest.java": """
package dev.pagetrim.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

class EverydayMemory {
  static class Reading {
    long total = 8 << 20, available = 2048;
    boolean low;
  }

  static Reading read(Context c) {
    return new Reading();
  }
}

public class JournalTest {
  static void require(boolean cond) {
    if (!cond) throw new AssertionError();
  }

  static void pump() throws Exception {
    Runnable job = Handler.queue.poll(3, TimeUnit.SECONDS);
    require(job != null);
    job.run();
  }

  static MemoryJournal.Review review(long revision) {
    MemoryJournal.Review data = new MemoryJournal.Review(System.currentTimeMillis(), revision);
    data.samples.add(new MemoryJournal.Sample(System.currentTimeMillis(), 1024, 2048, false));
    return data;
  }

  public static void main(String... args) {
    try {
      test();
      System.exit(0);
    } catch (Throwable error) {
      error.printStackTrace();
      System.exit(1);
    }
  }

  static void test() throws Exception {
    Application app = new Application();
    MemoryJournal.install(app);
    Activity a = new Activity();
    MemoryJournal.userLeaving(a);
    app.listener.onActivityPaused(a);
    require(!Handler.delayed.isEmpty());
    app.prefs.values.add("left");
    app.prefs.values.add("before");
    app.prefs.values.add("after");
    app.prefs.values.add("12345");
    List<Boolean> results = new ArrayList<>();
    java.util.function.Consumer<Boolean> cb =
        b -> {
          require(Looper.myLooper() == Looper.getMainLooper());
          results.add(b);
        };
    MemoryJournal.Review old = review(0);
    app.resolver.block = true;
    MemoryJournal.exportCsv(app, new Uri("content"), old, cb);
    require(app.resolver.started.await(3, TimeUnit.SECONDS));
    MemoryJournal.exportCsv(app, new Uri("content"), old, cb);
    MemoryJournal.clearHistory(app, cb);
    require(!old.current() && Handler.delayed.isEmpty());
    app.resolver.release.countDown();
    for (int k = 0; k < 3; k++) pump();
    require(results.equals(Arrays.asList(false, false, true)));
    require(app.prefs.values.isEmpty() && app.resolver.writes == 0 && app.prefs.cleared);
    app.resolver.block = false;
    MemoryJournal.exportCsv(app, new Uri("content"), review(1), cb);
    pump();
    require(results.get(3) && app.resolver.writes == 1);
    MemoryJournal.exportCsv(app, new Uri("file"), review(1), cb);
    pump();
    require(!results.get(4) && app.resolver.writes == 1);
    for (int i = 1; i <= 3; i++) {
      app.resolver.fail = i;
      MemoryJournal.exportCsv(app, new Uri("content"), review(1), cb);
      pump();
      require(!results.get(4 + i) && app.resolver.writes == 1);
    }
    MemoryJournal.setAutomatic(false);
    require(!MemoryJournal.automatic());
    MemoryJournal.userLeaving(a);
    app.listener.onActivityPaused(a);
    require(Handler.delayed.isEmpty());
    MemoryJournal.setAutomatic(true);
    require(MemoryJournal.automatic());
    app.prefs.ok = false;
    Thread thread = new Thread(() -> MemoryJournal.clearHistory(app, cb));
    thread.start();
    thread.join();
    pump();
    pump();
    require(!results.get(8));
    System.out.println(
        "PASS serial memory clear, delayed pause cancellation, main callback, stale/invalid/valid"
            + " export and commit error.");
  }
}
""",
    "Activity.java": """
package android.app;
public class Activity { public boolean isChangingConfigurations(){return false;} }
""",
    "Application.java": """
package android.app;
import android.os.Bundle;
public class Application extends android.content.Context {
 public ActivityLifecycleCallbacks listener;
 public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks f){listener=f;}
 public interface ActivityLifecycleCallbacks {
  void onActivityStarted(Activity a);
  void onActivityStopped(Activity a);
  void onActivityCreated(Activity a, Bundle b);
  void onActivityPaused(Activity a);
  void onActivityResumed(Activity a);
  void onActivitySaveInstanceState(Activity a, Bundle b);
  void onActivityDestroyed(Activity a);
 }
}
""",
    "Context.java": """
package android.content;
import java.io.*;
import java.util.concurrent.*;
public class Context {
 public final SharedPreferences prefs=new SharedPreferences();
 public final Writer resolver=new Writer();
 public static final int MODE_PRIVATE=0;
 public Context getApplicationContext(){return this;}
 public SharedPreferences getSharedPreferences(String s,int i){if(!s.equals("memory_journal"))throw new AssertionError();return prefs;}
 public Writer getContentResolver(){return resolver;}
 public static class Writer {
  public int writes, fail;public volatile boolean block;
  public CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
  public OutputStream openOutputStream(android.net.Uri u,String mode)throws IOException{
   started.countDown();
   if(block)try{release.await(3,TimeUnit.SECONDS);}catch(Exception e){throw new IOException(e);}
   if(fail==1)return null;
   if(fail==2)throw new SecurityException();
   return new ByteArrayOutputStream(){
    public void close()throws IOException{
     if(fail==3)throw new IOException("disk full");
     if(size()>20)writes++;
    }
   };
  }
 }
}
""",
    "Handler.java": """
package android.os;
import java.util.concurrent.*;
public class Handler {
 public static BlockingQueue<Runnable> queue=new LinkedBlockingQueue<>(),delayed=new LinkedBlockingQueue<>();
 public Handler(Looper l){}
 public void post(Runnable r){queue.add(r);}
 public void postDelayed(Runnable r,long delay){delayed.add(r);}
 public void removeCallbacks(Runnable r){delayed.remove(r);}
}
""",
    "Looper.java": """
package android.os;
public class Looper {
 static Looper instance=new Looper();
 static Thread main=Thread.currentThread();
 public static Looper myLooper(){return Thread.currentThread()==main?instance:null;}
 public static Looper getMainLooper(){return instance;}
}
""",
    "SharedPreferences.java": """
package android.content;
import java.util.*;
import android.os.Looper;
public class SharedPreferences {
 public boolean ok=true,cleared;
 public List<String> values=new ArrayList<>();
 public String getString(String k,String def){return def;}
 public long getLong(String k,long def){return def;}
 public Map<String,Object> getAll(){return new HashMap<>();}
 public Editor edit(){return new Editor();}
 public class Editor {
  public Editor clear(){if(Looper.myLooper()==Looper.getMainLooper())throw new AssertionError();values.clear();cleared=true;return this;}
  public Editor putLong(String k,long n){return this;}
  public Editor putString(String k,String s){values.add(k);return this;}
  public Editor remove(String k){values.remove(k);return this;}
  public boolean commit(){return ok;}
  public void apply(){}
 }
}
""",
    "Uri.java": """
package android.net;
public class Uri {
 String scheme;
 public Uri(String scheme){this.scheme=scheme;}
 public String getScheme(){return scheme;}
}
""",
}
with tempfile.TemporaryDirectory() as work:
    out = Path(work)
    for name, source in fixtures.items():
        (out / name).write_text(source, encoding="utf-8")
    subprocess.run(["javac", "-encoding", "UTF-8", "-cp", android, "-d", out,
                    sources / "MemoryReview.java", sources / "MemoryJournal.java",
                    *sorted(out.glob("*.java"))], check=True)
    subprocess.run(["java", "-ea", "-cp", os.pathsep.join([work, str(android)]),
                    "dev.pagetrim.app.JournalTest"], check=True, timeout=15)
