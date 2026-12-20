package dev.ghiloufi.mimir.core.id;

public record MethodId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
