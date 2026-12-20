package dev.ghiloufi.mimir.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.model.FrameMirror;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Expressions that read state or call methods without leaving lasting changes. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EvalReadIT {

  private EvalHarness harness;

  @BeforeAll
  void stop() {
    harness = EvalHarness.stopAt("Evals", "eval", Evaluator.Options.defaults());
  }

  @AfterAll
  void close() {
    harness.close();
  }

  private String eval(final String source) {
    return harness.eval(source);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '~',
      value = {
        "1 + 2 * 3~7",
        "local * 2 + big~19",
        "7 / 2~3",
        "7.0 / 2~3.5",
        "local > 5 && flag~true",
        "local < 5 || !flag~false",
        "flag ? 1 : 2~1",
        "-local~-7",
        "d * 2~3.0",
        "big == 5~true",
        "local % 4~3",
        "(local + 1) * 2~16"
      })
  void arithmetic_and_logic_use_local_values(final String expression, final String expected) {
    assertEquals(expected, eval(expression));
  }

  @Test
  void characters_and_strings_render_like_source_literals() {
    assertEquals("'z'", eval("c"));
    assertEquals("\"abc\"", eval("text"));
    assertEquals("null", eval("nothing"));
    assertEquals("true", eval("nothing == null"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "e.value|3",
        "e.next.value|8",
        "e.label|\"lab\"",
        "e.numbers[1]|5",
        "e.numbers.length|3",
        "e.next.next|null",
        "counter|10",
        "Evals.counter|10",
        "dev.ghiloufi.mimir.fixtures.Evals.counter|10",
        "java.lang.Integer.MAX_VALUE|2147483647",
        "e == e|true",
        "e == e.next|false"
      })
  void fields_arrays_and_statics_are_read_by_name(final String expression, final String expected) {
    assertEquals(expected, eval(expression));
  }

  @Test
  void string_concatenation_builds_a_new_string_in_the_target() {
    assertEquals("\"abc1\"", eval("text + 1"));
    assertEquals("\"x7\"", eval("\"x\" + local"));
    assertEquals("\"abclab\"", eval("text + e.label"));
    assertEquals("\"abcnull\"", eval("text + nothing"));
    assertTrue(eval("text + e").contains("dev.ghiloufi.mimir.fixtures.Evals@"), eval("text + e"));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "e.twice(4)|8",
        "e.twice(local)|14",
        "e.twice(big)|1010",
        "e.greet(\"bob\")|\"hi bob\"",
        "e.describe(\"s\")|\"string\"",
        "e.describe(e)|\"object\"",
        "e.describe(null)|\"string\"",
        "Evals.sum(2, 3)|5",
        "sum(local, 1)|8",
        "text.length()|3",
        "text.equals(\"abc\")|true",
        "text.substring(1)|\"bc\"",
        "Math.max(local, 100)|100",
        "e.twice(e.value) + 1|7"
      })
  void method_calls_pick_the_best_overload_and_run_in_the_target(
      final String expression, final String expected) {
    assertEquals(expected, eval(expression));
  }

  @Test
  void a_call_that_throws_reports_the_exception_class_and_message() {
    final MimirEvaluationException boom =
        assertThrows(MimirEvaluationException.class, () -> eval("boom()"));
    assertEquals("boom() threw java.lang.IllegalStateException: kaboom", boom.getMessage());

    final MimirEvaluationException divide =
        assertThrows(MimirEvaluationException.class, () -> eval("Evals.divide(1, 0)"));
    assertEquals("divide() threw java.lang.ArithmeticException: / by zero", divide.getMessage());
  }

  @Test
  void the_session_and_the_frame_survive_a_call_that_threw() {
    assertThrows(MimirEvaluationException.class, () -> eval("boom()"));

    assertEquals("7", eval("local"));
  }

  @Test
  void frames_read_before_a_call_are_stale_after_it_and_evaluation_refetches_them() {
    final FrameMirror before =
        harness.target().debugger.vm().thread(harness.stop().thread()).frames().get(0);

    assertEquals("8", eval("e.twice(4)"));

    assertTrue(before.isStale());
    assertEquals("7", eval("local"));
    assertFalse(
        harness.target().debugger.vm().thread(harness.stop().thread()).frames().get(0).isStale());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "e.twice()|no method twice taking 0 argument(s)",
        "e.nosuch|no field 'nosuch' in dev.ghiloufi.mimir.fixtures.Evals",
        "nosuch|cannot find symbol 'nosuch'",
        "local.foo|cannot access field 'foo' of a int",
        "e.next.next.value|cannot access field 'value' of null",
        "e.numbers[3]|index 3 is out of bounds for length 3",
        "e.numbers[-1]|index -1 is out of bounds for length 3",
        "local[0]|cannot index a int",
        "e.label[0]|not an array: java.lang.String",
        "e.value[0]|cannot index a int",
        "10 / 0|division by zero",
        "flag + 1|operator + cannot be applied to boolean and int",
        "!local|operator ! needs a boolean, got int",
        "Evals|Evals is a class, not a value",
        "this|there is no 'this' in a static method",
        "e.twice(\"x\")|no overload of twice() accepts the given argument types",
        "Evals.twice(1)|non-static method twice() cannot be called without an object",
        "e.twice(2.5)|no overload of twice() accepts the given argument types"
      })
  void invalid_expressions_fail_with_a_specific_message(
      final String expression, final String messageStart) {
    final MimirEvaluationException e =
        assertThrows(MimirEvaluationException.class, () -> eval(expression));

    assertTrue(e.getMessage().startsWith(messageStart), e.getMessage());
  }

  @Test
  void syntax_errors_carry_a_caret_under_the_column() {
    final MimirEvaluationException e =
        assertThrows(MimirEvaluationException.class, () -> eval("local +* 2"));

    assertTrue(e.getMessage().contains("^"), e.getMessage());
    assertTrue(e.getMessage().contains("local +* 2"), e.getMessage());
  }
}
