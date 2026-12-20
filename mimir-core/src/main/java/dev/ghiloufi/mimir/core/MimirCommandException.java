package dev.ghiloufi.mimir.core;

public final class MimirCommandException extends MimirException {

  private final int errorCode;

  public MimirCommandException(final int errorCode, final String message) {
    super(message);
    this.errorCode = errorCode;
  }

  public int errorCode() {
    return errorCode;
  }
}
