package dev.ghiloufi.mimir.core;

public final class MimirProtocolException extends MimirException {

  public MimirProtocolException(final String message) {
    super(message);
  }

  public MimirProtocolException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
