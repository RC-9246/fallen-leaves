package dev.pagetrim.app;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

/** Optional CSV capture of samples already taken on the foreground memory page. */
final class MemoryTrace {
  static final long WINDOW_MS = 120_000L, INTERVAL_MS = 1_000L;
  private static final int LIMIT = (int) (WINDOW_MS / INTERVAL_MS) + 1;
  private static final String HEADER = "elapsed_realtime_ms,segment,segment_start,interval_since_previous_ms,"
      + "ram_total_bytes,ram_available_bytes,file_cache_estimate_bytes,reclaimable_slab_bytes,"
      + "swap_total_logical_bytes,swap_used_logical_bytes,memory_psi_some_avg10_percent\n";
  private static final class Row {
    final long time;
    final String csv;
    Row(long time, String csv) { this.time = time; this.csv = csv; }
  }
  private final ArrayDeque<Row> rows = new ArrayDeque<>();
  boolean recording;
  private int segment;
  private String nextSegment = "";
  private long lastTime = -1;

  void setRecording(boolean enabled, long now) {
    if (recording == enabled) return;
    expire(now);
    recording = enabled;
    if (enabled) {
      rows.clear();
      segment = 0;
      lastTime = -1;
      nextSegment = "start";
    }
  }

  void interrupt() {
    if (recording && nextSegment.isEmpty()) nextSegment = "resume";
  }

  void mark() {
    if (recording) nextSegment = "mark";
  }

  private void expire(long now) {
    while (!rows.isEmpty() && now - rows.getFirst().time > WINDOW_MS) rows.removeFirst();
  }

  void record(long now, MemStats sample) {
    if (!recording) return;
    expire(now);
    long since = now - lastTime;
    if (lastTime >= 0 && since < INTERVAL_MS) return;
    if (lastTime >= 0 && since > 3 * INTERVAL_MS && nextSegment.isEmpty()) nextSegment = "gap";
    if (!nextSegment.isEmpty()) segment++;
    StringBuilder row = new StringBuilder(128);
    row.append(now).append(',').append(segment).append(',').append(nextSegment).append(',');
    if (lastTime >= 0) row.append(since);
    append(row, sample.total); append(row, sample.available);
    append(row, sample.cached); append(row, sample.reclaimable);
    append(row, sample.swapTotal); append(row, sample.usedSwap());
    row.append(',');
    if (sample.psiSome >= 0) row.append(sample.psiSome);
    row.append('\n');
    if (rows.size() == LIMIT) rows.removeFirst();
    rows.addLast(new Row(now, row.toString()));
    nextSegment = "";
    lastTime = now;
  }

  private static void append(StringBuilder row, long value) {
    row.append(',');
    if (value >= 0) row.append(value);
  }

  int count(long now) {
    if (recording) expire(now);
    return rows.size();
  }

  String snapshot(long now) {
    if (count(now) == 0) return null;
    StringBuilder csv = new StringBuilder(HEADER);
    for (Row row : rows) csv.append(row.csv);
    return csv.toString();
  }

  static void write(ContentResolver resolver, Uri uri, String csv) throws IOException {
    if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
      throw new IOException("文件提供方未返回可写文档。");
    }
    try (OutputStream stream = resolver.openOutputStream(uri, "wt")) {
      if (stream == null) throw new IOException("无法打开所选文档。");
      stream.write(csv.getBytes(StandardCharsets.UTF_8));
    }
  }
}
