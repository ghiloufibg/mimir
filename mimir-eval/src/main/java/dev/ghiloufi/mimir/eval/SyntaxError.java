package dev.ghiloufi.mimir.eval;

import dev.ghiloufi.mimir.core.MimirEvaluationException;

/** A parse failure that points at the offending column of the source text. */
final class SyntaxError {

  private SyntaxError() {}

  static MimirEvaluationException at(final String source, final int column, final String message) {
    final String pointer = " ".repeat(Math.max(0, column)) + "^";
    return new MimirEvaluationException(
        "%s at column %d%n  %s%n  %s".formatted(message, column + 1, source, pointer));
  }
}
