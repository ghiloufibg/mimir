package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.session.LaunchSpec;
import dev.ghiloufi.mimir.session.Launcher;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** A launched fixture JVM under a Debugger, suspended at startup. */
public final class DebugTarget implements AutoCloseable {

  public static final Duration WAIT = Duration.ofSeconds(30);

  private final Launcher.Launched launched;
  private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
  private final List<DebuggerEvent> seen = new ArrayList<>();
  public final Debugger debugger;

  private DebugTarget(final String classpath, final String mainClass) {
    final PrintStream out = new PrintStream(stdout, true, StandardCharsets.UTF_8);
    this.launched =
        Launcher.launch(
            new LaunchSpec(
                LaunchSpec.currentJava(),
                List.of(),
                classpath,
                mainClass,
                List.of(),
                Duration.ofSeconds(20)),
            out,
            out,
            WAIT,
            SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    this.debugger = new Debugger(launched.session());
  }

  public static DebugTarget start(final String simpleClassName) {
    return new DebugTarget(
        System.getProperty("fixtures.dir"), FixtureSource.className(simpleClassName));
  }

  public static DebugTarget startOn(final String classpath, final String mainClass) {
    return new DebugTarget(classpath, mainClass);
  }

  public DebuggerEvent next() {
    final DebuggerEvent event =
        debugger
            .nextEvent(WAIT)
            .orElseThrow(() -> new AssertionError("no debugger event within " + WAIT));
    seen.add(event);
    return event;
  }

  /** Skips informational events until the target stops or exits. */
  public DebuggerEvent nextStopOrExit() {
    while (true) {
      final DebuggerEvent event = next();
      if (event instanceof Stopped || event instanceof DebuggerEvent.Exited) {
        return event;
      }
    }
  }

  public Stopped nextStop() {
    final DebuggerEvent event = nextStopOrExit();
    if (event instanceof Stopped stopped) {
      return stopped;
    }
    throw new AssertionError("expected a stop but got " + event + ", output: " + output());
  }

  /** Every event received so far, for assertions about what was (not) reported. */
  public List<DebuggerEvent> seen() {
    return List.copyOf(seen);
  }

  public void awaitVmStarted() {
    final DebuggerEvent event = next();
    if (!(event instanceof DebuggerEvent.VmStarted)) {
      throw new AssertionError("expected VmStarted but got " + event);
    }
  }

  public String output() {
    return stdout.toString(StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    launched.close();
  }
}
