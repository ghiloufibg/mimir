package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ReplIT {

  private static final String PKG = "dev.ghiloufi.mimir.fixtures.";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int launch(final String mainClass, final String... script) {
    final String input = String.join("\n", script) + "\n";
    return Main.run(
        new String[] {"launch", "--cp", System.getProperty("fixtures.dir"), PKG + mainClass},
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void breakpoint_before_the_class_loads_is_resolved_hit_and_stepped_through() {
    final int comment = FixtureLines.of("Steps", "comment");
    final int second = FixtureLines.of("Steps", "second");
    final int inadd = FixtureLines.of("Steps", "inadd");

    final int exit =
        launch(
            "Steps",
            "break " + PKG + "Steps:" + comment,
            "run",
            "step",
            "finish",
            "breakpoints",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("Breakpoint 1 set at " + PKG + "Steps:" + comment + " (pending"), out);
    assertTrue(
        out.contains(
            "Breakpoint 1 resolved at "
                + PKG
                + "Steps:"
                + second
                + " (line "
                + comment
                + " has no code, moved to "
                + second
                + ")"),
        out);
    assertTrue(
        out.contains(
            "Breakpoint 1 hit at " + PKG + "Steps.main(Steps.java:" + second + ") in thread main"),
        out);
    assertTrue(
        out.contains("Step completed at " + PKG + "Steps.add(Steps.java:" + inadd + ")"), out);
    assertTrue(out.contains("Step completed at " + PKG + "Steps.main("), out);
  }

  @Test
  void uncaught_exception_is_reported_with_its_class_and_location_then_the_program_exits() {
    final int exit = launch("Throws", "catch any uncaught", "run", "continue", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("Breakpoint 1 set: catch any uncaught"), out);
    assertTrue(
        out.contains(
            "Exception java.lang.IllegalArgumentException at "
                + PKG
                + "Throws.main(Throws.java:"
                + FixtureLines.of("Throws", "uncaught")
                + ") in thread main"),
        out);
    assertTrue(out.contains("Program exited"), out);
  }

  @Test
  void bad_commands_print_one_line_errors_and_the_session_continues() {
    final int exit =
        launch(
            "Steps",
            "break",
            "break Steps:abc",
            "delete 99",
            "fly",
            "catch java.lang.Nope caught",
            "run",
            "next",
            "continue",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("error: usage: break <class>:<line>"), out);
    assertTrue(out.contains("error: line must be a number, got 'abc'"), out);
    assertTrue(out.contains("No breakpoint 99"), out);
    assertTrue(out.contains("error: unknown command 'fly', try help"), out);
    assertTrue(out.contains("error: class java.lang.Nope is not loaded yet"), out);
    assertTrue(out.contains("Program exited"), out);
    assertTrue(
        out.contains("error: no stopped thread to step")
            || out.contains("error: the program is not running"),
        out);
    assertTrue(out.contains("error: the program is not running"), out);
  }

  @Test
  void help_lists_every_command_and_end_of_input_ends_the_session_cleanly() {
    final int exit = launch("Steps", "help");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    for (final String word :
        new String[] {"break", "catch", "delete", "continue", "step", "next", "finish"}) {
      assertTrue(out().contains(word), word);
    }
  }

  @Test
  void deleting_a_breakpoint_lets_the_program_run_to_the_end() {
    final int exit =
        launch(
            "Steps",
            "break " + PKG + "Steps:" + FixtureLines.of("Steps", "print"),
            "delete 1",
            "run",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains("Deleted breakpoint 1"), out());
    assertTrue(out().contains("Program exited"), out());
  }

  @Test
  void launch_without_a_main_class_is_a_usage_error() {
    final int exit =
        Main.run(
            new String[] {"launch"},
            InputStreamHolder.empty(),
            new PrintStream(outBytes, true, StandardCharsets.UTF_8),
            new PrintStream(errBytes, true, StandardCharsets.UTF_8));

    assertEquals(Main.EXIT_USER_ERROR, exit);
    assertTrue(errBytes.toString(StandardCharsets.UTF_8).contains("usage: mimir launch"));
  }

  private static final class InputStreamHolder {
    static java.io.InputStream empty() {
      return java.io.InputStream.nullInputStream();
    }
  }
}
