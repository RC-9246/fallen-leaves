package dev.pagetrim.app;

import java.util.Arrays;

public final class PhotoMatchTest {
  public static void main(String[] args) {
    assert PhotoMatch.screen("Screen_Shot-2026.png", false);
    assert PhotoMatch.screen("系统录屏.mp4", true);
    assert !PhotoMatch.screen("2026.jpg", false);
    assert !PhotoMatch.screen("Screenshot.png", true);
    int[] rgb = new int[72];
    Arrays.fill(rgb, 0x303030);
    PhotoMatch.Sample a = new PhotoMatch.Sample(rgb, 1080, 2400);
    Arrays.fill(rgb, 0x353535);
    assert a.matches(new PhotoMatch.Sample(rgb, 1080, 2400));
    assert !a.matches(new PhotoMatch.Sample(rgb, 2400, 1080));
    Arrays.fill(rgb, 0xc3c3c3);
    assert !a.matches(new PhotoMatch.Sample(rgb, 1080, 2400));
    System.out.println("PhotoMatch PASS");
  }
}
