package dev.pagetrim.app;

import static dev.pagetrim.app.StorageBreakdown.Type.*;

import java.util.Arrays;

public final class StorageBreakdownTest {
  private static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }

  public static void main(String[] args) {
    check(StorageBreakdown.type("frame", "image/heif") == IMAGE, "known MIME without extension");
    check(StorageBreakdown.type("wrong.jpg", "application/pdf") == DOCUMENT, "specific MIME first");
    check(
        StorageBreakdown.type("PACK.APK", "application/octet-stream") == ARCHIVE,
        "generic MIME fallback");
    check(
        StorageBreakdown.type(
                "draft.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
            == DOCUMENT,
        "Office document");
    check(StorageBreakdown.type("a", "Text/Plain; charset=UTF-8") == DOCUMENT, "MIME parameters");
    check(StorageBreakdown.type(".cache", null) == OTHER, "hidden name");
    check(
        StorageBreakdown.type("font.eot", "application/vnd.ms-fontobject") == OTHER,
        "unmapped Microsoft type");
    StorageBreakdown s = new StorageBreakdown();
    s.add("clip.mp4", null, 300);
    s.add("photo.HEIC", null, 200);
    s.add("note.m4a", null, -1);
    s.add("empty.pdf", null, 0);
    check(s.files == 4 && s.knownBytes == 500 && s.unknownSizes == 1, "count each file once");
    check(
        s.count(AUDIO) == 1 && s.unknown(AUDIO) == 1 && s.unknown(DOCUMENT) == 0,
        "unknown vs empty");
    check(
        s.present().equals(Arrays.asList(VIDEO, IMAGE, AUDIO, DOCUMENT)),
        "size order and stable ties");
    StorageBreakdown restored = new StorageBreakdown();
    for (StorageBreakdown.Type type : StorageBreakdown.Type.values())
      restored.addTotals(type, s.bytes(type), s.count(type), s.unknown(type));
    check(
        restored.knownBytes == s.knownBytes
            && restored.unknownSizes == 1
            && restored.present().equals(s.present()),
        "cached totals");
    restored.add("huge.bin", null, Long.MAX_VALUE);
    check(restored.overflow && restored.knownBytes == Long.MAX_VALUE, "saturated total");
    System.out.println(
        "Storage analysis categories, known sizes, unknown sizes, ordering and overflow passed.");
  }
}
