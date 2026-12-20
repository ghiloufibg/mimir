package dev.ghiloufi.mimir.core.config;

import dev.ghiloufi.mimir.core.MimirConfigException;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

public final class MimirConfig {

  public static final String FILE_NAME = "mimir.properties";

  private final Map<String, String> values;

  private MimirConfig(final Map<String, String> values) {
    this.values = Map.copyOf(values);
  }

  public static MimirConfig of(final Map<String, String> values) {
    return new MimirConfig(values);
  }

  /** Resolution order, highest priority first: explicit file, working directory, home, defaults. */
  public static MimirConfig load(
      final Optional<Path> explicit,
      final Path workingDirectory,
      final Path home,
      final Map<String, String> defaults) {
    final Map<String, String> merged = new HashMap<>(defaults);
    readIfPresent(home.resolve(".mimir").resolve(FILE_NAME), merged);
    readIfPresent(workingDirectory.resolve(FILE_NAME), merged);
    explicit.ifPresent(
        path -> {
          if (!Files.isRegularFile(path)) {
            throw new MimirConfigException("config file not found: " + path);
          }
          readIfPresent(path, merged);
        });
    return new MimirConfig(merged);
  }

  /** A copy with one value replaced, for settings given on the command line. */
  public MimirConfig with(final String key, final String value) {
    final Map<String, String> copy = new HashMap<>(values);
    copy.put(key, value);
    return new MimirConfig(copy);
  }

  public Optional<String> get(final String key) {
    return Optional.ofNullable(values.get(key));
  }

  public String get(final String key, final String fallback) {
    return values.getOrDefault(key, fallback);
  }

  public int getInt(final String key, final int fallback) {
    final String raw = values.get(key);
    if (raw == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(raw.trim());
    } catch (final NumberFormatException e) {
      throw new MimirConfigException("config key '" + key + "' is not an integer: " + raw, e);
    }
  }

  private static void readIfPresent(final Path file, final Map<String, String> target) {
    if (!Files.isRegularFile(file)) {
      return;
    }
    final Properties properties = new Properties();
    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      properties.load(reader);
    } catch (final IOException e) {
      throw new MimirConfigException("cannot read config file " + file + ": " + e.getMessage(), e);
    }
    properties.forEach((key, value) -> target.put(key.toString(), value.toString()));
  }
}
