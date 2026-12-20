package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The layering rules of the design, checked against the real sources. */
class ArchitectureTest {

  private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();

  private static List<Path> sources(final String module) throws IOException {
    final Path main = ROOT.resolve(module).resolve("src/main/java");
    assertTrue(Files.isDirectory(main), "missing " + main);
    try (Stream<Path> files = Files.walk(main)) {
      return files.filter(path -> path.toString().endsWith(".java")).toList();
    }
  }

  private static List<String> violations(final String module, final Pattern forbidden)
      throws IOException {
    final List<String> found = new java.util.ArrayList<>();
    for (final Path file : sources(module)) {
      for (final String line : Files.readAllLines(file)) {
        if (line.startsWith("import ") && forbidden.matcher(line).find()) {
          found.add(file.getFileName() + ": " + line.trim());
        }
      }
    }
    return found;
  }

  @Test
  void production_code_never_uses_jdi() throws IOException {
    for (final String module :
        List.of(
            "mimir-core",
            "mimir-transport",
            "mimir-protocol",
            "mimir-session",
            "mimir-model",
            "mimir-debug",
            "mimir-eval",
            "mimir-dap",
            "mimir-cli",
            "mimir-fixtures")) {
      assertEquals(List.of(), violations(module, Pattern.compile("com\\.sun\\.jdi")), module);
    }
  }

  @Test
  void protocol_does_no_io() throws IOException {
    assertEquals(
        List.of(),
        violations(
            "mimir-protocol",
            Pattern.compile("import (static )?java\\.(net|io|nio\\.channels)\\.")));
  }

  @Test
  void transport_knows_nothing_about_protocol_or_above() throws IOException {
    assertEquals(
        List.of(),
        violations(
            "mimir-transport",
            Pattern.compile(
                "dev\\.ghiloufi\\.mimir\\.(protocol|session|model|debug|eval|dap|cli)\\.")));
  }

  @Test
  void lower_layers_never_import_upper_layers() throws IOException {
    assertEquals(
        List.of(), violations("mimir-core", Pattern.compile("dev\\.ghiloufi\\.mimir\\.(?!core)")));
    assertEquals(
        List.of(),
        violations(
            "mimir-protocol",
            Pattern.compile(
                "dev\\.ghiloufi\\.mimir\\.(transport|session|model|debug|eval|dap|cli)\\.")));
    assertEquals(
        List.of(),
        violations(
            "mimir-session",
            Pattern.compile("dev\\.ghiloufi\\.mimir\\.(model|debug|eval|dap|cli)\\.")));
    assertEquals(
        List.of(),
        violations(
            "mimir-model", Pattern.compile("dev\\.ghiloufi\\.mimir\\.(debug|eval|dap|cli)\\.")));
    assertEquals(
        List.of(),
        violations("mimir-debug", Pattern.compile("dev\\.ghiloufi\\.mimir\\.(eval|cli)\\.")));
  }

  @Test
  void no_thread_locals_and_no_preview_apis() throws IOException {
    for (final String module :
        List.of("mimir-session", "mimir-model", "mimir-debug", "mimir-dap", "mimir-cli")) {
      assertEquals(
          List.of(),
          violations(module, Pattern.compile("ThreadLocal|StructuredTaskScope")),
          module);
    }
  }

  @Test
  void eval_and_dap_never_import_the_layers_above_them() throws IOException {
    assertEquals(
        List.of(),
        violations("mimir-eval", Pattern.compile("dev\\.ghiloufi\\.mimir\\.(dap|cli)\\.")));
    assertEquals(
        List.of(), violations("mimir-dap", Pattern.compile("dev\\.ghiloufi\\.mimir\\.cli\\.")));
  }

  @Test
  void the_dap_server_never_writes_to_standard_output_because_that_is_the_protocol_stream()
      throws IOException {
    for (final Path file : sources("mimir-dap")) {
      final String text = Files.readString(file);
      assertTrue(
          !text.contains("System.out") && !text.contains("System.in"),
          file.getFileName() + " must use the streams it is given: stdout carries the protocol");
    }
  }
}
