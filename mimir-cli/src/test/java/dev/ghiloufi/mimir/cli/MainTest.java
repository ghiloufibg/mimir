package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.transport.JdwpListener;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MainTest {

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int run(final String... args) {
    return Main.run(
        args,
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  private String err() {
    return errBytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void help_prints_usage_and_succeeds() {
    assertEquals(Main.EXIT_OK, run("--help"));
    assertTrue(out().contains("usage: mimir"));
  }

  @Test
  void missing_command_prints_a_one_line_error_then_usage() {
    assertEquals(Main.EXIT_USER_ERROR, run());
    assertTrue(err().startsWith("mimir: missing command"));
    assertTrue(err().contains("usage: mimir"));
  }

  @Test
  void unknown_command_is_a_user_error() {
    assertEquals(Main.EXIT_USER_ERROR, run("fly"));
    assertTrue(err().startsWith("mimir: unknown command 'fly'"));
  }

  @Test
  void info_without_a_target_is_a_user_error() {
    assertEquals(Main.EXIT_USER_ERROR, run("info"));
    assertTrue(err().contains("usage: mimir info"));
  }

  @Test
  void info_with_a_bad_port_is_a_user_error() {
    assertEquals(Main.EXIT_USER_ERROR, run("info", "host:notaport"));
    assertTrue(err().contains("invalid port"));
  }

  @Test
  void info_on_a_closed_port_is_a_connection_failure_without_a_stack_trace() {
    final int closedPort;
    try (JdwpListener listener = JdwpListener.open(0)) {
      closedPort = listener.port();
    }

    assertEquals(Main.EXIT_CONNECTION_FAILURE, run("info", "127.0.0.1:" + closedPort));
    assertTrue(err().startsWith("mimir: cannot connect to 127.0.0.1:" + closedPort));
    assertEquals(1, err().lines().count());
  }

  @Test
  void missing_explicit_config_file_is_a_user_error() {
    assertEquals(Main.EXIT_USER_ERROR, run("--config", "does-not-exist.properties", "help"));
    assertTrue(err().contains("config file not found"));
  }
}
