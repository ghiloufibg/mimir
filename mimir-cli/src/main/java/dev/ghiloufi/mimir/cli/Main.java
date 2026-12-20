package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.core.log.MimirLogging;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Map;

public final class Main {

  public static final int EXIT_OK = 0;
  public static final int EXIT_USER_ERROR = 1;
  public static final int EXIT_CONNECTION_FAILURE = 2;

  private static final String USAGE =
      """
      usage: mimir [--trace-wire] [--debug] [--config <file>] <command> [arguments]

      commands:
        info <host:port | port>   print VM version, loaded classes and threads
        threads <target>          list threads with their state
        classes <target> [filter] list loaded classes, optionally filtered by name
        help                      show this text
      """;

  private Main() {}

  public static void main(final String[] args) {
    System.exit(run(args, System.out, System.err));
  }

  static int run(final String[] args, final PrintStream out, final PrintStream err) {
    CliOptions options = null;
    try {
      options = ArgParser.parse(args);
      MimirLogging.configure(options.debug(), options.traceWire());
      final MimirConfig config =
          MimirConfig.load(
              options.configFile(),
              Path.of("").toAbsolutePath(),
              Path.of(System.getProperty("user.home")),
              Map.of());
      switch (options.command()) {
        case ArgParser.HELP_COMMAND -> out.print(USAGE);
        case "info" -> InfoCommand.run(options.arguments(), config, out);
        case "threads" -> ListCommands.threads(options.arguments(), config, out);
        case "classes" -> ListCommands.classes(options.arguments(), config, out);
        default -> throw new MimirUsageException("unknown command '" + options.command() + "'");
      }
      return EXIT_OK;
    } catch (final MimirConnectionException e) {
      err.println("mimir: " + e.getMessage());
      return EXIT_CONNECTION_FAILURE;
    } catch (final MimirUsageException e) {
      err.println("mimir: " + e.getMessage());
      err.print(USAGE);
      return EXIT_USER_ERROR;
    } catch (final MimirException e) {
      err.println("mimir: " + e.getMessage());
      return EXIT_USER_ERROR;
    } catch (final RuntimeException e) {
      err.println("mimir: unexpected " + e.getClass().getSimpleName() + ": " + e.getMessage());
      if (options != null && options.debug()) {
        e.printStackTrace(err);
      }
      return EXIT_USER_ERROR;
    }
  }
}
