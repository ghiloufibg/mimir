package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirUsageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TargetTest {

  @Test
  void host_and_port_are_split_on_the_last_colon() {
    assertEquals(new Target("example.org", 5005), Target.parse("example.org:5005"));
  }

  @Test
  void bare_port_means_loopback() {
    assertEquals(new Target("127.0.0.1", 8000), Target.parse("8000"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "abc", "host:", ":5005", "host:0", "host:65536", "host:-1", "host:x"})
  void invalid_targets_are_usage_errors(final String text) {
    assertThrows(MimirUsageException.class, () -> Target.parse(text));
  }
}
