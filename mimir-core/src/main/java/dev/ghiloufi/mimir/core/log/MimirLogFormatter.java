package dev.ghiloufi.mimir.core.log;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.logging.Formatter;
import java.util.logging.LogRecord;

public final class MimirLogFormatter extends Formatter {

  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

  private final ZoneId zone;

  public MimirLogFormatter() {
    this(ZoneId.systemDefault());
  }

  public MimirLogFormatter(final ZoneId zone) {
    this.zone = zone;
  }

  @Override
  public String format(final LogRecord record) {
    final StringBuilder line =
        new StringBuilder()
            .append(TIME.format(record.getInstant().atZone(zone)))
            .append(' ')
            .append(record.getLevel().getName())
            .append(" [")
            .append(record.getLoggerName())
            .append("] ")
            .append(formatMessage(record));
    final Throwable thrown = record.getThrown();
    if (thrown != null) {
      line.append(" (").append(thrown.getClass().getSimpleName()).append(": ");
      line.append(thrown.getMessage()).append(')');
    }
    return line.append(System.lineSeparator()).toString();
  }
}
