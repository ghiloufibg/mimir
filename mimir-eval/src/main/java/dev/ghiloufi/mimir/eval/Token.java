package dev.ghiloufi.mimir.eval;

/** One lexical unit. The column is 0-based and points into the source text. */
record Token(Kind kind, String text, int column) {

  enum Kind {
    INT,
    LONG,
    FLOAT,
    DOUBLE,
    CHAR,
    STRING,
    IDENT,
    OPERATOR,
    END
  }

  /** The text as the user typed it, for error messages. Numbers carry a radix prefix internally. */
  String display() {
    return (kind == Kind.INT || kind == Kind.LONG) ? text.substring(text.indexOf(':') + 1) : text;
  }

  boolean isOperator(final String operator) {
    return kind == Kind.OPERATOR && text.equals(operator);
  }

  boolean isIdent(final String word) {
    return kind == Kind.IDENT && text.equals(word);
  }
}
