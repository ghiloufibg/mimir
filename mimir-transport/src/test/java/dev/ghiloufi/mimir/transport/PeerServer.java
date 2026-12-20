package dev.ghiloufi.mimir.transport;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** A loopback peer that runs a script against the first connection it accepts. */
final class PeerServer implements AutoCloseable {

  static final byte[] HANDSHAKE = "JDWP-Handshake".getBytes(StandardCharsets.US_ASCII);

  private final ServerSocket server;
  private final Thread thread;

  PeerServer(final Consumer<Socket> script) {
    try {
      server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
    } catch (final IOException e) {
      throw new IllegalStateException(e);
    }
    thread =
        Thread.ofVirtual()
            .start(
                () -> {
                  try (Socket socket = server.accept()) {
                    script.accept(socket);
                  } catch (final IOException ignored) {
                    // the test closes the server while the peer may still be waiting
                  }
                });
  }

  int port() {
    return server.getLocalPort();
  }

  static void shakeHands(final Socket socket) {
    try {
      new DataInputStream(socket.getInputStream()).readFully(new byte[HANDSHAKE.length]);
      final OutputStream out = socket.getOutputStream();
      out.write(HANDSHAKE);
      out.flush();
    } catch (final IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static byte[] frame(final int id, final int bodyLength, final int fill) {
    final byte[] frame = new byte[11 + bodyLength];
    final int length = frame.length;
    frame[0] = (byte) (length >>> 24);
    frame[1] = (byte) (length >>> 16);
    frame[2] = (byte) (length >>> 8);
    frame[3] = (byte) length;
    frame[7] = (byte) id;
    for (int i = 11; i < frame.length; i++) {
      frame[i] = (byte) fill;
    }
    return frame;
  }

  @Override
  public void close() {
    try {
      server.close();
    } catch (final IOException ignored) {
      // best effort
    }
    thread.interrupt();
  }
}
