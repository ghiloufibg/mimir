package dev.ghiloufi.mimir.core;

public final class MimirTimeoutException extends MimirException {

  public MimirTimeoutException(final String message) {
    super(message);
  }

  public MimirTimeoutException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
