package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.cli.terminal.Completer;
import dev.ghiloufi.mimir.cli.terminal.Completer.Completion;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.SourceFinder;
import dev.ghiloufi.mimir.eval.Evaluator;
import dev.ghiloufi.mimir.session.LaunchSpec;
import dev.ghiloufi.mimir.session.Launcher;
import dev.ghiloufi.mimir.session.Session;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompletionIT {

  /** Stands in for the terminal: it only keeps the completer the REPL hands over. */
  private static final class RecordingReader implements LineReader {
    Completer completer;

    @Override
    public String readLine(final String prompt) {
      return null;
    }

    @Override
    public void setCompleter(final Completer completer) {
      this.completer = completer;
    }
  }

  private Launcher.Launched launched;
  private Debugger debugger;
  private final RecordingReader reader = new RecordingReader();

  @BeforeAll
  void start() {
    final PrintStream sink =
        new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    launched =
        Launcher.launch(
            new LaunchSpec(
                LaunchSpec.currentJava(),
                List.of(),
                System.getProperty("fixtures.dir"),
                "dev.ghiloufi.mimir.fixtures.Steps",
                List.of(),
                Duration.ofSeconds(20)),
            sink,
            sink,
            Session.DEFAULT_TIMEOUT,
            SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    debugger = new Debugger(launched.session());
    new Repl(
        debugger,
        reader,
        sink,
        SourceFinder.fromPath(SourceFinder.DEFAULT_PATH),
        Evaluator.Options.defaults());
  }

  @AfterAll
  void stop() {
    launched.close();
  }

  private Completion complete(final String line) {
    return reader.completer.complete(line);
  }

  @Test
  void the_repl_hands_its_completer_to_the_reader() {
    assertTrue(reader.completer != null);
  }

  @Test
  void the_first_word_completes_to_commands_and_aliases_in_sorted_order() {
    final Completion completion = complete("br");

    assertEquals(0, completion.start());
    assertEquals(List.of("break", "breakpoints"), completion.candidates());
  }

  @Test
  void aliases_are_offered_too_and_an_empty_line_offers_everything() {
    assertTrue(complete("bt").candidates().contains("bt"));
    final List<String> all = complete("").candidates();
    assertTrue(all.containsAll(List.of("break", "watch", "redefine", "print", "quit", "q")));
    assertEquals(all.stream().sorted().toList(), all);
    assertEquals(all.stream().distinct().toList(), all);
  }

  @Test
  void an_unknown_prefix_has_no_candidates() {
    assertEquals(List.of(), complete("zzz").candidates());
  }

  @Test
  void the_class_argument_of_break_completes_to_loaded_class_names() {
    final Completion completion = complete("break java.lang.Str");

    assertEquals(6, completion.start());
    assertTrue(
        completion.candidates().contains("java.lang.String"), completion.candidates().toString());
    assertTrue(completion.candidates().contains("java.lang.StringBuilder"));
    assertTrue(completion.candidates().stream().allMatch(name -> name.startsWith("java.lang.Str")));
  }

  @Test
  void every_class_taking_command_completes_its_class_argument() {
    for (final String command : List.of("break", "b", "log", "watch", "catch", "redefine")) {
      assertTrue(
          complete(command + " java.lang.Objec").candidates().contains("java.lang.Object"),
          command);
    }
  }

  @Test
  void array_types_are_never_offered_as_class_names() {
    assertFalse(complete("break ").candidates().stream().anyMatch(name -> name.endsWith("[]")));
  }

  @Test
  void nothing_completes_after_the_colon_of_a_location_or_for_other_commands() {
    assertEquals(List.of(), complete("break java.lang.String:1").candidates());
    assertEquals(List.of(), complete("print java.lang.Str").candidates());
    assertEquals(List.of(), complete("frame ").candidates());
  }

  @Test
  void only_the_second_word_is_completed_as_a_class() {
    assertEquals(List.of(), complete("break java.lang.String extra java.lang.Str").candidates());
  }

  @Test
  void a_class_that_is_not_loaded_yet_is_not_offered_until_it_loads() {
    assertEquals(List.of(), complete("break dev.ghiloufi.mimir.fixtures.Ste").candidates());
  }
}
