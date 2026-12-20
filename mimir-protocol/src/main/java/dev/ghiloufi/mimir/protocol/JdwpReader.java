package dev.ghiloufi.mimir.protocol;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import java.nio.charset.StandardCharsets;

public final class JdwpReader {

  private final byte[] data;
  private final IdSizes sizes;
  private int position;

  public JdwpReader(final byte[] data, final IdSizes sizes) {
    this.data = data;
    this.sizes = sizes;
  }

  public int remaining() {
    return data.length - position;
  }

  public IdSizes sizes() {
    return sizes;
  }

  public int readUnsignedByte() {
    require(1);
    return data[position++] & 0xFF;
  }

  public byte readByte() {
    return (byte) readUnsignedByte();
  }

  public boolean readBoolean() {
    return readUnsignedByte() != 0;
  }

  public short readShort() {
    return (short) readFixed(Short.BYTES);
  }

  public int readUnsignedShort() {
    return readShort() & 0xFFFF;
  }

  public int readInt() {
    return (int) readFixed(Integer.BYTES);
  }

  public long readLong() {
    return readFixed(Long.BYTES);
  }

  public String readString() {
    final int byteCount = readInt();
    if (byteCount < 0) {
      throw new MimirProtocolException("negative string length " + byteCount);
    }
    require(byteCount);
    final String value = new String(data, position, byteCount, StandardCharsets.UTF_8);
    position += byteCount;
    return value;
  }

  /**
   * Reads an element count and rejects counts that cannot fit in the remaining bytes, so a corrupt
   * length cannot trigger a huge allocation.
   */
  public int readCount(final int minBytesPerElement) {
    final int count = readInt();
    if (count < 0) {
      throw new MimirProtocolException("negative element count " + count);
    }
    if ((long) count * minBytesPerElement > remaining()) {
      throw new MimirProtocolException(
          "element count " + count + " exceeds the " + remaining() + " bytes remaining");
    }
    return count;
  }

  public ObjectId readObjectId() {
    return new ObjectId(readId(sizes.objectIdSize(), "object"));
  }

  public ThreadId readThreadId() {
    return new ThreadId(readId(sizes.objectIdSize(), "thread"));
  }

  public ReferenceTypeId readReferenceTypeId() {
    return new ReferenceTypeId(readId(sizes.referenceTypeIdSize(), "referenceType"));
  }

  public MethodId readMethodId() {
    return new MethodId(readId(sizes.methodIdSize(), "method"));
  }

  public FieldId readFieldId() {
    return new FieldId(readId(sizes.fieldIdSize(), "field"));
  }

  public FrameId readFrameId() {
    return new FrameId(readId(sizes.frameIdSize(), "frame"));
  }

  public void skip(final int byteCount) {
    require(byteCount);
    position += byteCount;
  }

  private long readId(final int width, final String kind) {
    if (width == 0) {
      throw new MimirProtocolException("cannot read " + kind + " ID before ID sizes are known");
    }
    return readFixed(width);
  }

  private long readFixed(final int width) {
    require(width);
    long value = 0;
    for (int i = 0; i < width; i++) {
      value = (value << 8) | (data[position++] & 0xFF);
    }
    return value;
  }

  private void require(final int byteCount) {
    if (byteCount < 0 || byteCount > remaining()) {
      throw new MimirProtocolException(
          "truncated data: need %d bytes at offset %d, have %d"
              .formatted(byteCount, position, remaining()));
    }
  }
}
