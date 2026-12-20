package dev.ghiloufi.mimir.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Recursive descent, one method per precedence level, lowest binding first: assignment, ternary,
 * ||, &&, equality, relational, additive, multiplicative, unary, postfix.
 */
final class Parser {

  private static final Set<String> RESERVED = Set.of("true", "false", "null", "this");

  private final String source;
  private final List<Token> tokens;
  private int position;

  private Parser(final String source) {
    this.source = source;
    this.tokens = Lexer.tokenize(source);
  }

  static Expr parse(final String source) {
    final Parser parser = new Parser(source);
    if (parser.peek().kind() == Token.Kind.END) {
      throw SyntaxError.at(source, 0, "empty expression");
    }
    final Expr expression = parser.assignment();
    if (parser.peek().kind() != Token.Kind.END) {
      throw SyntaxError.at(
          source, parser.peek().column(), "unexpected '" + parser.peek().display() + "'");
    }
    return expression;
  }

  private Expr assignment() {
    final Expr left = ternary();
    if (peek().isOperator("=")) {
      final Token equals = advance();
      if (!(left instanceof Expr.Name
          || left instanceof Expr.Field
          || left instanceof Expr.Index)) {
        throw SyntaxError.at(source, equals.column(), "cannot assign to this expression");
      }
      return new Expr.Assign(left, assignment(), equals.column());
    }
    return left;
  }

  private Expr ternary() {
    final Expr condition = or();
    if (peek().isOperator("?")) {
      final Token question = advance();
      final Expr whenTrue = assignment();
      expect(":", "expected ':' in conditional expression");
      return new Expr.Ternary(condition, whenTrue, ternary(), question.column());
    }
    return condition;
  }

  private Expr or() {
    Expr left = and();
    while (peek().isOperator("||")) {
      final Token operator = advance();
      left = new Expr.Binary("||", left, and(), operator.column());
    }
    return left;
  }

  private Expr and() {
    Expr left = equality();
    while (peek().isOperator("&&")) {
      final Token operator = advance();
      left = new Expr.Binary("&&", left, equality(), operator.column());
    }
    return left;
  }

  private Expr equality() {
    Expr left = relational();
    while (peek().isOperator("==") || peek().isOperator("!=")) {
      final Token operator = advance();
      left = new Expr.Binary(operator.text(), left, relational(), operator.column());
    }
    return left;
  }

  private Expr relational() {
    Expr left = additive();
    while (peek().isOperator("<")
        || peek().isOperator(">")
        || peek().isOperator("<=")
        || peek().isOperator(">=")) {
      final Token operator = advance();
      left = new Expr.Binary(operator.text(), left, additive(), operator.column());
    }
    return left;
  }

  private Expr additive() {
    Expr left = multiplicative();
    while (peek().isOperator("+") || peek().isOperator("-")) {
      final Token operator = advance();
      left = new Expr.Binary(operator.text(), left, multiplicative(), operator.column());
    }
    return left;
  }

  private Expr multiplicative() {
    Expr left = unary();
    while (peek().isOperator("*") || peek().isOperator("/") || peek().isOperator("%")) {
      final Token operator = advance();
      left = new Expr.Binary(operator.text(), left, unary(), operator.column());
    }
    return left;
  }

  private Expr unary() {
    if (peek().isOperator("-") || peek().isOperator("+") || peek().isOperator("!")) {
      final Token operator = advance();
      return new Expr.Unary(operator.text(), unary(), operator.column());
    }
    return postfix();
  }

  private Expr postfix() {
    Expr expression = primary();
    while (true) {
      if (peek().isOperator(".")) {
        advance();
        final Token member = peek();
        if (member.kind() != Token.Kind.IDENT || RESERVED.contains(member.text())) {
          throw SyntaxError.at(source, member.column(), "expected a member name after '.'");
        }
        advance();
        expression =
            peek().isOperator("(")
                ? new Expr.Call(expression, member.text(), arguments(), member.column())
                : new Expr.Field(expression, member.text(), member.column());
      } else if (peek().isOperator("[")) {
        final Token bracket = advance();
        final Expr index = assignment();
        expect("]", "expected ']'");
        expression = new Expr.Index(expression, index, bracket.column());
      } else {
        return expression;
      }
    }
  }

  private Expr primary() {
    final Token token = advance();
    return switch (token.kind()) {
      case INT -> integer(token);
      case LONG -> longLiteral(token);
      case FLOAT -> new Expr.FloatLiteral(Float.parseFloat(token.text()), token.column());
      case DOUBLE -> new Expr.DoubleLiteral(Double.parseDouble(token.text()), token.column());
      case CHAR -> new Expr.CharLiteral(token.text().charAt(0), token.column());
      case STRING -> new Expr.StringLiteral(token.text(), token.column());
      case IDENT -> identifier(token);
      case OPERATOR -> parenthesized(token);
      case END -> throw SyntaxError.at(source, token.column(), "unexpected end of expression");
    };
  }

  private Expr identifier(final Token token) {
    return switch (token.text()) {
      case "true" -> new Expr.BooleanLiteral(true, token.column());
      case "false" -> new Expr.BooleanLiteral(false, token.column());
      case "null" -> new Expr.NullLiteral(token.column());
      case "this" -> new Expr.This(token.column());
      default ->
          peek().isOperator("(")
              ? new Expr.Call(null, token.text(), arguments(), token.column())
              : new Expr.Name(token.text(), token.column());
    };
  }

  private Expr parenthesized(final Token token) {
    if (!token.isOperator("(")) {
      throw SyntaxError.at(source, token.column(), "unexpected '" + token.display() + "'");
    }
    final Expr inner = assignment();
    expect(")", "expected ')'");
    return inner;
  }

  private List<Expr> arguments() {
    expect("(", "expected '('");
    final List<Expr> arguments = new ArrayList<>();
    if (!peek().isOperator(")")) {
      do {
        arguments.add(assignment());
      } while (peek().isOperator(",") && advance() != null);
    }
    expect(")", "expected ',' or ')' in argument list");
    return arguments;
  }

  private Expr integer(final Token token) {
    final long value = parseInteger(token);
    if (value > Integer.MAX_VALUE) {
      throw SyntaxError.at(source, token.column(), "integer number too large (add L for a long)");
    }
    return new Expr.IntLiteral((int) value, token.column());
  }

  private Expr longLiteral(final Token token) {
    return new Expr.LongLiteral(parseInteger(token), token.column());
  }

  private long parseInteger(final Token token) {
    final int separator = token.text().indexOf(':');
    final int radix = Integer.parseInt(token.text().substring(0, separator));
    try {
      return Long.parseLong(token.text().substring(separator + 1), radix);
    } catch (final NumberFormatException e) {
      throw SyntaxError.at(source, token.column(), "integer number too large");
    }
  }

  private Token peek() {
    return tokens.get(position);
  }

  private Token advance() {
    final Token token = tokens.get(position);
    if (token.kind() != Token.Kind.END) {
      position++;
    }
    return token;
  }

  private void expect(final String operator, final String message) {
    if (!peek().isOperator(operator)) {
      throw SyntaxError.at(source, peek().column(), message);
    }
    advance();
  }
}
