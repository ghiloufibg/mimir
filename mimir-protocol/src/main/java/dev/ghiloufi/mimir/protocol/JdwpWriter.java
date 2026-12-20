package dev.ghiloufi.mimir.protocol;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class JdwpWriter {

  private final IdSizes sizes;
  private byte[] buffer = new byte[64];
  private int length;

  public JdwpWriter(final IdSizes sizes) {
    this.sizes = sizes;
  }

  public JdwpWriter writeByte(final int value) {
    ensureCapacity(1);
    buffer[length++] = (byte) value;
    return this;
  }

  public JdwpWriter writeBoolean(final boolean value) {
    return writeByte(value ? 1 : 0);
  }

  public JdwpWriter writeShort(final int value) {
    return writeFixed(value, Short.BYTES);
  }

  public JdwpWriter writeInt(final int value) {
    return writeFixed(value, Integer.BYTES);
  }

  public JdwpWriter writeLong(final long value) {
    return writeFixed(value, Long.BYTES);
  }

  // The wire format is standard UTF-8, not the modified UTF-8 of the class file format.
  public JdwpWriter writeString(final String value) {
    final byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
    writeInt(encoded.length);
    return writeBytes(encoded);
  }

  public JdwpWriter writeBytes(final byte[] value) {
    ensureCapacity(value.length);
    System.arraycopy(value, 0, buffer, length, value.length);
    length += value.length;
    return this;
  }

  public JdwpWriter writeObjectId(final ObjectId id) {
    return writeId(id.value(), sizes.objectIdSize(), "object");
  }

  public JdwpWriter writeThreadId(final ThreadId id) {
    return writeId(id.value(), sizes.objectIdSize(), "thread");
  }

  public JdwpWriter writeReferenceTypeId(final ReferenceTypeId id) {
    return writeId(id.value(), sizes.referenceTypeIdSize(), "referenceType");
  }

  public JdwpWriter writeMethodId(final MethodId id) {
    return writeId(id.value(), sizes.methodIdSize(), "method");
  }

  public JdwpWriter writeFieldId(final FieldId id) {
    return writeId(id.value(), sizes.fieldIdSize(), "field");
  }

  public JdwpWriter writeFrameId(final FrameId id) {
    return writeId(id.value(), sizes.frameIdSize(), "frame");
  }

  public byte[] toByteArray() {
    return Arrays.copyOf(buffer, length);
  }

  private JdwpWriter writeId(final long value, final int width, final String kind) {
    if (width == 0) {
      throw new MimirProtocolException("cannot write " + kind + " ID before ID sizes are known");
    }
    if (width < Long.BYTES && (value >>> (width * 8)) != 0) {
      throw new MimirProtocolException(
          kind + " ID " + value + " does not fit in " + width + " bytes");
    }
    return writeFixed(value, width);
  }

  private JdwpWriter writeFixed(final long value, final int width) {
    ensureCapacity(width);
    for (int shift = (width - 1) * 8; shift >= 0; shift -= 8) {
      buffer[length++] = (byte) (value >>> shift);
    }
    return this;
  }

  private void ensureCapacity(final int extra) {
    if (length + extra > buffer.length) {
      buffer = Arrays.copyOf(buffer, Math.max(buffer.length * 2, length + extra));
    }
  }
}
