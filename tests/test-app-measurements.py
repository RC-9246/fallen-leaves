#!/usr/bin/env python3
"""Check cross-version procstats parsing, identity, units and fallbacks without a phone."""
import os
from pathlib import Path
import subprocess
import tempfile

repo = Path(__file__).resolve().parents[1]
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
android = sdk / "platforms/android-37.2/android.jar"
src = repo / "app/src/main/java/dev/pagetrim/app"
with tempfile.TemporaryDirectory() as temp:
    subprocess.run(["javac", "-encoding", "UTF-8", "-cp", str(android), "-d", temp,
                    str(src/"AppMeasurements.java"), str(src/"Root.java"),
                    str(repo/"tests/AppMeasurementsTest.java")], check=True)
    subprocess.run(["java", "-cp", temp + os.pathsep + str(android),
                    "dev.pagetrim.app.AppMeasurementsTest"], check=True)
