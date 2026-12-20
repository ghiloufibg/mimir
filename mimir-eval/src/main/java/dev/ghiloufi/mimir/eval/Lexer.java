package dev.ghiloufi.mimir.eval;

import java.util.ArrayList;
import java.util.List;

final class Lexer {

  private static final List<String> TWO_CHAR_OPERATORS =
      List.of("&&", "||", "==", "!=", "<=", ">=");
  private static final String ONE_CHAR_OPERATORS = "+-*/%<>!()[].,?:=";

  private final String source;
  private int position;

  private Lexer(final String source) {
    this.source = source;
  }

  static List<Token> tokenize(final String source) {
    return new Lexer(source).run();
  }

  private List<Token> run() {
    final List<Token> tokens = new ArrayList<>();
    while (true) {
      skipWhitespace();
      if (position >= source.length()) {
        tokens.add(new Token(Token.Kind.END, "", position));
        return tokens;
      }
      tokens.add(next());
    }
  }

  private Token next() {
    final char c = source.charAt(position);
    if (Character.isDigit(c)) {
      return number();
    }
    if (c == '.'
        && position + 1 < source.length()
        && Character.isDigit(source.charAt(position + 1))) {
      return number();
    }
    if (Character.isJavaIdentifierStart(c)) {
      return identifier();
    }
    if (c == '"') {
      return string();
    }
    if (c == '\'') {
      return character();
    }
    return operator();
  }

  private Token operator() {
    final int start = position;
    if (position + 1 < source.length()
        && TWO_CHAR_OPERATORS.contains(source.substring(position, position + 2))) {
      position += 2;
      return new Token(Token.Kind.OPERATOR, source.substring(start, position), start);
    }
    final char c = source.charAt(position);
    if (ONE_CHAR_OPERATORS.indexOf(c) < 0) {
      throw SyntaxError.at(source, start, "unexpected character '" + c + "'");
    }
    position++;
    return new Token(Token.Kind.OPERATOR, String.valueOf(c), start);
  }

  private Token identifier() {
    final int start = position;
    while (position < source.length() && Character.isJavaIdentifierPart(source.charAt(position))) {
      position++;
    }
    return new Token(Token.Kind.IDENT, source.substring(start, position), start);
  }

  private Token number() {
    final int start = position;
    if (source.startsWith("0x", position) || source.startsWith("0X", position)) {
      position += 2;
      while (position < source.length() && Character.digit(source.charAt(position), 16) >= 0) {
        position++;
      }
      return withIntegerSuffix(start, 16);
    }
    boolean floating = false;
    while (position < source.length() && Character.isDigit(source.charAt(position))) {
      position++;
    }
    if (position < source.length() && source.charAt(position) == '.' && followedByDigitOrEnd()) {
      floating = true;
      position++;
      while (position < source.length() && Character.isDigit(source.charAt(position))) {
        position++;
      }
    }
    if (position < source.length()
        && (source.charAt(position) == 'e' || source.charAt(position) == 'E')) {
      floating = true;
      position++;
      if (position < source.length()
          && (source.charAt(position) == '+' || source.charAt(position) == '-')) {
        position++;
      }
      final int exponentStart = position;
      while (position < source.length() && Character.isDigit(source.charAt(position))) {
        position++;
      }
      if (exponentStart == position) {
        throw SyntaxError.at(source, start, "malformed number");
      }
    }
    if (position < source.length()) {
      final char suffix = source.charAt(position);
      if (suffix == 'f' || suffix == 'F') {
        position++;
        return new Token(Token.Kind.FLOAT, source.substring(start, position - 1), start);
      }
      if (suffix == 'd' || suffix == 'D') {
        position++;
        return new Token(Token.Kind.DOUBLE, source.substring(start, position - 1), start);
      }
    }
    if (floating) {
      return new Token(Token.Kind.DOUBLE, source.substring(start, position), start);
    }
    return withIntegerSuffix(start, 10);
  }

  // "1." is a number followed by a dot only when what follows the dot cannot start a member name
  private boolean followedByDigitOrEnd() {
    return position + 1 >= source.length() || Character.isDigit(source.charAt(position + 1));
  }

  private Token withIntegerSuffix(final int start, final int radix) {
    final String digits = source.substring(radix == 16 ? start + 2 : start, position);
    if (digits.isEmpty()) {
      throw SyntaxError.at(source, start, "malformed number");
    }
    if (position < source.length()
        && (source.charAt(position) == 'L' || source.charAt(position) == 'l')) {
      position++;
      return new Token(Token.Kind.LONG, radix + ":" + digits, start);
    }
    return new Token(Token.Kind.INT, radix + ":" + digits, start);
  }

  private Token string() {
    final int start = position++;
    final StringBuilder text = new StringBuilder();
    while (true) {
      if (position >= source.length()) {
        throw SyntaxError.at(source, start, "unterminated string");
      }
      final char c = source.charAt(position++);
      if (c == '"') {
        return new Token(Token.Kind.STRING, text.toString(), start);
      }
      text.append(c == '\\' ? escape(start) : c);
    }
  }

  private Token character() {
    final int start = position++;
    if (position >= source.length()) {
      throw SyntaxError.at(source, start, "unterminated character literal");
    }
    final char c = source.charAt(position++);
    final char value = c == '\\' ? escape(start) : c;
    if (position >= source.length() || source.charAt(position) != '\'') {
      throw SyntaxError.at(source, start, "character literal must hold exactly one character");
    }
    position++;
    return new Token(Token.Kind.CHAR, String.valueOf(value), start);
  }

  private char escape(final int literalStart) {
    if (position >= source.length()) {
      throw SyntaxError.at(source, literalStart, "unterminated escape");
    }
    final char c = source.charAt(position++);
    return switch (c) {
      case 'n' -> '\n';
      case 't' -> '\t';
      case 'r' -> '\r';
      case 'b' -> '\b';
      case 'f' -> '\f';
      case '0' -> '\0';
      case '\\', '\'', '"' -> c;
      case 'u' -> unicodeEscape(literalStart);
      default -> throw SyntaxError.at(source, position - 2, "unknown escape \\" + c);
    };
  }

  private char unicodeEscape(final int literalStart) {
    if (position + 4 > source.length()) {
      throw SyntaxError.at(source, literalStart, "incomplete unicode escape");
    }
    try {
      final char value = (char) Integer.parseInt(source.substring(position, position + 4), 16);
      position += 4;
      return value;
    } catch (final NumberFormatException e) {
      throw SyntaxError.at(source, position - 2, "malformed unicode escape");
    }
  }

  private void skipWhitespace() {
    while (position < source.length() && Character.isWhitespace(source.charAt(position))) {
      position++;
    }
  }
}
