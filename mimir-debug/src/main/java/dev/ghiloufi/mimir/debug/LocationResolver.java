package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineEntry;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassStatus;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Turns a source position into the code locations JDWP needs. A line is not a location. */
public final class LocationResolver {

  public sealed interface Resolution
      permits Resolution.Found,
          Resolution.ClassNotLoaded,
          Resolution.NoDebugInfo,
          Resolution.NoCode {

    /** The line may have moved: with {@code snapped} the code starts at a later line. */
    record Found(List<Location> locations, int line, boolean snapped) implements Resolution {
      public Found {
        locations = List.copyOf(locations);
      }
    }

    record ClassNotLoaded() implements Resolution {}

    /** Every method of the class lacks a line table: it was compiled without -g. */
    record NoDebugInfo() implements Resolution {}

    record NoCode() implements Resolution {}
  }

  private final ClassCatalog catalog;

  public LocationResolver(final ClassCatalog catalog) {
    this.catalog = catalog;
  }

  /**
   * A source file can hold the top-level class, its nested and anonymous classes (Outer$1) and
   * lambda bodies (synthetic methods of Outer), so every loaded class named Outer or Outer$... is
   * searched, not just one class.
   */
  public Resolution resolve(final String className, final int line) {
    final String outer = "L" + className.replace('.', '/');
    final List<ClassInfo> candidates =
        catalog.loadedClasses().stream()
            .filter(c -> c.typeTag() != TypeTag.ARRAY)
            .filter(c -> c.status().contains(ClassStatus.PREPARED))
            .filter(c -> c.signature().equals(outer + ";") || c.signature().startsWith(outer + "$"))
            .toList();
    if (candidates.isEmpty()) {
      return new Resolution.ClassNotLoaded();
    }

    final List<Location> exact = new ArrayList<>();
    final TreeMap<Integer, List<Location>> later = new TreeMap<>();
    boolean sawEntries = false;
    boolean sawMethodWithoutLines = false;
    for (final ClassInfo type : candidates) {
      for (final MethodInfo method : catalog.methods(type.typeId())) {
        switch (catalog.lines(type.typeId(), method.id())) {
          case ClassCatalog.Lines.Present present -> {
            // A class compiled without -g answers with an empty table, not with an error.
            sawMethodWithoutLines |= present.table().entries().isEmpty();
            for (final LineEntry entry : present.table().entries()) {
              sawEntries = true;
              final Location location =
                  new Location(type.typeTag(), type.typeId(), method.id(), entry.codeIndex());
              if (entry.line() == line) {
                exact.add(location);
              } else if (entry.line() > line) {
                later.computeIfAbsent(entry.line(), key -> new ArrayList<>()).add(location);
              }
            }
          }
          case ClassCatalog.Lines.NoLineInfo none -> sawMethodWithoutLines = true;
          case ClassCatalog.Lines.Native nativeMethod -> {}
        }
      }
    }
    if (!exact.isEmpty()) {
      return new Resolution.Found(exact, line, false);
    }
    if (!later.isEmpty()) {
      final Map.Entry<Integer, List<Location>> next = later.firstEntry();
      return new Resolution.Found(next.getValue(), next.getKey(), true);
    }
    return !sawEntries && sawMethodWithoutLines
        ? new Resolution.NoDebugInfo()
        : new Resolution.NoCode();
  }
}
