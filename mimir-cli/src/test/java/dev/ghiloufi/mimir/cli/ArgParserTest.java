package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirUsageException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ArgParserTest {

  @Test
  void command_and_arguments_are_separated() {
    final CliOptions options = ArgParser.parse(new String[] {"info", "localhost:5005", "extra"});

    assertEquals("info", options.command());
    assertEquals(List.of("localhost:5005", "extra"), options.arguments());
    assertFalse(options.traceWire());
    assertFalse(options.debug());
    assertEquals(Optional.empty(), options.configFile());
  }

  @Test
  void global_flags_work_before_and_after_the_command() {
    final CliOptions options =
        ArgParser.parse(new String[] {"--trace-wire", "info", "5005", "--debug"});

    assertTrue(options.traceWire());
    assertTrue(options.debug());
    assertEquals(List.of("5005"), options.arguments());
  }

  @Test
  void config_path_can_be_given_as_two_words_or_with_equals() {
    assertEquals(
        Optional.of(Path.of("a.properties")),
        ArgParser.parse(new String[] {"--config", "a.properties", "info"}).configFile());
    assertEquals(
        Optional.of(Path.of("b.properties")),
        ArgParser.parse(new String[] {"--config=b.properties", "info"}).configFile());
  }

  @Test
  void help_flag_selects_the_help_command() {
    assertEquals(ArgParser.HELP_COMMAND, ArgParser.parse(new String[] {"--help"}).command());
    assertEquals(ArgParser.HELP_COMMAND, ArgParser.parse(new String[] {"-h"}).command());
  }

  @Test
  void missing_command_is_a_usage_error() {
    final MimirUsageException e =
        assertThrows(MimirUsageException.class, () -> ArgParser.parse(new String[] {"--debug"}));

    assertEquals("missing command", e.getMessage());
  }

  @Test
  void unknown_option_is_a_usage_error() {
    final MimirUsageException e =
        assertThrows(
            MimirUsageException.class, () -> ArgParser.parse(new String[] {"--nope", "x"}));

    assertEquals("unknown option --nope", e.getMessage());
  }

  @Test
  void config_without_a_value_is_a_usage_error() {
    assertThrows(
        MimirUsageException.class, () -> ArgParser.parse(new String[] {"info", "--config"}));
  }
}
