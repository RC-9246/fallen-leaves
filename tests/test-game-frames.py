#!/usr/bin/env python3
"""Exercise the compositor reader with real shell filters and controlled Android service output."""
import os
from pathlib import Path
import subprocess
import tempfile

tests = Path(__file__).resolve().parent
src = tests.parent / "app/src/main/java/dev/pagetrim/app"
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
android = sdk / "platforms/android-37.2/android.jar"

with tempfile.TemporaryDirectory() as directory:
    work = Path(directory)
    stubs = work / "Dependencies.java"
    stubs.write_text("""package dev.pagetrim.app;
import android.content.Context;
import java.util.List;
class Root { static String run(String s, int t) { throw new AssertionError(); } }
class ScopeActivity extends android.app.Activity {}
class History { static void add(Context c, String t, String s) { throw new AssertionError(); } }
class AppReview {
 static class Target {String label,pkg; int uid;}
 static List<Target> eligibleTargets(Context c) { throw new AssertionError(); }
 static void checkTarget(Context c, Target t) { throw new AssertionError(); }
}
""")
    subprocess.run(["javac", "-encoding", "UTF-8", "-cp", android, "-d", work, stubs,
                    src/"GameFrameIntervals.java", src/"GameFrames.java",
                    tests/"GameFrameIntervalsTest.java"], check=True)
    java = ["java", "-cp", os.pathsep.join(map(str, [work, android])), "dev.pagetrim.app.GameFrameIntervalsTest"]
    subprocess.run(java, check=True)
    def command(*args):
        return subprocess.check_output([*java, *args], text=True)
    layer = "SurfaceView[dev.leaf.demo/.Game](BLAST)#37"
    shell = work / "dumpsys"
    shell.write_text("""#!/bin/sh
case "$3:$4" in
 activity:activities) printf '%s\\n' "$ACTIVITY" ;;
 SurfaceFlinger:--list) printf '%s\\n' "$LAYERS" ;;
 SurfaceFlinger:--latency) [ "$#" = 5 ] && [ "$5" = "$LAYER" ] || exit 3; printf '%s\\n' "$RING" ;;
 *) exit 9 ;;
esac
exit "${RC:-0}"
""")
    shell.chmod(0o755)
    env = dict(os.environ, PATH=str(work) + os.pathsep + os.environ["PATH"])
    def invoke(script, **data):
        return subprocess.run(["/bin/sh", "-c", script], env={**env, **data},
                              capture_output=True, text=True)
    foreground = command("fg")
    active = "mResumedActivity: ActivityRecord{abcd u0 dev.leaf.demo/.Game t22}"
    assert invoke(foreground, ACTIVITY=active).stdout.strip() == "1"
    assert invoke(foreground, ACTIVITY=active.replace("u0", "u10")).stdout.strip() == "0"
    assert invoke(foreground, ACTIVITY=active.replace("demo/", "demo.plus/")).stdout.strip() == "0"
    assert invoke(foreground, ACTIVITY=active+"\n"+active.replace("u0", "u10")).stdout.strip() == "0"
    names = command("list")
    assert invoke(names, LAYERS="AnotherWindow#6\n"+layer).stdout.strip() == layer
    assert invoke(names, LAYERS=(layer+"\n")*97).returncode != 0
    assert invoke(names, LAYERS=layer, RC="1").returncode != 0
    ring = command("latency", layer)
    value = "1 1234567890123456789 7"
    output = invoke(ring, LAYER=layer, RING="OEM headers\n8333333\n"+value+"\nfooter")
    assert output.returncode == 0 and output.stdout.strip() == "8333333\n"+value
    assert invoke(ring, LAYER=layer, RING=value, RC="1").returncode != 0
    print("Shell filters honored exact user, package and layer arguments, precision and service failure.")
