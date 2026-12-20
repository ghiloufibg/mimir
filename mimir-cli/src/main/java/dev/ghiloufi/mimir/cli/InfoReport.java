package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capability;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;
import dev.ghiloufi.mimir.session.VmInfo;
import java.util.Comparator;
import java.util.stream.Collectors;

final class InfoReport {

  private InfoReport() {}

  static String format(final VmInfo info, final int classCount, final int threadCount) {
    final VmVersion version = info.version();
    final IdSizes sizes = info.idSizes();
    final String capabilities =
        info.capabilities().supported().stream()
            .sorted(Comparator.comparingInt(Capability::ordinal))
            .map(Capability::name)
            .collect(Collectors.joining(", "));
    return """
        VM:           %s %s
        JDWP:         %d.%d
        ID sizes:     field=%d method=%d object=%d referenceType=%d frame=%d
        Classes:      %d loaded
        Threads:      %d
        Capabilities: %s
        """
        .formatted(
            version.vmName(),
            version.vmVersion(),
            version.jdwpMajor(),
            version.jdwpMinor(),
            sizes.fieldIdSize(),
            sizes.methodIdSize(),
            sizes.objectIdSize(),
            sizes.referenceTypeIdSize(),
            sizes.frameIdSize(),
            classCount,
            threadCount,
            capabilities.isEmpty() ? "none" : capabilities);
  }
}
