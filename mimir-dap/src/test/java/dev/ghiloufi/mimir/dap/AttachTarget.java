package dev.ghiloufi.mimir.dap;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A fixture JVM already waiting for a debugger, to be attached to rather than launched. */
final class AttachTarget implements AutoCloseable {

  private static final Pattern LISTENING =
      Pattern.compile("Listening for transport dt_socket at address: (\\d+)");

  private final Process process;
  private final int port;

  private AttachTarget(final Process process, final int port) {
    this.process = process;
    this.port = port;
  }

  static AttachTarget start(final String simpleClassName) throws Exception {
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final Process process =
        new ProcessBuilder(
                java.toString(),
                "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:0",
                "-cp",
                System.getProperty("fixtures.dir"),
                FixtureFiles.PACKAGE + simpleClassName)
            .redirectErrorStream(true)
            .start();
    final BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    final int port =
        CompletableFuture.supplyAsync(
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
    return new AttachTarget(process, port);
  }

  int port() {
    return port;
  }

  boolean waitForExit(final long seconds) throws InterruptedException {
    return process.waitFor(seconds, TimeUnit.SECONDS);
  }

  @Override
  public void close() {
    process.destroyForcibly();
  }
}
