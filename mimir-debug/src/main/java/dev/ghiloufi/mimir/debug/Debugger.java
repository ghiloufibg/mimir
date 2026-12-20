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
  private final LinkedBlockingQueue<DebuggerEvent> published = new LinkedBlockingQueue<>();
  private final Thread loop;

  public Debugger(final Session session) {
    this.session = session;
    this.vm = new VmMirror(session);
    this.catalog = new ClassCatalog(session);
    this.runControl = new RunControl(session);
    this.breakpoints = new BreakpointManager(session, catalog);
    this.steps = new StepController(session, runControl);
    this.describer = new LocationDescriber(catalog);
    this.inspector = new Inspector(session, catalog);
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

  public Inspector inspector() {
    return inspector;
  }

  public LocationDescriber describer() {
    return describer;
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
          case Event.Breakpoint hit -> {
            steps.cancel(hit.thread());
            published.add(
                new DebuggerEvent.Stopped(
                    StopReason.BREAKPOINT,
                    hit.thread(),
                    hit.location(),
                    breakpoints.byBreakpointRequest(hit.requestId()).map(info -> info.id()),
                    Optional.empty()));
            stopped = true;
          }
          case Event.SingleStep step -> {
            steps.cancel(step.thread());
            published.add(
                new DebuggerEvent.Stopped(
                    StopReason.STEP,
                    step.thread(),
                    step.location(),
                    Optional.empty(),
                    Optional.empty()));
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
                    Optional.of(thrown.exception())));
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
