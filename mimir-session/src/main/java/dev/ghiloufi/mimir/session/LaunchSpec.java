package dev.ghiloufi.mimir.session;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

public record LaunchSpec(
    Path javaExecutable,
    List<String> jvmArgs,
    String classpath,
    String mainClass,
    List<String> programArgs,
    Duration connectTimeout) {

  public LaunchSpec {
    jvmArgs = List.copyOf(jvmArgs);
    programArgs = List.copyOf(programArgs);
  }

  public static Path currentJava() {
    return Path.of(System.getProperty("java.home"), "bin", "java");
  }
}
