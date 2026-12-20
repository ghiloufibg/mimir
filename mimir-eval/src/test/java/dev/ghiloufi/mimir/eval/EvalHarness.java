package dev.ghiloufi.mimir.eval;

import dev.ghiloufi.mimir.debug.DebugTarget;
import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.debug.FixtureSource;
import dev.ghiloufi.mimir.debug.ValueRenderer;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;

/** A fixture stopped at a marker line, with an evaluator bound to one of its frames. */
final class EvalHarness implements AutoCloseable {

  private final DebugTarget target;
  private final Evaluator evaluator;
  private final ValueRenderer renderer;
  private final Stopped stop;

  private EvalHarness(
      final DebugTarget target, final Evaluator.Options options, final Stopped stop) {
    this.target = target;
    this.evaluator = new Evaluator(target.debugger, options);
    this.renderer =
        new ValueRenderer(target.debugger.inspector(), ValueRenderer.Options.defaults());
    this.stop = stop;
  }

  static EvalHarness stopAt(
      final String fixture, final String marker, final Evaluator.Options options) {
    final DebugTarget target = DebugTarget.start(fixture);
    target.awaitVmStarted();
    target
        .debugger
        .breakpoints()
        .setLine(FixtureSource.className(fixture), FixtureSource.line(fixture, marker));
    target.debugger.resume();
    return new EvalHarness(target, options, target.nextStop());
  }

  DebugTarget target() {
    return target;
  }

  Stopped stop() {
    return stop;
  }

  TaggedValue raw(final String source) {
    return raw(source, 0);
  }

  TaggedValue raw(final String source, final int frameIndex) {
    return evaluator.evaluate(source, new Evaluator.Context(stop.thread(), frameIndex));
  }

  String eval(final String source) {
    return eval(source, 0);
  }

  String eval(final String source, final int frameIndex) {
    return renderer.render(raw(source, frameIndex));
  }

  @Override
  public void close() {
    target.close();
  }
}
