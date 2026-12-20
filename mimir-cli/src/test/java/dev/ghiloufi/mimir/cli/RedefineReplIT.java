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
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RedefineReplIT {

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private static void compile(final Path dir, final String name, final String source)
      throws IOException {
    Files.createDirectories(dir);
    final Path file = Files.writeString(dir.resolve(name + ".java"), source);
    assertEquals(
        0,
        ToolProvider.getSystemJavaCompiler()
            .run(
                null,
                null,
                null,
                "-g",
                "-cp",
                dir.toString(),
                "-d",
                dir.toString(),
                file.toString()));
  }

  private static String helper(final int value) {
    return "public class Swap { static int value() { return " + value + "; } }\n";
  }

  private static final String MAIN =
      """
      public class SwapMain {
        public static void main(String[] args) {
          System.out.println("before " + Swap.value());
          System.out.println("after " + Swap.value());
        }
      }
      """;

  private int launch(final Path classes, final String... script) {
    final String input = String.join("\n", script) + "\n";
    return Main.run(
        new String[] {"launch", "--cp", classes.toString(), "SwapMain"},
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void redefine_swaps_the_class_and_the_next_call_uses_the_new_body(@TempDir final Path dir)
      throws IOException {
    compile(dir.resolve("run"), "Swap", helper(1));
    compile(dir.resolve("run"), "SwapMain", MAIN);
    compile(dir.resolve("new"), "Swap", helper(2));

    final int exit =
        launch(
            dir.resolve("run"),
            "break SwapMain:4",
            "run",
            "redefine Swap " + dir.resolve("new").resolve("Swap.class"),
            "continue",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("Redefined Swap."), out);
    assertTrue(out.contains("before 1"), out);
    assertTrue(out.contains("after 2"), out);
  }

  @Test
  void redefine_errors_are_one_line_messages(@TempDir final Path dir) throws IOException {
    compile(dir.resolve("run"), "Swap", helper(1));
    compile(dir.resolve("run"), "SwapMain", MAIN);
    Files.writeString(dir.resolve("junk.class"), "not a class");

    final int exit =
        launch(
            dir.resolve("run"),
            "redefine",
            "redefine Swap",
            "break SwapMain:4",
            "run",
            "redefine Swap " + dir.resolve("missing.class"),
            "redefine Swap " + dir.resolve("junk.class"),
            "redefine Nope " + dir.resolve("junk.class"),
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertEquals(
        2,
        out.lines().filter(l -> l.contains("usage: redefine <class> <file.class>")).count(),
        out);
    assertTrue(out.contains("error: cannot read " + dir.resolve("missing.class")), out);
    assertTrue(out.contains("error: cannot redefine Swap:"), out);
    assertTrue(out.contains("error: class Nope is not loaded yet"), out);
  }

  @Test
  void breakpoints_inside_the_swapped_class_are_set_again_and_still_hit(@TempDir final Path dir)
      throws IOException {
    compile(dir.resolve("run"), "Swap", helper(1));
    compile(dir.resolve("run"), "SwapMain", MAIN);
    compile(dir.resolve("new"), "Swap", helper(2));

    final int exit =
        launch(
            dir.resolve("run"),
            "break SwapMain:4",
            "run",
            "break Swap:1",
            "redefine Swap " + dir.resolve("new").resolve("Swap.class"),
            "continue",
            "continue",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("1 breakpoint(s) set again against the new code."), out);
    assertTrue(out.contains("Breakpoint 2 hit at Swap.value(Swap.java:1)"), out);
    assertTrue(out.contains("after 2"), out);
    assertTrue(out.contains("Program exited"), out);
  }
}
