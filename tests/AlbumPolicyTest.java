package dev.pagetrim.app;

public final class AlbumPolicyTest {
  public static void main(String[] args) {
    for (int sdk : new int[] {24, 32, 33, 34, 37}) {
      for (boolean video : new boolean[] {false, true}) {
        String[] permissions =
            AlbumPolicy.requestedPermissions(sdk, video, "legacy", "image", "video", "selection");
        assert permissions.length == (sdk >= 34 ? 2 : 1);
        assert permissions[0].equals(sdk < 33 ? "legacy" : video ? "video" : "image");
        if (sdk >= 34) assert permissions[1].equals("selection");
        assert (AlbumPolicy.permissionGroup(sdk, video) == AlbumPolicy.permissionGroup(sdk, !video))
            == (sdk < 33);
      }
    }
    System.out.println("PASS permission groups for five APIs and both media types");
    int checked = 0;
    for (int trash = -1; trash < 3; trash++) {
      for (int favorite = -1; favorite < 3; favorite++) {
        for (int pending = -1; pending < 3; pending++) {
          boolean album = AlbumPolicy.visible(false, trash, favorite, pending);
          boolean bin = AlbumPolicy.visible(true, trash, favorite, pending);
          assert !album || !bin;
          assert album == (trash == 0 && favorite == 0 && pending == 0);
          assert bin == (trash == 1 && pending == 0);
          checked++;
        }
      }
    }
    assert !AlbumPolicy.large((100L << 20) - 1);
    assert AlbumPolicy.large(100L << 20);
    assert AlbumPolicy.large(12L << 30);
    assert AlbumPolicy.expiresAt(0) == -1;
    assert AlbumPolicy.expiresAt(-1) == -1;
    assert AlbumPolicy.expiresAt(Long.MAX_VALUE) == -1;
    assert AlbumPolicy.expiresAt(1858636800L) == 1858636800000L;
    System.out.println(
        "Album and trash scope combinations passed: "
            + checked
            + "; size and expiry boundaries passed.");
  }
}
