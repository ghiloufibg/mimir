package dev.ghiloufi.mimir.dap;

import java.util.ArrayList;
import java.util.List;

/**
 * DAP logpoints are templates such as {@code x is {x + 1}}. The debugger evaluates expressions, so
 * the template becomes a string concatenation: {@code "x is " + (x + 1)}.
 */
final class LogMessages {

  private LogMessages() {}

  static String toExpression(final String template) {
    final List<String> terms = new ArrayList<>();
    final StringBuilder literal = new StringBuilder();
    int i = 0;
    while (i < template.length()) {
      final char c = template.charAt(i);
      final int close = c == '{' ? template.indexOf('}', i + 1) : -1;
      if (close > i + 1) {
        if (!literal.isEmpty()) {
          terms.add(quote(literal.toString()));
          literal.setLength(0);
        }
        terms.add("(" + template.substring(i + 1, close).trim() + ")");
        i = close + 1;
      } else {
        literal.append(c);
        i++;
      }
    }
    if (!literal.isEmpty() || terms.isEmpty()) {
      terms.add(quote(literal.toString()));
    }
    // The first term must be a string, or "1 + 2" would add instead of concatenate.
    if (!terms.get(0).startsWith("\"")) {
      terms.add(0, "\"\"");
    }
    return String.join(" + ", terms);
  }

  private static String quote(final String text) {
    final StringBuilder out = new StringBuilder("\"");
    for (final char c : text.toCharArray()) {
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> out.append(c);
      }
    }
    return out.append('"').toString();
  }
}
