package dev.ghiloufi.mimir.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirConfigException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MimirConfigTest {

  @TempDir Path temp;

  private Path write(final Path dir, final String content) throws IOException {
    Files.createDirectories(dir);
    return Files.writeString(dir.resolve(MimirConfig.FILE_NAME), content);
  }

  @Test
  void defaults_apply_when_no_file_exists() {
    final MimirConfig config =
        MimirConfig.load(Optional.empty(), temp.resolve("w"), temp.resolve("h"), Map.of("a", "1"));

    assertEquals("1", config.get("a", "x"));
    assertEquals("x", config.get("missing", "x"));
  }

  @Test
  void priority_is_explicit_then_working_directory_then_home_then_defaults() throws IOException {
    final Path work = temp.resolve("work");
    final Path home = temp.resolve("home");
    write(home.resolve(".mimir"), "k=home\nonlyHome=h\nboth=home\n");
    write(work, "k=work\nboth=work\n");
    final Path explicit = write(temp.resolve("explicit"), "k=explicit\n");

    final MimirConfig config =
        MimirConfig.load(Optional.of(explicit), work, home, Map.of("k", "default", "d", "dd"));

    assertEquals("explicit", config.get("k", ""));
    assertEquals("work", config.get("both", ""));
    assertEquals("h", config.get("onlyHome", ""));
    assertEquals("dd", config.get("d", ""));
  }

  @Test
  void missing_explicit_file_is_an_error() {
    final Path missing = temp.resolve("nope.properties");

    assertThrows(
        MimirConfigException.class,
        () -> MimirConfig.load(Optional.of(missing), temp, temp, Map.of()));
  }

  @Test
  void non_integer_value_is_reported_with_its_key() {
    final MimirConfig config = MimirConfig.of(Map.of("timeout", "soon"));

    final MimirConfigException e =
        assertThrows(MimirConfigException.class, () -> config.getInt("timeout", 5));

    assertEquals("config key 'timeout' is not an integer: soon", e.getMessage());
  }

  @Test
  void integer_value_is_parsed_and_fallback_used_when_absent() {
    final MimirConfig config = MimirConfig.of(Map.of("timeout", " 30 "));

    assertEquals(30, config.getInt("timeout", 5));
    assertEquals(5, config.getInt("other", 5));
  }
}
