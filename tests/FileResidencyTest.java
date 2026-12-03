package dev.pagetrim.app;

import java.io.IOException;
import java.util.Arrays;

public final class FileResidencyTest {
  public static void main(String[] args) throws Exception {
    FilePageRange range = FilePageRange.fromKiB("1", "32");
    long[] fields = new long[16];
    Arrays.fill(fields, -1);
    fields[0] = 0;
    fields[1] = 8195;
    fields[2] = 4096;
    fields[8] = 1;
    fields[9] = 0;
    fields[10] = 1;
    String text = FileResidency.render("file", 8195, range, true, fields);
    if (!text.contains("8 KiB 起 · 1 / 1") || !text.contains("未提供 cachestat"))
      throw new AssertionError(text);
    fields[3] = 2;
    for (int i = 4; i < 8; i++) fields[i] = 0;
    if (!FileResidency.render("file", 8195, range, true, fields).contains("驻留 2，脏页 0"))
      throw new AssertionError();
    int[] indices = {0, 1, 2, 3, 4, 8, 10, 11};
    long[] corrupt = {4096, 0, 15000, -1, -2, 2, -1, 0};
    for (int i = 0; i < indices.length; i++) {
      long[] invalid = fields.clone();
      invalid[indices[i]] = corrupt[i];
      try {
        FileResidency.render("file", 8195, range, true, invalid);
        throw new AssertionError("Accepted corrupt field " + indices[i]);
      } catch (IOException expected) {}
    }
    System.out.println("File residency receipts: partial EOF, missing and valid cachestat, corrupted fields passed.");
  }
}
