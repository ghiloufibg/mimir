package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.Packet;
import dev.ghiloufi.mimir.protocol.PacketCodec;
import dev.ghiloufi.mimir.protocol.PacketFormatter;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.command.Command;
import dev.ghiloufi.mimir.protocol.command.Commands;
import dev.ghiloufi.mimir.transport.JdwpTransport;
import java.util.ArrayList;
import java.util.List;

/**
 * One command at a time, reading until its reply arrives. Used for the startup sequence, before the
 * reader thread exists. VM-initiated packets that arrive in between are kept, not dropped.
 */
public final class SyncChannel {

  private static final System.Logger WIRE = System.getLogger("mimir.wire");

  private final JdwpTransport transport;
  private final List<CommandPacket> earlyEvents = new ArrayList<>();
  private IdSizes sizes = IdSizes.UNSET;
  private int nextId = 1;

  public SyncChannel(final JdwpTransport transport) {
    this.transport = transport;
  }

  public int nextRequestId() {
    return nextId;
  }

  public void useIdSizes(final IdSizes negotiated) {
    this.sizes = negotiated;
  }

  public <R> R send(final Command<R> command) {
    final int id = nextId++;
    final CommandPacket request = Commands.toPacket(id, command, sizes);
    WIRE.log(System.Logger.Level.TRACE, () -> ">> " + PacketFormatter.format(request));
    transport.writeFrame(PacketCodec.encode(request));
    while (true) {
      final Packet packet = PacketCodec.decode(transport.readFrame());
      WIRE.log(System.Logger.Level.TRACE, () -> "<< " + PacketFormatter.format(packet));
      switch (packet) {
        case ReplyPacket reply when reply.id() == id -> {
          return Commands.decodeReply(command, reply, sizes);
        }
        case ReplyPacket reply ->
            throw new MimirProtocolException(
                "reply for unknown request id %d while waiting for %d".formatted(reply.id(), id));
        case CommandPacket event -> earlyEvents.add(event);
      }
    }
  }

  /** Events received while waiting for replies, in arrival order. Clears the buffer. */
  public List<CommandPacket> takeEvents() {
    final List<CommandPacket> taken = List.copyOf(earlyEvents);
    earlyEvents.clear();
    return taken;
  }
}
