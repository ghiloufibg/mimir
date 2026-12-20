package dev.ghiloufi.mimir.fixtures;

/** Throws one exception that is caught and one that is not. */
public final class Throws {

  private Throws() {}

  static void fail() {
    throw new IllegalStateException("caught one"); // BP:throw
  }

  public static void main(final String[] args) {
    try {
      fail();
    } catch (final IllegalStateException e) {
      System.out.println("caught " + e.getMessage()); // BP:caught
    }
    throw new IllegalArgumentException("uncaught one"); // BP:uncaught
  }
}
