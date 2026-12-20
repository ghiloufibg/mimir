package dev.ghiloufi.mimir.protocol.command;

/** Reply of commands that return no data. */
public record Ack() {

  public static final Ack INSTANCE = new Ack();
}
