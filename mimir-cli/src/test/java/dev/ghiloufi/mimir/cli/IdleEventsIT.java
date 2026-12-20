package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** Input arrives slowly, the way a person types, so events land while the REPL is idle. */
class IdleEventsIT {

  private static final String PKG = "dev.ghiloufi.mimir.fixtures.";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private String out() {
    synchronized (outBytes) {
      return outBytes.toString(StandardCharsets.UTF_8);
    }
  }

  private void awaitOutput(final String text) throws InterruptedException {
    final long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
    while (!out().contains(text)) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("never saw '" + text + "' in: " + out());
      }
      Thread.sleep(20);
    }
  }

  @Test
  void a_breakpoint_hit_by_another_thread_while_idle_is_reported_before_the_next_prompt()
      throws Exception {
    final PipedOutputStream typed = new PipedOutputStream();
    final PipedInputStream input = new PipedInputStream(typed);
    final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    final CompletableFuture<Integer> session =
        CompletableFuture.supplyAsync(
            () ->
                Main.run(
                    new String[] {
                      "launch", "--cp", System.getProperty("fixtures.dir"), PKG + "Async"
                    },
                    input,
                    out,
                    err));

    typed.write(
        ("break "
                + PKG
                + "Async:"
                + FixtureLines.of("Async", "main")
                + "\nbreak "
                + PKG
                + "Async:"
                + FixtureLines.of("Async", "worker")
                + "\nrun\n")
            .getBytes(StandardCharsets.UTF_8));
    typed.flush();
    awaitOutput("Breakpoint 1 hit at");
    assertTrue(!out().contains("async-worker"), "the worker has not run yet: " + out());

    Thread.sleep(1500);
    typed.write("\n".getBytes(StandardCharsets.UTF_8));
    typed.flush();
    awaitOutput("Current thread is now async-worker");
    typed.write("where 1\ncontinue\nquit\n".getBytes(StandardCharsets.UTF_8));
    typed.close();

    assertEquals(
        0,
        session.get(60, java.util.concurrent.TimeUnit.SECONDS),
        errBytes.toString(StandardCharsets.UTF_8));
    final String output = out();
    assertTrue(
        output.contains("Breakpoint 2 hit at " + PKG + "Async.lambda$main$0(Async.java:"), output);
    assertTrue(output.contains("#0  " + PKG + "Async.lambda$main$0(Async.java:"), output);
    assertTrue(output.contains("Program exited"), output);
  }
}
