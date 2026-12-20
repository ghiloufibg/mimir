package dev.ghiloufi.mimir.fixtures;

/** Prints one line and exits quickly, for tests that need the target to terminate by itself. */
public final class Quick {

  private Quick() {}

  public static void main(final String[] args) throws InterruptedException {
    System.out.println("quick " + String.join(",", args));
    Thread.sleep(200);
  }
}
