#!/usr/bin/env python3
"""Exercise the pure policies shared by the app occupancy and permission views."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
src = root / "everyday/src/main/java/dev/pagetrim/app"
with tempfile.TemporaryDirectory() as output:
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", output, src / "InsightPolicy.java",
                    root / "tests/InsightPolicyTest.java"], check=True)
    subprocess.run(["java", "-cp", output, "dev.pagetrim.app.InsightPolicyTest"], check=True)
