package dev.ghiloufi.mimir.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import org.junit.jupiter.api.Test;

class EvalFrameIT {

  @Test
  void each_frame_has_its_own_scope() {
    try (EvalHarness harness =
        EvalHarness.stopAt("Locals", "inspect", Evaluator.Options.defaults())) {
      assertEquals("84", harness.eval("number * 2", 0));
      assertEquals("\"hello\\nworld\"", harness.eval("name", 0));
      assertEquals("43", harness.eval("count + 1", 1));
      assertEquals("'q'", harness.eval("letter", 1));
      assertEquals("\"first\"", harness.eval("first.name", 1));
      assertEquals("\"first\"", harness.eval("node.name", 0));

      final MimirEvaluationException outOfScope =
          assertThrows(MimirEvaluationException.class, () -> harness.eval("count", 0));
      assertEquals("cannot find symbol 'count'", outOfScope.getMessage());
    }
  }

  @Test
  void a_frame_beyond_the_stack_is_reported() {
    try (EvalHarness harness =
        EvalHarness.stopAt("Locals", "inspect", Evaluator.Options.defaults())) {
      final MimirEvaluationException e =
          assertThrows(MimirEvaluationException.class, () -> harness.eval("number", 9));

      assertEquals("no frame #9", e.getMessage());
    }
  }

  @Test
  void a_thread_that_is_running_cannot_be_evaluated_on() {
    try (EvalHarness harness =
        EvalHarness.stopAt("Locals", "inspect", Evaluator.Options.defaults())) {
      harness.target().debugger.resume();

      assertThrows(RuntimeException.class, () -> harness.eval("number", 0));
    }
  }
}
