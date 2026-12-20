package dev.ghiloufi.mimir.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllThreads;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Resume;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Suspend;
import dev.ghiloufi.mimir.protocol.event.Event;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LaunchIT {

  private static final Duration LONG = Duration.ofSeconds(30);

  private static LaunchSpec spec(final String mainClass, final List<String> jvmArgs) {
    return new LaunchSpec(
        LaunchSpec.currentJava(),
        jvmArgs,
        System.getProperty("fixtures.dir"),
        mainClass,
        List.of("a", "b"),
        Duration.ofSeconds(20));
  }

  private static PrintStream sink(final ByteArrayOutputStream bytes) {
    return new PrintStream(bytes, true, StandardCharsets.UTF_8);
  }

  @Test
  void launched_target_starts_suspended_resumes_and_ends_the_session_when_it_exits()
      throws Exception {
    final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    try (Launcher.Launched launched =
        Launcher.launch(
            spec("dev.ghiloufi.mimir.fixtures.Quick", List.of()),
            sink(stdout),
            sink(new ByteArrayOutputStream()),
            LONG,
            SocketTransport.DEFAULT_MAX_FRAME_BYTES)) {
      final Session session = launched.session();
      assertTrue(session.send(new AllThreads()).size() >= 1);

      session.send(new Suspend());
      session.send(new Resume());
      session.send(new Resume());

      boolean sawVmDeath = false;
      EventQueue.Polled polled;
      do {
        polled = session.events().poll(LONG);
        if (polled instanceof EventQueue.Polled.Batch batch) {
          sawVmDeath |= batch.batch().events().stream().anyMatch(Event.VmDeath.class::isInstance);
        }
      } while (polled instanceof EventQueue.Polled.Batch);

      assertInstanceOf(EventQueue.Polled.Closed.class, polled);
      assertTrue(sawVmDeath, "VM_DEATH event never arrived");
      assertTrue(launched.process().waitFor(10, TimeUnit.SECONDS));
      assertEquals(0, launched.process().exitValue());
      assertThrows(MimirConnectionException.class, () -> session.send(new AllThreads()));
    }
    Thread.sleep(200);
    assertTrue(stdout.toString(StandardCharsets.UTF_8).contains("quick a,b"));
  }

  @Test
  void target_that_dies_before_connecting_is_reported_with_its_exit_code() {
    final MimirConnectionException e =
        assertThrows(
            MimirConnectionException.class,
            () ->
                Launcher.launch(
                    spec("dev.ghiloufi.mimir.fixtures.Quick", List.of("-XX:+NoSuchFlagAtAll")),
                    sink(new ByteArrayOutputStream()),
                    sink(new ByteArrayOutputStream()),
                    LONG,
                    SocketTransport.DEFAULT_MAX_FRAME_BYTES));

    assertTrue(e.getMessage().startsWith("target JVM exited with code 1"), e.getMessage());
  }

  @Test
  void closing_the_launch_kills_a_target_that_is_still_running() throws Exception {
    final Process process;
    try (Launcher.Launched launched =
        Launcher.launch(
            spec("dev.ghiloufi.mimir.fixtures.Counter", List.of()),
            sink(new ByteArrayOutputStream()),
            sink(new ByteArrayOutputStream()),
            LONG,
            SocketTransport.DEFAULT_MAX_FRAME_BYTES)) {
      process = launched.process();
      assertTrue(process.isAlive());
    }

    assertTrue(process.waitFor(5, TimeUnit.SECONDS));
  }
}
