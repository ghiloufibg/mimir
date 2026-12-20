package dev.ghiloufi.mimir.protocol;

import dev.ghiloufi.mimir.core.MimirProtocolException;

/** Converts between whole packets (header and data) and their wire bytes. */
public final class PacketCodec {

  public static final int HEADER_SIZE = 11;
  public static final int REPLY_FLAG = 0x80;

  private PacketCodec() {}

  public static byte[] encode(final Packet packet) {
    return switch (packet) {
      case CommandPacket command ->
          header(command.id(), 0, command.data())
              .writeByte(command.commandSet())
              .writeByte(command.command())
              .writeBytes(command.data())
              .toByteArray();
      case ReplyPacket reply ->
          header(reply.id(), REPLY_FLAG, reply.data())
              .writeShort(reply.errorCode())
              .writeBytes(reply.data())
              .toByteArray();
    };
  }

  public static Packet decode(final byte[] bytes) {
    if (bytes.length < HEADER_SIZE) {
      throw new MimirProtocolException(
          "packet shorter than the %d-byte header: %d bytes".formatted(HEADER_SIZE, bytes.length));
    }
    final JdwpReader reader = new JdwpReader(bytes, IdSizes.UNSET);
    final int length = reader.readInt();
    if (length != bytes.length) {
      throw new MimirProtocolException(
          "packet length field %d does not match actual size %d".formatted(length, bytes.length));
    }
    final int id = reader.readInt();
    final boolean isReply = (reader.readUnsignedByte() & REPLY_FLAG) != 0;
    final int first = reader.readUnsignedByte();
    final int second = reader.readUnsignedByte();
    final byte[] data = new byte[reader.remaining()];
    System.arraycopy(bytes, HEADER_SIZE, data, 0, data.length);
    if (isReply) {
      return new ReplyPacket(id, (first << 8) | second, data);
    }
    return new CommandPacket(id, first, second, data);
  }

  private static JdwpWriter header(final int id, final int flags, final byte[] data) {
    return new JdwpWriter(IdSizes.UNSET)
        .writeInt(HEADER_SIZE + data.length)
        .writeInt(id)
        .writeByte(flags);
  }
}
