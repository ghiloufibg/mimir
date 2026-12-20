package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.cli.terminal.History;
import dev.ghiloufi.mimir.cli.terminal.RawLineReader;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Optional;

/** Chooses between the editing reader and the plain one. */
final class LineReaders {

  private static final String NO_HISTORY = "none";

  private LineReaders() {}

  /**
   * Raw mode needs the real standard input to be a terminal. Any other stream, such as a pipe or a
   * test's scripted input, gets plain line input, so scripts and tests behave identically
   * everywhere.
   */
  static LineReader open(
      final InputStream input,
      final BufferedReader lines,
      final PrintStream out,
      final MimirConfig config) {
    if (input == System.in) {
      final Optional<RawLineReader> editing =
          RawLineReader.openIfInteractive(
              System.in,
              out,
              historyFile(config),
              config.getInt("history.size", History.DEFAULT_MAX_ENTRIES));
      if (editing.isPresent()) {
        return editing.get();
      }
    }
    return new PlainLineReader(lines, out);
  }

  static Optional<Path> historyFile(final MimirConfig config) {
    final String configured = config.get("history.file", "");
    if (configured.equals(NO_HISTORY)) {
      return Optional.empty();
    }
    return Optional.of(
        configured.isEmpty()
            ? Path.of(System.getProperty("user.home"), ".mimir", "history")
            : Path.of(configured));
  }
}
