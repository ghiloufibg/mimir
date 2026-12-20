package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.TypeNames;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineEntry;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import java.util.Optional;
import java.util.OptionalInt;

/** Turns a code location back into something a person can read. */
public final class LocationDescriber {

  public record Described(
      String className, String methodName, Optional<String> file, OptionalInt line) {
    @Override
    public String toString() {
      final String where =
          file.map(f -> line.isPresent() ? f + ":" + line.getAsInt() : f).orElse("unknown source");
      return className + "." + methodName + "(" + where + ")";
    }
  }

  private final ClassCatalog catalog;

  public LocationDescriber(final ClassCatalog catalog) {
    this.catalog = catalog;
  }

  public Described describe(final Location location) {
    final String className = TypeNames.fromSignature(catalog.signature(location.classId()));
    final String methodName =
        catalog.methods(location.classId()).stream()
            .filter(method -> method.id().equals(location.methodId()))
            .map(MethodInfo::name)
            .findFirst()
            .orElse("?");
    return new Described(
        className, methodName, catalog.sourceFile(location.classId()), lineOf(location));
  }

  /** The line of the last table entry at or before the code index. */
  public OptionalInt lineOf(final Location location) {
    return switch (catalog.lines(location.classId(), location.methodId())) {
      case ClassCatalog.Lines.Present present ->
          present.table().entries().stream()
              .filter(entry -> entry.codeIndex() <= location.codeIndex())
              .max(java.util.Comparator.comparingLong(LineEntry::codeIndex))
              .map(entry -> OptionalInt.of(entry.line()))
              .orElse(OptionalInt.empty());
      case ClassCatalog.Lines.NoLineInfo none -> OptionalInt.empty();
      case ClassCatalog.Lines.Native nativeMethod -> OptionalInt.empty();
    };
  }
}
