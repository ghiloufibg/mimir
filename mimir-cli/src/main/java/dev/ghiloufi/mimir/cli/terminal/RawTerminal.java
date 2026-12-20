package dev.ghiloufi.mimir.cli.terminal;

/**
 * A terminal that can be switched into raw mode: no line buffering, no echo, keys delivered at
 * once.
 */
public interface RawTerminal {

  /** Raw mode lasts until the returned handle is closed, which puts the terminal back. */
  Mode enterRaw();

  interface Mode extends AutoCloseable {
    @Override
    void close();
  }
}
