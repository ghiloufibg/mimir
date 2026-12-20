package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;

/** A JDWP command bound to the type of its decoded reply. */
public interface Command<R> {

  int commandSet();

  int command();

  default void encode(final JdwpWriter out) {}

  R decodeReply(JdwpReader in);
}
