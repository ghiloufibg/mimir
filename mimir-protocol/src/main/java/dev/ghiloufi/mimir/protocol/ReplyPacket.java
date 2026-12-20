package dev.ghiloufi.mimir.protocol;

import java.util.Arrays;

public record ReplyPacket(int id, int errorCode, byte[] data) implements Packet {

  public ReplyPacket {
    data = data.clone();
  }

  @Override
  public byte[] data() {
    return data.clone();
  }

  @Override
  public boolean equals(final Object other) {
    return other instanceof ReplyPacket that
        && id == that.id
        && errorCode == that.errorCode
        && Arrays.equals(data, that.data);
  }

  @Override
  public int hashCode() {
    return 31 * Arrays.hashCode(data) + Integer.hashCode(id) + errorCode * 7;
  }

  @Override
  public String toString() {
    return "ReplyPacket[id=%d, error=%d, %d bytes]".formatted(id, errorCode, data.length);
  }
}
