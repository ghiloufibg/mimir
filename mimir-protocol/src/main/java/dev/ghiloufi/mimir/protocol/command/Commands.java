package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.ReplyPacket;

public final class Commands {

  private Commands() {}

  public static CommandPacket toPacket(
      final int id, final Command<?> command, final IdSizes sizes) {
    final JdwpWriter out = new JdwpWriter(sizes);
    command.encode(out);
    return new CommandPacket(id, command.commandSet(), command.command(), out.toByteArray());
  }

  public static <R> R decodeReply(
      final Command<R> command, final ReplyPacket reply, final IdSizes sizes) {
    if (reply.errorCode() != 0) {
      final JdwpError error = JdwpError.fromCode(reply.errorCode());
      throw new MimirCommandException(
          reply.errorCode(),
          "%s failed: %s (JDWP error %d)"
              .formatted(command.getClass().getSimpleName(), error, reply.errorCode()));
    }
    return command.decodeReply(new JdwpReader(reply.data(), sizes));
  }
}
