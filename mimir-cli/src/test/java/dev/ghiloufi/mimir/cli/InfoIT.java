package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class InfoIT {

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final ByteArrayOutputStream err = new ByteArrayOutputStream();

  private int run(final String... args) {
    return Main.run(
        args,
        new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return out.toString(StandardCharsets.UTF_8);
  }

  @Test
  void info_attaches_to_a_real_jvm_and_prints_its_facts() throws Exception {
    try (TargetJvm target = TargetJvm.start("dev.ghiloufi.mimir.fixtures.Counter")) {
      final int exit = run("info", target.address());

      assertEquals(0, exit, err.toString(StandardCharsets.UTF_8));
      assertTrue(out().contains("VM:"), out());
      assertTrue(out().contains("object=8"), out());
      assertTrue(out().matches("(?s).*Classes:\\s+\\d+ loaded.*"), out());
      assertTrue(out().matches("(?s).*Threads:\\s+[1-9]\\d*.*"), out());
    }
  }

  @Test
  void threads_lists_the_main_thread_of_a_suspended_target() throws Exception {
    try (TargetJvm target = TargetJvm.start("dev.ghiloufi.mimir.fixtures.Counter")) {
      final int exit = run("threads", target.address());

      assertEquals(0, exit, err.toString(StandardCharsets.UTF_8));
      assertTrue(out().matches("(?s).*#\\d+\\s+main\\s+\\w+ \\(suspended\\).*"), out());
    }
  }

  @Test
  void classes_filters_by_name_and_counts_matches() throws Exception {
    try (TargetJvm target = TargetJvm.start("dev.ghiloufi.mimir.fixtures.Counter")) {
      final int exit = run("classes", target.address(), "java.lang.String");

      assertEquals(0, exit, err.toString(StandardCharsets.UTF_8));
      assertTrue(
          out().contains("java.lang.String\n") || out().contains("java.lang.String\r\n"), out());
      assertTrue(out().contains("matching 'java.lang.String'"), out());
    }
  }

  @Test
  void detaching_lets_the_suspended_target_run_on() throws Exception {
    // The agent accepts one debugger per run, so the proof of a clean detach is that the target,
    // which was waiting suspended at startup, now runs to completion by itself.
    try (TargetJvm target = TargetJvm.start("dev.ghiloufi.mimir.fixtures.Quick")) {
      final int exit = run("threads", target.address());

      assertEquals(0, exit, err.toString(StandardCharsets.UTF_8));
      assertEquals(0, target.awaitExit(java.time.Duration.ofSeconds(20)));
    }
  }
}
