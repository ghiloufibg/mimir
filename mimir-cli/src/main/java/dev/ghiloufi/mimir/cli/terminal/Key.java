package dev.ghiloufi.mimir.cli.terminal;

/** One thing the user did on the keyboard. */
public record Key(Kind kind, int codePoint) {

  public enum Kind {
    CHAR,
    ENTER,
    BACKSPACE,
    DELETE,
    LEFT,
    RIGHT,
    UP,
    DOWN,
    HOME,
    END,
    TAB,
    CTRL_A,
    CTRL_C,
    CTRL_D,
    CTRL_E,
    CTRL_K,
    CTRL_L,
    CTRL_U,
    CTRL_W,
    /** A sequence this editor does not use. It is consumed so it cannot leak into the line. */
    UNKNOWN,
    /** The input ended. */
    EOF
  }

  public static Key of(final Kind kind) {
    return new Key(kind, 0);
  }

  public static Key character(final int codePoint) {
    return new Key(Kind.CHAR, codePoint);
  }
}
