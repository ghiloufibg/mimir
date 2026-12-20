package dev.ghiloufi.mimir.fixtures;

/** A class that is not loaded until Lazy uses it. */
public final class Late {

  void run() {
    final String message = "late"; // BP:late
    System.out.println(message);
  }
}
