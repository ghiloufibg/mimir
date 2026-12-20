package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirUsageException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class ArgParser {

  public static final String HELP_COMMAND = "help";

  private ArgParser() {}

  /**
   * Global flags may appear anywhere. The first plain word is the command, the rest are its
   * arguments.
   */
  public static CliOptions parse(final String[] args) {
    boolean traceWire = false;
    boolean debug = false;
    Optional<Path> config = Optional.empty();
    Optional<String> sourcePath = Optional.empty();
    String command = null;
    final List<String> arguments = new ArrayList<>();

    for (int i = 0; i < args.length; i++) {
      final String arg = args[i];
      switch (arg) {
        case "--trace-wire" -> traceWire = true;
        case "--debug" -> debug = true;
        case "--sourcepath" -> {
          if (i + 1 >= args.length) {
            throw new MimirUsageException("--sourcepath needs a path");
          }
          sourcePath = Optional.of(args[++i]);
        }
        case "-h", "--help" -> command = HELP_COMMAND;
        case "--config" -> {
          if (i + 1 >= args.length) {
            throw new MimirUsageException("--config needs a file path");
          }
          config = Optional.of(Path.of(args[++i]));
        }
        default -> {
          if (arg.startsWith("--config=")) {
            config = Optional.of(Path.of(arg.substring("--config=".length())));
          } else if (arg.startsWith("-") && arg.length() > 1 && command == null) {
            throw new MimirUsageException("unknown option " + arg);
          } else if (command == null) {
            command = arg;
          } else {
            arguments.add(arg);
          }
        }
      }
    }
    if (command == null) {
      throw new MimirUsageException("missing command");
    }
    return new CliOptions(traceWire, debug, config, sourcePath, command, arguments);
  }
}
