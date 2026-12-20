package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.Breakpoints.Info;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import java.util.Optional;

/** What the user-facing layer needs to hear about, after internal events are filtered out. */
public sealed interface DebuggerEvent
    permits DebuggerEvent.VmStarted,
        DebuggerEvent.Stopped,
        DebuggerEvent.BreakpointResolved,
        DebuggerEvent.LogPoint,
        DebuggerEvent.Exited {

  enum StopReason {
    BREAKPOINT,
    STEP,
    EXCEPTION,
    WATCH_ACCESS,
    WATCH_MODIFICATION
  }

  /** The target is suspended at startup, waiting for the first resume. */
  record VmStarted() implements DebuggerEvent {}

  record Stopped(
      StopReason reason,
      ThreadId thread,
      Location location,
      Optional<Integer> breakpointId,
      Optional<ObjectValue> exception,
      Optional<String> note)
      implements DebuggerEvent {}

  /** A deferred breakpoint found its class and now has real locations. */
  record BreakpointResolved(Info breakpoint) implements DebuggerEvent {}

  /** A logpoint was reached. The program was not stopped. */
  record LogPoint(int breakpointId, String text) implements DebuggerEvent {}

  record Exited(String reason) implements DebuggerEvent {}
}
