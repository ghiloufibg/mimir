package dev.ghiloufi.mimir.core.id;

public record FrameId(long value) {

  public boolean isNull() {
    return value == 0;
  }
}
