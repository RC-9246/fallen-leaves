package dev.pagetrim.app;

public final class PanelGestureTest {
  public static void main(String[] args) {
    for (int density = 1; density <= 4; density++) {
      int height = 600 * density;
      assert !PanelGesture.dismiss(0, height, 4000 * density, density);
      assert !PanelGesture.dismiss(30 * density, height, 4000 * density, density);
      assert !PanelGesture.dismiss(137 * density, height, 200 * density, density);
      assert PanelGesture.dismiss(150 * density, height, 0, density);
      assert PanelGesture.dismiss(52 * density, height, 950 * density, density);
      assert !PanelGesture.dismiss(350 * density, height, -400 * density, density);
      assert !PanelGesture.dismiss(height, 0, 0, density);
      PanelGesture drag = new PanelGesture();
      drag.begin(0, density, 8 * density);
      drag.move(288 * density);
      drag.move(280 * density);
      assert drag.shouldClose(280 * density, height, 0, density);
      drag.move(192 * density);
      drag.move(198 * density);
      assert !drag.shouldClose(198 * density, height, 0, density);
      drag.move(225 * density);
      assert drag.shouldClose(225 * density, height, 0, density);
      drag.move(170 * density);
      assert !drag.shouldClose(170 * density, height, 0, density);
      drag.begin(120 * density, density, 8 * density);
      drag.move(185 * density);
      assert drag.shouldClose(185 * density, height, 0, density);
    }
    System.out.println(
        "Panel gestures: distance, speed, reversal, pause, jitter, re-pull, re-touch and density"
            + " OK");
  }
}
