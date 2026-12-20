package dev.ghiloufi.mimir.cli;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

public record CliOptions(
    boolean traceWire,
    boolean debug,
    Optional<Path> configFile,
    Optional<String> sourcePath,
    String command,
    List<String> arguments) {

  public CliOptions {
    arguments = List.copyOf(arguments);
  }
}
