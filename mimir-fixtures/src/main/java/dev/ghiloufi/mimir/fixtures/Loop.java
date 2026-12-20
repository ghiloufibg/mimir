package dev.ghiloufi.mimir.fixtures;

/** A loop whose body line is reached five times, for conditional breakpoints and logpoints. */
public final class Loop {

  private Loop() {}

  public static void main(final String[] args) {
    int total = 0;
    for (int i = 0; i < 5; i++) {
      total += i * 2; // BP:body
    }
    System.out.println(total); // BP:after
  }
}
