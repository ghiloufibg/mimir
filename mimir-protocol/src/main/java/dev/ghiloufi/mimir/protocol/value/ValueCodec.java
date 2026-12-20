package dev.ghiloufi.mimir.protocol.value;

import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ByteValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ShortValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.VoidValue;

public final class ValueCodec {

  private ValueCodec() {}

  public static TaggedValue readTagged(final JdwpReader in) {
    return readUntagged(in, Tag.fromCode(in.readUnsignedByte()));
  }

  /** Reads a value whose tag is known from context, as in StackFrame.GetValues replies. */
  public static TaggedValue readUntagged(final JdwpReader in, final Tag tag) {
    return switch (tag) {
      case BOOLEAN -> new BooleanValue(in.readBoolean());
      case BYTE -> new ByteValue(in.readByte());
      case CHAR -> new CharValue((char) in.readUnsignedShort());
      case SHORT -> new ShortValue(in.readShort());
      case INT -> new IntValue(in.readInt());
      case LONG -> new LongValue(in.readLong());
      case FLOAT -> new FloatValue(Float.intBitsToFloat(in.readInt()));
      case DOUBLE -> new DoubleValue(Double.longBitsToDouble(in.readLong()));
      case VOID -> new VoidValue();
      case ARRAY, OBJECT, STRING, THREAD, THREAD_GROUP, CLASS_LOADER, CLASS_OBJECT ->
          new ObjectValue(tag, in.readObjectId());
    };
  }

  public static void writeTagged(final JdwpWriter out, final TaggedValue value) {
    out.writeByte(value.tag().code());
    writeUntagged(out, value);
  }

  public static void writeUntagged(final JdwpWriter out, final TaggedValue value) {
    switch (value) {
      case BooleanValue v -> out.writeBoolean(v.value());
      case ByteValue v -> out.writeByte(v.value());
      case CharValue v -> out.writeShort(v.value());
      case ShortValue v -> out.writeShort(v.value());
      case IntValue v -> out.writeInt(v.value());
      case LongValue v -> out.writeLong(v.value());
      case FloatValue v -> out.writeInt(Float.floatToRawIntBits(v.value()));
      case DoubleValue v -> out.writeLong(Double.doubleToRawLongBits(v.value()));
      case ObjectValue v -> out.writeObjectId(v.id());
      case VoidValue v -> {}
    }
  }
}
