package dev.ghiloufi.mimir.protocol.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllClassesWithGeneric;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllThreads;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capabilities;
import dev.ghiloufi.mimir.protocol.command.VmCommands.CapabilitiesNew;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capability;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Exit;
import dev.ghiloufi.mimir.protocol.command.VmCommands.IdSizesQuery;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Resume;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Version;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VmCommandsTest {

  private static ReplyPacket reply(final JdwpWriter data) {
    return new ReplyPacket(1, 0, data.toByteArray());
  }

  @Test
  void id_sizes_command_is_encoded_before_any_sizes_are_known() {
    final CommandPacket packet = Commands.toPacket(1, new IdSizesQuery(), IdSizes.UNSET);

    assertEquals(1, packet.commandSet());
    assertEquals(7, packet.command());
    assertEquals(0, packet.data().length);
  }

  @Test
  void id_sizes_reply_is_decoded_without_sizes() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET);
    data.writeInt(8).writeInt(8).writeInt(4).writeInt(8).writeInt(2);

    final IdSizes sizes = Commands.decodeReply(new IdSizesQuery(), reply(data), IdSizes.UNSET);

    assertEquals(new IdSizes(8, 8, 4, 8, 2), sizes);
  }

  @Test
  void id_sizes_reply_with_an_absurd_width_is_rejected() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET);
    data.writeInt(8).writeInt(8).writeInt(99).writeInt(8).writeInt(8);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new IdSizesQuery(), reply(data), IdSizes.UNSET));
  }

  @Test
  void version_reply_is_decoded() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET);
    data.writeString("Java Debug Wire Protocol").writeInt(21).writeInt(0);
    data.writeString("25.0.1").writeString("OpenJDK 64-Bit Server VM");

    final VmVersion version = Commands.decodeReply(new Version(), reply(data), IdSizes.UNSET);

    assertEquals(
        new VmVersion("Java Debug Wire Protocol", 21, 0, "25.0.1", "OpenJDK 64-Bit Server VM"),
        version);
  }

  @Test
  void truncated_version_reply_is_a_protocol_error() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET).writeString("only a description");

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new Version(), reply(data), IdSizes.UNSET));
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void all_threads_reply_is_decoded_at_each_id_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(2);
    data.writeThreadId(new ThreadId(0x11)).writeThreadId(new ThreadId(0x22));

    final List<ThreadId> threads = Commands.decodeReply(new AllThreads(), reply(data), sizes);

    assertEquals(List.of(new ThreadId(0x11), new ThreadId(0x22)), threads);
  }

  @Test
  void all_threads_reply_with_a_count_exceeding_the_payload_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(1_000_000);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new AllThreads(), reply(data), sizes));
  }

  @Test
  void all_threads_reply_with_a_negative_count_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(-1);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new AllThreads(), reply(data), sizes));
  }

  @Test
  void all_classes_with_generic_reply_is_decoded() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(2);
    data.writeByte(1).writeReferenceTypeId(new ReferenceTypeId(100));
    data.writeString("Ljava/lang/String;").writeString("").writeInt(7);
    data.writeByte(2).writeReferenceTypeId(new ReferenceTypeId(101));
    data.writeString("Ljava/util/List;").writeString("<E:Ljava/lang/Object;>").writeInt(3);

    final List<ClassInfo> classes =
        Commands.decodeReply(new AllClassesWithGeneric(), reply(data), sizes);

    assertEquals(2, classes.size());
    assertEquals(
        new ClassInfo(
            TypeTag.CLASS,
            new ReferenceTypeId(100),
            "Ljava/lang/String;",
            "",
            Set.of(ClassStatus.VERIFIED, ClassStatus.PREPARED, ClassStatus.INITIALIZED)),
        classes.get(0));
    assertEquals(TypeTag.INTERFACE, classes.get(1).typeTag());
    assertEquals(Set.of(ClassStatus.VERIFIED, ClassStatus.PREPARED), classes.get(1).status());
  }

  @Test
  void class_with_an_unknown_type_tag_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(1);
    data.writeByte(9).writeReferenceTypeId(new ReferenceTypeId(1));
    data.writeString("LX;").writeString("").writeInt(1);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new AllClassesWithGeneric(), reply(data), sizes));
  }

  @Test
  void capabilities_flags_follow_declaration_order() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET);
    for (int i = 0; i < 32; i++) {
      data.writeBoolean(i == 1 || i == 7);
    }

    final Capabilities caps =
        Commands.decodeReply(new CapabilitiesNew(), reply(data), IdSizes.UNSET);

    assertEquals(
        Set.of(Capability.CAN_WATCH_FIELD_ACCESS, Capability.CAN_REDEFINE_CLASSES),
        caps.supported());
    assertTrue(caps.has(Capability.CAN_REDEFINE_CLASSES));
    assertFalse(caps.has(Capability.CAN_POP_FRAMES));
  }

  @Test
  void short_capabilities_reply_counts_missing_flags_as_unsupported() {
    final JdwpWriter data = new JdwpWriter(IdSizes.UNSET).writeBoolean(true).writeBoolean(false);

    final Capabilities caps =
        Commands.decodeReply(new CapabilitiesNew(), reply(data), IdSizes.UNSET);

    assertEquals(Set.of(Capability.CAN_WATCH_FIELD_MODIFICATION), caps.supported());
  }

  @Test
  void exit_command_encodes_the_exit_code() {
    final CommandPacket packet = Commands.toPacket(3, new Exit(2), IdSizes.UNSET);

    assertEquals("00 00 00 02", TestBytes.hex(packet.data()));
    assertEquals(10, packet.command());
  }

  @Test
  void commands_without_data_return_the_shared_ack() {
    final Ack ack =
        Commands.decodeReply(new Resume(), new ReplyPacket(1, 0, new byte[0]), IdSizes.UNSET);

    assertSame(Ack.INSTANCE, ack);
  }

  @Test
  void error_reply_becomes_a_command_exception_carrying_the_code() {
    final ReplyPacket error = new ReplyPacket(1, 13, new byte[0]);

    final MimirCommandException e =
        assertThrows(
            MimirCommandException.class,
            () -> Commands.decodeReply(new Resume(), error, IdSizes.UNSET));

    assertEquals(13, e.errorCode());
    assertEquals("Resume failed: THREAD_NOT_SUSPENDED (JDWP error 13)", e.getMessage());
  }

  @Test
  void unknown_error_code_is_still_reported_with_its_number() {
    final ReplyPacket error = new ReplyPacket(1, 4242, new byte[0]);

    final MimirCommandException e =
        assertThrows(
            MimirCommandException.class,
            () -> Commands.decodeReply(new Resume(), error, IdSizes.UNSET));

    assertEquals(4242, e.errorCode());
    assertTrue(e.getMessage().contains("UNKNOWN"));
  }
}
