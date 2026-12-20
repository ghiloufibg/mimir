package dev.ghiloufi.mimir.core.id;

public record ThreadId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
