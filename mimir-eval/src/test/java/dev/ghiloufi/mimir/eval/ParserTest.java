package dev.ghiloufi.mimir.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class ParserTest {

  private static Expr.Binary binary(final String source) {
    return assertInstanceOf(Expr.Binary.class, Parser.parse(source));
  }

  @Test
  void literals_of_every_kind_are_parsed() {
    assertEquals(new Expr.IntLiteral(42, 0), Parser.parse("42"));
    assertEquals(new Expr.IntLiteral(255, 0), Parser.parse("0xFF"));
    assertEquals(new Expr.LongLiteral(9_000_000_000L, 0), Parser.parse("9000000000L"));
    assertEquals(new Expr.DoubleLiteral(2.5, 0), Parser.parse("2.5"));
    assertEquals(new Expr.DoubleLiteral(1e3, 0), Parser.parse("1e3"));
    assertEquals(new Expr.FloatLiteral(1.5f, 0), Parser.parse("1.5f"));
    assertEquals(new Expr.CharLiteral('q', 0), Parser.parse("'q'"));
    assertEquals(new Expr.CharLiteral('\n', 0), Parser.parse("'\\n'"));
    assertEquals(new Expr.StringLiteral("a\"b\tc", 0), Parser.parse("\"a\\\"b\\tc\""));
    assertEquals(new Expr.BooleanLiteral(true, 0), Parser.parse("true"));
    assertEquals(new Expr.NullLiteral(0), Parser.parse("null"));
    assertEquals(new Expr.This(0), Parser.parse("this"));
  }

  @Test
  void multiplication_binds_tighter_than_addition() {
    final Expr.Binary sum = binary("1 + 2 * 3");

    assertEquals("+", sum.operator());
    assertEquals("*", assertInstanceOf(Expr.Binary.class, sum.right()).operator());
  }

  @Test
  void binary_operators_are_left_associative() {
    final Expr.Binary outer = binary("10 - 4 - 3");

    assertEquals("-", assertInstanceOf(Expr.Binary.class, outer.left()).operator());
    assertEquals(new Expr.IntLiteral(3, 9), outer.right());
  }

  @Test
  void parentheses_override_precedence() {
    final Expr.Binary product = binary("(1 + 2) * 3");

    assertEquals("*", product.operator());
    assertEquals("+", assertInstanceOf(Expr.Binary.class, product.left()).operator());
  }

  @ParameterizedTest
  @CsvSource({"a || b && c,||", "a == b < c,==", "a && b == c,&&", "a < b + c,<"})
  void precedence_ladder_puts_the_weakest_operator_at_the_root(
      final String source, final String rootOperator) {
    assertEquals(rootOperator, binary(source).operator());
  }

  @Test
  void ternary_is_right_associative() {
    final Expr.Ternary outer =
        assertInstanceOf(Expr.Ternary.class, Parser.parse("a ? b : c ? d : e"));

    assertInstanceOf(Expr.Ternary.class, outer.whenFalse());
  }

  @Test
  void assignment_is_right_associative_and_needs_an_assignable_target() {
    final Expr.Assign outer = assertInstanceOf(Expr.Assign.class, Parser.parse("a = b = 3"));

    assertInstanceOf(Expr.Assign.class, outer.value());
    assertThrows(MimirEvaluationException.class, () -> Parser.parse("1 = 2"));
    assertThrows(MimirEvaluationException.class, () -> Parser.parse("f() = 2"));
  }

  @Test
  void member_access_index_and_calls_chain_left_to_right() {
    final Expr.Call call = assertInstanceOf(Expr.Call.class, Parser.parse("a.b[2].size()"));

    assertEquals("size", call.name());
    final Expr.Index index = assertInstanceOf(Expr.Index.class, call.target());
    assertInstanceOf(Expr.Field.class, index.array());
  }

  @Test
  void calls_take_comma_separated_arguments_and_unqualified_calls_have_no_target() {
    final Expr.Call call = assertInstanceOf(Expr.Call.class, Parser.parse("add(1, x + 2, \"s\")"));

    assertEquals(null, call.target());
    assertEquals(3, call.arguments().size());
    assertEquals(List.of(), assertInstanceOf(Expr.Call.class, Parser.parse("f()")).arguments());
  }

  @Test
  void unary_operators_nest() {
    final Expr.Unary negated = assertInstanceOf(Expr.Unary.class, Parser.parse("-!x"));

    assertEquals("-", negated.operator());
    assertEquals("!", assertInstanceOf(Expr.Unary.class, negated.operand()).operator());
  }

  @Test
  void syntax_errors_point_a_caret_at_the_offending_column() {
    final MimirEvaluationException e =
        assertThrows(MimirEvaluationException.class, () -> Parser.parse("1 + )"));

    assertEquals(
        "unexpected ')' at column 5"
            + System.lineSeparator()
            + "  1 + )"
            + System.lineSeparator()
            + "      ^",
        e.getMessage());
  }

  static Stream<Arguments> malformedInputs() {
    return Stream.of(
        Arguments.of("", "empty expression"),
        Arguments.of("1 +", "unexpected end of expression"),
        Arguments.of("(1 + 2", "expected ')'"),
        Arguments.of("f(1 2)", "expected ',' or ')' in argument list"),
        Arguments.of("a.", "expected a member name after '.'"),
        Arguments.of("a[1", "expected ']'"),
        Arguments.of("a ? b", "expected ':' in conditional expression"),
        Arguments.of("1 2", "unexpected '2'"),
        Arguments.of("\"open", "unterminated string"),
        Arguments.of("'ab'", "character literal must hold exactly one character"),
        Arguments.of("3 # 4", "unexpected character '#'"),
        Arguments.of("99999999999", "integer number too large (add L for a long)"),
        Arguments.of("1e", "malformed number"),
        Arguments.of("'\\q'", "unknown escape \\q"));
  }

  @ParameterizedTest
  @MethodSource("malformedInputs")
  void malformed_input_is_rejected_with_a_specific_message(
      final String source, final String message) {
    final MimirEvaluationException e =
        assertThrows(MimirEvaluationException.class, () -> Parser.parse(source));

    assertTrue(e.getMessage().startsWith(message), e.getMessage());
  }
}
