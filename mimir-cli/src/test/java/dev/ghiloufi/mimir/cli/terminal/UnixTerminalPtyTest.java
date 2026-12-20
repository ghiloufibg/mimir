package dev.ghiloufi.mimir.cli.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.ghiloufi.mimir.cli.terminal.Completer.Completion;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Drives the real termios calls on a real pseudo-terminal. It needs Linux or macOS and is skipped
 * anywhere else, so on Windows the unit tests of the editor are what runs.
 */
class UnixTerminalPtyTest {

  private PseudoTerminal pty;
  private UnixTerminal terminal;
  private FileInputStream slaveInput;
  private final ByteArrayOutputStream screen = new ByteArrayOutputStream();
  private final PrintStream out = new PrintStream(screen, true, StandardCharsets.UTF_8);
  private final History history = new History(20);

  @BeforeEach
  void openPseudoTerminal() throws Throwable {
    assumeTrue(PseudoTerminal.isSupported(System.getProperty("os.name")), "needs Linux or macOS");
    pty = PseudoTerminal.open();
    terminal = UnixTerminal.open(pty.slaveFd()).orElseThrow();
    slaveInput = new FileInputStream(Path.of(pty.slavePath()).toFile());
  }

  @AfterEach
  void closePseudoTerminal() throws Exception {
    if (slaveInput != null) {
      slaveInput.close();
    }
    if (pty != null) {
      pty.close();
    }
  }

  private long flags() {
    return terminal.localFlags();
  }

  private boolean isRaw() {
    final TermiosLayout layout = terminal.layout();
    return (flags() & layout.icanon()) == 0;
  }

  private RawLineReader reader() {
    return new RawLineReader(slaveInput, out, terminal, history, Optional.empty());
  }

  /** Starts reading a line, waits until the terminal really is raw, then types the keys. */
  private String readTyping(final String keys) throws Throwable {
    final RawLineReader reader = reader();
    final CompletableFuture<String> line =
        CompletableFuture.supplyAsync(
            () -> {
              try {
                return reader.readLine("> ");
              } catch (final Exception e) {
                throw new IllegalStateException(e);
              }
            });
    final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (!isRaw()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("the terminal never entered raw mode");
      }
      Thread.sleep(10);
    }
    pty.type(keys);
    return line.get(10, TimeUnit.SECONDS);
  }

  @Test
  void a_pseudo_terminal_is_recognised_as_a_terminal() {
    assertTrue(terminal.layout().size() > 0);
  }

  @Test
  void raw_mode_clears_the_four_local_flags_and_closing_it_restores_every_bit() throws Exception {
    final long before = flags();
    final TermiosLayout layout = terminal.layout();
    assertTrue((before & layout.icanon()) != 0, "a fresh terminal starts in canonical mode");
    assertTrue((before & layout.echo()) != 0);

    final RawTerminal.Mode mode = terminal.enterRaw();
    final long during = flags();

    assertEquals(0, during & (layout.isig() | layout.icanon() | layout.echo() | layout.iexten()));
    mode.close();
    assertEquals(before, flags());
    mode.close();
    assertEquals(before, flags(), "closing twice is harmless");
  }

  @Test
  void a_typed_line_is_returned_and_the_terminal_is_cooked_again_afterwards() throws Throwable {
    final long before = flags();

    final String line = readTyping("print total\r");

    assertEquals("print total", line);
    assertEquals(before, flags());
  }

  @Test
  void backspace_and_cursor_keys_edit_the_line() throws Throwable {
    assertEquals("hello", readTyping("hexx\u007f\u007fllo\r"));
    assertEquals("abcd", readTyping("ad\u001b[D" + "bc\r"));
  }

  @Test
  void utf8_characters_arrive_intact() throws Throwable {
    assertEquals("café €", readTyping("café €\r"));
  }

  @Test
  void the_up_arrow_recalls_the_previous_line() throws Throwable {
    history.add("print 1");
    history.add("print 2");

    assertEquals("print 1", readTyping("\u001b[A\u001b[A\r"));
  }

  @Test
  void ctrl_c_cancels_the_line_instead_of_signalling_because_signal_keys_are_off()
      throws Throwable {
    assertEquals("", readTyping("half\u0003"));
  }

  @Test
  void ctrl_d_on_an_empty_line_is_end_of_input_instead_of_a_terminal_eof() throws Throwable {
    assertNull(readTyping("\u0004"));
  }

  @Test
  void typed_characters_are_not_echoed_by_the_terminal_itself() throws Throwable {
    readTyping("secret\r");

    final String drawn = screen.toString(StandardCharsets.UTF_8);
    assertTrue(drawn.contains("> secret"), "the editor draws the line it is editing");
    assertEquals(
        0,
        drawn.lines().filter(row -> row.equals("secret")).count(),
        "a bare echo of the input would appear on its own row");
  }

  @Test
  void tab_completion_runs_on_the_real_terminal() throws Throwable {
    final RawLineReader reader = reader();
    reader.setCompleter(before -> new Completion(0, List.of("breakpoints")));
    final CompletableFuture<String> line =
        CompletableFuture.supplyAsync(
            () -> {
              try {
                return reader.readLine("> ");
              } catch (final Exception e) {
                throw new IllegalStateException(e);
              }
            });
    while (!isRaw()) {
      Thread.sleep(10);
    }

    pty.type("br\t\r");

    assertEquals("breakpoints ", line.get(10, TimeUnit.SECONDS));
  }

  @Test
  void the_terminal_is_restored_even_when_reading_fails() throws Throwable {
    final long before = flags();
    final RawLineReader reader =
        new RawLineReader(
            new java.io.InputStream() {
              @Override
              public int read() throws java.io.IOException {
                throw new java.io.IOException("input broke");
              }
            },
            out,
            terminal,
            history,
            Optional.empty());

    try {
      reader.readLine("> ");
    } catch (final java.io.IOException expected) {
      assertEquals("input broke", expected.getMessage());
    }

    assertEquals(before, flags());
  }
}
