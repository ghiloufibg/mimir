package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.core.log.MimirLogging;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;

public final class Main {

  public static final int EXIT_OK = 0;
  public static final int EXIT_USER_ERROR = 1;
  public static final int EXIT_CONNECTION_FAILURE = 2;

  private static final String USAGE =
      """
      usage: mimir [--trace-wire] [--debug] [--config <file>] [--sourcepath <dirs>] <command> [arguments]

      commands:
        info <host:port | port>   print VM version, loaded classes and threads
        threads <target>          list threads with their state
        classes <target> [filter] list loaded classes, optionally filtered by name
        attach <target>           debug a running JVM interactively
        launch [--cp <path>] [jvm options] <main class> [args]
                                  start a JVM under the debugger
        dap [--port <number>]     run a Debug Adapter Protocol server (stdio, or a loopback port)
        help                      show this text

      inside attach and launch: break, catch, delete, continue, step, next, finish,
      where, frame, locals, list, threads, help, quit
      """;

  private Main() {}

  public static void main(final String[] args) {
    System.exit(run(args, System.in, System.out, System.err));
  }

  private static void withReader(
      final InputStream input,
      final BufferedReader lines,
      final PrintStream out,
      final MimirConfig config,
      final Consumer<LineReader> session) {
    final LineReader reader = LineReaders.open(input, lines, out, config);
    try {
      session.accept(reader);
    } finally {
      reader.close();
    }
  }

  static int run(final String[] args, final PrintStream out, final PrintStream err) {
    return run(args, InputStream.nullInputStream(), out, err);
  }

  static int run(
      final String[] args, final InputStream input, final PrintStream out, final PrintStream err) {
    final BufferedReader in =
        new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    CliOptions options = null;
    try {
      options = ArgParser.parse(args);
      final CliOptions parsed = options;
      MimirLogging.configure(options.debug(), options.traceWire());
      final MimirConfig config =
          MimirConfig.load(
              options.configFile(),
              Path.of("").toAbsolutePath(),
              Path.of(System.getProperty("user.home")),
              Map.of());
      final MimirConfig effective =
          options.sourcePath().map(path -> config.with("sourcepath", path)).orElse(config);
      switch (options.command()) {
        case ArgParser.HELP_COMMAND -> out.print(USAGE);
        case "info" -> InfoCommand.run(options.arguments(), config, out);
        case "threads" -> ListCommands.threads(options.arguments(), effective, out);
        case "classes" -> ListCommands.classes(options.arguments(), config, out);
        case "attach" ->
            withReader(
                input,
                in,
                out,
                effective,
                reader -> SessionCommands.attach(parsed.arguments(), effective, reader, out));
        case "launch" ->
            withReader(
                input,
                in,
                out,
                effective,
                reader -> SessionCommands.launch(parsed.arguments(), effective, reader, out, err));
        case "dap" -> DapCommand.run(options.arguments(), input, out, err);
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
