package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.id.ThreadId;

/**
 * Lets the event loop ask the evaluation layer questions without depending on it. Conditions and
 * log expressions are evaluated in the innermost frame of the thread that hit the breakpoint.
 */
public interface BreakpointHooks {

  /** Whether the condition holds. Throws if it cannot be evaluated or is not a boolean. */
  boolean holds(ThreadId thread, String condition);

  /** The text to print for a logpoint, such as {@code i * 10 = 30}. */
  String describe(ThreadId thread, String expression);
}
