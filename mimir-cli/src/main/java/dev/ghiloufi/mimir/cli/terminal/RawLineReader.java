package dev.ghiloufi.mimir.cli.terminal;

import dev.ghiloufi.mimir.cli.LineReader;
import dev.ghiloufi.mimir.cli.terminal.LineEditor.Outcome;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** Line input with cursor movement, history and tab completion, on a terminal in raw mode. */
public final class RawLineReader implements LineReader {

  private final KeyDecoder decoder;
  private final PrintStream out;
  private final RawTerminal terminal;
  private final History history;
  private final Optional<Path> historyFile;
  private final AtomicReference<RawTerminal.Mode> active = new AtomicReference<>();
  private volatile Completer completer = beforeCursor -> Completer.Completion.none();

  public RawLineReader(
      final InputStream in,
      final PrintStream out,
      final RawTerminal terminal,
      final History history,
      final Optional<Path> historyFile) {
    this.decoder = new KeyDecoder(in);
    this.out = out;
    this.terminal = terminal;
    this.history = history;
    this.historyFile = historyFile;
    // A JVM that dies mid-line must not leave the user's shell without echo.
    Runtime.getRuntime().addShutdownHook(new Thread(this::restoreTerminal));
  }

  /** Empty unless input is a real terminal on a system with termios. */
  public static Optional<RawLineReader> openIfInteractive(
      final InputStream in,
      final PrintStream out,
      final Optional<Path> historyFile,
      final int historySize) {
    final Console console = System.console();
    if (console == null || !console.isTerminal()) {
      return Optional.empty();
    }
    return UnixTerminal.open()
        .map(
            terminal ->
                new RawLineReader(
                    in,
                    out,
                    terminal,
                    historyFile
                        .map(file -> History.load(file, historySize))
                        .orElseGet(() -> new History(historySize)),
                    historyFile));
  }

  @Override
  public void setCompleter(final Completer completer) {
    this.completer = completer;
  }

  @Override
  public String readLine(final String prompt) throws IOException {
    final LineEditor editor =
        new LineEditor(
            prompt, history, beforeCursor -> completer.complete(beforeCursor), out::print);
    active.set(terminal.enterRaw());
    try {
      editor.start();
      out.flush();
      while (true) {
        final Outcome outcome = editor.handle(decoder.next());
        out.flush();
        switch (outcome) {
          case EDITING -> {}
          case ACCEPTED -> {
            return editor.text();
          }
          case CANCELLED -> {
            return "";
          }
          case EOF -> {
            return null;
          }
        }
      }
    } finally {
      restoreTerminal();
    }
  }

  @Override
  public void close() {
    restoreTerminal();
    historyFile.ifPresent(history::save);
  }

  private void restoreTerminal() {
    final RawTerminal.Mode mode = active.getAndSet(null);
    if (mode != null) {
      mode.close();
    }
  }
}
