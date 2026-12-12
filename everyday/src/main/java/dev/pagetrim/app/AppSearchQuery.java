package dev.pagetrim.app;

import java.text.Normalizer;
import java.util.Locale;

/** Build searchable labels on the worker. Deliberately excludes message titles and text. */
final class AppSearchQuery {
  static final int MAX_CHARS = 96;
  private final String[] terms;

  private static String fold(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
  }

  static String index(String... labels) {
    StringBuilder buffer = new StringBuilder();
    for (String label : labels) {
      if (label != null && !label.isEmpty()) buffer.append(label).append('\n');
    }
    return fold(buffer.toString());
  }

  AppSearchQuery(String input) {
    String folded = fold(input).trim();
    terms = folded.isEmpty() ? new String[0] : folded.split("\\s+");
  }

  boolean empty() {
    return terms.length == 0;
  }

  boolean matches(String index) {
    for (String term : terms) if (!index.contains(term)) return false;
    return true;
  }
}
