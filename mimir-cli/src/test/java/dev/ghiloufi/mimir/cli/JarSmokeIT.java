package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.dap.DapChannel;
import dev.ghiloufi.mimir.dap.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;

/** Runs the packaged jar as a real process, the way a user would. */
class JarSmokeIT {

  private static final Path JAR = Path.of("target", "mimir.jar").toAbsolutePath();

  private record Result(int exit, String out, String err) {}

  private static Result run(final String stdin, final String... args) throws Exception {
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final List<String> command =
        new java.util.ArrayList<>(List.of(java.toString(), "-jar", JAR.toString()));
    command.addAll(List.of(args));
    final Process process = new ProcessBuilder(command).start();
    process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
    process.getOutputStream().close();
    final String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    final String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(process.waitFor(60, TimeUnit.SECONDS), "mimir did not exit");
    return new Result(process.exitValue(), out, err);
  }

  @Test
  void the_jar_prints_help_and_exits_cleanly() throws Exception {
    final Result result = run("", "help");

    assertEquals(0, result.exit(), result.err());
    assertTrue(result.out().contains("usage: mimir"), result.out());
  }

  @Test
  void the_jar_bundles_only_mimir_classes_and_no_third_party_code() throws IOException {
    try (JarFile jar = new JarFile(JAR.toFile())) {
      final List<String> entries =
          jar.stream()
              .map(entry -> entry.getName())
              .filter(name -> name.endsWith(".class"))
              .toList();

      assertFalse(entries.isEmpty());
      assertTrue(
          entries.stream().allMatch(name -> name.startsWith("dev/ghiloufi/mimir/")),
          "unexpected classes: "
              + entries.stream().filter(name -> !name.startsWith("dev/ghiloufi/mimir/")).toList());
      assertTrue(
          entries.stream().noneMatch(name -> name.contains("fixtures")), "fixtures leaked in");
    }
  }

  @Test
  void the_jar_attaches_to_a_running_jvm_and_reports_its_facts() throws Exception {
    try (TargetJvm target = TargetJvm.start("dev.ghiloufi.mimir.fixtures.Counter")) {
      final Result result = run("", "info", target.address());

      assertEquals(0, result.exit(), result.err());
      assertTrue(result.out().contains("VM:"), result.out());
      assertTrue(result.out().matches("(?s).*Classes:\\s+\\d+ loaded.*"), result.out());
    }
  }

  @Test
  void the_jar_runs_an_interactive_session_from_piped_input() throws Exception {
    final int line = FixtureLines.of("Steps", "print");
    final Result result =
        run(
            "break dev.ghiloufi.mimir.fixtures.Steps:" + line + "\nrun\nprint total\nquit\n",
            "launch",
            "--cp",
            System.getProperty("fixtures.dir"),
            "dev.ghiloufi.mimir.fixtures.Steps");

    assertEquals(0, result.exit(), result.err());
    assertTrue(result.out().contains("Breakpoint 1 hit at"), result.out());
    assertTrue(result.out().lines().anyMatch(l -> l.equals("mimir> 3")), result.out());
  }

  @Test
  void connection_failure_exits_with_code_two_and_one_line_on_stderr() throws Exception {
    final Result result = run("", "info", "127.0.0.1:1");

    assertEquals(Main.EXIT_CONNECTION_FAILURE, result.exit());
    assertEquals(1, result.err().lines().count(), result.err());
    assertTrue(result.err().startsWith("mimir: cannot connect to 127.0.0.1:1"), result.err());
    assertTrue(Files.exists(JAR));
  }

  private static Process startDapProcess(final String... extraArgs) throws IOException {
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final List<String> command =
        new java.util.ArrayList<>(List.of(java.toString(), "-jar", JAR.toString(), "dap"));
    command.addAll(List.of(extraArgs));
    return new ProcessBuilder(command).start();
  }

  private static Json.Obj initializeRequest() {
    return Json.object()
        .with("seq", 1L)
        .with("type", "request")
        .with("command", "initialize")
        .with("arguments", Json.object());
  }

  @Test
  void the_jar_speaks_dap_over_stdio_with_nothing_else_on_stdout() throws Exception {
    final Process process = startDapProcess();
    try {
      final DapChannel channel =
          new DapChannel(process.getInputStream(), process.getOutputStream());

      channel.write(initializeRequest());
      final Json.Obj response = channel.read().orElseThrow();

      assertEquals("response", response.string("type"));
      assertEquals("initialize", response.string("command"));
      assertTrue(response.bool("success", false), response.toString());
      assertTrue(response.object("body").bool("supportsLogPoints", false));

      process.getOutputStream().close();
      assertTrue(process.waitFor(30, TimeUnit.SECONDS), "adapter must exit when stdin closes");
      assertEquals(0, process.exitValue());
      assertEquals(
          0,
          process.getInputStream().readAllBytes().length,
          "no stray output may follow the protocol messages");
    } finally {
      process.destroyForcibly();
    }
  }

  @Test
  void the_jar_serves_dap_on_a_loopback_port_and_announces_it_on_stderr() throws Exception {
    final Process process = startDapProcess("--port", "0");
    try {
      final java.io.BufferedReader stderr =
          new java.io.BufferedReader(
              new java.io.InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8));
      final String announcement = stderr.readLine();
      assertTrue(
          announcement != null
              && announcement.startsWith("mimir: debug adapter listening on 127.0.0.1:"),
          announcement);
      final int port = Integer.parseInt(announcement.substring(announcement.lastIndexOf(':') + 1));

      try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
        final DapChannel channel =
            new DapChannel(socket.getInputStream(), socket.getOutputStream());
        channel.write(initializeRequest());
        assertTrue(channel.read().orElseThrow().bool("success", false));
      }

      assertTrue(process.waitFor(30, TimeUnit.SECONDS), "adapter must exit when the client leaves");
      assertEquals(0, process.exitValue());
    } finally {
      process.destroyForcibly();
    }
  }

  @Test
  void dap_rejects_unknown_options_with_a_usage_error() throws Exception {
    final Result result = run("", "dap", "--bogus");

    assertEquals(Main.EXIT_USER_ERROR, result.exit());
    assertTrue(result.err().contains("usage: mimir dap [--port <number>]"), result.err());
  }

  @Test
  void dap_rejects_a_bad_port() throws Exception {
    assertEquals(Main.EXIT_USER_ERROR, run("", "dap", "--port", "abc").exit());
    assertEquals(Main.EXIT_USER_ERROR, run("", "dap", "--port", "70000").exit());
  }
}
