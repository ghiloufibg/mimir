package dev.ghiloufi.mimir.core.log;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.Test;

class MimirLogFormatterTest {

  private final MimirLogFormatter formatter = new MimirLogFormatter(ZoneOffset.UTC);

  private LogRecord record(final Level level, final String message) {
    final LogRecord record = new LogRecord(level, message);
    record.setLoggerName("mimir.wire");
    record.setInstant(Instant.parse("2026-01-02T03:04:05.678Z"));
    return record;
  }

  @Test
  void formats_time_level_logger_and_message() {
    final String line = formatter.format(record(Level.INFO, "connected"));

    assertEquals("03:04:05.678 INFO [mimir.wire] connected" + System.lineSeparator(), line);
  }

  @Test
  void appends_one_line_summary_of_the_cause() {
    final LogRecord record = record(Level.WARNING, "failed");
    record.setThrown(new IllegalStateException("bad state"));

    final String line = formatter.format(record);

    assertEquals(
        "03:04:05.678 WARNING [mimir.wire] failed (IllegalStateException: bad state)"
            + System.lineSeparator(),
        line);
  }
}
