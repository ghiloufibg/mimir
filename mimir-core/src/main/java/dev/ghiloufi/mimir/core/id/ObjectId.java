package dev.ghiloufi.mimir.core.id;

public record ObjectId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
