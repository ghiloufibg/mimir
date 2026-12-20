package dev.ghiloufi.mimir.protocol.event;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.event.Event.Breakpoint;
import dev.ghiloufi.mimir.protocol.event.Event.ClassPrepare;
import dev.ghiloufi.mimir.protocol.event.Event.ExceptionThrown;
import dev.ghiloufi.mimir.protocol.event.Event.FieldAccess;
import dev.ghiloufi.mimir.protocol.event.Event.FieldModification;
import dev.ghiloufi.mimir.protocol.event.Event.SingleStep;
import dev.ghiloufi.mimir.protocol.event.Event.ThreadDeath;
import dev.ghiloufi.mimir.protocol.event.Event.ThreadStart;
import dev.ghiloufi.mimir.protocol.event.Event.VmDeath;
import dev.ghiloufi.mimir.protocol.event.Event.VmStart;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.protocol.value.ValueCodec;
import java.util.ArrayList;
import java.util.List;

public final class EventCodec {

  public static final int EVENT_COMMAND_SET = 64;
  public static final int COMPOSITE_COMMAND = 100;

  private static final int SINGLE_STEP = 1;
  private static final int BREAKPOINT = 2;
  private static final int EXCEPTION = 4;
  private static final int THREAD_START = 6;
  private static final int THREAD_DEATH = 7;
  private static final int CLASS_PREPARE = 8;
  private static final int FIELD_ACCESS = 20;
  private static final int FIELD_MODIFICATION = 21;
  private static final int VM_START = 90;
  private static final int VM_DEATH = 99;

  // kind + request id: the least any event can occupy, used to bound the declared event count
  private static final int MIN_BYTES_PER_EVENT = 1 + 4;

  private EventCodec() {}

  public static boolean isCompositeEvent(final CommandPacket packet) {
    return packet.commandSet() == EVENT_COMMAND_SET && packet.command() == COMPOSITE_COMMAND;
  }

  /**
   * Fails on any event kind it cannot parse: the length of an unknown event is unknowable, so the
   * rest of the batch cannot be located. The caller decides what to do with the whole packet.
   */
  public static EventBatch decode(final CommandPacket packet, final IdSizes sizes) {
    if (!isCompositeEvent(packet)) {
      throw new MimirProtocolException(
          "not a composite event: set=%d cmd=%d".formatted(packet.commandSet(), packet.command()));
    }
    final JdwpReader in = new JdwpReader(packet.data(), sizes);
    final SuspendPolicy policy = SuspendPolicy.fromCode(in.readUnsignedByte());
    final int count = in.readCount(MIN_BYTES_PER_EVENT);
    final List<Event> events = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      events.add(decodeEvent(in));
    }
    return new EventBatch(policy, events);
  }

  private static Event decodeEvent(final JdwpReader in) {
    final int kind = in.readUnsignedByte();
    final int requestId = in.readInt();
    return switch (kind) {
      case VM_START -> new VmStart(requestId, in.readThreadId());
      case VM_DEATH -> new VmDeath(requestId);
      case THREAD_START -> new ThreadStart(requestId, in.readThreadId());
      case THREAD_DEATH -> new ThreadDeath(requestId, in.readThreadId());
      case CLASS_PREPARE ->
          new ClassPrepare(
              requestId,
              in.readThreadId(),
              TypeTag.fromCode(in.readUnsignedByte()),
              in.readReferenceTypeId(),
              in.readString(),
              ClassStatus.fromBits(in.readInt()));
      case BREAKPOINT -> new Breakpoint(requestId, in.readThreadId(), Location.read(in));
      case SINGLE_STEP -> new SingleStep(requestId, in.readThreadId(), Location.read(in));
      case FIELD_ACCESS -> fieldAccess(requestId, in);
      case FIELD_MODIFICATION -> fieldModification(requestId, in);
      case EXCEPTION ->
          new ExceptionThrown(
              requestId,
              in.readThreadId(),
              Location.read(in),
              new ObjectValue(Tag.fromCode(in.readUnsignedByte()), in.readObjectId()),
              Location.readOptional(in));
      default -> throw new MimirProtocolException("unsupported event kind " + kind);
    };
  }

  // The declaring type tag and class ID precede the field ID but add nothing the debugger needs.
  private static Event fieldAccess(final int requestId, final JdwpReader in) {
    final ThreadId thread = in.readThreadId();
    final Location location = Location.read(in);
    in.readUnsignedByte();
    in.readReferenceTypeId();
    final FieldId field = in.readFieldId();
    return new FieldAccess(requestId, thread, location, field, readObject(in));
  }

  private static Event fieldModification(final int requestId, final JdwpReader in) {
    final ThreadId thread = in.readThreadId();
    final Location location = Location.read(in);
    in.readUnsignedByte();
    in.readReferenceTypeId();
    final FieldId field = in.readFieldId();
    final ObjectValue object = readObject(in);
    return new FieldModification(
        requestId, thread, location, field, object, ValueCodec.readTagged(in));
  }

  private static ObjectValue readObject(final JdwpReader in) {
    final TaggedValue value = ValueCodec.readTagged(in);
    if (value instanceof ObjectValue object) {
      return object;
    }
    throw new MimirProtocolException("watch event carries a non-object instance slot");
  }
}
