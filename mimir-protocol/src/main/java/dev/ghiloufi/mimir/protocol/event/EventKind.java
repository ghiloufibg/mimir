package dev.ghiloufi.mimir.protocol.event;

public enum EventKind {
  SINGLE_STEP(1),
  BREAKPOINT(2),
  EXCEPTION(4),
  CLASS_PREPARE(8),
  FIELD_ACCESS(20),
  FIELD_MODIFICATION(21);

  private final int code;

  EventKind(final int code) {
    this.code = code;
  }

  public int code() {
    return code;
  }
}
