package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capabilities;
import dev.ghiloufi.mimir.protocol.command.VmCommands.CapabilitiesNew;
import dev.ghiloufi.mimir.protocol.command.VmCommands.IdSizesQuery;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Version;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;
import dev.ghiloufi.mimir.transport.JdwpTransport;

public final class StartupSequence {

  public record Result(VmInfo info, SyncChannel channel) {}

  private StartupSequence() {}

  /** IDSizes must come first: every later codec needs the ID widths it announces. */
  public static Result run(final JdwpTransport transport) {
    final SyncChannel channel = new SyncChannel(transport);
    final IdSizes sizes = channel.send(new IdSizesQuery());
    channel.useIdSizes(sizes);
    final VmVersion version = channel.send(new Version());
    final Capabilities capabilities = channel.send(new CapabilitiesNew());
    return new Result(new VmInfo(sizes, version, capabilities), channel);
  }
}
