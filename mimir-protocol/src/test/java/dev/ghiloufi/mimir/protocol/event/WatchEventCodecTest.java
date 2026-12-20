package dev.ghiloufi.mimir.protocol.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.Commands;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Modifier;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Set;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WatchEventCodecTest {

  private static final Location LOCATION =
      new Location(TypeTag.CLASS, new ReferenceTypeId(0x10), new MethodId(0x20), 7);

  private static JdwpWriter header(final IdSizes sizes, final int kind, final int request) {
    return new JdwpWriter(sizes).writeByte(1).writeInt(1).writeByte(kind).writeInt(request);
  }

  private static CommandPacket packet(final JdwpWriter data) {
    return new CommandPacket(1, 64, 100, data.toByteArray());
  }

  private static void declaring(final JdwpWriter out, final long field) {
    out.writeByte(1)
        .writeReferenceTypeId(new ReferenceTypeId(0x10))
        .writeFieldId(new FieldId(field));
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void field_access_event_carries_field_and_instance_at_each_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final JdwpWriter data = header(sizes, 20, 5).writeThreadId(new ThreadId(3));
    LOCATION.write(data);
    declaring(data, 9);
    data.writeByte('L').writeObjectId(new ObjectId(0x44));

    final Event.FieldAccess event =
        assertInstanceOf(
            Event.FieldAccess.class, EventCodec.decode(packet(data), sizes).events().get(0));

    assertEquals(5, event.requestId());
    assertEquals(new FieldId(9), event.field());
    assertEquals(new ObjectId(0x44), event.object().id());
    assertEquals(LOCATION, event.location());
  }

  @Test
  void field_modification_event_carries_the_new_value() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = header(sizes, 21, 6).writeThreadId(new ThreadId(3));
    LOCATION.write(data);
    declaring(data, 9);
    data.writeByte('L').writeObjectId(new ObjectId(0));
    data.writeByte('I').writeInt(77);

    final Event.FieldModification event =
        assertInstanceOf(
            Event.FieldModification.class, EventCodec.decode(packet(data), sizes).events().get(0));

    assertTrue(event.object().isNull(), "a static field has no instance");
    assertEquals(new IntValue(77), event.newValue());
  }

  @Test
  void field_event_with_a_primitive_in_the_instance_slot_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = header(sizes, 20, 6).writeThreadId(new ThreadId(3));
    LOCATION.write(data);
    declaring(data, 9);
    data.writeByte('I').writeInt(1);

    assertThrows(MimirProtocolException.class, () -> EventCodec.decode(packet(data), sizes));
  }

  @Test
  void truncated_field_event_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = header(sizes, 21, 6).writeThreadId(new ThreadId(3));

    assertThrows(MimirProtocolException.class, () -> EventCodec.decode(packet(data), sizes));
  }

  @Test
  void field_only_modifier_has_the_golden_bytes_and_kinds_use_codes_20_and_21() {
    final Set set =
        new Set(
            EventKind.FIELD_MODIFICATION,
            SuspendPolicy.EVENT_THREAD,
            List.of(new Modifier.FieldOnly(new ReferenceTypeId(1), new FieldId(2))));

    assertEquals(
        "15 01 00 00 00 01 09 00 00 00 00 00 00 00 01 00 00 00 00 00 00 00 02",
        TestBytes.hex(Commands.toPacket(1, set, IdSizes.uniform(8)).data()));
    assertEquals(20, EventKind.FIELD_ACCESS.code());
  }
}
