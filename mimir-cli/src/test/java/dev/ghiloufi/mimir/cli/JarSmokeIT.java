package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
