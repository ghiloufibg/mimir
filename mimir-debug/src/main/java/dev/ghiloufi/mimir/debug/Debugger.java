package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.DebuggerEvent.StopReason;
import dev.ghiloufi.mimir.model.VmMirror;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.event.Event;
import dev.ghiloufi.mimir.protocol.event.EventBatch;
import dev.ghiloufi.mimir.session.EventQueue;
import dev.ghiloufi.mimir.session.Session;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owns the event loop: it drains the session queue, handles the internal events (deferred
 * breakpoints, step cleanup) and publishes only what a user needs to see.
 */
public final class Debugger implements AutoCloseable {

  private static final System.Logger LOG = System.getLogger("mimir.debug");

  private final Session session;
  private final VmMirror vm;
  private final ClassCatalog catalog;
  private final RunControl runControl;
  private final BreakpointManager breakpoints;
  private final StepController steps;
  private final LocationDescriber describer;
  private final Inspector inspector;
  private final HotSwap hotSwap;
  private final LinkedBlockingQueue<DebuggerEvent> published = new LinkedBlockingQueue<>();
  private final Thread loop;
  private volatile BreakpointHooks hooks;

  public Debugger(final Session session) {
    this.session = session;
    this.vm = new VmMirror(session);
    this.catalog = new ClassCatalog(session);
    this.runControl = new RunControl(session);
    this.breakpoints = new BreakpointManager(session, catalog);
    this.steps = new StepController(session, runControl);
    this.describer = new LocationDescriber(catalog);
    this.inspector = new Inspector(session, catalog);
    this.hotSwap = new HotSwap(session, catalog, breakpoints);
    this.loop = Thread.ofVirtual().name("mimir-events").start(this::eventLoop);
  }

  public VmMirror vm() {
    return vm;
  }

  public ClassCatalog catalog() {
    return catalog;
  }

  public BreakpointManager breakpoints() {
    return breakpoints;
  }

  public HotSwap hotSwap() {
    return hotSwap;
  }

  public Inspector inspector() {
    return inspector;
  }

  public LocationDescriber describer() {
    return describer;
  }

  /** Installs the evaluator used for breakpoint conditions and logpoints. */
  public void setHooks(final BreakpointHooks hooks) {
    this.hooks = hooks;
  }

  public Session session() {
    return session;
  }

  public void resume() {
    runControl.resumeAll();
  }

  public void step(final ThreadId thread, final StepDepth depth) {
    steps.step(thread, depth);
  }

  /** Empty when nothing happened within the timeout. */
  public Optional<DebuggerEvent> nextEvent(final Duration timeout) {
    try {
      return Optional.ofNullable(published.poll(timeout.toNanos(), TimeUnit.NANOSECONDS));
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      return Optional.empty();
    }
  }

  @Override
  public void close() {
    session.close();
  }

  private void eventLoop() {
    while (true) {
      switch (session.events().poll(Duration.ofSeconds(1))) {
        case EventQueue.Polled.Batch batch -> handleBatch(batch.batch());
        case EventQueue.Polled.Timeout timeout -> {}
        case EventQueue.Polled.Closed closed -> {
          published.add(new DebuggerEvent.Exited(session.disconnectReason()));
          return;
        }
      }
    }
  }

  /** True when this hit stops the program, false when it was a logpoint or a false condition. */
  private boolean handleBreakpoint(final Event.Breakpoint hit) {
    final Optional<Breakpoints.Info> info = breakpoints.byBreakpointRequest(hit.requestId());
    final Optional<Breakpoints.Spec.Line> line =
        info.map(Breakpoints.Info::spec)
            .filter(Breakpoints.Spec.Line.class::isInstance)
            .map(Breakpoints.Spec.Line.class::cast);
    Optional<String> note = Optional.empty();
    if (line.isPresent()) {
      final BreakpointHooks active = hooks;
      final Breakpoints.Spec.Line spec = line.get();
      if (active == null && (spec.condition().isPresent() || spec.logExpression().isPresent())) {
        note = Optional.of("no evaluator is available, so the condition was not checked");
      } else {
        boolean conditionBroken = false;
        if (spec.condition().isPresent()) {
          try {
            if (!active.holds(hit.thread(), spec.condition().get())) {
              resumeThread(hit.thread());
              return false;
            }
          } catch (final MimirException e) {
            // Better to stop at a broken condition than to run past it silently.
            conditionBroken = true;
            note =
                Optional.of(
                    "condition '%s' failed: %s (stopping)"
                        .formatted(spec.condition().get(), e.getMessage()));
          }
        }
        // A logpoint with a condition logs only when the condition holds.
        if (spec.logExpression().isPresent() && !conditionBroken) {
          logAndResume(info.get().id(), spec.logExpression().get(), hit.thread(), active);
          return false;
        }
      }
    }
    steps.cancel(hit.thread());
    published.add(
        new DebuggerEvent.Stopped(
            StopReason.BREAKPOINT,
            hit.thread(),
            hit.location(),
            info.map(Breakpoints.Info::id),
            Optional.empty(),
            note));
    return true;
  }

  private void logAndResume(
      final int breakpointId,
      final String expression,
      final ThreadId thread,
      final BreakpointHooks active) {
    String text;
    try {
      text = active.describe(thread, expression);
    } catch (final MimirException e) {
      text = expression + " failed: " + e.getMessage();
    }
    published.add(new DebuggerEvent.LogPoint(breakpointId, text));
    resumeThread(thread);
  }

  private DebuggerEvent.Stopped watchStop(
      final StopReason reason,
      final int requestId,
      final ThreadId thread,
      final dev.ghiloufi.mimir.protocol.Location location,
      final Optional<String> note) {
    final String field =
        breakpoints
            .byBreakpointRequest(requestId)
            .map(Breakpoints.Info::spec)
            .filter(Breakpoints.Spec.Watch.class::isInstance)
            .map(Breakpoints.Spec.Watch.class::cast)
            .map(spec -> spec.className() + "." + spec.fieldName())
            .orElse("a watched field");
    return new DebuggerEvent.Stopped(
        reason,
        thread,
        location,
        breakpoints.byBreakpointRequest(requestId).map(Breakpoints.Info::id),
        Optional.empty(),
        Optional.of(field + (note.isPresent() ? " " + note.get() : "")));
  }

  private void resumeThread(final ThreadId thread) {
    try {
      runControl.resumeThread(thread);
    } catch (final MimirConnectionException e) {
      LOG.log(System.Logger.Level.DEBUG, "session ended before resuming: {0}", e.getMessage());
    } catch (final MimirException e) {
      LOG.log(System.Logger.Level.WARNING, "could not resume thread: {0}", e.getMessage());
    }
  }

  private void handleBatch(final EventBatch batch) {
    boolean stopped = false;
    boolean internalStop = false;
    for (final Event event : batch.events()) {
      try {
        switch (event) {
          case Event.VmStart start -> published.add(new DebuggerEvent.VmStarted());
          case Event.VmDeath death -> {}
          case Event.ThreadStart start -> {}
          case Event.ThreadDeath death -> {}
          case Event.ClassPrepare prepare -> {
            internalStop |= breakpoints.ownsPrepareRequest(prepare.requestId());
            breakpoints
                .onClassPrepare(prepare.requestId())
                .forEach(info -> published.add(new DebuggerEvent.BreakpointResolved(info)));
          }
          case Event.Breakpoint hit -> stopped |= handleBreakpoint(hit);
          case Event.SingleStep step -> {
            steps.cancel(step.thread());
            published.add(
                new DebuggerEvent.Stopped(
                    StopReason.STEP,
                    step.thread(),
                    step.location(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty()));
            stopped = true;
          }
          case Event.FieldAccess access -> {
            steps.cancel(access.thread());
            published.add(
                watchStop(
                    StopReason.WATCH_ACCESS,
                    access.requestId(),
                    access.thread(),
                    access.location(),
                    Optional.empty()));
            stopped = true;
          }
          case Event.FieldModification write -> {
            steps.cancel(write.thread());
            published.add(
                watchStop(
                    StopReason.WATCH_MODIFICATION,
                    write.requestId(),
                    write.thread(),
                    write.location(),
                    Optional.of(
                        "about to become "
                            + new ValueRenderer(inspector, ValueRenderer.Options.defaults())
                                .render(write.newValue()))));
            stopped = true;
          }
          case Event.ExceptionThrown thrown -> {
            steps.cancel(thrown.thread());
            published.add(
                new DebuggerEvent.Stopped(
                    StopReason.EXCEPTION,
                    thrown.thread(),
                    thrown.location(),
                    breakpoints.byBreakpointRequest(thrown.requestId()).map(info -> info.id()),
                    Optional.of(thrown.exception()),
                    Optional.empty()));
            stopped = true;
          }
        }
      } catch (final MimirException e) {
        LOG.log(System.Logger.Level.WARNING, "failed to handle {0}: {1}", event, e.getMessage());
      }
    }
    // A class-prepare stop is ours alone: the user never asked to stop there, so run on.
    if (internalStop && !stopped) {
      try {
        runControl.resumeAll();
      } catch (final MimirConnectionException e) {
        LOG.log(System.Logger.Level.DEBUG, "session ended before resuming: {0}", e.getMessage());
      } catch (final MimirException e) {
        LOG.log(
            System.Logger.Level.WARNING,
            "could not resume after class prepare: {0}",
            e.getMessage());
      }
    }
  }
}
