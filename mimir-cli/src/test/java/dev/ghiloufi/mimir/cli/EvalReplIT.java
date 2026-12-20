package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvalReplIT {

  private static final String PKG = "dev.ghiloufi.mimir.fixtures.";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int launch(
      final List<String> globalArgs, final String mainClass, final String... script) {
    final String input = String.join("\n", script) + "\n";
    final java.util.ArrayList<String> args = new java.util.ArrayList<>(globalArgs);
    args.addAll(List.of("launch", "--cp", System.getProperty("fixtures.dir"), PKG + mainClass));
    return Main.run(
        args.toArray(String[]::new),
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void print_and_set_evaluate_in_the_selected_frame() {
    final int exit =
        launch(
            List.of(),
            "Evals",
            "break " + PKG + "Evals:" + FixtureLines.of("Evals", "eval"),
            "run",
            "print local * 2",
            "print e.twice(4) + 1",
            "print e.greet(\"a  b\")",
            "p e.numbers",
            "set local = 9",
            "print local",
            "eval e.next.value",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("14\n") || out.contains("14\r\n"), out);
    assertTrue(out.contains("9\n") || out.contains("9\r\n"), out);
    assertTrue(out.contains("\"hi a  b\""), "string literal spacing must survive: " + out);
    assertTrue(out.contains("int[3] {4, 5, 6}"), out);
    assertTrue(out.contains("8\n") || out.contains("8\r\n"), out);
  }

  @Test
  void evaluation_errors_are_reported_and_the_session_continues() {
    final int exit =
        launch(
            List.of(),
            "Evals",
            "print 1",
            "break " + PKG + "Evals:" + FixtureLines.of("Evals", "eval"),
            "run",
            "print",
            "print boom()",
            "print 1 +",
            "print nosuch",
            "print local",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("error: the program is not stopped"), out);
    assertTrue(out.contains("error: usage: print <expression>"), out);
    assertTrue(out.contains("error: boom() threw java.lang.IllegalStateException: kaboom"), out);
    assertTrue(out.contains("error: unexpected end of expression at column 4"), out);
    assertTrue(out.contains("error: cannot find symbol 'nosuch'"), out);
    assertTrue(out.lines().anyMatch(line -> line.equals("mimir> 7")), out);
  }

  @Test
  void frame_selection_changes_the_scope_of_print() {
    final int exit =
        launch(
            List.of(),
            "Locals",
            "break " + PKG + "Locals:" + FixtureLines.of("Locals", "inspect"),
            "run",
            "print number",
            "print count",
            "frame 1",
            "print count + 1",
            "print number",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("42\n") || out.contains("42\r\n"), out);
    assertTrue(out.contains("error: cannot find symbol 'count'"), out);
    assertTrue(out.contains("43"), out);
    assertTrue(out.contains("error: cannot find symbol 'number'"), out);
  }

  @Test
  void a_hanging_call_times_out_using_the_configured_limit(@TempDir final Path dir)
      throws IOException {
    final Path config =
        Files.writeString(dir.resolve("mimir.properties"), "eval.timeout.seconds=1\n");

    final int exit =
        launch(
            List.of("--config", config.toString()),
            "Evals",
            "break " + PKG + "Evals:" + FixtureLines.of("Evals", "eval"),
            "run",
            "print hang()",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains("error: hang() did not finish within 1000 ms"), out());
  }

  @Test
  void side_effects_can_be_turned_off_in_the_configuration(@TempDir final Path dir)
      throws IOException {
    final Path config =
        Files.writeString(dir.resolve("mimir.properties"), "eval.sideeffects=false\n");

    final int exit =
        launch(
            List.of("--config", config.toString()),
            "Evals",
            "break " + PKG + "Evals:" + FixtureLines.of("Evals", "eval"),
            "run",
            "print local * 3",
            "print e.twice(1)",
            "set local = 1",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("21"), out);
    assertTrue(
        out.contains("error: calling twice() is not allowed: side effects are turned off"), out);
    assertTrue(out.contains("error: assignment is not allowed: side effects are turned off"), out);
  }
}
