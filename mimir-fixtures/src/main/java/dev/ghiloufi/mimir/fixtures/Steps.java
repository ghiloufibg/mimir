package dev.ghiloufi.mimir.fixtures;

/** Straight-line code with calls, for breakpoint and step tests. Markers name lines for tests. */
public final class Steps {

  private Steps() {}

  public static void main(final String[] args) {
    int total = 0; // BP:start
    total = add(total, 1); // BP:call
    // BP:comment-only line, the next line has the code
    total = add(total, 2); // BP:second
    System.out.println(total); // BP:print
  }

  static int add(final int a, final int b) {
    final int sum = a + b; // BP:inadd
    return sum; // BP:return
  }
}
