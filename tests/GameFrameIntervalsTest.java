package dev.pagetrim.app;

import java.util.Arrays;
import java.util.List;

public final class GameFrameIntervalsTest {
  private static final String PKG = "dev.leaf.demo";
  private static final long MS = 1_000_000;
  private static void check(boolean condition) {
    if (!condition) throw new AssertionError();
  }
  private static String ring(long... actual) {
    StringBuilder rows = new StringBuilder("8333333");
    for (long stamp : actual) rows.append("\n1\t").append(stamp).append("\t7");
    return rows.toString();
  }

  public static void main(String[] args) {
    if (args.length != 0) {
      if ("fg".equals(args[0])) System.out.print(GameFrames.foregroundCommand(PKG, 0));
      if ("list".equals(args[0])) System.out.print(GameFrames.listCommand(PKG));
      if ("latency".equals(args[0])) System.out.print(GameFrames.latencyCommand(args[1]));
      return;
    }
    String target = "SurfaceView[dev.leaf.demo/.Game](BLAST)#37";
    String old = "SurfaceView - dev.leaf.demo/dev.leaf.demo.Game#0";
    String window = "dev.leaf.demo/.Game#0";
    String repeat = "SurfaceView[dev.leaf.demo/.Other]#55";
    String raw = window + "\n" + old + "\n" + target + "\n" + repeat + "\n" + repeat
        + "\nSurfaceView[dev.leaf.demo.other/.No]#4\nSurfaceView[foo.dev.leaf.demo/.No]"
        + "\nScreenshot of dev.leaf.demo/.Game#0\nSurfaceView[dev.leaf.demo/.Game];sleep 8";
    List<String> names = GameFrameIntervals.layers(raw, PKG);
    check(names.equals(Arrays.asList(target, old, window)));
    String vri = "VRI-dev.leaf.demo/dev.leaf.demo.Game#100";
    String hashed = "1ab2 dev.leaf.demo/dev.leaf.demo.Game#99";
    String surface = "3755534 SurfaceView[dev.leaf.demo/dev.leaf.demo.Game](BLAST)#119";
    String wrapped = "RequestedLayerState{" + surface + " parentId=32}\nRequestedLayerState{" + hashed + " parentId=30 z=1}\n"
        + "RequestedLayerState{" + vri + " parentId=32}\n"
        + "RequestedLayerState{" + target + " parentId=32 relativeParentId=11}\n"
        + "RequestedLayerState{333 ActivityRecordInputSink dev.leaf.demo/.Game#42 parentId=25}";
    check(GameFrameIntervals.layers(wrapped, PKG).equals(Arrays.asList(surface, target, vri, hashed)));

    long t = 1_234_567_890_123_456_000L;
    GameFrameIntervals sample = new GameFrameIntervals();
    sample.add(ring(t-10*MS, t, t+10*MS, t+20*MS, Long.MAX_VALUE, t+30*MS, t+40*MS),
        t, t+1000*MS);
    check(sample.count() == 3);
    sample.add(ring(t+30*MS, t+40*MS, t+50*MS, t+50*MS, 0, t+60*MS), t, t+1000*MS);
    sample.add(ring(t+300*MS, t+310*MS, t+1300*MS), t, t+1000*MS);
    check(sample.count() == 5);
    check(sample.report().contains("100.0 FPS") && sample.report().contains("P99 样本不足"));
    sample.add(ring(t+900*MS, t+910*MS, t+890*MS), t, t+1000*MS);
    sample.add("8333333\n1 333 7\n8333333\n1 444 7", 1, Long.MAX_VALUE);
    sample.add("8333333\nfoo bar baz", 1, Long.MAX_VALUE);
    check(sample.count() == 5);
    GameFrameIntervals blocked = new GameFrameIntervals();
    blocked.add("8333333", 0, Long.MAX_VALUE);
    blocked.add("args[0]:--latency", 0, Long.MAX_VALUE);
    check(blocked.count() == 0 && !blocked.report().contains("FPS"));

    long[] many = new long[101];
    for (int i=0; i<many.length; i++) many[i] = t+i*10*MS;
    sample = new GameFrameIntervals();
    sample.add(ring(many), t, t+2000*MS);
    check(sample.count() == 100 && sample.report().contains("P99 10.0 ms"));
    System.out.println("Game layer matching, ring overlap, clock bounds, gaps, pending fences and frame intervals passed.");
  }
}
