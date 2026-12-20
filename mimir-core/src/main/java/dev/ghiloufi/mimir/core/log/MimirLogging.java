package dev.ghiloufi.mimir.core.log;

import java.util.logging.ConsoleHandler;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class MimirLogging {

  public static final String ROOT_LOGGER = "mimir";
  public static final String WIRE_LOGGER = "mimir.wire";

  private MimirLogging() {}

  public static void configure(final boolean debug, final boolean traceWire) {
    final Logger root = Logger.getLogger(ROOT_LOGGER);
    root.setUseParentHandlers(false);
    for (final Handler existing : root.getHandlers()) {
      root.removeHandler(existing);
    }
    final ConsoleHandler handler = new ConsoleHandler();
    handler.setFormatter(new MimirLogFormatter());
    handler.setLevel(Level.ALL);
    root.addHandler(handler);
    root.setLevel(debug ? Level.FINE : Level.INFO);
    // System.Logger.Level.TRACE maps to FINER, so wire tracing is independent of general verbosity
    Logger.getLogger(WIRE_LOGGER).setLevel(traceWire ? Level.FINER : Level.INFO);
  }
}
