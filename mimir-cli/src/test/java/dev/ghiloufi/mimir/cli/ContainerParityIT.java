package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.ghiloufi.mimir.dap.DapChannel;
import dev.ghiloufi.mimir.dap.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Runs the packaged jar inside a small Linux container and checks it behaves exactly as it does on
 * the host. Off by default so an ordinary build never needs Docker: enable it with {@code
 * -Dmimir.containers=true}. It drives the docker command line directly, because the project allows
 * no third-party test libraries.
 *
 * <p>This proves the same bytes behave the same on Linux. It cannot test macOS: containers share
 * the host's Linux kernel.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContainerParityIT {

  private static final String IMAGE =
      System.getProperty("mimir.container.image", "eclipse-temurin:25-jre");

  private static final Path JAR = Path.of("target", "mimir.jar").toAbsolutePath();

  private record Result(int exit, String out, String err) {}

  @BeforeAll
  void requireOptInAndDocker() throws Exception {
    assumeTrue(Boolean.getBoolean("mimir.containers"), "container tests are opt-in");
    final Result info = docker(List.of("image", "inspect", "--format", "{{.Id}}", IMAGE), "");
    assumeTrue(
        info.exit() == 0,
        "image " + IMAGE + " is not present locally; pull it once or set -Dmimir.container.image");
  }

  /**
   * Small and short-lived: capped memory and CPU, nothing kept afterwards, files mounted read-only.
   */
  private static List<String> run(final List<String> javaArgs) {
    final List<String> command =
        new ArrayList<>(
            List.of(
                "run",
                "--rm",
                "-i",
                "--memory=512m",
                "--cpus=2",
                "--mount",
                "type=bind,source=" + JAR.getParent() + ",target=/app,readonly",
                "--mount",
                "type=bind,source="
                    + System.getProperty("fixtures.dir")
                    + ",target=/fixtures,readonly",
                IMAGE,
                "java",
                "--enable-native-access=ALL-UNNAMED",
                "-jar",
                "/app/mimir.jar"));
    command.addAll(javaArgs);
    return command;
  }

  private static Result docker(final List<String> args, final String stdin) throws Exception {
    final List<String> command = new ArrayList<>();
    command.add("docker");
    command.addAll(args);
    return execute(command, stdin);
  }

  private static Result host(final List<String> javaArgs, final String stdin) throws Exception {
    final List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.addAll(List.of("-jar", JAR.toString()));
    command.addAll(javaArgs);
    return execute(command, stdin);
  }

  private static Result execute(final List<String> command, final String stdin) throws Exception {
    final Process process = new ProcessBuilder(command).start();
    process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
    process.getOutputStream().close();
    final var out = process.getInputStream().readAllBytes();
    final var err = process.getErrorStream().readAllBytes();
    assertTrue(process.waitFor(180, TimeUnit.SECONDS), "timed out: " + command);
    return new Result(
        process.exitValue(),
        new String(out, StandardCharsets.UTF_8),
        new String(err, StandardCharsets.UTF_8));
  }

  private static String normalise(final String text) {
    return text.replace("\r\n", "\n").strip();
  }

  /** No line numbers are written here: the markers find them, so the script follows the source. */
  private static String sessionScript() {
    return String.join(
            "\n",
            "break dev.ghiloufi.mimir.fixtures.Steps:" + FixtureLines.of("Steps", "call"),
            "run",
            "where",
            "locals",
            "next",
            "print total + 10",
            "step",
            "locals",
            "finish",
            "breakpoints",
            "quit")
        + "\n";
  }

  @Test
  void the_same_scripted_session_prints_the_same_transcript_on_the_host_and_in_linux()
      throws Exception {
    final List<String> arguments =
        List.of("launch", "--cp", "@FIXTURES@", "dev.ghiloufi.mimir.fixtures.Steps");
    final Result onHost =
        host(withFixtures(arguments, System.getProperty("fixtures.dir")), sessionScript());
    final Result inContainer = docker(run(withFixtures(arguments, "/fixtures")), sessionScript());

    assertEquals(0, onHost.exit(), onHost.err());
    assertEquals(0, inContainer.exit(), inContainer.err());
    assertTrue(normalise(onHost.out()).contains("Breakpoint 1 hit at"), onHost.out());
    assertTrue(normalise(onHost.out()).contains("Step completed at"), onHost.out());
    assertEquals(normalise(onHost.out()), normalise(inContainer.out()));
  }

  private static List<String> withFixtures(final List<String> arguments, final String fixtures) {
    return arguments.stream().map(arg -> arg.equals("@FIXTURES@") ? fixtures : arg).toList();
  }

  @Test
  void the_jar_starts_and_prints_its_usage_in_the_container() throws Exception {
    final Result help = docker(run(List.of("help")), "");

    assertEquals(0, help.exit(), help.err());
    assertTrue(help.out().contains("usage: mimir"), help.out());
  }

  @Test
  void exit_codes_and_one_line_errors_are_the_same_in_the_container() throws Exception {
    final Result onHost = host(List.of("info", "127.0.0.1:1"), "");
    final Result inContainer = docker(run(List.of("info", "127.0.0.1:1")), "");

    assertEquals(Main.EXIT_CONNECTION_FAILURE, onHost.exit());
    assertEquals(onHost.exit(), inContainer.exit());
    // The text after the last colon comes from the JDK's socket layer and differs by operating
    // system ("Connection refused: getsockopt" on Windows), so only Mimir's own part is compared.
    final String mimirPart = "mimir: cannot connect to 127.0.0.1:1: Connection refused";
    for (final Result result : List.of(onHost, inContainer)) {
      assertEquals(1, normalise(result.err()).lines().count(), result.err());
      assertTrue(normalise(result.err()).startsWith(mimirPart), result.err());
    }
  }

  @Test
  void the_dap_server_answers_initialize_over_stdio_in_the_container() throws Exception {
    final Process process = new ProcessBuilder(prefixed(run(List.of("dap")))).start();
    try {
      final DapChannel channel =
          new DapChannel(process.getInputStream(), process.getOutputStream());
      channel.write(
          Json.object()
              .with("seq", 1L)
              .with("type", "request")
              .with("command", "initialize")
              .with("arguments", Json.object()));

      final Json.Obj response = channel.read().orElseThrow();

      assertTrue(response.bool("success", false), response.toString());
      assertTrue(response.object("body").bool("supportsLogPoints", false));
      process.getOutputStream().close();
      assertTrue(process.waitFor(60, TimeUnit.SECONDS));
      assertEquals(0, process.exitValue());
    } finally {
      process.destroyForcibly();
    }
  }

  private static List<String> prefixed(final List<String> dockerArgs) {
    final List<String> command = new ArrayList<>();
    command.add("docker");
    command.addAll(dockerArgs);
    return command;
  }

  @Test
  void a_launched_program_runs_to_completion_inside_the_container() throws Exception {
    final Result result =
        docker(
            run(List.of("launch", "--cp", "/fixtures", "dev.ghiloufi.mimir.fixtures.Steps")),
            "run\nquit\n");

    assertEquals(0, result.exit(), result.err());
    assertTrue(normalise(result.out()).contains("Program exited"), result.out());
    assertTrue(normalise(result.out()).contains("3"), "the fixture prints 3: " + result.out());
  }
}
