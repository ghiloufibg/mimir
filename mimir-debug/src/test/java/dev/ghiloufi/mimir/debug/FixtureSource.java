package dev.ghiloufi.mimir.debug;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Finds the line of a "// BP:name" marker, so tests never hard-code line numbers. */
public final class FixtureSource {

  private FixtureSource() {}

  public static int line(final String simpleClassName, final String marker) {
    final Path file =
        Path.of(System.getProperty("fixtures.src.dir"))
            .resolve("dev/ghiloufi/mimir/fixtures")
            .resolve(simpleClassName + ".java");
    try {
      final List<String> lines = Files.readAllLines(file);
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

  public static String className(final String simpleClassName) {
    return "dev.ghiloufi.mimir.fixtures." + simpleClassName;
  }
}
