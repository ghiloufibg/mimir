package dev.ghiloufi.mimir.core.id;

public record ReferenceTypeId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
