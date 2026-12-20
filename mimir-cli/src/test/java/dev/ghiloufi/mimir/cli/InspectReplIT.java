package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InspectReplIT {

  private static final String PKG = "dev.ghiloufi.mimir.fixtures.";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int launch(final String sourcePath, final String mainClass, final String... script) {
    final String input = String.join("\n", script) + "\n";
    final List<String> args = new ArrayList<>();
    if (sourcePath != null) {
      args.addAll(List.of("--sourcepath", sourcePath));
    }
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
  void where_frame_locals_and_list_describe_the_stopped_program() {
    final int inspect = FixtureLines.of("Locals", "inspect");
    final int here = FixtureLines.of("Locals", "here");

    final int exit =
        launch(
            System.getProperty("fixtures.src.dir"),
            "Locals",
            "break " + PKG + "Locals:" + inspect,
            "run",
            "where",
            "locals",
            "list",
            "frame 1",
            "locals",
            "list",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("#0  " + PKG + "Locals.inspect(Locals.java:" + inspect + ")"), out);
    assertTrue(out.contains("#1  " + PKG + "Locals.main(Locals.java:" + here + ")"), out);
    assertTrue(out.contains("number = 42"), out);
    assertTrue(out.contains("name = \"hello\\nworld\""), out);
    assertTrue(out.contains("doubled = 84"), out);
    assertTrue(out.contains("big = 9000000000"), out);
    assertTrue(out.contains("numbers = int[3] {1, 2, 3}"), out);
    assertTrue(out.contains("<cycle>"), out);
    assertTrue(out.contains("%4d =>".formatted(inspect)), out);
    assertTrue(out.contains("%4d =>".formatted(here)), out);
    assertTrue(out.contains("// BP:here"), out);
  }

  @Test
  void inspection_errors_are_one_line_messages_and_the_session_goes_on() {
    final int inspect = FixtureLines.of("Locals", "inspect");

    final int exit =
        launch(
            "no-such-directory",
            "Locals",
            "where",
            "break " + PKG + "Locals:" + inspect,
            "run",
            "frame 99",
            "frame x",
            "list",
            "where 1",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("error: the program is not stopped"), out);
    assertTrue(out.contains("error: no frame #99"), out);
    assertTrue(out.contains("error: frame number must be a number, got 'x'"), out);
    assertTrue(out.contains("error: source not found: Locals.java"), out);
    assertTrue(out.contains("... 1 more frames"), out);
  }

  @Test
  void threads_lists_platform_threads_and_counts_virtual_ones_until_asked() {
    final int ready = FixtureLines.of("Threads", "ready");

    final int exit =
        launch(
            null,
            "Threads",
            "break " + PKG + "Threads:" + ready,
            "run",
            "threads",
            "threads --virtual --limit 2",
            "threads --limit",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.matches("(?s).*#\\d+\\s+main\\s+\\w+.*"), out);
    assertTrue(out.matches("(?s).*#\\d+\\s+worker-platform\\s+\\w+.*"), out);
    assertTrue(out.contains("3 virtual threads (threads --virtual"), out);
    assertTrue(out.matches("(?s).*#\\d+\\s+virtual-\\d.*#\\d+\\s+virtual-\\d.*"), out);
    assertTrue(out.contains("... 1 more virtual threads"), out);
    assertTrue(out.contains("error: --limit needs a number"), out);
  }
}
