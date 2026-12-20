package dev.ghiloufi.mimir.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.protocol.command.VmCommands.AllClassesWithGeneric;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllThreads;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Dispose;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Resume;
import dev.ghiloufi.mimir.transport.JdwpListener;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class StartupIT {

  // U+20000, a supplementary character: modified UTF-8 would send it as two 3-byte surrogates
  private static final String UNICODE_CLASS = "Ldev/ghiloufi/mimir/fixtures/Unicode𠀀;";

  @Test
  void real_jvm_answers_the_startup_sequence_and_sends_standard_utf8() throws Exception {
    final Path fixtures = Path.of(System.getProperty("fixtures.dir"));
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    try (JdwpListener listener = JdwpListener.open(0)) {
      final Process process =
          new ProcessBuilder(
                  java.toString(),
                  "-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:"
                      + listener.port(),
                  "-cp",
                  fixtures.toString(),
                  "dev.ghiloufi.mimir.fixtures.Counter")
              .redirectErrorStream(true)
              .redirectOutput(ProcessBuilder.Redirect.DISCARD)
              .start();
      try (SocketTransport transport =
          listener.accept(Duration.ofSeconds(30), SocketTransport.DEFAULT_MAX_FRAME_BYTES)) {
        final StartupSequence.Result startup = StartupSequence.run(transport);

        assertEquals(8, startup.info().idSizes().objectIdSize());
        assertTrue(startup.info().version().jdwpMajor() >= 21);
        assertTrue(startup.info().version().vmName().contains("VM"));

        startup.channel().send(new Resume());
        final List<ClassInfo> classes = waitForClass(startup.channel(), UNICODE_CLASS);

        assertTrue(classes.stream().anyMatch(c -> c.signature().equals("Ljava/lang/String;")));
        assertTrue(startup.channel().send(new AllThreads()).size() >= 1);
        startup.channel().send(new Dispose());
      } finally {
        process.destroyForcibly();
      }
    }
  }

  private static List<ClassInfo> waitForClass(final SyncChannel channel, final String signature)
      throws InterruptedException {
    final long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (System.nanoTime() < deadline) {
      final List<ClassInfo> classes = channel.send(new AllClassesWithGeneric());
      if (classes.stream().anyMatch(c -> c.signature().equals(signature))) {
        return classes;
      }
      Thread.sleep(100);
    }
    throw new AssertionError("class " + signature + " never appeared");
  }
}
