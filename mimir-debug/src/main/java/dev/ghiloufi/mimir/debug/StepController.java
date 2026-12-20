package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Clear;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Modifier;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Set;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepSize;
import dev.ghiloufi.mimir.protocol.event.EventKind;
import dev.ghiloufi.mimir.protocol.event.SuspendPolicy;
import dev.ghiloufi.mimir.session.Session;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One SINGLE_STEP request per step, never reused: a request left behind makes the next resume stop
 * again in an unexpected place. At most one is active per thread.
 */
public final class StepController {

  private static final System.Logger LOG = System.getLogger("mimir.debug");

  // Stepping into JDK internals is never what the user wants.
  private static final List<String> EXCLUDED =
      List.of("java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*");

  private final Session session;
  private final RunControl runControl;
  private final Map<ThreadId, Integer> active = new HashMap<>();

  public StepController(final Session session, final RunControl runControl) {
    this.session = session;
    this.runControl = runControl;
  }

  public synchronized void step(final ThreadId thread, final StepDepth depth) {
    cancel(thread);
    final List<Modifier> modifiers = new java.util.ArrayList<>();
    // The agent ignores the step when Count comes before Step, so the step filter must be first.
    modifiers.add(new Modifier.Step(thread, StepSize.LINE, depth));
    modifiers.add(new Modifier.Count(1));
    EXCLUDED.forEach(pattern -> modifiers.add(new Modifier.ClassExclude(pattern)));
    final int request =
        session.send(new Set(EventKind.SINGLE_STEP, SuspendPolicy.EVENT_THREAD, modifiers));
    active.put(thread, request);
    try {
      runControl.resumeThread(thread);
    } catch (final RuntimeException e) {
      cancel(thread);
      throw e;
    }
  }

  /** Clears the thread's step request, whether it fired or another event stopped the thread. */
  public synchronized void cancel(final ThreadId thread) {
    final Integer request = active.remove(thread);
    if (request == null) {
      return;
    }
    try {
      session.send(new Clear(EventKind.SINGLE_STEP, request));
    } catch (final MimirException e) {
      // the request may already be gone with the thread or the VM
      LOG.log(
          System.Logger.Level.DEBUG,
          "could not clear step request {0}: {1}",
          request,
          e.getMessage());
    }
  }

  public synchronized boolean isActive(final ThreadId thread) {
    return active.containsKey(thread);
  }
}
