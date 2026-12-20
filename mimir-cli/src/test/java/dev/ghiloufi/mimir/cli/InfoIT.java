package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class InfoIT {

  private static final Pattern LISTENING =
      Pattern.compile("Listening for transport dt_socket at address: (\\d+)");

  @Test
  void info_attaches_to_a_real_jvm_and_prints_its_facts() throws Exception {
    final Path fixtures = Path.of(System.getProperty("fixtures.dir"));
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final Process process =
        new ProcessBuilder(
                java.toString(),
                "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:0",
                "-cp",
                fixtures.toString(),
                "dev.ghiloufi.mimir.fixtures.Counter")
            .redirectErrorStream(true)
            .start();
    try {
      final int port = readPort(process);
      final ByteArrayOutputStream out = new ByteArrayOutputStream();
      final ByteArrayOutputStream err = new ByteArrayOutputStream();

      final int exit =
          Main.run(
              new String[] {"info", "127.0.0.1:" + port},
              new PrintStream(out, true, StandardCharsets.UTF_8),
              new PrintStream(err, true, StandardCharsets.UTF_8));

      assertEquals(0, exit, err.toString(StandardCharsets.UTF_8));
      final String report = out.toString(StandardCharsets.UTF_8);
      assertTrue(report.contains("VM:"), report);
      assertTrue(report.contains("object=8"), report);
      assertTrue(report.matches("(?s).*Classes:\\s+\\d+ loaded.*"), report);
      assertTrue(report.matches("(?s).*Threads:\\s+[1-9]\\d*.*"), report);
    } finally {
      process.destroyForcibly();
    }
  }

  // The agent prints the chosen port on stdout, since address=...:0 lets the OS pick a free one.
  private static int readPort(final Process process) throws Exception {
    final BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    return CompletableFuture.supplyAsync(
            () -> {
              try {
                String line;
                while ((line = reader.readLine()) != null) {
                  final Matcher matcher = LISTENING.matcher(line);
                  if (matcher.find()) {
                    return Integer.parseInt(matcher.group(1));
                  }
                }
                throw new IllegalStateException("target exited before listening");
              } catch (final java.io.IOException e) {
                throw new IllegalStateException(e);
              }
            })
        .get(30, TimeUnit.SECONDS);
  }
}
