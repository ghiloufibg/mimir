package dev.ghiloufi.mimir.core.id;

public record FieldId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
