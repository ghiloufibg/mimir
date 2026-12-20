package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirStaleHandleException;
import dev.ghiloufi.mimir.core.TypeNames;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import dev.ghiloufi.mimir.protocol.command.Command;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayElements;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayLength;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayRegion;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FieldInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.Fields;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.FrameValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ObjectValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.SlotRequest;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.StaticValues;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.Superclass;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ThisObject;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableInfo;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableTable;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.VariableTableOf;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands.StringValue;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.session.Session;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Reads variables, fields and array contents of a suspended thread. */
public final class Inspector {

  private static final int STATIC_METHOD = 0x0008;

  /** A named value together with the static type it was declared with. */
  public record Variable(String name, String typeSignature, TaggedValue value, int slot) {
    public String typeName() {
      return TypeNames.fromSignature(typeSignature);
    }
  }

  private final Session session;
  private final ClassCatalog catalog;

  public Inspector(final Session session, final ClassCatalog catalog) {
    this.session = session;
    this.catalog = catalog;
  }

  /**
   * Locals visible at the frame's current position. Without a local variable table (class compiled
   * without -g) only the arguments can be known, and they are named arg0, arg1, ...
   */
  public List<Variable> locals(final FrameMirror frame) {
    final Location location = frame.location();
    final List<SlotType> slots = visibleSlots(location);
    if (slots.isEmpty()) {
      return List.of();
    }
    final List<SlotRequest> requests =
        slots.stream().map(slot -> new SlotRequest(slot.slot(), tagOf(slot.signature()))).toList();
    final List<TaggedValue> values =
        send(new FrameValues(frame.thread().id(), frame.frameId(), requests));
    final List<Variable> variables = new ArrayList<>(slots.size());
    for (int i = 0; i < slots.size(); i++) {
      variables.add(
          new Variable(
              slots.get(i).name(), slots.get(i).signature(), values.get(i), slots.get(i).slot()));
    }
    return List.copyOf(variables);
  }

  public Optional<ObjectValue> thisObject(final FrameMirror frame) {
    final TaggedValue value = send(new ThisObject(frame.thread().id(), frame.frameId()));
    return value instanceof ObjectValue object && !object.isNull()
        ? Optional.of(object)
        : Optional.empty();
  }

  /** Instance fields of the object and of every superclass, the object's own class first. */
  public List<Variable> fields(final ObjectId object) {
    final List<FieldInfo> all = new ArrayList<>();
    ReferenceTypeId type = typeOf(object);
    while (!type.isNull()) {
      send(new Fields(type)).stream().filter(field -> !field.isStatic()).forEach(all::add);
      type = send(new Superclass(type));
    }
    if (all.isEmpty()) {
      return List.of();
    }
    final List<TaggedValue> values =
        sendOnObject(object, new ObjectValues(object, all.stream().map(FieldInfo::id).toList()));
    final List<Variable> variables = new ArrayList<>(all.size());
    for (int i = 0; i < all.size(); i++) {
      variables.add(new Variable(all.get(i).name(), all.get(i).signature(), values.get(i), -1));
    }
    return List.copyOf(variables);
  }

  public List<Variable> staticFields(final ReferenceTypeId type) {
    final List<FieldInfo> statics =
        send(new Fields(type)).stream().filter(FieldInfo::isStatic).toList();
    if (statics.isEmpty()) {
      return List.of();
    }
    final List<TaggedValue> values =
        send(new StaticValues(type, statics.stream().map(FieldInfo::id).toList()));
    final List<Variable> variables = new ArrayList<>(statics.size());
    for (int i = 0; i < statics.size(); i++) {
      variables.add(
          new Variable(statics.get(i).name(), statics.get(i).signature(), values.get(i), -1));
    }
    return List.copyOf(variables);
  }

  public int arrayLength(final ObjectId array) {
    return sendOnObject(array, new ArrayLength(array));
  }

  public ArrayRegion arrayElements(final ObjectId array, final int first, final int count) {
    return sendOnObject(array, new ArrayElements(array, first, count));
  }

  public String stringValue(final ObjectId string) {
    return sendOnObject(string, new StringValue(string));
  }

  /** The runtime class of the object. */
  public String className(final ObjectId object) {
    return TypeNames.fromSignature(catalog.signature(typeOf(object)));
  }

  private ReferenceTypeId typeOf(final ObjectId object) {
    return sendOnObject(object, new ObjectCommands.ReferenceType(object)).typeId();
  }

  private record SlotType(int slot, String name, String signature) {}

  private List<SlotType> visibleSlots(final Location location) {
    try {
      final VariableTable table =
          send(new VariableTableOf(location.classId(), location.methodId()));
      return table.variables().stream()
          .filter(variable -> variable.isVisibleAt(location.codeIndex()))
          .sorted(java.util.Comparator.comparingInt(VariableInfo::slot))
          .map(variable -> new SlotType(variable.slot(), variable.name(), variable.signature()))
          .toList();
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.ABSENT_INFORMATION) {
        return argumentsOnly(location);
      }
      throw e;
    }
  }

  private List<SlotType> argumentsOnly(final Location location) {
    final MethodInfo method =
        catalog.methods(location.classId()).stream()
            .filter(candidate -> candidate.id().equals(location.methodId()))
            .findFirst()
            .orElseThrow();
    int slot = (method.modifiers() & STATIC_METHOD) != 0 ? 0 : 1;
    final List<SlotType> arguments = new ArrayList<>();
    for (final String parameter : parameterSignatures(method.signature())) {
      arguments.add(new SlotType(slot, "arg" + arguments.size(), parameter));
      // long and double occupy two slots
      slot += parameter.equals("J") || parameter.equals("D") ? 2 : 1;
    }
    return arguments;
  }

  public static List<String> parameterSignatures(final String methodSignature) {
    final List<String> parameters = new ArrayList<>();
    int i = methodSignature.indexOf('(') + 1;
    while (i < methodSignature.length() && methodSignature.charAt(i) != ')') {
      final int start = i;
      while (methodSignature.charAt(i) == '[') {
        i++;
      }
      if (methodSignature.charAt(i) == 'L') {
        i = methodSignature.indexOf(';', i);
      }
      i++;
      parameters.add(methodSignature.substring(start, i));
    }
    return parameters;
  }

  private static Tag tagOf(final String signature) {
    return Tag.fromCode(signature.charAt(0));
  }

  private <R> R send(final Command<R> command) {
    try {
      return session.send(command);
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.INVALID_FRAMEID) {
        throw new MimirStaleHandleException("frame is no longer valid: the thread has resumed", e);
      }
      throw e;
    }
  }

  private <R> R sendOnObject(final ObjectId object, final Command<R> command) {
    try {
      return send(command);
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.INVALID_OBJECT) {
        throw new MimirStaleHandleException(
            "object #" + object.value() + " was garbage collected", e);
      }
      throw e;
    }
  }
}
