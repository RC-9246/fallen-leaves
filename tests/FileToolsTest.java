package dev.pagetrim.app;

import static dev.pagetrim.app.FileToolsPolicy.*;

import dev.pagetrim.app.FileInventory.Filter;
import dev.pagetrim.app.FileInventory.Item;
import dev.pagetrim.app.FileInventory.Mode;
import java.io.IOException;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public final class FileToolsTest {
  private static int checks;
  private static final long NOW = 1797000000000L;
  private static final DateFormat DATE = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
  private static final DateFormat MONTH_LABEL = new SimpleDateFormat("yyyy-MM", Locale.ROOT);

  private static void check(boolean ok) {
    checks++;
    if (!ok) throw new AssertionError("File tools assertion " + checks);
  }

  private static BlockReader read(byte[] content) {
    return (dest, count, offset) -> {
      if (offset + count > content.length) throw new IOException("source changed");
      System.arraycopy(content, (int) offset, dest, 0, count);
    };
  }

  private static void rejected(int total, BlockReader source, BlockReader copy) throws Exception {
    try {
      digest(total, source, copy);
      throw new AssertionError("unexpected match");
    } catch (IOException expected) {
      checks++;
    }
  }

  private static Item item(String id, long age) {
    return new Item(
        null,
        id,
        id.substring(id.lastIndexOf('/') + 1),
        "application/octet-stream",
        20 * MIB,
        NOW - age,
        true,
        DATE,
        MONTH_LABEL,
        NOW);
  }

  private static final class Entry {
    static int comparisons;
    final int id;
    Entry(int id) {this.id=id;}
    @Override public boolean equals(Object o) {comparisons++;return this==o;}
    @Override public int hashCode(){return id;}
  }

  private static void largeFolder() {
    ArrayList<Entry> data=new ArrayList<>();
    for(int i=0;i<12000;i++)data.add(new Entry(i));
    Entry.comparisons=0;
    for(int i=1;i<=50;i++)check(data.contains(data.get(data.size()-i)));
    int before=Entry.comparisons;
    java.util.List<Entry> rows=indexed(data);
    Entry.comparisons=0;
    for(int i=1;i<=50;i++)check(rows.contains(data.get(data.size()-i)));
    check(!rows.contains(new Entry(11990)));
    check(rows.size()==data.size() && rows.get(11999)==data.get(11999));
    check(Entry.comparisons<100);
    System.out.println("PASS 12000 entries, 50 checks, equality calls before "+before+", indexed including one stale row "+Entry.comparisons);
  }

  public static void main(String[] args) throws Exception {
    largeFolder();
    String unusual = "home:合成/报告\u202Egnp.exe";
    Item raw = item(unusual, MONTH);
    check(raw.id.equals(unusual) && raw.path().equals("内部存储 / Documents/合成/报告\\u202Egnp.exe"));
    check(display("报告\\u202Egnp.exe").equals("报告\\\\u202Egnp.exe"));
    check(!pathKey(unusual).equals(pathKey(display(unusual))));
    check(display("相册/عرَبِيّ/👩‍💻.png").equals("相册/عرَبِيّ/👩‍💻.png"));
    check(display("a\n保留 b\t").equals("a\\u000A保留 b\\u0009"));
    for(int code : new int[]{0,13,127,133,0x61c,0x200e,0x200f,0x2028,0x2029,0x202a,0x202e,0x2066,0x2069,0xfeff}) {
      String token = Character.toString((char)code);
      check(!display(token).contains(token));
    }
    check(overlaps("primary:DCIM", "primary:dcim/Camera"));
    check(overlaps("primary:Pictures/Foo", "primary:Pictures"));
    check(overlaps("primary:A", "primary:A"));
    check(overlaps("home:FallDemo", "primary:Documents/FallDemo"));
    check(overlaps("home:FallDemo", "primary:Documents"));
    check(!overlaps("home:FallDemo", "primary:DCIM/FallDemo"));
    check(item("home:FallDemo/one.txt", MONTH).primary());
    check(!overlaps("primary:A", "primary:AA"));
    check(!overlaps("primary:A", "AB12:A"));
    check(!overlaps("primary:A/photos", "primary:A/recordings"));

    Set<String> locked = new HashSet<>(Arrays.asList(
        pathKey("home:旅行/原图"), pathKey("primary:私密/备忘录.txt"), pathKey("primary:Café")));
    check(protectedPath(locked, "primary:Documents/旅行/原图/a/b.png"));
    check(protectedPath(locked, "home:旅行/原图"));
    check(!protectedPath(locked, "home:旅行/原图副本/a/b.png"));
    check(!protectedPath(locked, "primary:Documents/旅行"));
    check(!protectedPath(locked, "external:Documents/旅行/原图/a/b.png"));
    check(protectedPath(locked, "primary:私密/备忘录.TXT"));
    check(!protectedPath(locked, "primary:私密/备忘录.txt.tmp"));
    check(protectedPath(locked, "primary:CAFE\u0301/file"));
    check(!protectedPath(locked, "primary:私人/备忘录.txt"));
    String indexed = item("home:相册/小猫/Tour 2026.JPG", MONTH).searchKey;
    check(matches(indexed, terms("toUR")));
    check(matches(indexed, terms("小猫   jpg")));
    check(matches(indexed, terms("TOUR 2026.JPG   相册")));
    check(matches(indexed, terms("documents/相册")));
    check(matches(indexed, terms("内部存储 / Documents/相册/小猫/Tour 2026.JPG")));
    check(matches(indexed, terms("内部存储/Documents/相册")));
    check(matches(indexed, terms("home:相册/小猫")));
    check(matches(indexed, terms("相册\\小猫")));
    check(matches(indexed, terms("")));
    check(matches(indexed, terms("　 ")));
    check(!matches(indexed, terms("小猫 png")));
    check(!matches(indexed, terms(".*")));
    check(!matches(indexed, terms("../")));
    ArrayList<StorageReview.Item> legacy = new ArrayList<>();
    legacy.add(new StorageReview.Item("primary:Documents/旅行/原图/cache/a.tmp", 20, NOW, null, null));
    legacy.add(new StorageReview.Item("home:旅行/原图/cache/b.tmp", 10, NOW, null, null));
    legacy.add(new StorageReview.Item("home:旅行/原图副本/cache/c.tmp", 8, NOW, null, null));
    check(FileProtection.exclude(legacy, locked) == 2 && legacy.size() == 1);
    check(legacy.get(0).id.endsWith("c.tmp"));
    check(FileProtection.exclude(legacy, locked) == 0);

    Item video = item("primary:Movies/Screen_Recordings/a.mp4", MONTH);
    Item screenshot = item("primary:DCIM/截图/一.png", DAY * 95);
    Item archive = item("primary:Files/backup.tar.gz", MONTH);
    Item installer = item("primary:Files/setup.APK", MONTH - 1);
    Item external = item("ext-1:Pictures/Screenshot1.jpg", 0);
    check(video.capture && screenshot.capture && external.capture);
    check(!item("primary:Screenshots/01.zip", MONTH).capture);
    check(!item("primary:Music/recording.mp4", 0).capture);
    check(!item("primary:Pictures/future.png", -DAY).writable);
    check(!item("primary:Pictures/unknown.png", NOW).writable);
    check(archive.oldArchive && !installer.oldArchive);
    check(new Filter(Mode.PACKAGES).includes(archive, NOW));
    check(!new Filter(Mode.PACKAGES).includes(installer, NOW));
    check(!new Filter(Mode.GOAL).includes(external, NOW));
    check(new Filter(Mode.GOAL).includes(video, NOW));
    Filter select = new Filter(Mode.CAPTURES, null, 0, 0, video.month);
    check(select.includes(video, NOW) && !select.includes(screenshot, NOW));
    check(!new Filter(Mode.COPIES).includes(video, NOW));
    check(
        new Filter(Mode.BROWSE, StorageBreakdown.Type.VIDEO, 20 * MIB, 30, null)
            .includes(video, NOW));
    check(!new Filter(Mode.BROWSE, null, 21 * MIB, 30, null).includes(video, NOW));
    check(!new Filter(Mode.BROWSE, null, 0, 31, null).includes(video, NOW));
    check(!new Filter(Mode.BROWSE, StorageBreakdown.Type.IMAGE, 0, 0, null).includes(video, NOW));

    Item a = item("primary:D/a.txt", 0),
        b = item("primary:D/b.txt", 0),
        c = item("primary:D/c.txt", 0);
    a.copies = b.copies = c.copies = Arrays.asList(a, b, c);
    Map<Item, FileIntegrity.Proof> chosen = new HashMap<>();
    check(new Filter(Mode.COPIES).includes(a, NOW));
    check(FileIntegrity.keeper(a, chosen) == b);
    chosen.put(a, null);
    check(FileIntegrity.keeper(b, chosen) == c);
    chosen.put(b, null);
    check(FileIntegrity.keeper(c, chosen) == null);
    chosen.put(c, null);
    check(FileIntegrity.keeper(a, chosen) == null);
    check(FileIntegrity.keeper(b, chosen) == null);

    check(gained(100, 80) == 0 && gained(-1, 99) == -1);
    check(!reached(100, -1, 1000) && !reached(1, 0, -1));
    check(!reached(100, 25, 124) && reached(100, 25, 125));
    check(!reached(0, 0, 1000) && reached(30, 0, 1000));
    check(plus(Long.MAX_VALUE - 2, 3) == Long.MAX_VALUE);

    Random random = new Random(45);
    for (int n : new int[] {1, 127, 131071, 131072, 131073, 393219}) {
      byte[] original = new byte[n];
      random.nextBytes(original);
      byte[] expected = MessageDigest.getInstance("SHA-256").digest(original);
      check(Arrays.equals(expected, digest(n, read(original), null)));
      check(Arrays.equals(expected, digest(n, read(original), read(original))));
      for (int at : new int[] {0, n / 2, n - 1}) {
        byte[] changed = original.clone();
        changed[at] ^= 1;
        rejected(n, read(original), read(changed));
      }
      rejected(n, read(original), read(Arrays.copyOf(original, n - 1)));
      rejected(
          n,
          read(original),
          (buffer, len, off) -> {
            throw new IOException("revoked");
          });
    }
    rejected(0, read(new byte[0]), null);
    System.out.println("File tools checks passed: " + checks);
  }
}
