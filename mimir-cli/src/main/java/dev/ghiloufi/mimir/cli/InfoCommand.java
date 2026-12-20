package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllClassesWithGeneric;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllThreads;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Dispose;
import dev.ghiloufi.mimir.session.StartupSequence;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;

final class InfoCommand {

  private InfoCommand() {}

  static void run(final List<String> arguments, final MimirConfig config, final PrintStream out) {
    if (arguments.size() != 1) {
      throw new MimirUsageException("usage: mimir info <host:port | port>");
    }
    final Target target = Target.parse(arguments.get(0));
    final Duration timeout = Duration.ofSeconds(config.getInt("connect.timeout.seconds", 10));
    final int maxFrame = config.getInt("max.frame.bytes", SocketTransport.DEFAULT_MAX_FRAME_BYTES);

    try (SocketTransport transport =
        SocketTransport.connect(target.host(), target.port(), timeout, maxFrame)) {
      final StartupSequence.Result startup = StartupSequence.run(transport);
      final int classCount = startup.channel().send(new AllClassesWithGeneric()).size();
      final int threadCount = startup.channel().send(new AllThreads()).size();
      // Dispose detaches and lets a target started with suspend=y continue running.
      startup.channel().send(new Dispose());
      out.print(InfoReport.format(startup.info(), classCount, threadCount));
    }
  }
}
