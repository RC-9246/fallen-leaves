package dev.pagetrim.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One local report, tied to the folder the user can still read. */
final class FolderAnalysis {
  static final String FOLDER = "folder",
      CLEAN_URI = "uri",
      ANALYSIS_URI = "analysis_uri",
      REPORT = "analysis_report_1";
  private static long sequence, savedSequence;

  static final class Largest {
    final String path;
    final long bytes;

    Largest(String path, long bytes) {
      this.path = path;
      this.bytes = bytes;
    }
  }

  static final class Report {
    final Uri tree;
    final long at;
    final StorageBreakdown usage;
    final boolean partial;
    final List<Largest> largest = new ArrayList<>();

    Report(Uri tree, long at, StorageBreakdown usage, boolean partial) {
      this.tree = tree;
      this.at = at;
      this.usage = usage;
      this.partial = partial;
    }
  }

  static String folderPath(Uri tree) {
    String id = DocumentsContract.getTreeDocumentId(tree);
    return id.substring(id.indexOf(':') + 1);
  }

  static boolean localTree(Uri tree) {
    return tree != null
        && "content".equals(tree.getScheme())
        && StorageReview.AUTHORITY.equals(tree.getAuthority())
        && DocumentsContract.isTreeUri(tree)
        && StorageReviewPolicy.allowedTree(DocumentsContract.getTreeDocumentId(tree));
  }

  private static String source(SharedPreferences prefs, boolean analysis) {
    String clean = prefs.getString(CLEAN_URI, "");
    return analysis ? prefs.getString(ANALYSIS_URI, clean) : clean;
  }

  static Uri savedTree(Context c, boolean analysis) {
    String raw = source(c.getSharedPreferences(FOLDER, 0), analysis);
    if (raw.isEmpty()) return null;
    Uri uri = Uri.parse(raw);
    if (!localTree(uri)) return null;
    for (UriPermission grant : c.getContentResolver().getPersistedUriPermissions())
      if (uri.equals(grant.getUri()) && grant.isReadPermission()) return uri;
    return null;
  }

  static boolean rememberTree(Context c, Uri tree, int flags, boolean analysis) {
    SharedPreferences prefs = c.getSharedPreferences(FOLDER, 0);
    String key = analysis ? ANALYSIS_URI : CLEAN_URI;
    String before = source(prefs, true), replaced = prefs.getString(key, "");
    String stored = tree.toString();
    try {
      c.getContentResolver().takePersistableUriPermission(tree, flags);
    } catch (SecurityException transientOnly) {
      return false;
    }
    SharedPreferences.Editor editor = prefs.edit().putString(key, stored);
    String after = analysis ? stored : prefs.getString(ANALYSIS_URI, stored);
    if (!before.equals(after)) editor.remove(REPORT);
    editor.apply();
    if (replaced.isEmpty() || replaced.equals(prefs.getString(CLEAN_URI, ""))) return true;
    int toolsGrant = FileFolders.access(c, Uri.parse(replaced));
    if ((toolsGrant & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) return true;
    boolean keepRead = toolsGrant != 0 || replaced.equals(prefs.getString(ANALYSIS_URI, ""));
    for (UriPermission grant : c.getContentResolver().getPersistedUriPermissions()) {
      if (!replaced.equals(grant.getUri().toString())) continue;
      int held =
          (grant.isReadPermission() && !keepRead ? Intent.FLAG_GRANT_READ_URI_PERMISSION : 0)
              | (grant.isWritePermission() ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
      if (held == 0) break;
      try {
        c.getContentResolver().releasePersistableUriPermission(grant.getUri(), held);
      } catch (SecurityException revoked) {
        // The old grant can already have disappeared.
      }
    }
    return true;
  }

  static Report fromScan(Uri tree, long at, StorageBreakdown usage, StorageReview.Scan scan) {
    Report report = new Report(tree, at, usage, scan.traversalLimited || scan.unavailable > 0);
    int start = DocumentsContract.getTreeDocumentId(tree).length() + 1;
    for (int i = 0; i < Math.min(scan.largest.size(), 3); i++) {
      StorageReview.Item file = scan.largest.get(i);
      report.largest.add(new Largest(file.id.substring(start), file.size));
    }
    return report;
  }

  // Requests start and publish on the main thread. A slower scan cannot overwrite a newer one.
  static long nextScan() {
    return ++sequence;
  }

  static void discardPendingReports() {
    savedSequence = nextScan();
  }

  static void save(Context c, Report report, long order) {
    if (order < savedSequence || !report.tree.equals(savedTree(c, true))) return;
    try {
      JSONObject types = new JSONObject();
      for (StorageBreakdown.Type t : StorageBreakdown.Type.values())
        types.put(
            t.name(),
            new JSONArray()
                .put(report.usage.bytes(t))
                .put(report.usage.count(t))
                .put(report.usage.unknown(t)));
      JSONArray largest = new JSONArray();
      for (Largest file : report.largest)
        largest.put(new JSONArray().put(file.path).put(file.bytes));
      String raw =
          new JSONObject()
              .put("tree", report.tree.toString())
              .put("at", report.at)
              .put("partial", report.partial)
              .put("overflow", report.usage.overflow)
              .put("types", types)
              .put("largest", largest)
              .toString();
      c.getSharedPreferences(FOLDER, 0).edit().putString(REPORT, raw).apply();
      savedSequence = order;
    } catch (JSONException invalid) {
      // The live report remains available in this activity.
    }
  }

  static Report cached(Context c, Uri authorized) {
    if (authorized == null) return null;
    String raw = c.getSharedPreferences(FOLDER, 0).getString(REPORT, "");
    if (raw.isEmpty()) return null;
    try {
      JSONObject data = new JSONObject(raw);
      if (!authorized.toString().equals(data.getString("tree"))) return null;
      StorageBreakdown usage = new StorageBreakdown();
      JSONObject types = data.getJSONObject("types");
      for (StorageBreakdown.Type t : StorageBreakdown.Type.values()) {
        JSONArray a = types.getJSONArray(t.name());
        long bytes = a.getLong(0);
        int count = a.getInt(1), unknown = a.getInt(2);
        if (bytes < 0
            || count < 0
            || count > StorageReview.MAX_ENTRIES - usage.files
            || unknown < 0
            || unknown > count
            || (unknown == count && bytes != 0)) return null;
        usage.addTotals(t, bytes, count, unknown);
      }
      usage.overflow |= data.getBoolean("overflow");
      Report report = new Report(authorized, data.getLong("at"), usage, data.getBoolean("partial"));
      JSONArray largest = data.getJSONArray("largest");
      if (report.at <= 0 || largest.length() > Math.min(3, usage.files - usage.unknownSizes))
        return null;
      for (int i = 0; i < largest.length(); i++) {
        JSONArray row = largest.getJSONArray(i);
        String path = row.getString(0);
        long bytes = row.getLong(1);
        if (path.isEmpty() || bytes <= 0 || bytes > usage.knownBytes) return null;
        report.largest.add(new Largest(path, bytes));
      }
      return report;
    } catch (JSONException malformed) {
      return null;
    }
  }

  private FolderAnalysis() {}
}
