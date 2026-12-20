package dev.ghiloufi.mimir.fixtures;

/** A second thread that reaches its line well after main has stopped, for idle-event tests. */
public final class Async {

  private Async() {}

  public static void main(final String[] args) throws InterruptedException {
    final Thread worker =
        new Thread(
            () -> {
              try {
                Thread.sleep(700);
              } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              System.out.println("worker done"); // BP:worker
            },
            "async-worker");
    worker.start();
    System.out.println("main ready"); // BP:main
    worker.join();
  }
}
