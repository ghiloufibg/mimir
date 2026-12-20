package dev.ghiloufi.mimir.cli.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.ghiloufi.mimir.cli.terminal.Key.Kind;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class KeyDecoderTest {

  private static List<Key> decode(final byte[] bytes) throws IOException {
    final KeyDecoder decoder = new KeyDecoder(new ByteArrayInputStream(bytes));
    final List<Key> keys = new ArrayList<>();
    Key key;
    do {
      key = decoder.next();
      keys.add(key);
    } while (key.kind() != Kind.EOF);
    keys.remove(keys.size() - 1);
    return keys;
  }

  private static List<Key> decode(final String text) throws IOException {
    return decode(text.getBytes(StandardCharsets.UTF_8));
  }

  private static List<Kind> kinds(final String text) throws IOException {
    return decode(text).stream().map(Key::kind).toList();
  }

  @Test
  void printable_ascii_becomes_characters() throws IOException {
    assertEquals(
        List.of(Key.character('a'), Key.character(' '), Key.character('~')), decode("a ~"));
  }

  @Test
  void multi_byte_utf8_is_decoded_to_one_code_point() throws IOException {
    assertEquals(
        List.of(
            Key.character(0xE9), Key.character(0x20AC), Key.character(0x1F600), Key.character('x')),
        decode("é€😀x"));
  }

  @Test
  void control_keys_are_named() throws IOException {
    assertEquals(
        List.of(
            Kind.CTRL_A,
            Kind.CTRL_C,
            Kind.CTRL_D,
            Kind.CTRL_E,
            Kind.CTRL_K,
            Kind.CTRL_L,
            Kind.CTRL_U,
            Kind.CTRL_W,
            Kind.TAB,
            Kind.BACKSPACE,
            Kind.BACKSPACE),
        kinds("\u0001\u0003\u0004\u0005\u000b\u000c\u0015\u0017\t\u007f\b"));
  }

  private static Stream<Arguments> escapeSequences() {
    return Stream.of(
        Arguments.of("\u001b[A", Kind.UP),
        Arguments.of("\u001b[B", Kind.DOWN),
        Arguments.of("\u001b[C", Kind.RIGHT),
        Arguments.of("\u001b[D", Kind.LEFT),
        Arguments.of("\u001b[H", Kind.HOME),
        Arguments.of("\u001b[F", Kind.END),
        Arguments.of("\u001b[1~", Kind.HOME),
        Arguments.of("\u001b[7~", Kind.HOME),
        Arguments.of("\u001b[4~", Kind.END),
        Arguments.of("\u001b[8~", Kind.END),
        Arguments.of("\u001b[3~", Kind.DELETE),
        Arguments.of("\u001bOH", Kind.HOME),
        Arguments.of("\u001bOF", Kind.END),
        Arguments.of("\u001bOA", Kind.UP),
        Arguments.of("\u001bOD", Kind.LEFT));
  }

  @ParameterizedTest
  @MethodSource("escapeSequences")
  void escape_sequences_are_decoded(final String sequence, final Kind expected) throws IOException {
    assertEquals(List.of(expected), kinds(sequence));
  }

  @Test
  void modified_arrows_with_parameters_still_decode_by_their_final_byte() throws IOException {
    assertEquals(List.of(Kind.RIGHT), kinds("\u001b[1;5C"));
  }

  @Test
  void enter_is_carriage_return_or_newline_and_crlf_counts_once() throws IOException {
    assertEquals(List.of(Kind.ENTER), kinds("\r"));
    assertEquals(List.of(Kind.ENTER), kinds("\n"));
    assertEquals(List.of(Kind.ENTER), kinds("\r\n"));
    assertEquals(List.of(Kind.ENTER, Kind.ENTER), kinds("\r\r"));
    assertEquals(List.of(Kind.ENTER, Kind.CHAR), kinds("\rx"));
  }

  @Test
  void unknown_sequences_are_swallowed_whole_and_do_not_leak_characters() throws IOException {
    assertEquals(List.of(Kind.UNKNOWN, Kind.CHAR), kinds("\u001b[99Zx"));
    assertEquals(List.of(Kind.UNKNOWN, Kind.CHAR), kinds("\u001b[5~x"));
    assertEquals(List.of(Kind.UNKNOWN, Kind.CHAR), kinds("\u001bqx").subList(0, 2));
    assertEquals(List.of(Kind.UNKNOWN, Kind.CHAR), kinds("\u0002x"));
  }

  @Test
  void an_overlong_escape_sequence_is_abandoned() throws IOException {
    final String endless = "\u001b[" + "1".repeat(40);

    assertEquals(Kind.UNKNOWN, kinds(endless).get(0));
  }

  @Test
  void malformed_utf8_becomes_unknown_instead_of_garbage() throws IOException {
    assertEquals(Kind.UNKNOWN, decode(new byte[] {(byte) 0xFF}).get(0).kind());
    assertEquals(Kind.UNKNOWN, decode(new byte[] {(byte) 0xC3, 'a'}).get(0).kind());
    assertEquals(Kind.UNKNOWN, decode(new byte[] {(byte) 0xE2, (byte) 0x82}).get(0).kind());
    assertEquals(Kind.UNKNOWN, decode(new byte[] {(byte) 0x80}).get(0).kind());
  }

  @Test
  void a_stream_that_ends_inside_a_sequence_ends_the_input() throws IOException {
    final KeyDecoder decoder = new KeyDecoder(new ByteArrayInputStream(new byte[] {0x1B, '['}));

    assertEquals(Kind.EOF, decoder.next().kind());
  }

  @Test
  void an_empty_stream_is_end_of_input() throws IOException {
    assertEquals(Kind.EOF, new KeyDecoder(new ByteArrayInputStream(new byte[0])).next().kind());
  }
}
