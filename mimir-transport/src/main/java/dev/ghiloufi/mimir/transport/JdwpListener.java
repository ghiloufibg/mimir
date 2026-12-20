package dev.ghiloufi.mimir.transport;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;

/** Listen mode: Mimir opens the server socket first and the target JVM connects to it. */
public final class JdwpListener implements AutoCloseable {

  private final ServerSocket server;

  private JdwpListener(final ServerSocket server) {
    this.server = server;
  }

  /** Port 0 asks the OS for a free port, readable through {@link #port()}. */
  public static JdwpListener open(final int port) {
    try {
      final ServerSocket server = new ServerSocket();
      server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
      return new JdwpListener(server);
    } catch (final IOException e) {
      throw new MimirConnectionException(
          "cannot listen on port " + port + ": " + e.getMessage(), e);
    }
  }

  public int port() {
    return server.getLocalPort();
  }

  public SocketTransport accept(final Duration timeout, final int maxFrameBytes) {
    try {
      server.setSoTimeout((int) timeout.toMillis());
      final Socket socket = server.accept();
      return SocketTransport.open(socket, maxFrameBytes);
    } catch (final SocketTimeoutException e) {
      throw new MimirConnectionException(
          "no JVM connected within " + timeout.toSeconds() + " seconds", e);
    } catch (final IOException e) {
      throw new MimirConnectionException("accept failed: " + e.getMessage(), e);
    }
  }

  @Override
  public void close() {
    try {
      server.close();
    } catch (final IOException ignored) {
      // nothing useful to do when closing a server socket fails
    }
  }
}
