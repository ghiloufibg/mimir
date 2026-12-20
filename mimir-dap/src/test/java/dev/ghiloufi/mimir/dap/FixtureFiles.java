package dev.ghiloufi.mimir.dap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Locations inside the fixtures, found through "// BP:name" markers instead of line numbers. */
final class FixtureFiles {

  static final String PACKAGE = "dev.ghiloufi.mimir.fixtures.";

  private FixtureFiles() {}

  static Path source(final String simpleClassName) {
    return Path.of(System.getProperty("fixtures.src.dir"))
        .resolve("dev/ghiloufi/mimir/fixtures")
        .resolve(simpleClassName + ".java")
        .toAbsolutePath()
        .normalize();
  }

  static int line(final String simpleClassName, final String marker) {
    try {
      final List<String> lines = Files.readAllLines(source(simpleClassName));
      for (int i = 0; i < lines.size(); i++) {
        if (lines.get(i).contains("// BP:" + marker)) {
          return i + 1;
        }
      }
    } catch (final IOException e) {
      throw new IllegalStateException(e);
    }
    throw new IllegalArgumentException("no marker " + marker + " in " + simpleClassName);
  }
}
