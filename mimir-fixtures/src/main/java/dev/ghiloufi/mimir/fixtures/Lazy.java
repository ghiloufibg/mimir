package dev.ghiloufi.mimir.fixtures;

/** Loads Late only after a delay, so a breakpoint in Late must wait for CLASS_PREPARE. */
public final class Lazy {

  private Lazy() {}

  public static void main(final String[] args) throws InterruptedException {
    Thread.sleep(300);
    new Late().run(); // BP:load
  }
}
