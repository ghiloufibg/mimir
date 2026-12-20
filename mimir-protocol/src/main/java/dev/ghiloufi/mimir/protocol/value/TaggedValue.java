package dev.ghiloufi.mimir.protocol.value;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.ObjectId;

public sealed interface TaggedValue
    permits TaggedValue.BooleanValue,
        TaggedValue.ByteValue,
        TaggedValue.CharValue,
        TaggedValue.ShortValue,
        TaggedValue.IntValue,
        TaggedValue.LongValue,
        TaggedValue.FloatValue,
        TaggedValue.DoubleValue,
        TaggedValue.ObjectValue,
        TaggedValue.VoidValue {

  Tag tag();

  record BooleanValue(boolean value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.BOOLEAN;
    }
  }

  record ByteValue(byte value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.BYTE;
    }
  }

  record CharValue(char value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.CHAR;
    }
  }

  record ShortValue(short value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.SHORT;
    }
  }

  record IntValue(int value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.INT;
    }
  }

  record LongValue(long value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.LONG;
    }
  }

  record FloatValue(float value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.FLOAT;
    }
  }

  record DoubleValue(double value) implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.DOUBLE;
    }
  }

  /** Any object reference. A zero ID is the null reference. */
  record ObjectValue(Tag tag, ObjectId id) implements TaggedValue {
    public ObjectValue {
      if (!tag.isObject()) {
        throw new MimirProtocolException("tag " + tag + " is not an object tag");
      }
    }

    public boolean isNull() {
      return id.isNull();
    }
  }

  record VoidValue() implements TaggedValue {
    @Override
    public Tag tag() {
      return Tag.VOID;
    }
  }
}
