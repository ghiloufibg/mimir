package dev.ghiloufi.mimir.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ByteValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ShortValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArithmeticTest {

  private static TaggedValue i(final int v) {
    return new IntValue(v);
  }

  @Test
  void int_arithmetic_wraps_like_java() {
    assertEquals(i(Integer.MIN_VALUE), Arithmetic.binary("+", i(Integer.MAX_VALUE), i(1)));
    assertEquals(i(7), Arithmetic.binary("/", i(15), i(2)));
    assertEquals(i(-1), Arithmetic.binary("%", i(-7), i(3)));
  }

  @Test
  void byte_short_and_char_are_promoted_to_int() {
    assertEquals(i(3), Arithmetic.binary("+", new ByteValue((byte) 1), new ShortValue((short) 2)));
    assertEquals(i('a' + 1), Arithmetic.binary("+", new CharValue('a'), i(1)));
  }

  @Test
  void the_wider_operand_decides_the_result_type() {
    assertEquals(new LongValue(5), Arithmetic.binary("+", i(2), new LongValue(3)));
    assertEquals(new FloatValue(3.5f), Arithmetic.binary("+", i(2), new FloatValue(1.5f)));
    assertEquals(
        new DoubleValue(3.5), Arithmetic.binary("+", new FloatValue(1.5f), new DoubleValue(2.0)));
  }

  @Test
  void integer_division_by_zero_is_an_evaluation_error_but_floating_point_is_not() {
    assertThrows(MimirEvaluationException.class, () -> Arithmetic.binary("/", i(1), i(0)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.binary("%", new LongValue(1), i(0)));
    assertEquals(
        new DoubleValue(Double.POSITIVE_INFINITY),
        Arithmetic.binary("/", new DoubleValue(1), new DoubleValue(0)));
  }

  @Test
  void comparisons_produce_booleans_across_numeric_types() {
    assertEquals(new BooleanValue(true), Arithmetic.binary("<", i(1), new DoubleValue(1.5)));
    assertEquals(new BooleanValue(true), Arithmetic.binary("==", new CharValue('a'), i(97)));
    assertEquals(new BooleanValue(false), Arithmetic.binary("!=", new LongValue(2), i(2)));
  }

  @Test
  void booleans_compare_for_equality_only() {
    assertEquals(
        new BooleanValue(true),
        Arithmetic.binary("==", new BooleanValue(true), new BooleanValue(true)));
    assertThrows(
        MimirEvaluationException.class,
        () -> Arithmetic.binary("+", new BooleanValue(true), new BooleanValue(false)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.binary("<", new BooleanValue(true), i(1)));
  }

  @Test
  void unary_operators_follow_the_operand_type() {
    assertEquals(i(-3), Arithmetic.unary("-", i(3)));
    assertEquals(i(-97), Arithmetic.unary("-", new CharValue('a')));
    assertEquals(new LongValue(-4), Arithmetic.unary("-", new LongValue(4)));
    assertEquals(new BooleanValue(false), Arithmetic.unary("!", new BooleanValue(true)));
    assertThrows(MimirEvaluationException.class, () -> Arithmetic.unary("!", i(1)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.unary("-", new BooleanValue(true)));
  }

  @Test
  void widening_assignment_is_allowed() {
    assertEquals(new LongValue(5), Arithmetic.assignTo("J", i(5)));
    assertEquals(new DoubleValue(5), Arithmetic.assignTo("D", i(5)));
    assertEquals(new FloatValue(2), Arithmetic.assignTo("F", new LongValue(2)));
    assertEquals(i('x'), Arithmetic.assignTo("I", new CharValue('x')));
  }

  @Test
  void int_constants_that_fit_may_narrow_to_byte_short_and_char() {
    assertEquals(new ByteValue((byte) 100), Arithmetic.assignTo("B", i(100)));
    assertEquals(new ShortValue((short) 300), Arithmetic.assignTo("S", i(300)));
    assertEquals(new CharValue('A'), Arithmetic.assignTo("C", i(65)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"B", "S", "C"})
  void values_that_do_not_fit_are_rejected(final String signature) {
    assertThrows(MimirEvaluationException.class, () -> Arithmetic.assignTo(signature, i(100_000)));
  }

  @Test
  void lossy_conversions_are_rejected() {
    assertThrows(MimirEvaluationException.class, () -> Arithmetic.assignTo("I", new LongValue(5)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.assignTo("I", new DoubleValue(5)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.assignTo("J", new DoubleValue(5)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.assignTo("F", new DoubleValue(5)));
    assertThrows(MimirEvaluationException.class, () -> Arithmetic.assignTo("Z", i(1)));
    assertThrows(
        MimirEvaluationException.class, () -> Arithmetic.assignTo("I", new BooleanValue(true)));
  }

  @Test
  void conversion_cost_orders_exact_before_widening_and_forbids_narrowing() {
    assertEquals(0, Arithmetic.conversionCost("I", i(1)));
    assertEquals(1, Arithmetic.conversionCost("J", i(1)));
    assertEquals(2, Arithmetic.conversionCost("F", i(1)));
    assertEquals(-1, Arithmetic.conversionCost("S", i(1)));
    assertEquals(-1, Arithmetic.conversionCost("I", new LongValue(1)));
    assertEquals(1, Arithmetic.conversionCost("I", new CharValue('a')));
    assertEquals(-1, Arithmetic.conversionCost("I", new BooleanValue(true)));
    assertEquals(0, Arithmetic.conversionCost("Z", new BooleanValue(true)));
  }

  @Test
  void text_matches_java_string_conversion() {
    assertEquals("a", Arithmetic.text(new CharValue('a')));
    assertEquals("1.5", Arithmetic.text(new DoubleValue(1.5)));
    assertEquals("true", Arithmetic.text(new BooleanValue(true)));
    assertEquals("-3", Arithmetic.text(new ByteValue((byte) -3)));
  }
}
