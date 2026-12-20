package dev.ghiloufi.mimir.fixtures;

import java.util.concurrent.CountDownLatch;

/** One platform and three virtual threads, all parked until main releases them. */
public final class Threads {

  private Threads() {}

  private static void park(final CountDownLatch latch) {
    try {
      latch.await();
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public static void main(final String[] args) throws InterruptedException {
    final CountDownLatch release = new CountDownLatch(1);
    final Thread platform = new Thread(() -> park(release), "worker-platform");
    platform.start();
    for (int i = 0; i < 3; i++) {
      Thread.ofVirtual().name("virtual-" + i).start(() -> park(release));
    }
    Thread.sleep(300);
    System.out.println("ready"); // BP:ready
    release.countDown();
    platform.join();
  }
}
