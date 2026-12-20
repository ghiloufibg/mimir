package dev.ghiloufi.mimir.protocol;

import java.util.HexFormat;

/** Readable one-line rendering of packets for --trace-wire. */
public final class PacketFormatter {

  private static final int MAX_HEX_BYTES = 48;

  private PacketFormatter() {}

  public static String format(final Packet packet) {
    return switch (packet) {
      case CommandPacket command ->
          "command id=%d set=%d cmd=%d %s"
              .formatted(
                  command.id(), command.commandSet(), command.command(), hex(command.data()));
      case ReplyPacket reply ->
          "reply   id=%d error=%d %s".formatted(reply.id(), reply.errorCode(), hex(reply.data()));
    };
  }

  private static String hex(final byte[] data) {
    if (data.length == 0) {
      return "(no data)";
    }
    final int shown = Math.min(data.length, MAX_HEX_BYTES);
    final String hex = HexFormat.ofDelimiter(" ").withUpperCase().formatHex(data, 0, shown);
    return data.length > shown ? "%s ... (%d bytes)".formatted(hex, data.length) : hex;
  }
}
