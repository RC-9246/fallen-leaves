package dev.pagetrim.app;

import java.util.Arrays;

public final class AppMeasurementsTest {
  public static void main(String[] args) {
    String pkg = "org.example.target", owner = " / u0a24 / v7:";
    String state = "          Top: 12.4% (1.0MB-2.0MB-3.0MB/1.0MB-1.0MB-1.0MB/3.0MB-4.0MB-5.0MB over 5)\n";
    StringBuilder data = new StringBuilder("Per-Package Stats:\n");
    for (String suffix : new String[]{" / u0a24 / v6:", " / u1a24 / v7:", owner}) {
      data.append("  * ").append(pkg).append(suffix).append("\n      * Prc ").append(pkg)
          .append(suffix).append("\n").append(state);
    }
    data.append("      * ").append(pkg).append(":worker").append(owner).append("\n")
        .append("         Cached: 50% (1MB-2MB-3MB/1MB-1MB-2MB over 3)\n")
        .append("      * Svc victim:\n").append(state).append("Process summary:\n  * ")
        .append(pkg).append(owner).append("\n").append(state)
        .append("Run time Stats:\n      TOTAL: +2h3m8s6ms\n");
    String report = AppMeasurements.history(data.toString(), pkg, 10024, 7, 3);
    check(report.contains(":worker") && report.contains("RSS 未提供") && report.contains("2h3m8s6ms"));
    check(report.split("5 次采样", -1).length == 2 && report.split("3 次采样", -1).length == 2);
    check(!report.contains("v6") && !report.contains("victim"));
    check(AppMeasurements.history(data.toString(), pkg, 10124, 7, 3).contains("没有可核验"));
    String stat = "34 (name ) with parens) S 4 5 6 7 8 9 65536 10 42 99 101 102 103 104 105 106 107 108 1234567";
    check(Arrays.equals(new long[]{1234567,65536,42}, AppMeasurements.parseCounters(stat,"34")));
    check(AppMeasurements.parseCounters(stat, "340") == null);
    check(AppMeasurements.parseCounters("34 (truncated) S 1 9", "34") == null);
    String totals = " TOTAL PSS:   450   TOTAL RSS: 1000   TOTAL SWAP PSS: 7";
    check(AppMeasurements.field(totals, "TOTAL PSS") == 450 && AppMeasurements.field(totals, "TOTAL SWAP PSS") == 7);
    check(AppMeasurements.field("WaitTime: 809", "TotalTime") < 0);
    System.out.println("Target identity, current-version history, missing fields and proc counters passed");
  }
  private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
