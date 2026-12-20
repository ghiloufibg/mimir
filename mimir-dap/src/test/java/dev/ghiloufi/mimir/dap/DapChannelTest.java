package dev.ghiloufi.mimir.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.dap.Json.Obj;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DapChannelTest {

  private static DapChannel reading(final String raw) {
    return new DapChannel(
        new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)),
        new ByteArrayOutputStream());
  }

  private static String framed(final String json) {
    return "Content-Length: " + json.getBytes(StandardCharsets.UTF_8).length + "\r\n\r\n" + json;
  }

  @Test
  void a_framed_message_is_read_and_a_clean_end_of_stream_gives_empty() {
    final DapChannel channel = reading(framed("{\"seq\":1}") + framed("{\"seq\":2}"));

    assertEquals(1, channel.read().orElseThrow().integer("seq", 0));
    assertEquals(2, channel.read().orElseThrow().integer("seq", 0));
    assertEquals(Optional.empty(), channel.read());
  }

  @Test
  void the_length_counts_bytes_not_characters() {
    final DapChannel channel = reading(framed("{\"text\":\"héllo 😀\"}"));

    assertEquals("héllo 😀", channel.read().orElseThrow().string("text"));
  }

  @Test
  void header_name_is_case_insensitive_and_extra_headers_are_ignored() {
    final DapChannel channel =
        reading("content-type: application/json\r\nCONTENT-LENGTH: 9\r\n\r\n{\"seq\":3}");

    assertEquals(3, channel.read().orElseThrow().integer("seq", 0));
  }

  @Test
  void written_messages_carry_the_exact_byte_length_and_round_trip() {
    final ByteArrayOutputStream wire = new ByteArrayOutputStream();
    new DapChannel(new ByteArrayInputStream(new byte[0]), wire)
        .write(Json.object().with("seq", 5L).with("text", "café"));

    final String sent = wire.toString(StandardCharsets.UTF_8);
    final int bodyBytes = "{\"seq\":5,\"text\":\"café\"}".getBytes(StandardCharsets.UTF_8).length;

    assertTrue(sent.startsWith("Content-Length: " + bodyBytes + "\r\n\r\n"), sent);
    final Obj back =
        new DapChannel(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream())
            .read()
            .orElseThrow();
    assertEquals("café", back.string("text"));
  }

  @Test
  void concurrent_writers_never_interleave_messages() throws Exception {
    final ByteArrayOutputStream wire = new ByteArrayOutputStream();
    final DapChannel channel = new DapChannel(new ByteArrayInputStream(new byte[0]), wire);
    final List<Thread> writers = new ArrayList<>();
    for (int w = 0; w < 8; w++) {
      final int id = w;
      writers.add(
          Thread.ofVirtual()
              .start(
                  () -> {
                    for (int i = 0; i < 100; i++) {
                      channel.write(
                          Json.object().with("w", (long) id).with("pad", "x".repeat(200)));
                    }
                  }));
    }
    for (final Thread writer : writers) {
      writer.join();
    }

    final DapChannel reader =
        new DapChannel(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream());
    int count = 0;
    while (reader.read().isPresent()) {
      count++;
    }
    assertEquals(800, count);
  }

  @Test
  void missing_content_length_is_a_protocol_error() {
    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> reading("X-Other: 1\r\n\r\n{}").read());

    assertEquals("message has no Content-Length header", e.getMessage());
  }

  @Test
  void bad_lengths_are_rejected_before_allocating() {
    assertThrows(MimirProtocolException.class, () -> reading("Content-Length: abc\r\n\r\n").read());
    assertThrows(MimirProtocolException.class, () -> reading("Content-Length: -5\r\n\r\n").read());
    assertThrows(
        MimirProtocolException.class, () -> reading("Content-Length: 99999999999\r\n\r\n").read());
    assertThrows(
        MimirProtocolException.class,
        () -> reading("Content-Length: " + (DapChannel.MAX_MESSAGE_BYTES + 1) + "\r\n\r\n").read());
  }

  @Test
  void a_body_shorter_than_declared_is_a_connection_error() {
    assertThrows(
        MimirConnectionException.class,
        () -> reading("Content-Length: 50\r\n\r\n{\"a\":1}").read());
  }

  @Test
  void a_stream_that_ends_inside_the_headers_is_a_connection_error() {
    assertThrows(MimirConnectionException.class, () -> reading("Content-Length: 5\r\n").read());
  }

  @Test
  void a_body_that_is_not_a_json_object_is_a_protocol_error() {
    assertThrows(MimirProtocolException.class, () -> reading(framed("[1,2]")).read());
    assertThrows(MimirProtocolException.class, () -> reading(framed("{broken")).read());
  }

  @Test
  void an_endless_header_line_is_cut_off() {
    assertThrows(MimirProtocolException.class, () -> reading("x".repeat(20_000)).read());
  }
}
