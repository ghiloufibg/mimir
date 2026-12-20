package dev.ghiloufi.mimir.transport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SocketTransportTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final int MAX = 1024;

  private static SocketTransport connect(final PeerServer peer) {
    return SocketTransport.connect("127.0.0.1", peer.port(), TIMEOUT, MAX);
  }

  private static void write(final Socket socket, final byte[] bytes) {
    try {
      final OutputStream out = socket.getOutputStream();
      out.write(bytes);
      out.flush();
    } catch (final IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void frames_round_trip_after_a_successful_handshake() throws Exception {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  try {
                    final DataInputStream in = new DataInputStream(socket.getInputStream());
                    final byte[] frame = new byte[13];
                    in.readFully(frame);
                    write(socket, frame);
                  } catch (final IOException e) {
                    throw new IllegalStateException(e);
                  }
                });
        SocketTransport transport = connect(peer)) {
      final byte[] sent = PeerServer.frame(9, 2, 0x5A);

      transport.writeFrame(sent);

      assertArrayEquals(sent, transport.readFrame());
    }
  }

  @Test
  void handshake_mismatch_is_a_connection_error() {
    try (PeerServer peer =
        new PeerServer(
            socket ->
                write(
                    socket,
                    "NOT-JDWP-AT-ALL".substring(0, 14).getBytes(StandardCharsets.US_ASCII)))) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, () -> connect(peer));

      assertTrue(e.getMessage().startsWith("handshake mismatch"), e.getMessage());
    }
  }

  @Test
  void peer_closing_during_the_handshake_is_reported() {
    try (PeerServer peer = new PeerServer(socket -> {})) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, () -> connect(peer));

      assertTrue(e.getMessage().contains("handshake"), e.getMessage());
    }
  }

  @Test
  void connection_refused_names_the_address() {
    final int closedPort;
    try (PeerServer peer = new PeerServer(socket -> {})) {
      closedPort = peer.port();
    }

    final MimirConnectionException e =
        assertThrows(
            MimirConnectionException.class,
            () -> SocketTransport.connect("127.0.0.1", closedPort, TIMEOUT, MAX));

    assertTrue(e.getMessage().startsWith("cannot connect to 127.0.0.1:" + closedPort));
  }

  @Test
  void clean_close_between_frames_is_reported_as_closed_by_peer() {
    try (PeerServer peer = new PeerServer(PeerServer::shakeHands);
        SocketTransport transport = connect(peer)) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, transport::readFrame);

      assertEquals("connection closed by peer", e.getMessage());
    }
  }

  @Test
  void connection_lost_mid_frame_is_a_truncated_packet() {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  write(socket, new byte[] {0, 0, 0, 40, 1, 2, 3});
                });
        SocketTransport transport = connect(peer)) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, transport::readFrame);

      assertTrue(e.getMessage().startsWith("truncated packet"), e.getMessage());
    }
  }

  @Test
  void connection_lost_mid_length_is_a_truncated_packet() {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  write(socket, new byte[] {0, 0});
                });
        SocketTransport transport = connect(peer)) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, transport::readFrame);

      assertTrue(e.getMessage().startsWith("truncated packet"), e.getMessage());
    }
  }

  @Test
  void oversized_length_is_rejected_before_allocating() {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  write(socket, new byte[] {0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
                });
        SocketTransport transport = connect(peer)) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, transport::readFrame);

      assertTrue(e.getMessage().contains("exceeds the 1024 byte limit"), e.getMessage());
    }
  }

  @Test
  void negative_length_is_rejected() {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  write(socket, new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0});
                });
        SocketTransport transport = connect(peer)) {
      assertThrows(MimirConnectionException.class, transport::readFrame);
    }
  }

  @Test
  void length_below_the_header_size_is_rejected() {
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  write(socket, new byte[] {0, 0, 0, 5});
                });
        SocketTransport transport = connect(peer)) {
      final MimirConnectionException e =
          assertThrows(MimirConnectionException.class, transport::readFrame);

      assertTrue(e.getMessage().contains("below the header size"), e.getMessage());
    }
  }

  @Test
  void concurrent_writers_never_interleave_frames() throws Exception {
    final List<byte[]> received = new ArrayList<>();
    final int writers = 8;
    final int framesPerWriter = 50;
    try (PeerServer peer =
            new PeerServer(
                socket -> {
                  PeerServer.shakeHands(socket);
                  try {
                    final DataInputStream in = new DataInputStream(socket.getInputStream());
                    for (int i = 0; i < writers * framesPerWriter; i++) {
                      final int length = in.readInt();
                      final byte[] frame = new byte[length];
                      in.readFully(frame, 4, length - 4);
                      synchronized (received) {
                        received.add(frame);
                      }
                    }
                  } catch (final IOException e) {
                    throw new IllegalStateException(e);
                  }
                });
        SocketTransport transport = connect(peer)) {
      final List<Thread> threads = new ArrayList<>();
      for (int w = 0; w < writers; w++) {
        final int fill = w + 1;
        threads.add(
            Thread.ofVirtual()
                .start(
                    () -> {
                      for (int i = 0; i < framesPerWriter; i++) {
                        transport.writeFrame(PeerServer.frame(fill, 200, fill));
                      }
                    }));
      }
      for (final Thread thread : threads) {
        thread.join();
      }
      final long deadline = System.nanoTime() + TIMEOUT.toNanos();
      while (System.nanoTime() < deadline) {
        synchronized (received) {
          if (received.size() == writers * framesPerWriter) {
            break;
          }
        }
        Thread.sleep(10);
      }

      synchronized (received) {
        assertEquals(writers * framesPerWriter, received.size());
        for (final byte[] frame : received) {
          final byte fill = frame[11];
          for (int i = 11; i < frame.length; i++) {
            assertEquals(fill, frame[i]);
          }
        }
      }
    }
  }

  @Test
  void closing_the_transport_makes_it_report_closed() {
    try (PeerServer peer = new PeerServer(PeerServer::shakeHands)) {
      final SocketTransport transport = connect(peer);
      assertTrue(transport.isOpen());

      transport.close();

      assertFalse(transport.isOpen());
    }
  }

  @Test
  void writing_to_a_closed_transport_is_a_connection_error() {
    try (PeerServer peer = new PeerServer(PeerServer::shakeHands)) {
      final SocketTransport transport = connect(peer);
      transport.close();

      assertThrows(
          MimirConnectionException.class, () -> transport.writeFrame(PeerServer.frame(1, 0, 0)));
    }
  }
}
