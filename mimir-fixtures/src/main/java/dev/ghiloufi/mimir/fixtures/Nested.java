package dev.ghiloufi.mimir.fixtures;

import java.util.function.IntSupplier;

/** An inner class, an anonymous class and a lambda, all declared in one source file. */
public final class Nested {

  private Nested() {}

  static final class Inner {
    int twice(final int value) {
      return value * 2; // BP:inner
    }
  }

  public static void main(final String[] args) {
    final Inner inner = new Inner();
    final Runnable anonymous =
        new Runnable() {
          @Override
          public void run() {
            System.out.println("anonymous"); // BP:anonymous
          }
        };
    final IntSupplier lambda = () -> 42; // BP:lambda
    anonymous.run(); // BP:use
    System.out.println(lambda.getAsInt() + inner.twice(2));
  }
}
