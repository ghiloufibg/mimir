package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.SourceFinder;
import dev.ghiloufi.mimir.eval.Evaluator;
import dev.ghiloufi.mimir.session.LaunchSpec;
import dev.ghiloufi.mimir.session.Launcher;
import dev.ghiloufi.mimir.session.Session;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.BufferedReader;
import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The two ways into an interactive session: attach to a running JVM, or launch one. */
final class SessionCommands {

  private SessionCommands() {}

  static void attach(
      final List<String> arguments,
      final MimirConfig config,
      final BufferedReader in,
      final PrintStream out) {
    if (arguments.size() != 1) {
      throw new MimirUsageException("usage: mimir attach <host:port | port>");
    }
    try (Debugger debugger =
        new Debugger(Connection.attach(Target.parse(arguments.get(0)), config))) {
      new Repl(debugger, in, out, sourceFinder(config), evalOptions(config)).run();
    }
  }

  static void launch(
      final List<String> arguments,
      final MimirConfig config,
      final BufferedReader in,
      final PrintStream out,
      final PrintStream err) {
    final LaunchSpec spec = parseLaunch(arguments, config);
    final Duration requestTimeout =
        Duration.ofSeconds(
            config.getInt("request.timeout.seconds", (int) Session.DEFAULT_TIMEOUT.toSeconds()));
    final int maxFrame = config.getInt("max.frame.bytes", SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    try (Launcher.Launched launched = Launcher.launch(spec, out, err, requestTimeout, maxFrame);
        Debugger debugger = new Debugger(launched.session())) {
      new Repl(debugger, in, out, sourceFinder(config), evalOptions(config)).run();
    }
  }

  private static Evaluator.Options evalOptions(final MimirConfig config) {
    return new Evaluator.Options(
        Duration.ofSeconds(config.getInt("eval.timeout.seconds", 5)),
        !config.get("eval.sideeffects", "true").equals("false"));
  }

  private static SourceFinder sourceFinder(final MimirConfig config) {
    return SourceFinder.fromPath(config.get("sourcepath", SourceFinder.DEFAULT_PATH));
  }

  static LaunchSpec parseLaunch(final List<String> arguments, final MimirConfig config) {
    String classpath = ".";
    String mainClass = null;
    final List<String> jvmArgs = new ArrayList<>();
    final List<String> programArgs = new ArrayList<>();
    for (int i = 0; i < arguments.size(); i++) {
      final String arg = arguments.get(i);
      if (mainClass != null) {
        programArgs.add(arg);
      } else if (arg.equals("--cp") || arg.equals("-cp") || arg.equals("--classpath")) {
        if (i + 1 >= arguments.size()) {
          throw new MimirUsageException(arg + " needs a value");
        }
        classpath = arguments.get(++i);
      } else if (arg.startsWith("-")) {
        jvmArgs.add(arg);
      } else {
        mainClass = arg;
      }
    }
    if (mainClass == null) {
      throw new MimirUsageException(
          "usage: mimir launch [--cp <classpath>] [jvm options] <main class> [arguments]");
    }
    return new LaunchSpec(
        LaunchSpec.currentJava(),
        jvmArgs,
        classpath,
        mainClass,
        programArgs,
        Duration.ofSeconds(config.getInt("connect.timeout.seconds", 20)));
  }
}
