package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.debug.Breakpoints.State;
import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HotSwapIT {

  private static final String MAIN =
      """
      public class PatchMain {
        public static void main(String[] args) {
          System.out.println("first " + PatchHelper.value());
          System.out.println("second " + PatchHelper.value()); // SECOND
          System.out.println("third " + PatchHelper.value());
        }
      }
      """;

  private static String helper(final int value, final String extraMembers) {
    return """
        public class PatchHelper {
          static int value() {
            return %d; // BODY
          }
          %s
        }
        """
        .formatted(value, extraMembers);
  }

  private static Path compile(final Path dir, final String name, final String source)
      throws IOException {
    Files.createDirectories(dir);
    final Path file = Files.writeString(dir.resolve(name + ".java"), source);
    final int status =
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
                file.toString());
    assertEquals(0, status, "test source did not compile: " + name);
    return dir.resolve(name + ".class");
  }

  private static int lineOf(final String source, final String marker) {
    final String[] lines = source.split("\n");
    for (int i = 0; i < lines.length; i++) {
      if (lines[i].contains("// " + marker)) {
        return i + 1;
      }
    }
    throw new IllegalArgumentException(marker);
  }

  private record Versions(Path running, byte[] newHelper) {}

  private static Versions prepare(final Path dir, final String newHelperSource) throws IOException {
    final Path running = dir.resolve("running");
    compile(running, "PatchHelper", helper(1, ""));
    compile(running, "PatchMain", MAIN);
    final Path replacement = compile(dir.resolve("next"), "PatchHelper", newHelperSource);
    return new Versions(running, Files.readAllBytes(replacement));
  }

  private static Stopped stopAtSecond(final DebugTarget target) {
    target.awaitVmStarted();
    target.debugger.breakpoints().setLine("PatchMain", lineOf(MAIN, "SECOND"));
    target.debugger.resume();
    target.next();
    return target.nextStop();
  }

  @Test
  void a_redefined_method_runs_its_new_body_on_the_next_call(@TempDir final Path dir)
      throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);

      target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper());
      target.debugger.resume();

      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      final String output = target.output();
      assertTrue(output.contains("first 1"), output);
      assertTrue(
          output.contains("second 2"), "the swap must apply to the very next call: " + output);
      assertTrue(output.contains("third 2"), output);
    }
  }

  @Test
  void the_catalog_forgets_the_old_line_table_so_new_breakpoints_use_the_new_code(
      @TempDir final Path dir) throws IOException {
    final String shifted = "// padding\n// padding\n" + helper(2, "");
    final Versions versions = prepare(dir, shifted);
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final int oldLine = lineOf(helper(1, ""), "BODY");
      final int newLine = lineOf(shifted, "BODY");
      assertTrue(newLine != oldLine);

      target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper());
      final Breakpoints.Info info = target.debugger.breakpoints().setLine("PatchHelper", newLine);
      target.debugger.resume();

      assertInstanceOf(State.Resolved.class, info.state());
      assertEquals(
          newLine, target.debugger.describer().lineOf(target.nextStop().location()).orElseThrow());
    }
  }

  @Test
  void adding_a_method_is_refused_with_a_readable_reason_and_the_old_code_keeps_running(
      @TempDir final Path dir) throws IOException {
    final Versions versions = prepare(dir, helper(2, "static int extra() { return 9; }"));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);

      final MimirCommandException e =
          assertThrows(
              MimirCommandException.class,
              () -> target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper()));

      assertEquals(
          "cannot redefine PatchHelper: the VM does not allow adding a method", e.getMessage());
      assertEquals(63, e.errorCode());
      target.debugger.resume();
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      assertTrue(target.output().contains("second 1"), target.output());
    }
  }

  @Test
  void a_class_file_that_is_not_a_class_is_refused(@TempDir final Path dir) throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);

      final MimirCommandException e =
          assertThrows(
              MimirCommandException.class,
              () -> target.debugger.hotSwap().redefine("PatchHelper", new byte[] {1, 2, 3, 4}));

      assertTrue(e.getMessage().startsWith("cannot redefine PatchHelper:"), e.getMessage());
    }
  }

  @Test
  void a_class_file_for_another_class_is_refused(@TempDir final Path dir) throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final byte[] mainBytes = Files.readAllBytes(versions.running().resolve("PatchMain.class"));

      final MimirCommandException e =
          assertThrows(
              MimirCommandException.class,
              () -> target.debugger.hotSwap().redefine("PatchHelper", mainBytes));

      assertEquals(
          "cannot redefine PatchHelper: the class file declares a different class name",
          e.getMessage());
    }
  }

  @Test
  void redefining_a_class_that_is_not_loaded_is_a_usage_error(@TempDir final Path dir)
      throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);

      final MimirUsageException e =
          assertThrows(
              MimirUsageException.class,
              () -> target.debugger.hotSwap().redefine("NoSuchClass", versions.newHelper()));

      assertEquals("class NoSuchClass is not loaded yet", e.getMessage());
    }
  }

  private static Breakpoints.Info setInsideHelper(final DebugTarget target) {
    final Breakpoints.Info inside =
        target.debugger.breakpoints().setLine("PatchHelper", lineOf(helper(1, ""), "BODY"));
    assertInstanceOf(State.Resolved.class, inside.state());
    return inside;
  }

  @Test
  void a_breakpoint_inside_the_swapped_class_is_set_again_and_still_hits(@TempDir final Path dir)
      throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final Breakpoints.Info inside = setInsideHelper(target);

      final List<Breakpoints.Info> reapplied =
          target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper());
      target.debugger.resume();

      // The VM itself drops breakpoints in a redefined class, so this proves the re-resolution.
      assertEquals(1, reapplied.size());
      assertEquals(inside.id(), reapplied.get(0).id());
      assertInstanceOf(State.Resolved.class, reapplied.get(0).state());
      final Stopped hit = target.nextStop();
      assertEquals(Optional.of(inside.id()), hit.breakpointId());
      assertEquals(
          lineOf(helper(1, ""), "BODY"),
          target.debugger.describer().lineOf(hit.location()).orElseThrow());
      target.debugger.resume();
      // main calls the helper a third time, and the breakpoint is still there for it
      assertEquals(Optional.of(inside.id()), target.nextStop().breakpointId());
      target.debugger.resume();
      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
      assertTrue(target.output().contains("second 2"), target.output());
      assertTrue(target.output().contains("third 2"), target.output());
    }
  }

  @Test
  void breakpoints_in_other_classes_are_not_touched_by_a_swap(@TempDir final Path dir)
      throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final List<Breakpoints.Info> before = target.debugger.breakpoints().list();

      final List<Breakpoints.Info> reapplied =
          target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper());

      assertEquals(List.of(), reapplied);
      assertEquals(before, target.debugger.breakpoints().list());
    }
  }

  @Test
  void a_re_applied_breakpoint_can_still_be_deleted(@TempDir final Path dir) throws IOException {
    final Versions versions = prepare(dir, helper(2, ""));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final Breakpoints.Info inside = setInsideHelper(target);
      target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper());

      assertTrue(target.debugger.breakpoints().delete(inside.id()));
      target.debugger.resume();

      assertInstanceOf(DebuggerEvent.Exited.class, target.nextStopOrExit());
    }
  }

  @Test
  void a_failed_swap_leaves_the_breakpoints_as_they_were(@TempDir final Path dir)
      throws IOException {
    final Versions versions = prepare(dir, helper(2, "static int extra() { return 9; }"));
    try (DebugTarget target = DebugTarget.startOn(versions.running().toString(), "PatchMain")) {
      stopAtSecond(target);
      final Breakpoints.Info inside = setInsideHelper(target);

      assertThrows(
          MimirCommandException.class,
          () -> target.debugger.hotSwap().redefine("PatchHelper", versions.newHelper()));

      target.debugger.resume();
      assertEquals(Optional.of(inside.id()), target.nextStop().breakpointId());
    }
  }
}
