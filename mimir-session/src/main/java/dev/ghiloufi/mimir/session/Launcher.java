package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.transport.JdwpListener;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Launch mode: Mimir listens first and the target JVM connects to it. Unlike letting the agent pick
 * a port, nothing has to be parsed from the target's output and there is no port race.
 */
public final class Launcher {

  public static final class Launched implements AutoCloseable {
    private final Session session;
    private final Process process;

    private Launched(final Session session, final Process process) {
      this.session = session;
      this.process = process;
    }

    public Session session() {
      return session;
    }

    public Process process() {
      return process;
    }

    /** Ends the session and makes sure the target is gone. */
    @Override
    public void close() {
      session.close();
      process.destroy();
      try {
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
          process.destroyForcibly();
        }
      } catch (final InterruptedException e) {
        Thread.currentThread().interrupt();
        process.destroyForcibly();
      }
    }
  }

  private Launcher() {}

  public static Launched launch(
      final LaunchSpec spec,
      final PrintStream targetOut,
      final PrintStream targetErr,
      final Duration requestTimeout,
      final int maxFrameBytes) {
    try (JdwpListener listener = JdwpListener.open(0)) {
      final Process process = start(spec, listener.port());
      forward(process.getInputStream(), targetOut);
      forward(process.getErrorStream(), targetErr);
      // closing the listener makes accept() fail at once when the target dies before connecting
      process.onExit().thenRun(listener::close);
      final SocketTransport transport;
      try {
        transport = listener.accept(spec.connectTimeout(), maxFrameBytes);
      } catch (final MimirConnectionException e) {
        throw failedLaunch(process, e);
      }
      try {
        return new Launched(Session.start(transport, requestTimeout), process);
      } catch (final RuntimeException e) {
        process.destroyForcibly();
        throw e;
      }
    }
  }

  private static Process start(final LaunchSpec spec, final int port) {
    final List<String> command = new ArrayList<>();
    command.add(spec.javaExecutable().toString());
    command.add(
        "-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,includevirtualthreads=y,address=127.0.0.1:"
            + port);
    command.addAll(spec.jvmArgs());
    command.add("-cp");
    command.add(spec.classpath());
    command.add(spec.mainClass());
    command.addAll(spec.programArgs());
    try {
      return new ProcessBuilder(command).start();
    } catch (final IOException e) {
      throw new MimirConnectionException(
          "cannot start " + spec.javaExecutable() + ": " + e.getMessage(), e);
    }
  }

  private static MimirConnectionException failedLaunch(
      final Process process, final MimirConnectionException cause) {
    try {
      if (process.waitFor(1, TimeUnit.SECONDS)) {
        return new MimirConnectionException(
            "target JVM exited with code %d before connecting".formatted(process.exitValue()),
            cause);
      }
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    process.destroyForcibly();
    return cause;
  }

  private static void forward(final InputStream source, final PrintStream sink) {
    Thread.ofVirtual()
        .start(
            () -> {
              try (source) {
                source.transferTo(sink);
              } catch (final IOException ignored) {
                // the stream ends when the target exits
              }
            });
  }
}
