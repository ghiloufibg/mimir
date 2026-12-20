package dev.ghiloufi.mimir.protocol.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands.TypeOfObject;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.FrameInfo;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.RunState;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.ThreadStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ThreadAndObjectCommandsTest {

  private static final IdSizes SIZES = IdSizes.uniform(8);

  private static ReplyPacket reply(final JdwpWriter data) {
    return new ReplyPacket(1, 0, data.toByteArray());
  }

  @Test
  void thread_commands_encode_their_thread_id_and_use_the_right_numbers() {
    final CommandPacket name =
        Commands.toPacket(1, new ThreadCommands.Name(new ThreadId(0x42)), SIZES);

    assertEquals(11, name.commandSet());
    assertEquals(1, name.command());
    assertEquals("00 00 00 00 00 00 00 42", TestBytes.hex(name.data()));
    assertEquals(
        List.of(3, 4, 6, 7, 12, 15),
        List.of(
            new ThreadCommands.Resume(new ThreadId(1)).command(),
            new ThreadCommands.Status(new ThreadId(1)).command(),
            new ThreadCommands.Frames(new ThreadId(1), 0, 1).command(),
            new ThreadCommands.FrameCount(new ThreadId(1)).command(),
            new ThreadCommands.SuspendCount(new ThreadId(1)).command(),
            new ThreadCommands.IsVirtual(new ThreadId(1)).command()));
  }

  @Test
  void only_resume_commands_are_flagged_as_resuming() {
    assertTrue(new ThreadCommands.Resume(new ThreadId(1)).resumesExecution());
    assertTrue(new VmCommands.Resume().resumesExecution());
    assertFalse(new ThreadCommands.Suspend(new ThreadId(1)).resumesExecution());
    assertFalse(new ThreadCommands.Status(new ThreadId(1)).resumesExecution());
  }

  @Test
  void frames_command_encodes_start_and_length() {
    final CommandPacket packet =
        Commands.toPacket(1, new ThreadCommands.Frames(new ThreadId(5), 2, 10), SIZES);

    assertEquals("00 00 00 00 00 00 00 05 00 00 00 02 00 00 00 0A", TestBytes.hex(packet.data()));
  }

  @Test
  void status_reply_decodes_state_and_suspended_flag() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(4).writeInt(1);

    final ThreadStatus status =
        Commands.decodeReply(new ThreadCommands.Status(new ThreadId(1)), reply(data), SIZES);

    assertEquals(new ThreadStatus(RunState.WAIT, true), status);
  }

  @Test
  void unknown_thread_status_is_a_protocol_error() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(77).writeInt(0);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new ThreadCommands.Status(new ThreadId(1)), reply(data), SIZES));
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void frames_reply_decodes_ids_and_locations_at_each_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final Location location =
        new Location(TypeTag.CLASS, new ReferenceTypeId(9), new MethodId(3), 12);
    final JdwpWriter data = new JdwpWriter(sizes).writeInt(2);
    data.writeFrameId(new FrameId(100));
    location.write(data);
    data.writeFrameId(new FrameId(101));
    location.write(data);

    final List<FrameInfo> frames =
        Commands.decodeReply(new ThreadCommands.Frames(new ThreadId(1), 0, 2), reply(data), sizes);

    assertEquals(
        List.of(
            new FrameInfo(new FrameId(100), location), new FrameInfo(new FrameId(101), location)),
        frames);
  }

  @Test
  void frames_reply_with_a_count_beyond_the_payload_is_rejected() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(500_000);

    assertThrows(
        MimirProtocolException.class,
        () ->
            Commands.decodeReply(
                new ThreadCommands.Frames(new ThreadId(1), 0, -1), reply(data), SIZES));
  }

  @Test
  void integer_and_boolean_replies_are_decoded() {
    assertEquals(
        3,
        Commands.decodeReply(
            new ThreadCommands.FrameCount(new ThreadId(1)),
            reply(new JdwpWriter(SIZES).writeInt(3)),
            SIZES));
    assertTrue(
        Commands.decodeReply(
            new ObjectCommands.IsCollected(new ObjectId(1)),
            reply(new JdwpWriter(SIZES).writeBoolean(true)),
            SIZES));
    assertEquals(
        "hello",
        Commands.decodeReply(
            new ObjectCommands.StringValue(new ObjectId(1)),
            reply(new JdwpWriter(SIZES).writeString("hello")),
            SIZES));
  }

  @Test
  void object_reference_type_reply_is_decoded() {
    final JdwpWriter data =
        new JdwpWriter(SIZES).writeByte(1).writeReferenceTypeId(new ReferenceTypeId(77));

    assertEquals(
        new TypeOfObject(TypeTag.CLASS, new ReferenceTypeId(77)),
        Commands.decodeReply(
            new ObjectCommands.ReferenceType(new ObjectId(5)), reply(data), SIZES));
  }

  @Test
  void collection_commands_use_the_documented_numbers() {
    assertEquals(7, new ObjectCommands.DisableCollection(new ObjectId(1)).command());
    assertEquals(8, new ObjectCommands.EnableCollection(new ObjectId(1)).command());
    assertEquals(9, new ObjectCommands.IsCollected(new ObjectId(1)).command());
    assertEquals(9, new ObjectCommands.DisableCollection(new ObjectId(1)).commandSet());
    assertEquals(10, new ObjectCommands.StringValue(new ObjectId(1)).commandSet());
  }
}
