package dev.ghiloufi.mimir.core;

public final class MimirUsageException extends MimirException {

  public MimirUsageException(final String message) {
    super(message);
  }

  public MimirUsageException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
