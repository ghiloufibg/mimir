package dev.ghiloufi.mimir.protocol;

public sealed interface Packet permits CommandPacket, ReplyPacket {

  int id();
}
