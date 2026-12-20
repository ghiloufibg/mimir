package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.protocol.value.ValueCodec;
import java.util.ArrayList;
import java.util.List;

/** Commands that run code in, or change state of, the target. */
public final class InvokeCommands {

  /** Resume only the invoking thread, not the whole VM. The safe default. */
  public static final int INVOKE_SINGLE_THREADED = 1;

  /** Call the method declared in the given class even if the object overrides it. */
  public static final int INVOKE_NONVIRTUAL = 2;

  private static final int CLASS_TYPE_SET = 3;
  private static final int OBJECT_SET = 9;
  private static final int ARRAY_SET = 13;
  private static final int STACK_FRAME_SET = 16;

  private InvokeCommands() {}

  /** The return value, or the exception the called method threw (then the value is meaningless). */
  public record InvokeResult(TaggedValue returnValue, ObjectValue exception) {
    public boolean threw() {
      return !exception.isNull();
    }
  }

  public record FieldAssignment(FieldId field, TaggedValue value) {}

  public record SlotAssignment(int slot, TaggedValue value) {}

  /**
   * Only valid on a thread suspended by an event, and it resumes that thread for the duration of
   * the call, so every frame ID read before it is stale afterwards.
   */
  public record InvokeInstance(
      ObjectId object,
      ThreadId thread,
      ReferenceTypeId declaringClass,
      MethodId method,
      List<TaggedValue> arguments,
      int options)
      implements Command<InvokeResult> {

    public InvokeInstance {
      arguments = List.copyOf(arguments);
    }

    @Override
    public int commandSet() {
      return OBJECT_SET;
    }

    @Override
    public int command() {
      return 6;
    }

    @Override
    public boolean resumesExecution() {
      return true;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object)
          .writeThreadId(thread)
          .writeReferenceTypeId(declaringClass)
          .writeMethodId(method);
      writeArguments(out, arguments);
      out.writeInt(options);
    }

    @Override
    public InvokeResult decodeReply(final JdwpReader in) {
      return readResult(in);
    }
  }

  public record InvokeStatic(
      ReferenceTypeId type,
      ThreadId thread,
      MethodId method,
      List<TaggedValue> arguments,
      int options)
      implements Command<InvokeResult> {

    public InvokeStatic {
      arguments = List.copyOf(arguments);
    }

    @Override
    public int commandSet() {
      return CLASS_TYPE_SET;
    }

    @Override
    public int command() {
      return 3;
    }

    @Override
    public boolean resumesExecution() {
      return true;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type).writeThreadId(thread).writeMethodId(method);
      writeArguments(out, arguments);
      out.writeInt(options);
    }

    @Override
    public InvokeResult decodeReply(final JdwpReader in) {
      return readResult(in);
    }
  }

  public record SetLocals(ThreadId thread, FrameId frame, List<SlotAssignment> assignments)
      implements Command<Ack> {
    public SetLocals {
      assignments = List.copyOf(assignments);
    }

    @Override
    public int commandSet() {
      return STACK_FRAME_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread).writeFrameId(frame).writeInt(assignments.size());
      for (final SlotAssignment assignment : assignments) {
        out.writeInt(assignment.slot());
        ValueCodec.writeTagged(out, assignment.value());
      }
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record SetInstanceFields(ObjectId object, List<FieldAssignment> assignments)
      implements Command<Ack> {
    public SetInstanceFields {
      assignments = List.copyOf(assignments);
    }

    @Override
    public int commandSet() {
      return OBJECT_SET;
    }

    @Override
    public int command() {
      return 3;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object).writeInt(assignments.size());
      writeFieldAssignments(out, assignments);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record SetStaticFields(ReferenceTypeId type, List<FieldAssignment> assignments)
      implements Command<Ack> {
    public SetStaticFields {
      assignments = List.copyOf(assignments);
    }

    @Override
    public int commandSet() {
      return CLASS_TYPE_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type).writeInt(assignments.size());
      writeFieldAssignments(out, assignments);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record SetArrayElements(ObjectId array, int first, List<TaggedValue> values)
      implements Command<Ack> {
    public SetArrayElements {
      values = List.copyOf(values);
    }

    @Override
    public int commandSet() {
      return ARRAY_SET;
    }

    @Override
    public int command() {
      return 3;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(array).writeInt(first).writeInt(values.size());
      values.forEach(value -> ValueCodec.writeUntagged(out, value));
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  /** Allocates a new String in the target. This is a visible side effect on its heap. */
  public record CreateString(String text) implements Command<ObjectId> {
    @Override
    public int commandSet() {
      return 1;
    }

    @Override
    public int command() {
      return 11;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeString(text);
    }

    @Override
    public ObjectId decodeReply(final JdwpReader in) {
      return in.readObjectId();
    }
  }

  public record Interfaces(ReferenceTypeId type) implements Command<List<ReferenceTypeId>> {
    @Override
    public int commandSet() {
      return 2;
    }

    @Override
    public int command() {
      return 10;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public List<ReferenceTypeId> decodeReply(final JdwpReader in) {
      final int count = in.readCount(Math.max(1, in.sizes().referenceTypeIdSize()));
      final List<ReferenceTypeId> interfaces = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        interfaces.add(in.readReferenceTypeId());
      }
      return List.copyOf(interfaces);
    }
  }

  private static void writeArguments(final JdwpWriter out, final List<TaggedValue> arguments) {
    out.writeInt(arguments.size());
    arguments.forEach(argument -> ValueCodec.writeTagged(out, argument));
  }

  private static void writeFieldAssignments(
      final JdwpWriter out, final List<FieldAssignment> assignments) {
    for (final FieldAssignment assignment : assignments) {
      out.writeFieldId(assignment.field());
      ValueCodec.writeUntagged(out, assignment.value());
    }
  }

  private static InvokeResult readResult(final JdwpReader in) {
    final TaggedValue returnValue = ValueCodec.readTagged(in);
    if (!(ValueCodec.readTagged(in) instanceof ObjectValue exception)) {
      throw new MimirProtocolException("invoke reply carries a non-object exception slot");
    }
    return new InvokeResult(returnValue, exception);
  }
}
