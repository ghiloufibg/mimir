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
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayElements;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayLength;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayRegion;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FieldInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.Fields;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FrameValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ObjectValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.SlotRequest;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ThisObject;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableTable;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableTableOf;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InspectCommandsTest {

  private static final IdSizes SIZES = IdSizes.uniform(8);

  private static ReplyPacket reply(final JdwpWriter data) {
    return new ReplyPacket(1, 0, data.toByteArray());
  }

  @Test
  void frame_values_request_has_the_golden_bytes() {
    final CommandPacket packet =
        Commands.toPacket(
            1,
            new FrameValues(
                new ThreadId(1),
                new FrameId(2),
                List.of(new SlotRequest(0, Tag.INT), new SlotRequest(3, Tag.OBJECT))),
            SIZES);

    assertEquals(16, packet.commandSet());
    assertEquals(1, packet.command());
    assertEquals(
        "00 00 00 00 00 00 00 01 00 00 00 00 00 00 00 02 00 00 00 02 00 00 00 00 49 00 00 00 03 4C",
        TestBytes.hex(packet.data()));
  }

  @Test
  void frame_values_reply_is_decoded_as_tagged_values() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(2);
    data.writeByte('I').writeInt(7).writeByte('C').writeShort('x');

    final List<?> values =
        Commands.decodeReply(
            new FrameValues(new ThreadId(1), new FrameId(1), List.of()), reply(data), SIZES);

    assertEquals(List.of(new IntValue(7), new CharValue('x')), values);
  }

  @Test
  void variable_table_is_decoded_and_visibility_is_a_half_open_range() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(1).writeInt(2);
    data.writeLong(0).writeString("a").writeString("I").writeInt(10).writeInt(0);
    data.writeLong(4).writeString("s").writeString("Ljava/lang/String;").writeInt(6).writeInt(1);

    final VariableTable table =
        Commands.decodeReply(
            new VariableTableOf(new ReferenceTypeId(1), new MethodId(1)), reply(data), SIZES);

    assertEquals(1, table.argumentCount());
    final VariableInfo s = table.variables().get(1);
    assertEquals("s", s.name());
    assertFalse(s.isVisibleAt(3));
    assertTrue(s.isVisibleAt(4));
    assertTrue(s.isVisibleAt(9));
    assertFalse(s.isVisibleAt(10));
  }

  @Test
  void fields_reply_tells_static_from_instance() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(2);
    data.writeFieldId(new FieldId(1)).writeString("count").writeString("I").writeInt(0x0002);
    data.writeFieldId(new FieldId(2)).writeString("LIMIT").writeString("I").writeInt(0x0018);

    final List<FieldInfo> fields =
        Commands.decodeReply(new Fields(new ReferenceTypeId(1)), reply(data), SIZES);

    assertFalse(fields.get(0).isStatic());
    assertTrue(fields.get(1).isStatic());
  }

  @Test
  void object_values_request_lists_the_field_ids() {
    final CommandPacket packet =
        Commands.toPacket(
            1, new ObjectValues(new ObjectId(5), List.of(new FieldId(9), new FieldId(10))), SIZES);

    assertEquals(
        "00 00 00 00 00 00 00 05 00 00 00 02 00 00 00 00 00 00 00 09 00 00 00 00 00 00 00 0A",
        TestBytes.hex(packet.data()));
  }

  @Test
  void this_object_reply_may_be_the_null_reference() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeByte('L').writeLong(0);

    final var value =
        Commands.decodeReply(new ThisObject(new ThreadId(1), new FrameId(1)), reply(data), SIZES);

    assertTrue(((ObjectValue) value).isNull());
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void primitive_array_elements_are_untagged_at_each_id_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final JdwpWriter data = new JdwpWriter(sizes).writeByte('I').writeInt(3);
    data.writeInt(1).writeInt(2).writeInt(3);

    final ArrayRegion region =
        Commands.decodeReply(new ArrayElements(new ObjectId(1), 0, 3), reply(data), sizes);

    assertEquals(Tag.INT, region.elementTag());
    assertEquals(List.of(new IntValue(1), new IntValue(2), new IntValue(3)), region.values());
  }

  @Test
  void object_array_elements_each_carry_their_own_tag() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeByte('L').writeInt(2);
    data.writeByte('s').writeObjectId(new ObjectId(11));
    data.writeByte('L').writeObjectId(new ObjectId(0));

    final ArrayRegion region =
        Commands.decodeReply(new ArrayElements(new ObjectId(1), 0, 2), reply(data), SIZES);

    assertEquals(new ObjectValue(Tag.STRING, new ObjectId(11)), region.values().get(0));
    assertTrue(((ObjectValue) region.values().get(1)).isNull());
  }

  @Test
  void array_length_is_an_int() {
    assertEquals(
        12,
        Commands.decodeReply(
            new ArrayLength(new ObjectId(1)), reply(new JdwpWriter(SIZES).writeInt(12)), SIZES));
  }

  @Test
  void array_region_with_a_count_beyond_the_payload_is_rejected() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeByte('I').writeInt(1_000_000);

    assertThrows(
        MimirProtocolException.class,
        () -> Commands.decodeReply(new ArrayElements(new ObjectId(1), 0, 1), reply(data), SIZES));
  }

  @Test
  void value_list_with_a_negative_count_is_rejected() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(-4);

    assertThrows(
        MimirProtocolException.class,
        () ->
            Commands.decodeReply(new ObjectValues(new ObjectId(1), List.of()), reply(data), SIZES));
  }
}
