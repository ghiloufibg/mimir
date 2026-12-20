package dev.ghiloufi.mimir.core;

public final class MimirStaleHandleException extends MimirException {

  public MimirStaleHandleException(final String message) {
    super(message);
  }

  public MimirStaleHandleException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
