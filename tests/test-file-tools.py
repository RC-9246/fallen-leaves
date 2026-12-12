#!/usr/bin/env python3
"""Exercise the real directory filters, survivor rules and content comparison on the host."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parent.parent
sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
android = sdk / "platforms/android-37.2/android.jar"
shared = root / "app/src/main/java/dev/pagetrim/app"
daily = root / "everyday/src/main/java/dev/pagetrim/app"
with tempfile.TemporaryDirectory() as output:
    # Tests never perform device I/O. Treat an accidental mutation as a test failure.
    sinks = Path(output) / "Sinks.java"
    sinks.write_text("""
        package dev.pagetrim.app;
        import android.content.Context;
        class HomeWidget {
          static void refreshInstalled(Context c, boolean storage) { throw new AssertionError(); }
        }
        class MemoryJournal {
          static void files(Context c, int a, int b) { throw new AssertionError(); }
        }
    """, encoding="utf-8")
    subprocess.run([
        "javac", "-encoding", "UTF-8", "-cp", android, "-d", output, sinks,
        *(shared / f"{name}.java" for name in (
            "StorageReview", "StorageReviewPolicy", "ByteSize", "StorageBreakdown", "History", "StorageSpace")),
        *(daily / f"{name}.java" for name in (
            "FolderAnalysis", "FileFolders", "FileIntegrity", "FileToolsPolicy", "FileProtection", "FileInventory")),
        root / "tests/FileToolsTest.java"
    ], check=True)
    subprocess.run(["java", "-cp", os.pathsep.join([output, str(android)]),
                    "dev.pagetrim.app.FileToolsTest"], check=True)
