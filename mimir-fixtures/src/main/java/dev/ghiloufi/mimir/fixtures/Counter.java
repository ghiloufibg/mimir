package dev.ghiloufi.mimir.fixtures;

/** Loops with a local and a sleep, then exits by itself so a leaked process cannot run forever. */
public final class Counter {

  private Counter() {}

  public static void main(final String[] args) throws InterruptedException {
    final Object marker = new Unicode𠀀();
    int count = 0;
    while (count < 300) {
      count++;
      Thread.sleep(100);
    }
    System.out.println(marker.getClass().getSimpleName() + " " + count);
  }
}
