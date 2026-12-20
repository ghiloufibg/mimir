package dev.ghiloufi.mimir.transport;

/** Moves whole JDWP packets (header included) without knowing what they mean. */
public interface JdwpTransport extends AutoCloseable {

  /** Blocks until a complete packet arrives. Only the single reader thread may call this. */
  byte[] readFrame();

  /** Safe to call from several threads: packets are never interleaved. */
  void writeFrame(byte[] frame);

  boolean isOpen();

  @Override
  void close();
}
