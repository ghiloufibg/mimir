package dev.ghiloufi.mimir.protocol.event;

import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import java.util.Optional;
import java.util.Set;

/** One VM-initiated event. Exhaustive switches over this type flag any kind left unhandled. */
public sealed interface Event
    permits Event.VmStart,
        Event.VmDeath,
        Event.ThreadStart,
        Event.ThreadDeath,
        Event.ClassPrepare,
        Event.Breakpoint,
        Event.SingleStep,
        Event.ExceptionThrown {

  /** The request that produced this event, zero for events the VM always sends. */
  int requestId();

  record VmStart(int requestId, ThreadId thread) implements Event {}

  record VmDeath(int requestId) implements Event {}

  record ThreadStart(int requestId, ThreadId thread) implements Event {}

  record ThreadDeath(int requestId, ThreadId thread) implements Event {}

  record ClassPrepare(
      int requestId,
      ThreadId thread,
      TypeTag typeTag,
      ReferenceTypeId typeId,
      String signature,
      Set<ClassStatus> status)
      implements Event {}

  record Breakpoint(int requestId, ThreadId thread, Location location) implements Event {}

  record SingleStep(int requestId, ThreadId thread, Location location) implements Event {}

  record ExceptionThrown(
      int requestId,
      ThreadId thread,
      Location location,
      ObjectValue exception,
      Optional<Location> catchLocation)
      implements Event {}
}
