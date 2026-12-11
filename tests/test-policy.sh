#!/usr/bin/env bash
set -euo pipefail
base=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
src="$base/app/src/main/java/dev/pagetrim/app"
# Empty selections and invalid modes must return before issuing a device command.
cat > "$tmp/Root.java" <<'JAVA'
package dev.pagetrim.app;
final class Root {
    static String run(String command, int timeout) { throw new AssertionError("Unexpected Root call"); }
}
JAVA
javac -encoding UTF-8 -d "$tmp" "$src/Diagnostics.java" "$tmp/Root.java" "$src/RamController.java" "$base/tests/DiagnosticsPolicyTest.java"
java -cp "$tmp" dev.pagetrim.app.DiagnosticsPolicyTest
javac -encoding UTF-8 -d "$tmp" "$src/WatchTiming.java" "$base/tests/WatchTimingTest.java"
java -cp "$tmp" dev.pagetrim.app.WatchTimingTest
javac -encoding UTF-8 -d "$tmp" "$src/StorageReviewPolicy.java" "$base/tests/StorageReviewPolicyTest.java"
java -cp "$tmp" dev.pagetrim.app.StorageReviewPolicyTest
javac -encoding UTF-8 -d "$tmp" "$src/StorageBreakdown.java" "$base/tests/StorageBreakdownTest.java"
java -cp "$tmp" dev.pagetrim.app.StorageBreakdownTest
javac -encoding UTF-8 -d "$tmp" "$src/FilePageRange.java" "$src/FileResidency.java" "$base/tests/FileResidencyTest.java"
java -cp "$tmp" dev.pagetrim.app.FileResidencyTest
