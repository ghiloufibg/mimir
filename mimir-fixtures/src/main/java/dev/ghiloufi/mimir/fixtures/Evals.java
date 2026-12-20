package dev.ghiloufi.mimir.fixtures;

/** Fields, overloads, statics, a throwing method and a hanging one, for evaluation tests. */
public final class Evals {

  static int counter = 10;

  int value = 3;
  String label = "lab";
  int[] numbers = {4, 5, 6};
  Evals next;

  int twice(final int n) {
    return n * 2;
  }

  int twice(final long n) {
    return (int) (n * 2) + 1000;
  }

  String greet(final String who) {
    return "hi " + who;
  }

  String describe(final Object o) {
    return "object";
  }

  String describe(final String s) {
    return "string";
  }

  static int sum(final int a, final int b) {
    return a + b;
  }

  static int divide(final int a, final int b) {
    return a / b;
  }

  static void boom() {
    throw new IllegalStateException("kaboom");
  }

  static void hang() {
    try {
      Thread.sleep(60_000);
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public static void main(final String[] args) {
    final Evals e = new Evals();
    e.next = new Evals();
    e.next.value = 8;
    int local = 7;
    long big = 5L;
    final String text = "abc";
    char c = 'z';
    boolean flag = true;
    final double d = 1.5;
    final String nothing = null;
    System.out.println(local + big + text + c + flag + d + nothing + e.value); // BP:eval
  }
}
