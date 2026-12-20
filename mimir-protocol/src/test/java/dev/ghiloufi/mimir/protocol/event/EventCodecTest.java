package dev.ghiloufi.mimir.protocol.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.event.Event.Breakpoint;
import dev.ghiloufi.mimir.protocol.event.Event.ClassPrepare;
import dev.ghiloufi.mimir.protocol.event.Event.ExceptionThrown;
import dev.ghiloufi.mimir.protocol.event.Event.SingleStep;
import dev.ghiloufi.mimir.protocol.event.Event.ThreadDeath;
import dev.ghiloufi.mimir.protocol.event.Event.ThreadStart;
import dev.ghiloufi.mimir.protocol.event.Event.VmDeath;
import dev.ghiloufi.mimir.protocol.event.Event.VmStart;
import dev.ghiloufi.mimir.protocol.value.Tag;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventCodecTest {

  private static final Location LOCATION =
      new Location(TypeTag.CLASS, new ReferenceTypeId(0x10), new MethodId(0x20), 7);

  private static JdwpWriter batch(final IdSizes sizes, final int policy, final int count) {
    return new JdwpWriter(sizes).writeByte(policy).writeInt(count);
  }

  private static CommandPacket packet(final JdwpWriter data) {
    return new CommandPacket(0x4000, 64, 100, data.toByteArray());
  }

  @Test
  void vm_start_is_decoded_with_its_thread() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data =
        batch(sizes, 2, 1).writeByte(90).writeInt(0).writeThreadId(new ThreadId(1));

    final EventBatch decoded = EventCodec.decode(packet(data), sizes);

    assertEquals(SuspendPolicy.ALL, decoded.suspendPolicy());
    assertEquals(new VmStart(0, new ThreadId(1)), decoded.events().get(0));
  }

  @Test
  void vm_death_has_only_a_request_id() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 0, 1).writeByte(99).writeInt(5);

    assertEquals(new VmDeath(5), EventCodec.decode(packet(data), sizes).events().get(0));
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void breakpoint_and_step_events_carry_a_location_at_each_id_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final JdwpWriter data = batch(sizes, 1, 2);
    data.writeByte(2).writeInt(11).writeThreadId(new ThreadId(3));
    LOCATION.write(data);
    data.writeByte(1).writeInt(12).writeThreadId(new ThreadId(3));
    LOCATION.write(data);

    final EventBatch decoded = EventCodec.decode(packet(data), sizes);

    assertEquals(SuspendPolicy.EVENT_THREAD, decoded.suspendPolicy());
    assertEquals(new Breakpoint(11, new ThreadId(3), LOCATION), decoded.events().get(0));
    assertEquals(new SingleStep(12, new ThreadId(3), LOCATION), decoded.events().get(1));
  }

  @Test
  void class_prepare_is_decoded_with_signature_and_status() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 2, 1);
    data.writeByte(8).writeInt(4).writeThreadId(new ThreadId(1)).writeByte(1);
    data.writeReferenceTypeId(new ReferenceTypeId(99)).writeString("LFoo;").writeInt(3);

    final ClassPrepare event =
        assertInstanceOf(
            ClassPrepare.class, EventCodec.decode(packet(data), sizes).events().get(0));

    assertEquals("LFoo;", event.signature());
    assertEquals(new ReferenceTypeId(99), event.typeId());
    assertEquals(Set.of(ClassStatus.VERIFIED, ClassStatus.PREPARED), event.status());
  }

  @Test
  void thread_start_and_death_are_decoded() {
    final IdSizes sizes = IdSizes.uniform(4);
    final JdwpWriter data = batch(sizes, 0, 2);
    data.writeByte(6).writeInt(0).writeThreadId(new ThreadId(8));
    data.writeByte(7).writeInt(0).writeThreadId(new ThreadId(8));

    final EventBatch decoded = EventCodec.decode(packet(data), sizes);

    assertEquals(new ThreadStart(0, new ThreadId(8)), decoded.events().get(0));
    assertEquals(new ThreadDeath(0, new ThreadId(8)), decoded.events().get(1));
  }

  @Test
  void uncaught_exception_has_no_catch_location() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 2, 1);
    data.writeByte(4).writeInt(6).writeThreadId(new ThreadId(1));
    LOCATION.write(data);
    data.writeByte('L').writeObjectId(new ObjectId(0xAB));
    data.writeByte(0)
        .writeReferenceTypeId(new ReferenceTypeId(0))
        .writeMethodId(new MethodId(0))
        .writeLong(0);

    final ExceptionThrown event =
        assertInstanceOf(
            ExceptionThrown.class, EventCodec.decode(packet(data), sizes).events().get(0));

    assertEquals(Tag.OBJECT, event.exception().tag());
    assertEquals(new ObjectId(0xAB), event.exception().id());
    assertTrue(event.catchLocation().isEmpty());
  }

  @Test
  void caught_exception_keeps_its_catch_location() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 2, 1);
    data.writeByte(4).writeInt(6).writeThreadId(new ThreadId(1));
    LOCATION.write(data);
    data.writeByte('L').writeObjectId(new ObjectId(1));
    LOCATION.write(data);

    final ExceptionThrown event =
        assertInstanceOf(
            ExceptionThrown.class, EventCodec.decode(packet(data), sizes).events().get(0));

    assertEquals(LOCATION, event.catchLocation().orElseThrow());
  }

  @Test
  void unknown_event_kind_fails_the_whole_batch() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 0, 1).writeByte(77).writeInt(0);

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> EventCodec.decode(packet(data), sizes));

    assertEquals("unsupported event kind 77", e.getMessage());
  }

  @Test
  void event_count_larger_than_the_payload_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 0, 1_000_000);

    assertThrows(MimirProtocolException.class, () -> EventCodec.decode(packet(data), sizes));
  }

  @Test
  void truncated_event_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter data = batch(sizes, 0, 1).writeByte(2).writeInt(1);

    assertThrows(MimirProtocolException.class, () -> EventCodec.decode(packet(data), sizes));
  }

  @Test
  void unknown_suspend_policy_is_rejected() {
    final IdSizes sizes = IdSizes.uniform(8);

    assertThrows(
        MimirProtocolException.class, () -> EventCodec.decode(packet(batch(sizes, 9, 0)), sizes));
  }

  @Test
  void packet_that_is_not_a_composite_event_is_rejected() {
    final CommandPacket other = new CommandPacket(1, 1, 1, new byte[0]);

    assertThrows(MimirProtocolException.class, () -> EventCodec.decode(other, IdSizes.uniform(8)));
  }
}
