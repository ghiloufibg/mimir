package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineTable;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineTableOf;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.Methods;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.Signature;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.SourceFile;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FieldInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.Fields;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.Superclass;
import dev.ghiloufi.mimir.protocol.command.InvokeCommands.Interfaces;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllClassesWithGeneric;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.session.Session;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Class facts that cannot change while a class stays loaded (methods, line tables, signatures) are
 * cached for the whole session. The set of loaded classes is always asked fresh.
 */
public final class ClassCatalog {

  /** What a method offers for mapping code indexes to source lines. */
  public sealed interface Lines permits Lines.Present, Lines.NoLineInfo, Lines.Native {
    record Present(LineTable table) implements Lines {}

    /** The class was compiled without line numbers (no -g). */
    record NoLineInfo() implements Lines {}

    record Native() implements Lines {}
  }

  private record MethodKey(ReferenceTypeId type, MethodId method) {}

  private final Session session;
  private final ConcurrentHashMap<ReferenceTypeId, List<MethodInfo>> methods =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<MethodKey, Lines> lines = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ReferenceTypeId, String> signatures = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ReferenceTypeId, List<FieldInfo>> fields =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ReferenceTypeId, ReferenceTypeId> superclasses =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ReferenceTypeId, List<ReferenceTypeId>> interfaces =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ReferenceTypeId, Optional<String>> sourceFiles =
      new ConcurrentHashMap<>();

  public ClassCatalog(final Session session) {
    this.session = session;
  }

  public List<ClassInfo> loadedClasses() {
    return session.send(new AllClassesWithGeneric());
  }

  /** The loaded class with this fully qualified name, or a usage error. */
  public ReferenceTypeId findLoaded(final String className) {
    final String signature = "L" + className.replace('.', '/') + ";";
    return loadedClasses().stream()
        .filter(c -> c.signature().equals(signature))
        .map(ClassInfo::typeId)
        .findFirst()
        .orElseThrow(() -> new MimirUsageException("class " + className + " is not loaded yet"));
  }

  /** Drops what was learned about a class, after the VM replaced its code. */
  public void forget(final ReferenceTypeId type) {
    methods.remove(type);
    fields.remove(type);
    sourceFiles.remove(type);
    lines.keySet().removeIf(key -> key.type().equals(type));
  }

  public List<MethodInfo> methods(final ReferenceTypeId type) {
    return methods.computeIfAbsent(type, key -> session.send(new Methods(key)));
  }

  public String signature(final ReferenceTypeId type) {
    return signatures.computeIfAbsent(type, key -> session.send(new Signature(key)));
  }

  public List<FieldInfo> fields(final ReferenceTypeId type) {
    return fields.computeIfAbsent(type, key -> session.send(new Fields(key)));
  }

  /** A null ID for java.lang.Object and for interfaces. */
  public ReferenceTypeId superclass(final ReferenceTypeId type) {
    return superclasses.computeIfAbsent(type, key -> session.send(new Superclass(key)));
  }

  public List<ReferenceTypeId> interfaces(final ReferenceTypeId type) {
    return interfaces.computeIfAbsent(type, key -> session.send(new Interfaces(key)));
  }

  public Optional<String> sourceFile(final ReferenceTypeId type) {
    return sourceFiles.computeIfAbsent(type, this::fetchSourceFile);
  }

  public Lines lines(final ReferenceTypeId type, final MethodId method) {
    return lines.computeIfAbsent(new MethodKey(type, method), key -> fetchLines(type, method));
  }

  private Optional<String> fetchSourceFile(final ReferenceTypeId type) {
    try {
      return Optional.of(session.send(new SourceFile(type)));
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.ABSENT_INFORMATION) {
        return Optional.empty();
      }
      throw e;
    }
  }

  private Lines fetchLines(final ReferenceTypeId type, final MethodId method) {
    try {
      return new Lines.Present(session.send(new LineTableOf(type, method)));
    } catch (final MimirCommandException e) {
      return switch (JdwpError.fromCode(e.errorCode())) {
        case ABSENT_INFORMATION -> new Lines.NoLineInfo();
        case NATIVE_METHOD -> new Lines.Native();
        default -> throw e;
      };
    }
  }
}
