package dev.ghiloufi.mimir.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;

/** Line input with no editing: whatever the terminal or the pipe delivers, one line at a time. */
public final class PlainLineReader implements LineReader {

  private final BufferedReader in;
  private final PrintStream out;

  public PlainLineReader(final BufferedReader in, final PrintStream out) {
    this.in = in;
    this.out = out;
  }

  @Override
  public String readLine(final String prompt) throws IOException {
    out.print(prompt);
    out.flush();
    return in.readLine();
  }
}
