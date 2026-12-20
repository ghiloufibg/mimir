package dev.ghiloufi.mimir.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Assignments change the target, so each test gets its own JVM. */
class EvalMutateIT {

  private static EvalHarness start() {
    return EvalHarness.stopAt("Evals", "eval", Evaluator.Options.defaults());
  }

  @Test
  void local_variables_can_be_assigned_with_widening() {
    try (EvalHarness harness = start()) {
      assertEquals("9", harness.eval("local = 9"));
      assertEquals("9", harness.eval("local"));

      assertEquals("9", harness.eval("big = local"));
      assertEquals("9", harness.eval("big"));
      assertEquals("2.0", harness.eval("d = 2"));
      assertEquals("'A'", harness.eval("c = 65"));
      assertEquals("false", harness.eval("flag = !flag"));
    }
  }

  @Test
  void instance_static_and_array_elements_can_be_assigned() {
    try (EvalHarness harness = start()) {
      assertEquals("11", harness.eval("e.value = 11"));
      assertEquals("11", harness.eval("e.value"));
      assertEquals("77", harness.eval("counter = 77"));
      assertEquals("77", harness.eval("Evals.counter"));
      assertEquals("40", harness.eval("e.numbers[0] = 40"));
      assertEquals("40", harness.eval("e.numbers[0]"));
      assertEquals("\"new\"", harness.eval("e.label = \"new\""));
      assertEquals("\"new\"", harness.eval("e.label"));
      assertEquals("null", harness.eval("e.next = null"));
      assertEquals("null", harness.eval("e.next"));
    }
  }

  @Test
  void assignments_chain_right_to_left() {
    try (EvalHarness harness = start()) {
      assertEquals("5", harness.eval("e.value = local = 5"));

      assertEquals("5", harness.eval("local"));
      assertEquals("5", harness.eval("e.value"));
    }
  }

  @Test
  void assigned_values_are_seen_by_methods_running_in_the_target() {
    try (EvalHarness harness = start()) {
      harness.eval("e.value = 20");

      assertEquals("20", harness.eval("e.twice(e.value) - e.value"));
      assertEquals("\"hi new\"", harness.eval("e.greet(e.label = \"new\")"));
    }
  }

  @Test
  void invalid_assignments_are_rejected_before_touching_the_target() {
    try (EvalHarness harness = start()) {
      assertThrows(MimirEvaluationException.class, () -> harness.eval("local = big"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("local = 2.5"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("flag = 1"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("local = e"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("c = 100000"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("nothing = e"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("e.numbers[7] = 1"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("nosuch = 1"));

      final MimirEvaluationException boxing =
          assertThrows(MimirEvaluationException.class, () -> harness.eval("e.next = 3"));
      assertTrue(boxing.getMessage().contains("boxing is not supported"), boxing.getMessage());
      assertEquals("7", harness.eval("local"));
      assertEquals("3", harness.eval("e.value"));
    }
  }

  @Test
  void a_call_that_never_returns_times_out_with_an_honest_message() {
    try (EvalHarness harness =
        EvalHarness.stopAt("Evals", "eval", new Evaluator.Options(Duration.ofMillis(500), true))) {
      final MimirEvaluationException e =
          assertThrows(MimirEvaluationException.class, () -> harness.eval("hang()"));

      assertTrue(e.getMessage().startsWith("hang() did not finish within 500 ms"), e.getMessage());
      assertTrue(e.getMessage().contains("cannot be cancelled"), e.getMessage());
    }
  }

  @Test
  void with_side_effects_off_reads_work_and_calls_and_assignments_are_refused() {
    try (EvalHarness harness =
        EvalHarness.stopAt("Evals", "eval", new Evaluator.Options(Duration.ofSeconds(5), false))) {
      assertEquals("14", harness.eval("local * 2"));
      assertEquals("3", harness.eval("e.value"));

      final MimirEvaluationException call =
          assertThrows(MimirEvaluationException.class, () -> harness.eval("e.twice(1)"));
      assertEquals(
          "calling twice() is not allowed: side effects are turned off", call.getMessage());
      assertThrows(MimirEvaluationException.class, () -> harness.eval("local = 1"));
      assertThrows(MimirEvaluationException.class, () -> harness.eval("text + 1"));
      assertEquals("7", harness.eval("local"));
    }
  }
}
