package dev.ghiloufi.mimir.protocol.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.CreateString;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.FieldAssignment;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.InvokeInstance;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.InvokeResult;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.InvokeStatic;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.SetArrayElements;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.SetInstanceFields;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.SetLocals;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.SlotAssignment;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvokeCommandsTest {

  private static final IdSizes SIZES = IdSizes.uniform(8);

  private static ReplyPacket reply(final JdwpWriter data) {
    return new ReplyPacket(1, 0, data.toByteArray());
  }

  @Test
  void static_invoke_request_has_the_golden_bytes_and_is_flagged_as_resuming() {
    final InvokeStatic invoke =
        new InvokeStatic(
            new ReferenceTypeId(1),
            new ThreadId(2),
            new MethodId(3),
            List.of(new IntValue(4)),
            InvokeCommands.INVOKE_SINGLE_THREADED);

    final CommandPacket packet = Commands.toPacket(1, invoke, SIZES);

    assertEquals(3, packet.commandSet());
    assertEquals(3, packet.command());
    assertTrue(invoke.resumesExecution());
    assertEquals(
        "00 00 00 00 00 00 00 01 00 00 00 00 00 00 00 02 00 00 00 00 00 00 00 03"
            + " 00 00 00 01 49 00 00 00 04 00 00 00 01",
        TestBytes.hex(packet.data()));
  }

  @Test
  void instance_invoke_uses_the_object_command_set_and_nonvirtual_option() {
    final InvokeInstance invoke =
        new InvokeInstance(
            new ObjectId(9),
            new ThreadId(2),
            new ReferenceTypeId(1),
            new MethodId(3),
            List.of(),
            InvokeCommands.INVOKE_SINGLE_THREADED | InvokeCommands.INVOKE_NONVIRTUAL);

    final CommandPacket packet = Commands.toPacket(1, invoke, IdSizes.uniform(4));

    assertEquals(9, packet.commandSet());
    assertEquals(6, packet.command());
    assertEquals(
        "00 00 00 09 00 00 00 02 00 00 00 01 00 00 00 03 00 00 00 00 00 00 00 03",
        TestBytes.hex(packet.data()));
  }

  @Test
  void invoke_reply_with_a_return_value_did_not_throw() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeByte('I').writeInt(14);
    data.writeByte('L').writeObjectId(new ObjectId(0));

    final InvokeResult result =
        Commands.decodeReply(
            new InvokeStatic(
                new ReferenceTypeId(1), new ThreadId(1), new MethodId(1), List.of(), 1),
            reply(data),
            SIZES);

    assertEquals(new IntValue(14), result.returnValue());
    assertFalse(result.threw());
  }

  @Test
  void invoke_reply_with_an_exception_object_is_reported_as_thrown() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeByte('V');
    data.writeByte('L').writeObjectId(new ObjectId(77));

    final InvokeResult result =
        Commands.decodeReply(
            new InvokeStatic(
                new ReferenceTypeId(1), new ThreadId(1), new MethodId(1), List.of(), 1),
            reply(data),
            SIZES);

    assertTrue(result.threw());
    assertEquals(77, result.exception().id().value());
  }

  @Test
  void malformed_invoke_reply_is_a_protocol_error() {
    final JdwpWriter data =
        new JdwpWriter(SIZES).writeByte('I').writeInt(1).writeByte('I').writeInt(2);

    assertThrows(
        MimirProtocolException.class,
        () ->
            Commands.decodeReply(
                new InvokeStatic(
                    new ReferenceTypeId(1), new ThreadId(1), new MethodId(1), List.of(), 1),
                reply(data),
                SIZES));
  }

  @Test
  void set_locals_writes_tagged_values_but_set_fields_write_untagged_ones() {
    final CommandPacket locals =
        Commands.toPacket(
            1,
            new SetLocals(
                new ThreadId(1), new FrameId(2), List.of(new SlotAssignment(3, new IntValue(5)))),
            SIZES);
    final CommandPacket fields =
        Commands.toPacket(
            1,
            new SetInstanceFields(
                new ObjectId(1), List.of(new FieldAssignment(new FieldId(2), new IntValue(5)))),
            SIZES);

    assertTrue(TestBytes.hex(locals.data()).endsWith("00 00 00 03 49 00 00 00 05"));
    assertTrue(TestBytes.hex(fields.data()).endsWith("00 00 00 00 00 00 00 02 00 00 00 05"));
  }

  @Test
  void set_array_elements_writes_untagged_values() {
    final CommandPacket packet =
        Commands.toPacket(
            1, new SetArrayElements(new ObjectId(1), 2, List.of(new LongValue(7))), SIZES);

    assertEquals(
        "00 00 00 00 00 00 00 01 00 00 00 02 00 00 00 01 00 00 00 00 00 00 00 07",
        TestBytes.hex(packet.data()));
  }

  @Test
  void create_string_round_trips_its_text_and_returns_an_object_id() {
    final CommandPacket packet = Commands.toPacket(1, new CreateString("hi"), SIZES);

    assertEquals("00 00 00 02 68 69", TestBytes.hex(packet.data()));
    assertEquals(
        new ObjectId(5),
        Commands.decodeReply(
            new CreateString("hi"),
            reply(new JdwpWriter(SIZES).writeObjectId(new ObjectId(5))),
            SIZES));
  }

  @Test
  void interfaces_reply_is_decoded_and_bounded() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(2);
    data.writeReferenceTypeId(new ReferenceTypeId(4)).writeReferenceTypeId(new ReferenceTypeId(5));

    assertEquals(
        List.of(new ReferenceTypeId(4), new ReferenceTypeId(5)),
        Commands.decodeReply(
            new InvokeCommands.Interfaces(new ReferenceTypeId(1)), reply(data), SIZES));
    assertThrows(
        MimirProtocolException.class,
        () ->
            Commands.decodeReply(
                new InvokeCommands.Interfaces(new ReferenceTypeId(1)),
                reply(new JdwpWriter(SIZES).writeInt(9_000_000)),
                SIZES));
  }
}
