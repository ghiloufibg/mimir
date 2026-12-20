package dev.ghiloufi.mimir.fixtures;

/** Locals of every kind, for inspection tests. */
public final class Locals {

  private Locals() {}

  static final class Node {
    final String name;
    Node next;

    Node(final String name) {
      this.name = name;
    }
  }

  static class Base {
    protected int baseValue = 7;
  }

  static final class Child extends Base {
    private final String label = "child";
    private final Object nothing = null;
    static int counter = 3;
  }

  public static void main(final String[] args) {
    final int count = 42;
    final long big = 9_000_000_000L;
    final double ratio = 2.5;
    final float small = 1.5f;
    final boolean flag = true;
    final char letter = 'q';
    final byte tiny = (byte) -5;
    final short mid = 300;
    final String text = "hello\nworld";
    final String nothing = null;
    final int[] numbers = {1, 2, 3};
    final String[] words = {"a", null, "c"};
    final int[] bigArray = new int[25];
    final Node first = new Node("first");
    final Node second = new Node("second");
    first.next = second;
    second.next = first;
    final Child child = new Child();
    inspect(count, text, first); // BP:here
    System.out.println(
        big
            + ratio
            + small
            + letter
            + tiny
            + mid
            + numbers.length
            + words.length
            + bigArray.length
            + child.label
            + nothing
            + flag);
  }

  static void inspect(final int number, final String name, final Node node) {
    final int doubled = number * 2;
    System.out.println(doubled + name + node.name); // BP:inspect
  }
}
