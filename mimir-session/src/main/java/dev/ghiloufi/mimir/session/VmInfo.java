package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capabilities;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;

/** Immutable facts learned once during the startup sequence. */
public record VmInfo(IdSizes idSizes, VmVersion version, Capabilities capabilities) {}
