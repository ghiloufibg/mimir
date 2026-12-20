package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.debug.Breakpoints.Info;
import dev.ghiloufi.mimir.debug.Breakpoints.State;
import dev.ghiloufi.mimir.debug.DebuggerEvent.StopReason;
import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BreakpointIT {

  private static String describe(final DebugTarget target, final Stopped stop) {
    return target.debugger.describer().describe(stop.location()).toString();
  }

  private static int lineOf(final DebugTarget target, final Stopped stop) {
    return target.debugger.describer().lineOf(stop.location()).orElseThrow();
  }

  @Test
  void breakpoint_in_a_class_that_loads_later_is_deferred_then_resolved_and_hit() {
    try (DebugTarget target = DebugTarget.start("Lazy")) {
      target.awaitVmStarted();
      final int line = FixtureSource.line("Late", "late");

      final Info info =
          target.debugger.breakpoints().setLine(FixtureSource.className("Late"), line);
      assertInstanceOf(State.Pending.class, info.state());
      target.debugger.resume();

      final DebuggerEvent resolved = target.next();
      final DebuggerEvent.BreakpointResolved resolvedEvent =
          assertInstanceOf(DebuggerEvent.BreakpointResolved.class, resolved);
      final State.Resolved state =
          assertInstanceOf(State.Resolved.class, resolvedEvent.breakpoint().state());
      assertEquals(line, state.line());
      assertTrue(!state.snapped());

      final Stopped stop = target.nextStop();
      assertEquals(StopReason.BREAKPOINT, stop.reason());
      assertEquals(Optional.of(info.id()), stop.breakpointId());
      assertEquals(
          "dev.ghiloufi.mimir.fixtures.Late.run(Late.java:" + line + ")", describe(target, stop));
    }
  }

  @Test
  void line_without_code_snaps_to_the_next_line_with_code_and_says_so() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      final int comment = FixtureSource.line("Steps", "comment");
      final int second = FixtureSource.line("Steps", "second");

      target.debugger.breakpoints().setLine(FixtureSource.className("Steps"), comment);
      target.debugger.resume();

      final DebuggerEvent.BreakpointResolved resolved =
          assertInstanceOf(DebuggerEvent.BreakpointResolved.class, target.next());
      final State.Resolved state =
          assertInstanceOf(State.Resolved.class, resolved.breakpoint().state());
      assertTrue(state.snapped());
      assertEquals(second, state.line());
      assertEquals(second, lineOf(target, target.nextStop()));
    }
  }

  @Test
  void line_beyond_the_end_of_the_class_fails_and_the_program_still_runs_to_completion() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      target.debugger.breakpoints().setLine(FixtureSource.className("Steps"), 9999);
      target.debugger.resume();

      final DebuggerEvent.BreakpointResolved resolved =
          assertInstanceOf(DebuggerEvent.BreakpointResolved.class, target.next());
      final State.Failed failed =
          assertInstanceOf(State.Failed.class, resolved.breakpoint().state());
      assertTrue(failed.reason().startsWith("no code at or after line 9999"), failed.reason());
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      assertTrue(target.output().contains("3"), target.output());
    }
  }

  @Test
  void class_compiled_without_debug_info_fails_with_a_readable_reason(@TempDir final Path dir)
      throws IOException {
    final Path source = dir.resolve("NoDebug.java");
    Files.writeString(
        source,
        """
        public class NoDebug {
          public static void main(String[] args) {
            int x = 1;
            System.out.println(x);
          }
        }
        """);
    final int status =
        ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-g:none", "-d", dir.toString(), source.toString());
    assertEquals(0, status);

    try (DebugTarget target = DebugTarget.startOn(dir.toString(), "NoDebug")) {
      target.awaitVmStarted();
      target.debugger.breakpoints().setLine("NoDebug", 3);
      target.debugger.resume();

      final DebuggerEvent.BreakpointResolved resolved =
          assertInstanceOf(DebuggerEvent.BreakpointResolved.class, target.next());
      final State.Failed failed =
          assertInstanceOf(State.Failed.class, resolved.breakpoint().state());
      assertEquals("class NoDebug was compiled without debug info (no -g)", failed.reason());
    }
  }

  @Test
  void breakpoint_on_a_loaded_class_resolves_immediately_without_a_pending_phase() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      final int start = FixtureSource.line("Steps", "start");
      target.debugger.breakpoints().setLine(FixtureSource.className("Steps"), start);
      target.debugger.resume();
      target.next();
      final Stopped atStart = target.nextStop();
      assertEquals(start, lineOf(target, atStart));

      final Info later =
          target
              .debugger
              .breakpoints()
              .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "print"));

      assertInstanceOf(State.Resolved.class, later.state());
      target.debugger.resume();
      assertEquals(FixtureSource.line("Steps", "print"), lineOf(target, target.nextStop()));
    }
  }

  @Test
  void deleted_breakpoint_no_longer_stops_the_program() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      final Info first =
          target
              .debugger
              .breakpoints()
              .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "start"));
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "print"));
      target.debugger.resume();
      target.next();
      assertEquals(FixtureSource.line("Steps", "start"), lineOf(target, target.nextStop()));

      assertTrue(target.debugger.breakpoints().delete(first.id()));
      assertTrue(!target.debugger.breakpoints().delete(first.id()));
      target.debugger.resume();

      assertEquals(FixtureSource.line("Steps", "print"), lineOf(target, target.nextStop()));
    }
  }

  @Test
  void step_over_into_and_out_move_by_line_and_leave_no_request_behind() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "call"));
      target.debugger.resume();
      target.next();
      final Stopped atCall = target.nextStop();

      target.debugger.step(atCall.thread(), StepDepth.OVER);
      final Stopped over = target.nextStop();
      assertEquals(StopReason.STEP, over.reason());
      assertEquals(FixtureSource.line("Steps", "second"), lineOf(target, over));

      target.debugger.step(over.thread(), StepDepth.INTO);
      final Stopped into = target.nextStop();
      assertEquals(FixtureSource.line("Steps", "inadd"), lineOf(target, into));
      assertTrue(describe(target, into).contains(".add("), describe(target, into));

      target.debugger.step(into.thread(), StepDepth.OUT);
      final Stopped out = target.nextStop();
      assertTrue(describe(target, out).contains(".main("), describe(target, out));

      // a step request left behind would stop here instead of letting the program finish
      target.debugger.resume();
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
    }
  }

  @Test
  void breakpoint_hit_while_stepping_cancels_the_pending_step() {
    try (DebugTarget target = DebugTarget.start("Steps")) {
      target.awaitVmStarted();
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "call"));
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className("Steps"), FixtureSource.line("Steps", "inadd"));
      target.debugger.resume();
      target.next();
      final Stopped atCall = target.nextStop();

      target.debugger.step(atCall.thread(), StepDepth.OVER);
      final Stopped hit = target.nextStop();
      assertEquals(StopReason.BREAKPOINT, hit.reason());
      assertEquals(FixtureSource.line("Steps", "inadd"), lineOf(target, hit));

      target.debugger.resume();
      assertEquals(FixtureSource.line("Steps", "inadd"), lineOf(target, target.nextStop()));
    }
  }

  @Test
  void exception_breakpoints_stop_on_caught_and_uncaught_exceptions() {
    try (DebugTarget target = DebugTarget.start("Throws")) {
      target.awaitVmStarted();
      target.debugger.breakpoints().setException(Optional.empty(), true, true);
      target.debugger.resume();

      final Stopped caught = nextExceptionOfType(target, "Ljava/lang/IllegalStateException;");
      assertEquals(FixtureSource.line("Throws", "throw"), lineOf(target, caught));

      target.debugger.resume();
      final Stopped uncaught = nextExceptionOfType(target, "Ljava/lang/IllegalArgumentException;");
      assertEquals(FixtureSource.line("Throws", "uncaught"), lineOf(target, uncaught));
    }
  }

  @Test
  void exception_breakpoint_for_a_class_that_is_not_loaded_is_a_clear_error() {
    try (DebugTarget target = DebugTarget.start("Throws")) {
      target.awaitVmStarted();

      final var e =
          org.junit.jupiter.api.Assertions.assertThrows(
              dev.ghiloufi.mimir.core.MimirUsageException.class,
              () ->
                  target
                      .debugger
                      .breakpoints()
                      .setException(Optional.of("no.such.Exception"), true, true));

      assertEquals("class no.such.Exception is not loaded yet", e.getMessage());
    }
  }

  @Test
  void lines_in_inner_anonymous_and_lambda_code_resolve_once_their_classes_are_loaded() {
    try (DebugTarget target = DebugTarget.start("Nested")) {
      target.awaitVmStarted();
      final String nested = FixtureSource.className("Nested");
      target.debugger.breakpoints().setLine(nested, FixtureSource.line("Nested", "use"));
      target.debugger.resume();
      target.next();
      target.nextStop();

      final Info inner =
          target.debugger.breakpoints().setLine(nested, FixtureSource.line("Nested", "inner"));
      final Info anonymous =
          target.debugger.breakpoints().setLine(nested, FixtureSource.line("Nested", "anonymous"));
      final Info lambda =
          target.debugger.breakpoints().setLine(nested, FixtureSource.line("Nested", "lambda"));

      for (final Info info : new Info[] {inner, anonymous, lambda}) {
        final State.Resolved state = assertInstanceOf(State.Resolved.class, info.state());
        assertTrue(!state.snapped(), info.toString());
      }
      assertTrue(
          ((State.Resolved) lambda.state()).locations().size() >= 2,
          "a lambda line holds both its creation and its body");

      target.debugger.resume();
      assertEquals(FixtureSource.line("Nested", "anonymous"), lineOf(target, target.nextStop()));
      target.debugger.resume();
      assertEquals(FixtureSource.line("Nested", "lambda"), lineOf(target, target.nextStop()));
      target.debugger.resume();
      assertEquals(FixtureSource.line("Nested", "inner"), lineOf(target, target.nextStop()));
    }
  }

  // The JDK throws and catches exceptions of its own while starting up, so skip unrelated ones.
  private static Stopped nextExceptionOfType(final DebugTarget target, final String signature) {
    while (true) {
      final Stopped stop = target.nextStop();
      assertEquals(StopReason.EXCEPTION, stop.reason());
      final var type =
          target
              .debugger
              .session()
              .send(new ObjectCommands.ReferenceType(stop.exception().orElseThrow().id()));
      if (target.debugger.catalog().signature(type.typeId()).equals(signature)) {
        return stop;
      }
      target.debugger.resume();
    }
  }
}
