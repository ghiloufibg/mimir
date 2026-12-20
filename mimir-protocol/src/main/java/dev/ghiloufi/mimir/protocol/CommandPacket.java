package dev.ghiloufi.mimir.protocol;

import java.util.Arrays;

public record CommandPacket(int id, int commandSet, int command, byte[] data) implements Packet {

  public CommandPacket {
    data = data.clone();
  }

  @Override
  public byte[] data() {
    return data.clone();
  }

  @Override
  public boolean equals(final Object other) {
    return other instanceof CommandPacket that
        && id == that.id
        && commandSet == that.commandSet
        && command == that.command
        && Arrays.equals(data, that.data);
  }

  @Override
  public int hashCode() {
    return 31 * Arrays.hashCode(data) + Integer.hashCode(id) + commandSet * 7 + command;
  }

  @Override
  public String toString() {
    return "CommandPacket[id=%d, set=%d, command=%d, %d bytes]"
        .formatted(id, commandSet, command, data.length);
  }
}
