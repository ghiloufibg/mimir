package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.DebuggerEvent.LogPoint;
import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The event loop's own behaviour, with a stub standing in for the expression evaluator. */
class ConditionIT {

  private static final class StubHooks implements BreakpointHooks {
    int checks;

    @Override
    public boolean holds(final ThreadId thread, final String condition) {
      checks++;
      if (condition.equals("boom")) {
        throw new MimirEvaluationException("cannot evaluate boom");
      }
      return condition.equals("true");
    }

    @Override
    public String describe(final ThreadId thread, final String expression) {
      return "logged " + expression;
    }
  }

  private static int body() {
    return FixtureSource.line("Loop", "body");
  }

  @Test
  void a_false_condition_resumes_the_thread_silently_on_every_hit() {
    final StubHooks hooks = new StubHooks();
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target.debugger.setHooks(hooks);
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Loop"), body(), Optional.of("false"), Optional.empty());
      target.debugger.resume();

      assertInstanceOf(DebuggerEvent.BreakpointResolved.class, target.next());
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      assertEquals(5, hooks.checks);
    }
  }

  @Test
  void a_true_condition_stops_each_time() {
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target.debugger.setHooks(new StubHooks());
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Loop"), body(), Optional.of("true"), Optional.empty());
      target.debugger.resume();
      target.next();

      for (int hit = 0; hit < 5; hit++) {
        final Stopped stop = target.nextStop();
        assertEquals(Optional.empty(), stop.note());
        target.debugger.resume();
      }
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
    }
  }

  @Test
  void a_logpoint_publishes_one_event_per_hit_and_never_stops() {
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target.debugger.setHooks(new StubHooks());
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Loop"), body(), Optional.empty(), Optional.of("x"));
      target.debugger.resume();

      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      final long logged =
          target.seen().stream()
              .filter(LogPoint.class::isInstance)
              .map(LogPoint.class::cast)
              .filter(event -> event.text().equals("logged x"))
              .count();
      assertEquals(5, logged);
    }
  }

  @Test
  void a_condition_that_throws_stops_with_a_note() {
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target.debugger.setHooks(new StubHooks());
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Loop"), body(), Optional.of("boom"), Optional.empty());
      target.debugger.resume();
      target.next();

      final Stopped stop = target.nextStop();

      assertTrue(stop.note().orElseThrow().contains("cannot evaluate boom"), stop.toString());
    }
  }

  @Test
  void without_an_evaluator_a_condition_cannot_be_checked_so_the_program_stops_and_says_so() {
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target
          .debugger
          .breakpoints()
          .setLine(
              FixtureSource.className("Loop"), body(), Optional.of("i == 3"), Optional.empty());
      target.debugger.resume();
      target.next();

      final Stopped stop = target.nextStop();

      assertEquals(
          Optional.of("no evaluator is available, so the condition was not checked"), stop.note());
    }
  }

  @Test
  void a_false_condition_does_not_cancel_a_step_in_progress() {
    try (DebugTarget target = DebugTarget.start("Loop")) {
      target.awaitVmStarted();
      target.debugger.setHooks(new StubHooks());
      final String className = FixtureSource.className("Loop");
      target.debugger.breakpoints().setLine(className, body());
      target
          .debugger
          .breakpoints()
          .setLine(className, body(), Optional.of("false"), Optional.empty());
      target.debugger.resume();
      target.next();
      target.next();
      final Stopped first = target.nextStop();

      target.debugger.step(first.thread(), StepDepth.OVER);

      final Stopped stepped = target.nextStop();
      assertEquals(DebuggerEvent.StopReason.BREAKPOINT, stepped.reason());
      assertEquals(Optional.of(1), stepped.breakpointId());
    }
  }

  private static long loggedCount(final DebugTarget target) {
    return target.seen().stream()
        .filter(LogPoint.class::isInstance)
        .filter(event -> ((LogPoint) event).text().equals("logged x"))
        .count();
  }

  @Test
  void a_logpoint_with_a_false_condition_never_logs_and_with_a_true_one_always_does() {
    for (final String condition : new String[] {"false", "true"}) {
      try (DebugTarget target = DebugTarget.start("Loop")) {
        target.awaitVmStarted();
        target.debugger.setHooks(new StubHooks());
        target
            .debugger
            .breakpoints()
            .setLine(
                FixtureSource.className("Loop"), body(), Optional.of(condition), Optional.of("x"));
        target.debugger.resume();

        assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
        assertEquals(condition.equals("true") ? 5 : 0, loggedCount(target), condition);
      }
    }
  }
}
