package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Packet;
import dev.ghiloufi.mimir.protocol.PacketCodec;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.transport.JdwpTransport;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Function;

/** A scripted VM: for every command it receives, the responder says which frames to deliver. */
public final class FakeVm implements JdwpTransport {

  private static final byte[] CLOSED = new byte[0];

  private final BlockingQueue<byte[]> inbound = new LinkedBlockingQueue<>();
  private final List<CommandPacket> received = new CopyOnWriteArrayList<>();
  private final Function<CommandPacket, List<byte[]>> responder;
  private volatile boolean open = true;

  public FakeVm(final Function<CommandPacket, List<byte[]>> responder) {
    this.responder = responder;
  }

  /** Answers the three startup commands with an 8-byte-ID VM and ignores everything else. */
  public static List<byte[]> healthy(final CommandPacket command) {
    final int id = command.id();
    return switch (command.command()) {
      case 7 -> List.of(reply(id, 0, idSizesData(8)));
      case 1 -> List.of(reply(id, 0, versionData()));
      case 17 -> List.of(reply(id, 0, capabilitiesData(2, 7)));
      default -> List.of();
    };
  }

  public static byte[] reply(final int id, final int errorCode, final byte[] data) {
    return PacketCodec.encode(new ReplyPacket(id, errorCode, data));
  }

  public static byte[] event(final int id, final byte[] data) {
    return PacketCodec.encode(new CommandPacket(id, 64, 100, data));
  }

  public static byte[] idSizesData(final int width) {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    for (int i = 0; i < 5; i++) {
      out.writeInt(width);
    }
    return out.toByteArray();
  }

  public static byte[] versionData() {
    return new JdwpWriter(IdSizes.UNSET)
        .writeString("Java Debug Wire Protocol (Reference Implementation) version 21.0")
        .writeInt(21)
        .writeInt(0)
        .writeString("25.0.1")
        .writeString("OpenJDK 64-Bit Server VM")
        .toByteArray();
  }

  public static byte[] capabilitiesData(final int... enabledIndexes) {
    final boolean[] flags = new boolean[32];
    for (final int index : enabledIndexes) {
      flags[index] = true;
    }
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    for (final boolean flag : flags) {
      out.writeBoolean(flag);
    }
    return out.toByteArray();
  }

  public List<CommandPacket> received() {
    return received;
  }

  public void push(final byte[] frame) {
    inbound.add(frame);
  }

  public void disconnect() {
    inbound.add(CLOSED);
  }

  @Override
  public byte[] readFrame() {
    try {
      final byte[] frame = inbound.take();
      if (frame == CLOSED) {
        open = false;
        throw new MimirConnectionException("connection closed by peer");
      }
      return frame;
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MimirConnectionException("interrupted while reading", e);
    }
  }

  @Override
  public void writeFrame(final byte[] frame) {
    if (!open) {
      throw new MimirConnectionException("write failed: connection closed");
    }
    final Packet packet = PacketCodec.decode(frame);
    if (packet instanceof CommandPacket command) {
      received.add(command);
      responder.apply(command).forEach(inbound::add);
    }
  }

  @Override
  public boolean isOpen() {
    return open;
  }

  @Override
  public void close() {
    open = false;
  }
}
