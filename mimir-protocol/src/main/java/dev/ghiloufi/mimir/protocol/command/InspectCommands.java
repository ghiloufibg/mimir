package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.ValueCodec;
import java.util.ArrayList;
import java.util.List;

/** Commands that read variables, fields and array contents. */
public final class InspectCommands {

  private static final int REFERENCE_TYPE_SET = 2;
  private static final int CLASS_TYPE_SET = 3;
  private static final int METHOD_SET = 6;
  private static final int OBJECT_SET = 9;
  private static final int ARRAY_SET = 13;
  private static final int STACK_FRAME_SET = 16;
  private static final int STATIC_MODIFIER = 0x0008;

  private InspectCommands() {}

  public record VariableInfo(long codeIndex, String name, String signature, int length, int slot) {

    /** Local variables are only valid between their first and last code index. */
    public boolean isVisibleAt(final long index) {
      return index >= codeIndex && index < codeIndex + length;
    }
  }

  public record VariableTable(int argumentCount, List<VariableInfo> variables) {
    public VariableTable {
      variables = List.copyOf(variables);
    }
  }

  public record FieldInfo(FieldId id, String name, String signature, int modifiers) {
    public boolean isStatic() {
      return (modifiers & STATIC_MODIFIER) != 0;
    }
  }

  public record SlotRequest(int slot, Tag tag) {}

  public record ArrayRegion(Tag elementTag, List<TaggedValue> values) {
    public ArrayRegion {
      values = List.copyOf(values);
    }
  }

  /** Fails with ABSENT_INFORMATION when the class was compiled without local variable info. */
  public record VariableTableOf(ReferenceTypeId type, MethodId method)
      implements Command<VariableTable> {
    private static final int MIN_BYTES_PER_VARIABLE = 8 + 4 + 4 + 4 + 4;

    @Override
    public int commandSet() {
      return METHOD_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type).writeMethodId(method);
    }

    @Override
    public VariableTable decodeReply(final JdwpReader in) {
      final int argumentCount = in.readInt();
      final int count = in.readCount(MIN_BYTES_PER_VARIABLE);
      final List<VariableInfo> variables = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        variables.add(
            new VariableInfo(
                in.readLong(), in.readString(), in.readString(), in.readInt(), in.readInt()));
      }
      return new VariableTable(argumentCount, variables);
    }
  }

  public record Fields(ReferenceTypeId type) implements Command<List<FieldInfo>> {
    private static final int MIN_BYTES_PER_FIELD = 4 + 4 + 4;

    @Override
    public int commandSet() {
      return REFERENCE_TYPE_SET;
    }

    @Override
    public int command() {
      return 4;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public List<FieldInfo> decodeReply(final JdwpReader in) {
      final int count = in.readCount(MIN_BYTES_PER_FIELD + in.sizes().fieldIdSize());
      final List<FieldInfo> fields = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        fields.add(new FieldInfo(in.readFieldId(), in.readString(), in.readString(), in.readInt()));
      }
      return List.copyOf(fields);
    }
  }

  /** The superclass, or a null ID for java.lang.Object. */
  public record Superclass(ReferenceTypeId type) implements Command<ReferenceTypeId> {
    @Override
    public int commandSet() {
      return CLASS_TYPE_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public ReferenceTypeId decodeReply(final JdwpReader in) {
      return in.readReferenceTypeId();
    }
  }

  public record StaticValues(ReferenceTypeId type, List<FieldId> fields)
      implements Command<List<TaggedValue>> {
    @Override
    public int commandSet() {
      return REFERENCE_TYPE_SET;
    }

    @Override
    public int command() {
      return 6;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type).writeInt(fields.size());
      fields.forEach(out::writeFieldId);
    }

    @Override
    public List<TaggedValue> decodeReply(final JdwpReader in) {
      return readTaggedValues(in);
    }
  }

  public record ObjectValues(ObjectId object, List<FieldId> fields)
      implements Command<List<TaggedValue>> {
    @Override
    public int commandSet() {
      return OBJECT_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object).writeInt(fields.size());
      fields.forEach(out::writeFieldId);
    }

    @Override
    public List<TaggedValue> decodeReply(final JdwpReader in) {
      return readTaggedValues(in);
    }
  }

  /**
   * Fails with INVALID_FRAMEID once the thread has resumed, and THREAD_NOT_SUSPENDED if running.
   */
  public record FrameValues(ThreadId thread, FrameId frame, List<SlotRequest> slots)
      implements Command<List<TaggedValue>> {
    @Override
    public int commandSet() {
      return STACK_FRAME_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread).writeFrameId(frame).writeInt(slots.size());
      for (final SlotRequest slot : slots) {
        out.writeInt(slot.slot()).writeByte(slot.tag().code());
      }
    }

    @Override
    public List<TaggedValue> decodeReply(final JdwpReader in) {
      return readTaggedValues(in);
    }
  }

  /** The tagged null reference for static methods. */
  public record ThisObject(ThreadId thread, FrameId frame) implements Command<TaggedValue> {
    @Override
    public int commandSet() {
      return STACK_FRAME_SET;
    }

    @Override
    public int command() {
      return 3;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread).writeFrameId(frame);
    }

    @Override
    public TaggedValue decodeReply(final JdwpReader in) {
      return ValueCodec.readTagged(in);
    }
  }

  public record ArrayLength(ObjectId array) implements Command<Integer> {
    @Override
    public int commandSet() {
      return ARRAY_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(array);
    }

    @Override
    public Integer decodeReply(final JdwpReader in) {
      return in.readInt();
    }
  }

  public record ArrayElements(ObjectId array, int first, int length)
      implements Command<ArrayRegion> {
    @Override
    public int commandSet() {
      return ARRAY_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(array).writeInt(first).writeInt(length);
    }

    /** Primitive elements are untagged, object elements each carry their own tag. */
    @Override
    public ArrayRegion decodeReply(final JdwpReader in) {
      final Tag elementTag = Tag.fromCode(in.readUnsignedByte());
      final int count = in.readCount(1);
      final List<TaggedValue> values = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        values.add(
            elementTag.isObject()
                ? ValueCodec.readTagged(in)
                : ValueCodec.readUntagged(in, elementTag));
      }
      return new ArrayRegion(elementTag, values);
    }
  }

  private static List<TaggedValue> readTaggedValues(final JdwpReader in) {
    final int count = in.readCount(1);
    final List<TaggedValue> values = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      values.add(ValueCodec.readTagged(in));
    }
    return List.copyOf(values);
  }
}
