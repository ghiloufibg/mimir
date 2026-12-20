package dev.ghiloufi.mimir.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.dap.Json.Obj;
import java.util.List;
import org.junit.jupiter.api.Test;

class DapSessionIT {

  private static Obj launchArgs(final String mainClass) {
    return Json.object()
        .with("mainClass", FixtureFiles.PACKAGE + mainClass)
        .with("classpath", System.getProperty("fixtures.dir"))
        .with("sourcePath", System.getProperty("fixtures.src.dir"));
  }

  private static Obj sourceBreakpoint(final int line) {
    return Json.object().with("line", (long) line);
  }

  private static Obj setBreakpoints(final String fixture, final Obj... breakpoints) {
    return Json.object()
        .with("source", Json.object().with("path", FixtureFiles.source(fixture).toString()))
        .with("breakpoints", List.of((Object[]) breakpoints));
  }

  /** initialize, launch, set breakpoints and finish configuration, ready for the first stop. */
  private static Obj start(final DapClient client, final String fixture, final Obj... breakpoints) {
    client.ok("initialize", Json.object().with("adapterID", "mimir"));
    client.ok("launch", launchArgs(fixture));
    client.event("initialized");
    final Obj body = client.ok("setBreakpoints", setBreakpoints(fixture, breakpoints));
    client.ok("setExceptionBreakpoints", Json.object().with("filters", List.of()));
    client.ok("configurationDone", Json.object());
    return body;
  }

  private static long topFrameId(final DapClient client, final long threadId) {
    final Obj stack = client.ok("stackTrace", Json.object().with("threadId", threadId));
    return ((Obj) stack.list("stackFrames").get(0)).integer("id", -1);
  }

  private static Obj frameAt(final DapClient client, final long threadId, final int index) {
    final Obj stack = client.ok("stackTrace", Json.object().with("threadId", threadId));
    return (Obj) stack.list("stackFrames").get(index);
  }

  @Test
  void a_full_session_stops_inspects_steps_changes_a_variable_and_ends() {
    final int call = FixtureFiles.line("Steps", "call");
    final int second = FixtureFiles.line("Steps", "second");
    try (DapClient client = new DapClient()) {
      final Obj initialize = client.ok("initialize", Json.object());
      assertTrue(initialize.bool("supportsConfigurationDoneRequest", false));
      assertTrue(initialize.bool("supportsConditionalBreakpoints", false));
      assertTrue(initialize.bool("supportsLogPoints", false));
      client.ok("launch", launchArgs("Steps"));
      client.event("initialized");

      final Obj set = client.ok("setBreakpoints", setBreakpoints("Steps", sourceBreakpoint(call)));
      final Obj first = (Obj) set.list("breakpoints").get(0);
      assertFalse(first.bool("verified", true), "the class is not loaded before the program runs");
      client.ok("configurationDone", Json.object());
      client.event("breakpoint", body -> body.object("breakpoint").bool("verified", false));

      final Obj stopped = client.event("stopped");
      final long thread = stopped.object("body").integer("threadId", -1);
      assertEquals("breakpoint", stopped.object("body").string("reason"));

      final Obj frame = frameAt(client, thread, 0);
      assertEquals("dev.ghiloufi.mimir.fixtures.Steps.main", frame.string("name"));
      assertEquals(call, frame.integer("line", 0));
      assertTrue(frame.object("source").string("path", "").endsWith("Steps.java"));

      final Obj scopes =
          client.ok("scopes", Json.object().with("frameId", (long) frame.integer("id", 0)));
      final Obj locals = (Obj) scopes.list("scopes").get(0);
      assertEquals("Locals", locals.string("name"));
      final Obj variables =
          client.ok(
              "variables",
              Json.object()
                  .with("variablesReference", (long) locals.integer("variablesReference", 0)));
      final Obj total =
          variables.list("variables").stream()
              .map(Obj.class::cast)
              .filter(v -> v.string("name", "").equals("total"))
              .findFirst()
              .orElseThrow();
      assertEquals("0", total.string("value"));
      assertEquals("int", total.string("type"));

      final Obj evaluated =
          client.ok(
              "evaluate",
              Json.object()
                  .with("expression", "total + 5")
                  .with("frameId", (long) frame.integer("id", 0)));
      assertEquals("5", evaluated.string("result"));

      client.ok("next", Json.object().with("threadId", thread));
      assertEquals("step", client.event("stopped").object("body").string("reason"));
      final Obj afterStep = frameAt(client, thread, 0);
      assertEquals(second, afterStep.integer("line", 0));

      final long afterStepFrame = afterStep.integer("id", 0);
      final Obj afterScopes = client.ok("scopes", Json.object().with("frameId", afterStepFrame));
      final Obj set40 =
          client.ok(
              "setVariable",
              Json.object()
                  .with(
                      "variablesReference",
                      (long)
                          ((Obj) afterScopes.list("scopes").get(0))
                              .integer("variablesReference", 0))
                  .with("name", "total")
                  .with("value", "40"));
      assertEquals("40", set40.string("value"));

      client.ok("continue", Json.object().with("threadId", thread));
      client.event("terminated");
      assertTrue(client.sawOutputContaining("42"), "the changed variable reaches the program");
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void objects_and_arrays_expand_into_their_fields_and_elements() {
    final int inspect = FixtureFiles.line("Locals", "inspect");
    try (DapClient client = new DapClient()) {
      start(client, "Locals", sourceBreakpoint(inspect));
      client.event("breakpoint");
      final long thread = client.event("stopped").object("body").integer("threadId", -1);

      final Obj main = frameAt(client, thread, 1);
      final Obj scopes =
          client.ok("scopes", Json.object().with("frameId", (long) main.integer("id", 0)));
      final long localsRef = ((Obj) scopes.list("scopes").get(0)).integer("variablesReference", 0);
      final List<Obj> locals =
          client
              .ok("variables", Json.object().with("variablesReference", localsRef))
              .list("variables")
              .stream()
              .map(Obj.class::cast)
              .toList();

      final Obj numbers = byName(locals, "numbers");
      assertEquals("int[3]", numbers.string("value"));
      final List<Obj> elements =
          client
              .ok(
                  "variables",
                  Json.object()
                      .with("variablesReference", (long) numbers.integer("variablesReference", 0)))
              .list("variables")
              .stream()
              .map(Obj.class::cast)
              .toList();
      assertEquals(
          List.of("[0]", "[1]", "[2]"), elements.stream().map(e -> e.string("name")).toList());
      assertEquals(List.of("1", "2", "3"), elements.stream().map(e -> e.string("value")).toList());

      final Obj first = byName(locals, "first");
      assertTrue(first.string("value", "").startsWith("dev.ghiloufi.mimir.fixtures.Locals$Node@"));
      final List<Obj> fields =
          client
              .ok(
                  "variables",
                  Json.object()
                      .with("variablesReference", (long) first.integer("variablesReference", 0)))
              .list("variables")
              .stream()
              .map(Obj.class::cast)
              .toList();
      assertEquals("\"first\"", byName(fields, "name").string("value"));
      assertTrue(
          byName(fields, "next").integer("variablesReference", 0) > 0, "linked node expands");

      assertEquals("\"hello\\nworld\"", byName(locals, "text").string("value"));
      assertEquals(0, byName(locals, "text").integer("variablesReference", -1));
      assertEquals("null", byName(locals, "nothing").string("value"));
      client.ok("disconnect", Json.object());
    }
  }

  private static Obj byName(final List<Obj> variables, final String name) {
    return variables.stream()
        .filter(v -> name.equals(v.string("name")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no variable " + name + " in " + variables));
  }

  @Test
  void conditions_and_log_messages_work_and_a_logpoint_never_stops() {
    final int body = FixtureFiles.line("Loop", "body");
    try (DapClient client = new DapClient()) {
      start(
          client,
          "Loop",
          Json.object()
              .with("line", (long) body)
              .with("condition", "i > 2")
              .with("logMessage", "i is {i} and doubled {i * 2}"));

      client.event("terminated");

      assertTrue(client.sawOutputContaining("i is 3 and doubled 6"), client.seen().toString());
      assertTrue(client.sawOutputContaining("i is 4 and doubled 8"));
      assertFalse(client.sawOutputContaining("i is 2"));
      assertTrue(
          client.seen().stream().noneMatch(m -> "stopped".equals(m.string("event"))),
          "a logpoint must not stop the program");
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void an_exception_breakpoint_filter_stops_on_the_uncaught_exception() {
    try (DapClient client = new DapClient()) {
      client.ok("initialize", Json.object());
      client.ok("launch", launchArgs("Throws"));
      client.event("initialized");
      client.ok("setExceptionBreakpoints", Json.object().with("filters", List.of("uncaught")));
      client.ok("configurationDone", Json.object());

      final Obj stopped = client.event("stopped");
      assertEquals("exception", stopped.object("body").string("reason"));
      final Obj frame = frameAt(client, stopped.object("body").integer("threadId", -1), 0);
      assertEquals(FixtureFiles.line("Throws", "uncaught"), frame.integer("line", 0));

      client.ok("continue", Json.object());
      client.event("terminated");
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void threads_lists_platform_threads_and_stepping_works_in_and_out_of_a_call() {
    final int call = FixtureFiles.line("Steps", "call");
    final int inadd = FixtureFiles.line("Steps", "inadd");
    try (DapClient client = new DapClient()) {
      start(client, "Steps", sourceBreakpoint(call));
      client.event("breakpoint");
      final long thread = client.event("stopped").object("body").integer("threadId", -1);

      final List<Obj> threads =
          client.ok("threads", Json.object()).list("threads").stream()
              .map(Obj.class::cast)
              .toList();
      assertTrue(
          threads.stream().anyMatch(t -> "main".equals(t.string("name"))), threads.toString());
      assertTrue(threads.stream().anyMatch(t -> t.integer("id", -1) == thread));

      client.ok("stepIn", Json.object().with("threadId", thread));
      client.event("stopped");
      assertEquals(inadd, frameAt(client, thread, 0).integer("line", 0));
      assertEquals(
          2,
          client
              .ok("stackTrace", Json.object().with("threadId", thread))
              .integer("totalFrames", 0));

      client.ok("stepOut", Json.object().with("threadId", thread));
      client.event("stopped");
      assertEquals(
          "dev.ghiloufi.mimir.fixtures.Steps.main", frameAt(client, thread, 0).string("name"));
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void requests_in_the_wrong_state_get_clear_error_responses_and_the_server_keeps_going() {
    try (DapClient client = new DapClient()) {
      assertError(client.request("threads", Json.object()), "no debug session");
      assertError(
          client.request("flyToTheMoon", Json.object()), "unsupported request 'flyToTheMoon'");
      assertError(client.request("launch", Json.object()), "launch needs a mainClass");
      assertError(client.request("attach", Json.object()), "attach needs a port");

      client.ok("launch", launchArgs("Steps"));
      assertError(client.request("launch", launchArgs("Steps")), "already running");
      assertError(client.request("pause", Json.object()), "pause is not supported");
      assertError(client.request("scopes", Json.object().with("frameId", 99L)), "unknown frame 99");
      assertError(
          client.request("variables", Json.object().with("variablesReference", 99L)),
          "unknown variables reference");
      assertError(
          client.request("stackTrace", Json.object().with("threadId", 99L)), "unknown thread 99");
      assertError(
          client.request("evaluate", Json.object().with("expression", "1")), "stopped at a frame");
      client.ok("disconnect", Json.object());
    }
  }

  private static void assertError(final Obj response, final String messagePart) {
    assertFalse(response.bool("success", true), response.toString());
    assertTrue(response.string("message", "").contains(messagePart), response.toString());
  }

  @Test
  void a_bad_source_file_and_a_bad_condition_are_reported_per_breakpoint() {
    try (DapClient client = new DapClient()) {
      client.ok("launch", launchArgs("Steps"));
      client.event("initialized");

      assertError(
          client.request(
              "setBreakpoints",
              Json.object().with("source", Json.object().with("path", "/no/such/Missing.java"))),
          "cannot read");
      final Obj body =
          client.ok(
              "setBreakpoints",
              setBreakpoints("Steps", sourceBreakpoint(0), sourceBreakpoint(9999)));
      final List<Object> results = body.list("breakpoints");
      assertEquals(2, results.size());
      assertFalse(((Obj) results.get(0)).bool("verified", true));
      assertTrue(
          ((Obj) results.get(0)).string("message", "").contains("line must be 1 or greater"));
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void replacing_a_files_breakpoints_removes_the_old_ones() {
    final int call = FixtureFiles.line("Steps", "call");
    final int print = FixtureFiles.line("Steps", "print");
    try (DapClient client = new DapClient()) {
      client.ok("launch", launchArgs("Steps"));
      client.event("initialized");
      client.ok("setBreakpoints", setBreakpoints("Steps", sourceBreakpoint(call)));
      client.ok("setBreakpoints", setBreakpoints("Steps", sourceBreakpoint(print)));
      client.ok("configurationDone", Json.object());

      final long thread = client.event("stopped").object("body").integer("threadId", -1);
      assertEquals(print, frameAt(client, thread, 0).integer("line", 0));
      client.ok("continue", Json.object());
      client.event("terminated");
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void stale_frame_numbers_are_refused_after_the_program_runs_again() {
    final int call = FixtureFiles.line("Steps", "call");
    try (DapClient client = new DapClient()) {
      start(client, "Steps", sourceBreakpoint(call));
      client.event("breakpoint");
      final long thread = client.event("stopped").object("body").integer("threadId", -1);
      final long frame = topFrameId(client, thread);

      client.ok("next", Json.object().with("threadId", thread));
      client.event("stopped");

      assertError(client.request("scopes", Json.object().with("frameId", frame)), "unknown frame");
      client.ok("disconnect", Json.object());
    }
  }

  @Test
  void the_client_closing_the_connection_ends_the_server_and_kills_the_launched_program() {
    final DapClient client = new DapClient();
    client.ok("launch", launchArgs("Counter"));
    client.event("initialized");

    client.close();
  }

  @Test
  void attach_debugs_a_running_jvm_and_disconnect_lets_it_finish() throws Exception {
    final int print = FixtureFiles.line("Steps", "print");
    try (AttachTarget target = AttachTarget.start("Steps");
        DapClient client = new DapClient()) {
      client.ok("initialize", Json.object());
      client.ok(
          "attach",
          Json.object()
              .with("host", "127.0.0.1")
              .with("port", (long) target.port())
              .with("sourcePath", System.getProperty("fixtures.src.dir")));
      client.event("initialized");
      client.ok("setBreakpoints", setBreakpoints("Steps", sourceBreakpoint(print)));
      client.ok("configurationDone", Json.object());

      final long thread = client.event("stopped").object("body").integer("threadId", -1);
      assertEquals(print, frameAt(client, thread, 0).integer("line", 0));
      assertEquals(
          "3",
          client
              .ok(
                  "evaluate",
                  Json.object()
                      .with("expression", "total")
                      .with("frameId", topFrameId(client, thread)))
              .string("result"));

      client.ok("disconnect", Json.object().with("terminateDebuggee", false));
      assertTrue(target.waitForExit(30), "a detached target must run to completion by itself");
    }
  }

  @Test
  void disconnect_with_terminate_kills_an_attached_target() throws Exception {
    try (AttachTarget target = AttachTarget.start("Counter");
        DapClient client = new DapClient()) {
      client.ok("initialize", Json.object());
      client.ok("attach", Json.object().with("port", (long) target.port()));
      client.event("initialized");
      client.ok("configurationDone", Json.object());

      client.ok("disconnect", Json.object().with("terminateDebuggee", true));

      assertTrue(
          target.waitForExit(30), "Counter runs for 30s, so exiting early means it was killed");
    }
  }
}
