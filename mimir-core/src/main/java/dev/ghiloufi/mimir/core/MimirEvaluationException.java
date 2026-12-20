package dev.ghiloufi.mimir.core;

public final class MimirEvaluationException extends MimirException {

  public MimirEvaluationException(final String message) {
    super(message);
  }

  public MimirEvaluationException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
