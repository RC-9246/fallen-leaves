#!/usr/bin/env python3
"""Verify the idle-app filters against the same classes used by the standard Android app."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parent.parent
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
android = sdk / "platforms/android-37.2/android.jar"
shared = root / "app/src/main/java/dev/pagetrim/app"
organizer = root / "everyday/src/main/java/dev/pagetrim/app/OrganizerApps.java"
with tempfile.TemporaryDirectory() as output:
    subprocess.run(["javac", "-encoding", "UTF-8", "-cp", android, "-d", output,
                    shared / "BackgroundEligibility.java", shared / "StorageController.java",
                    shared / "StorageRanking.java", organizer.with_name("AppSearchQuery.java"),
                    organizer, root / "tests/OrganizerUsageTest.java"], check=True)
    subprocess.run(["java", "-cp", os.pathsep.join([output, str(android)]),
                    "dev.pagetrim.app.OrganizerUsageTest"], check=True)
