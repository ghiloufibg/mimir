package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.cli.terminal.Completer;
import java.io.IOException;

/** Reads one line of user input, showing the prompt. The plain version needs no terminal. */
public interface LineReader {

  /** Null at end of input. An empty string means the line was cancelled. */
  String readLine(String prompt) throws IOException;

  /** Offers tab completion where the reader supports it. Others ignore it. */
  default void setCompleter(final Completer completer) {}

  /** Releases the terminal and saves history, where there is any. */
  default void close() {}
}
