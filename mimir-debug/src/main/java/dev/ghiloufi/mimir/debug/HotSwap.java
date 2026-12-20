package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.command.RedefineCommands.ClassDefinition;
import dev.ghiloufi.mimir.protocol.command.RedefineCommands.RedefineClasses;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capability;
import dev.ghiloufi.mimir.session.Session;
import java.util.List;

/** Replaces the code of a loaded class in the running target. */
public final class HotSwap {

  private final Session session;
  private final ClassCatalog catalog;
  private final BreakpointManager breakpoints;

  public HotSwap(
      final Session session, final ClassCatalog catalog, final BreakpointManager breakpoints) {
    this.breakpoints = breakpoints;
    this.session = session;
    this.catalog = catalog;
  }

  /**
   * Method bodies can change. Adding, removing or reordering members, or changing the class
   * hierarchy, is refused by the VM. Frames already running keep executing the old code.
   */
  public List<Breakpoints.Info> redefine(final String className, final byte[] classFile) {
    if (!session.info().capabilities().has(Capability.CAN_REDEFINE_CLASSES)) {
      throw new MimirUsageException("this VM cannot redefine classes");
    }
    final ReferenceTypeId type = catalog.findLoaded(className);
    try {
      session.send(new RedefineClasses(List.of(new ClassDefinition(type, classFile))));
    } catch (final MimirCommandException e) {
      throw new MimirCommandException(e.errorCode(), explain(className, e));
    }
    // Method IDs, line tables and field IDs may all have changed.
    catalog.forget(type);
    return breakpoints.reapplyFor(className);
  }

  private static String explain(final String className, final MimirCommandException e) {
    final String reason =
        switch (JdwpError.fromCode(e.errorCode())) {
          case ADD_METHOD_NOT_IMPLEMENTED -> "the VM does not allow adding a method";
          case DELETE_METHOD_NOT_IMPLEMENTED -> "the VM does not allow removing a method";
          case SCHEMA_CHANGE_NOT_IMPLEMENTED -> "the VM does not allow adding or removing fields";
          case HIERARCHY_CHANGE_NOT_IMPLEMENTED ->
              "the VM does not allow changing the superclass or interfaces";
          case CLASS_MODIFIERS_CHANGE_NOT_IMPLEMENTED ->
              "the VM does not allow changing class modifiers";
          case METHOD_MODIFIERS_CHANGE_NOT_IMPLEMENTED ->
              "the VM does not allow changing method modifiers";
          case NAMES_DONT_MATCH -> "the class file declares a different class name";
          case INVALID_CLASS_FORMAT -> "the file is not a valid class file";
          case UNSUPPORTED_VERSION -> "the class file version is not supported by this VM";
          case FAILS_VERIFICATION -> "the new class fails bytecode verification";
          case CIRCULAR_CLASS_DEFINITION -> "the new class would be its own superclass";
          case NOT_IMPLEMENTED -> "this VM does not implement class redefinition";
          default -> e.getMessage();
        };
    return "cannot redefine " + className + ": " + reason;
  }
}
