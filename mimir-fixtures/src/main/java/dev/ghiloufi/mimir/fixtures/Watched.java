package dev.ghiloufi.mimir.fixtures;

/** An instance field and a static field that main reads and writes, for watchpoint tests. */
public final class Watched {

  int count;
  static int total;

  public static void main(final String[] args) {
    final Watched w = new Watched();
    w.count = 1; // BP:write
    total = w.count + 10; // BP:read
    w.count += 2; // BP:update
    System.out.println(w.count + total); // BP:print
  }
}
