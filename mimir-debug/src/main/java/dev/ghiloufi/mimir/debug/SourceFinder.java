package dev.ghiloufi.mimir.debug;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Finds source files for classes by searching a path, the way javac's -sourcepath does. */
public final class SourceFinder {

  public static final String DEFAULT_PATH =
      String.join(File.pathSeparator, ".", "src/main/java", "src/test/java");

  private final List<Path> roots;

  public SourceFinder(final List<Path> roots) {
    this.roots = List.copyOf(roots);
  }

  public static SourceFinder fromPath(final String sourcePath) {
    return new SourceFinder(
        Arrays.stream(sourcePath.split(java.util.regex.Pattern.quote(File.pathSeparator)))
            .filter(part -> !part.isBlank())
            .map(Path::of)
            .toList());
  }

  public List<Path> roots() {
    return roots;
  }

  /**
   * The file name comes from the class's SourceFile attribute and the directory from its package,
   * so Outer$Inner is found in Outer's file.
   */
  public Optional<Path> find(final String className, final String fileName) {
    final int lastDot = className.lastIndexOf('.');
    final String packagePath = lastDot < 0 ? "" : className.substring(0, lastDot).replace('.', '/');
    for (final Path root : roots) {
      final Path candidate = root.resolve(packagePath).resolve(fileName);
      if (Files.isRegularFile(candidate)) {
        return Optional.of(candidate);
      }
    }
    return Optional.empty();
  }

  public Optional<List<String>> read(final Path file) {
    try {
      return Optional.of(Files.readAllLines(file));
    } catch (final IOException e) {
      return Optional.empty();
    }
  }
}
