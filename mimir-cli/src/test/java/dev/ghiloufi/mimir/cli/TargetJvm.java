package dev.ghiloufi.mimir.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A fixture JVM waiting for a debugger on a port the OS chose. */
final class TargetJvm implements AutoCloseable {

  private static final Pattern LISTENING =
      Pattern.compile("Listening for transport dt_socket at address: (\\d+)");

  private final Process process;
  private final int port;

  private TargetJvm(final Process process, final int port) {
    this.process = process;
    this.port = port;
  }

  static TargetJvm start(final String mainClass) throws Exception {
    final Path fixtures = Path.of(System.getProperty("fixtures.dir"));
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final Process process =
        new ProcessBuilder(
                java.toString(),
                "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:0",
                "-cp",
                fixtures.toString(),
                mainClass)
            .redirectErrorStream(true)
            .start();
    return new TargetJvm(process, readPort(process));
  }

  String address() {
    return "127.0.0.1:" + port;
  }

  int awaitExit(final java.time.Duration timeout) throws InterruptedException {
    if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
      throw new AssertionError("target still running after " + timeout);
    }
    return process.exitValue();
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
              } catch (final IOException e) {
                throw new IllegalStateException(e);
              }
            })
        .get(30, TimeUnit.SECONDS);
  }

  @Override
  public void close() {
    process.destroyForcibly();
  }
}
