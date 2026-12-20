package dev.ghiloufi.mimir.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import java.net.Socket;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class JdwpListenerTest {

  @Test
  void accepts_a_connecting_peer_and_completes_the_handshake() throws Exception {
    try (JdwpListener listener = JdwpListener.open(0)) {
      final byte[] frame = PeerServer.frame(3, 4, 0x11);
      final Thread peer =
          Thread.ofVirtual()
              .start(
                  () -> {
                    try (Socket socket = new Socket("127.0.0.1", listener.port())) {
                      PeerServer.shakeHands(socket);
                      socket.getOutputStream().write(frame);
                      socket.getOutputStream().flush();
                      socket.getInputStream().read();
                    } catch (final java.io.IOException ignored) {
                      // the transport under test closes first, which resets this side
                    }
                  });

      try (SocketTransport transport =
          listener.accept(Duration.ofSeconds(5), SocketTransport.DEFAULT_MAX_FRAME_BYTES)) {
        assertArrayEquals(frame, transport.readFrame());
      }
      peer.interrupt();
    }
  }

  @Test
  void accept_times_out_when_nobody_connects() {
    try (JdwpListener listener = JdwpListener.open(0)) {
      final MimirConnectionException e =
          assertThrows(
              MimirConnectionException.class,
              () ->
                  listener.accept(Duration.ofMillis(100), SocketTransport.DEFAULT_MAX_FRAME_BYTES));

      assertTrue(e.getMessage().startsWith("no JVM connected"), e.getMessage());
    }
  }

  @Test
  void port_zero_selects_a_free_port() {
    try (JdwpListener listener = JdwpListener.open(0)) {
      assertTrue(listener.port() > 0);
    }
  }
}
