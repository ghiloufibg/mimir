package dev.ghiloufi.mimir.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.dap.DapHandles.Container;
import dev.ghiloufi.mimir.dap.DapHandles.FrameRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DapHelpersTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '~',
      value = {
        "plain text~\"plain text\"",
        "x is {x}~\"x is \" + (x)",
        "{a} and {b + 1}!~\"\" + (a) + \" and \" + (b + 1) + \"!\"",
        "{x}~\"\" + (x)",
        "no close {oops~\"no close {oops\"",
        "empty {} braces~\"empty {} braces\""
      })
  void log_templates_become_string_concatenations(final String template, final String expected) {
    assertEquals(expected, LogMessages.toExpression(template));
  }

  @Test
  void quotes_backslashes_and_newlines_in_templates_are_escaped() {
    assertEquals("\"say \\\"hi\\\" \\\\ \\n\"", LogMessages.toExpression("say \"hi\" \\ \n"));
    assertEquals("\"\"", LogMessages.toExpression(""));
  }

  @Test
  void class_name_is_package_plus_file_name(@TempDir final Path dir) throws IOException {
    final Path file =
        Files.writeString(dir.resolve("Widget.java"), "// c\npackage a.b.c;\nclass Widget {}\n");

    assertEquals("a.b.c.Widget", SourceClassNames.of(file));
  }

  @Test
  void a_file_without_a_package_is_in_the_default_package(@TempDir final Path dir)
      throws IOException {
    assertEquals(
        "Main", SourceClassNames.of(Files.writeString(dir.resolve("Main.java"), "class Main {}")));
  }

  @Test
  void non_java_and_unreadable_files_are_usage_errors(@TempDir final Path dir) {
    assertThrows(MimirUsageException.class, () -> SourceClassNames.of(dir.resolve("a.kt")));
    final MimirUsageException e =
        assertThrows(
            MimirUsageException.class, () -> SourceClassNames.of(dir.resolve("Gone.java")));
    assertTrue(e.getMessage().startsWith("cannot read"), e.getMessage());
  }

  @Test
  void thread_numbers_are_stable_and_frames_and_containers_are_forgotten_on_resume() {
    final DapHandles handles = new DapHandles();
    final int first = handles.thread(new ThreadId(900));
    final int second = handles.thread(new ThreadId(901));
    final int frame = handles.frame(new FrameRef(new ThreadId(900), 2));
    final int container = handles.container(new Container.Fields(new ObjectId(5), true));

    assertEquals(first, handles.thread(new ThreadId(900)));
    assertTrue(first != second);
    assertEquals(Optional.of(new ThreadId(901)), handles.thread(second));
    assertEquals(Optional.of(new FrameRef(new ThreadId(900), 2)), handles.frame(frame));
    assertTrue(handles.container(container).isPresent());

    handles.forgetStop();

    assertEquals(Optional.empty(), handles.frame(frame));
    assertEquals(Optional.empty(), handles.container(container));
    assertEquals(first, handles.thread(new ThreadId(900)));
    assertEquals(Optional.empty(), handles.thread(12345));
  }

  @Test
  void numbers_are_never_reused_after_a_resume() {
    final DapHandles handles = new DapHandles();
    final int before = handles.frame(new FrameRef(new ThreadId(1), 0));

    handles.forgetStop();
    final int after = handles.frame(new FrameRef(new ThreadId(1), 0));

    assertTrue(after > before, "a stale number must not point at a new frame");
  }
}
