package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.TypeNames;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.model.FanOut;
import dev.ghiloufi.mimir.model.ThreadMirror;
import dev.ghiloufi.mimir.model.VmMirror;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.ThreadStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.session.Session;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;

/** One-shot listing commands: attach, print, detach. */
final class ListCommands {

  private static final int DEFAULT_CLASS_LIMIT = 100;

  private ListCommands() {}

  static void threads(
      final List<String> arguments, final MimirConfig config, final PrintStream out) {
    if (arguments.size() != 1) {
      throw new MimirUsageException("usage: mimir threads <host:port | port>");
    }
    try (Session session = Connection.attach(Target.parse(arguments.get(0)), config)) {
      final VmMirror vm = new VmMirror(session);
      final List<ThreadMirror> threads = vm.threads();
      final List<ThreadStatus> statuses =
          FanOut.map(threads, ThreadMirror::status, Duration.ofSeconds(10));
      for (int i = 0; i < threads.size(); i++) {
        final ThreadStatus status = statuses.get(i);
        out.printf(
            "#%d  %-30s %s%s%n",
            threads.get(i).id().value(),
            threads.get(i).name(),
            status.state(),
            status.suspended() ? " (suspended)" : "");
      }
      session.detach();
    }
  }

  static void classes(
      final List<String> arguments, final MimirConfig config, final PrintStream out) {
    if (arguments.isEmpty() || arguments.size() > 2) {
      throw new MimirUsageException("usage: mimir classes <host:port | port> [name-filter]");
    }
    final String filter = arguments.size() == 2 ? arguments.get(1) : "";
    try (Session session = Connection.attach(Target.parse(arguments.get(0)), config)) {
      final List<String> names =
          new VmMirror(session)
              .classes().stream()
                  .map(ClassInfo::signature)
                  .map(TypeNames::fromSignature)
                  .filter(name -> name.contains(filter))
                  .sorted()
                  .toList();
      names.stream().limit(DEFAULT_CLASS_LIMIT).forEach(out::println);
      if (names.size() > DEFAULT_CLASS_LIMIT) {
        out.printf(
            "... %d more (narrow it with a name filter)%n", names.size() - DEFAULT_CLASS_LIMIT);
      }
      out.printf(
          "%d classes%s%n", names.size(), filter.isEmpty() ? "" : " matching '" + filter + "'");
      session.detach();
    }
  }
}
