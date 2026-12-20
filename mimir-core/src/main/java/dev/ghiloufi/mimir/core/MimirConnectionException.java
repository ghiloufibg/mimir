package dev.ghiloufi.mimir.core;

public final class MimirConnectionException extends MimirException {

  public MimirConnectionException(final String message) {
    super(message);
  }

  public MimirConnectionException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
