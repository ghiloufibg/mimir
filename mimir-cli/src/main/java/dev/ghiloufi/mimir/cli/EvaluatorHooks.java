package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.BreakpointHooks;
import dev.ghiloufi.mimir.debug.ValueRenderer;
import dev.ghiloufi.mimir.eval.Evaluator;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;

/** Connects conditional breakpoints and logpoints to the expression evaluator. */
final class EvaluatorHooks implements BreakpointHooks {

  private static final int INNERMOST_FRAME = 0;

  private final Evaluator evaluator;
  private final ValueRenderer renderer;

  EvaluatorHooks(final Evaluator evaluator, final ValueRenderer renderer) {
    this.evaluator = evaluator;
    this.renderer = renderer;
  }

  @Override
  public boolean holds(final ThreadId thread, final String condition) {
    final TaggedValue value =
        evaluator.evaluate(condition, new Evaluator.Context(thread, INNERMOST_FRAME));
    if (value instanceof BooleanValue bool) {
      return bool.value();
    }
    throw new MimirEvaluationException(
        "a condition must be a boolean, got " + renderer.render(value));
  }

  @Override
  public String describe(final ThreadId thread, final String expression) {
    final TaggedValue value =
        evaluator.evaluate(expression, new Evaluator.Context(thread, INNERMOST_FRAME));
    return expression + " = " + renderer.render(value);
  }
}
