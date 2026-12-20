package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.core.MimirUsageException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A DAP client names a source file. The debugger needs the class: package plus file name. */
final class SourceClassNames {

  private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;");

  private SourceClassNames() {}

  static String of(final Path file) {
    final String fileName = file.getFileName().toString();
    if (!fileName.endsWith(".java")) {
      throw new MimirUsageException("not a Java source file: " + file);
    }
    final String simple = fileName.substring(0, fileName.length() - ".java".length());
    final List<String> lines;
    try {
      lines = Files.readAllLines(file);
    } catch (final IOException e) {
      throw new MimirUsageException("cannot read " + file + ": " + e.getMessage(), e);
    }
    for (final String line : lines) {
      final Matcher matcher = PACKAGE.matcher(line);
      if (matcher.find()) {
        return matcher.group(1) + "." + simple;
      }
    }
    return simple;
  }
}
