package dev.ghiloufi.mimir.fixtures;

/** Compiled without debug info by tests: only argument slots are known when it throws. */
public final class Crash {

  private Crash() {}

  static void boom(final int code, final String reason) {
    throw new IllegalStateException(reason + code);
  }

  public static void main(final String[] args) {
    boom(7, "failed with ");
  }
}
