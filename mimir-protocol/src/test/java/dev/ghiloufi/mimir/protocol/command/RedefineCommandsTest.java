package dev.ghiloufi.mimir.protocol.command;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.RedefineCommands.ClassDefinition;
import dev.ghiloufi.mimir.protocol.command.RedefineCommands.RedefineClasses;
import java.util.List;
import org.junit.jupiter.api.Test;

class RedefineCommandsTest {

  @Test
  void request_has_the_golden_bytes() {
    final RedefineClasses command =
        new RedefineClasses(
            List.of(
                new ClassDefinition(
                    new ReferenceTypeId(5), new byte[] {(byte) 0xCA, (byte) 0xFE})));

    final CommandPacket packet = Commands.toPacket(1, command, IdSizes.uniform(8));

    assertEquals(1, packet.commandSet());
    assertEquals(18, packet.command());
    assertEquals(
        "00 00 00 01 00 00 00 00 00 00 00 05 00 00 00 02 CA FE", TestBytes.hex(packet.data()));
  }

  @Test
  void several_classes_are_written_in_order() {
    final RedefineClasses command =
        new RedefineClasses(
            List.of(
                new ClassDefinition(new ReferenceTypeId(1), new byte[] {1}),
                new ClassDefinition(new ReferenceTypeId(2), new byte[] {2, 3})));

    assertEquals(
        "00 00 00 02 00 01 00 00 00 01 01 00 02 00 00 00 02 02 03",
        TestBytes.hex(Commands.toPacket(1, command, IdSizes.uniform(2)).data()));
  }

  @Test
  void class_bytes_are_defensively_copied_and_compared_by_content() {
    final byte[] source = {1, 2, 3};
    final ClassDefinition definition = new ClassDefinition(new ReferenceTypeId(1), source);

    source[0] = 9;
    definition.classFile()[1] = 9;

    assertArrayEquals(new byte[] {1, 2, 3}, definition.classFile());
    assertEquals(definition, new ClassDefinition(new ReferenceTypeId(1), new byte[] {1, 2, 3}));
    assertNotEquals(definition, new ClassDefinition(new ReferenceTypeId(1), new byte[] {1}));
  }

  @Test
  void the_reply_carries_no_data() {
    assertSame(
        Ack.INSTANCE,
        Commands.decodeReply(
            new RedefineClasses(List.of()),
            new ReplyPacket(1, 0, new byte[0]),
            IdSizes.uniform(8)));
  }

  @Test
  void redefinition_does_not_resume_the_target() {
    assertFalse(new RedefineClasses(List.of()).resumesExecution());
  }
}
