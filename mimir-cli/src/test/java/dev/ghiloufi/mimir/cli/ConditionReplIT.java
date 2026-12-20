package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ConditionReplIT {

  private static final String LOOP = "dev.ghiloufi.mimir.fixtures.Loop";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int launch(final String... script) {
    final String input = String.join("\n", script) + "\n";
    return Main.run(
        new String[] {"launch", "--cp", System.getProperty("fixtures.dir"), LOOP},
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  private static long count(final String text, final String part) {
    return text.lines().filter(line -> line.contains(part)).count();
  }

  private static String body() {
    return LOOP + ":" + FixtureLines.of("Loop", "body");
  }

  @Test
  void a_conditional_breakpoint_stops_only_when_the_condition_holds() {
    final int exit =
        launch(
            "break " + body() + " if i == 3", "run", "print i", "print total", "continue", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertEquals(1, count(out, "Breakpoint 1 hit at"), out);
    assertTrue(out.lines().anyMatch(line -> line.equals("mimir> 3")), out);
    assertTrue(out.lines().anyMatch(line -> line.equals("mimir> 6")), out);
    assertTrue(out.contains("Program exited"), out);
  }

  @Test
  void a_condition_that_is_never_true_never_stops() {
    final int exit = launch("break " + body() + " if i > 99", "run", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertEquals(0, count(out(), "hit at"), out());
    assertTrue(out().contains("Program exited"), out());
  }

  @Test
  void a_logpoint_prints_each_time_and_never_stops() {
    final int exit = launch("log " + body() + " i * 10", "run", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    for (final int expected : new int[] {0, 10, 20, 30, 40}) {
      assertTrue(out.contains("Logpoint 1: i * 10 = " + expected), out);
    }
    assertEquals(5, count(out, "Logpoint 1:"), out);
    assertEquals(0, count(out, "hit at"), out);
    assertTrue(out.contains("Program exited"), out);
  }

  @Test
  void a_condition_that_cannot_be_evaluated_stops_and_says_why() {
    final int exit = launch("break " + body() + " if nosuch > 1", "run", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("Breakpoint 1 hit at"), out);
    assertTrue(
        out.contains("(condition 'nosuch > 1' failed: cannot find symbol 'nosuch' (stopping))"),
        out);
  }

  @Test
  void a_condition_that_is_not_a_boolean_stops_and_says_why() {
    final int exit = launch("break " + body() + " if i", "run", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains("a condition must be a boolean, got 0"), out());
  }

  @Test
  void a_failing_logpoint_expression_is_reported_without_stopping() {
    final int exit = launch("log " + body() + " nosuch", "run", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains("Logpoint 1: nosuch failed: cannot find symbol 'nosuch'"), out());
    assertTrue(out().contains("Program exited"), out());
  }

  @Test
  void breakpoint_listing_shows_conditions_and_log_expressions() {
    final int exit =
        launch("break " + body() + " if i == 3", "log " + body() + " total", "breakpoints", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains(body() + " if i == 3"), out());
    assertTrue(out().contains(body() + " log total"), out());
  }

  @Test
  void malformed_break_and_log_commands_print_usage() {
    final int exit = launch("break " + body() + " if", "log " + body(), "log", "break :5", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("error: usage: break <class>:<line> [if <condition>]"), out);
    assertTrue(out.contains("error: usage: log <class>:<line> <expression>"), out);
  }
}
