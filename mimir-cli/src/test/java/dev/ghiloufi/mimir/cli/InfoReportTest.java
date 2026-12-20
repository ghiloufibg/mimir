package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capabilities;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capability;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;
import dev.ghiloufi.mimir.session.VmInfo;
import java.util.Set;
import org.junit.jupiter.api.Test;

class InfoReportTest {

  private static final VmVersion VERSION =
      new VmVersion("Java Debug Wire Protocol", 21, 0, "25.0.1", "OpenJDK 64-Bit Server VM");

  @Test
  void report_lists_version_sizes_counts_and_capabilities() {
    final VmInfo info =
        new VmInfo(
            IdSizes.uniform(8),
            VERSION,
            new Capabilities(
                Set.of(Capability.CAN_REDEFINE_CLASSES, Capability.CAN_GET_BYTECODES)));

    assertEquals(
        """
        VM:           OpenJDK 64-Bit Server VM 25.0.1
        JDWP:         21.0
        ID sizes:     field=8 method=8 object=8 referenceType=8 frame=8
        Classes:      412 loaded
        Threads:      9
        Capabilities: CAN_GET_BYTECODES, CAN_REDEFINE_CLASSES
        """,
        InfoReport.format(info, 412, 9));
  }

  @Test
  void report_says_none_when_no_capability_is_supported() {
    final VmInfo info = new VmInfo(IdSizes.uniform(4), VERSION, new Capabilities(Set.of()));

    assertTrue(InfoReport.format(info, 0, 0).endsWith("Capabilities: none\n"));
  }
}
