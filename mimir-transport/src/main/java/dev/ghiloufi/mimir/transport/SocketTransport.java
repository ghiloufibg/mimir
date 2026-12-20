package dev.ghiloufi.mimir.transport;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;

public final class SocketTransport implements JdwpTransport {

  public static final int DEFAULT_MAX_FRAME_BYTES = 64 * 1024 * 1024;

  private static final byte[] HANDSHAKE = "JDWP-Handshake".getBytes(StandardCharsets.US_ASCII);
  private static final int HEADER_SIZE = 11;

  private final Socket socket;
  private final DataInputStream in;
  private final OutputStream out;
  private final int maxFrameBytes;
  private final ReentrantLock writeLock = new ReentrantLock();

  private SocketTransport(final Socket socket, final int maxFrameBytes) throws IOException {
    this.socket = socket;
    this.in = new DataInputStream(socket.getInputStream());
    this.out = socket.getOutputStream();
    this.maxFrameBytes = maxFrameBytes;
  }

  /** Wraps an established socket and performs the handshake. */
  public static SocketTransport open(final Socket socket, final int maxFrameBytes) {
    try {
      final SocketTransport transport = new SocketTransport(socket, maxFrameBytes);
      transport.handshake();
      return transport;
    } catch (final IOException e) {
      closeQuietly(socket);
      throw new MimirConnectionException("cannot set up transport: " + e.getMessage(), e);
    } catch (final RuntimeException e) {
      closeQuietly(socket);
      throw e;
    }
  }

  public static SocketTransport connect(
      final String host, final int port, final Duration timeout, final int maxFrameBytes) {
    final Socket socket = new Socket();
    try {
      socket.connect(new InetSocketAddress(host, port), (int) timeout.toMillis());
    } catch (final IOException e) {
      closeQuietly(socket);
      throw new MimirConnectionException(
          "cannot connect to %s:%d: %s".formatted(host, port, e.getMessage()), e);
    }
    return open(socket, maxFrameBytes);
  }

  private void handshake() throws IOException {
    out.write(HANDSHAKE);
    out.flush();
    final byte[] received = new byte[HANDSHAKE.length];
    try {
      in.readFully(received);
    } catch (final EOFException e) {
      throw new MimirConnectionException("peer closed the connection during the handshake", e);
    }
    if (!Arrays.equals(HANDSHAKE, received)) {
      throw new MimirConnectionException(
          "handshake mismatch: peer does not speak JDWP (got \""
              + new String(received, StandardCharsets.ISO_8859_1)
              + "\")");
    }
  }

  @Override
  public byte[] readFrame() {
    try {
      final int length = readLength();
      if (length < HEADER_SIZE) {
        throw new MimirConnectionException(
            "corrupt stream: packet length " + length + " is below the header size");
      }
      if (length > maxFrameBytes) {
        throw new MimirConnectionException(
            "corrupt stream: packet length %d exceeds the %d byte limit"
                .formatted(length, maxFrameBytes));
      }
      final byte[] frame = new byte[length];
      frame[0] = (byte) (length >>> 24);
      frame[1] = (byte) (length >>> 16);
      frame[2] = (byte) (length >>> 8);
      frame[3] = (byte) length;
      try {
        in.readFully(frame, Integer.BYTES, length - Integer.BYTES);
      } catch (final EOFException e) {
        throw new MimirConnectionException("truncated packet: connection closed mid-frame", e);
      }
      return frame;
    } catch (final IOException e) {
      throw new MimirConnectionException("read failed: " + e.getMessage(), e);
    }
  }

  private int readLength() throws IOException {
    final int first = in.read();
    if (first < 0) {
      throw new MimirConnectionException("connection closed by peer");
    }
    final byte[] rest = new byte[Integer.BYTES - 1];
    try {
      in.readFully(rest);
    } catch (final EOFException e) {
      throw new MimirConnectionException("truncated packet: connection closed mid-header", e);
    }
    return (first << 24) | ((rest[0] & 0xFF) << 16) | ((rest[1] & 0xFF) << 8) | (rest[2] & 0xFF);
  }

  @Override
  public void writeFrame(final byte[] frame) {
    writeLock.lock();
    try {
      out.write(frame);
      out.flush();
    } catch (final IOException e) {
      throw new MimirConnectionException("write failed: " + e.getMessage(), e);
    } finally {
      writeLock.unlock();
    }
  }

  @Override
  public boolean isOpen() {
    return !socket.isClosed();
  }

  @Override
  public void close() {
    closeQuietly(socket);
  }

  private static void closeQuietly(final Socket socket) {
    try {
      socket.close();
    } catch (final IOException ignored) {
      // closing an already broken socket has nothing left to report
    }
  }
}
