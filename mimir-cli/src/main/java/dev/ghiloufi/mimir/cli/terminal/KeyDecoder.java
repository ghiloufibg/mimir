package dev.ghiloufi.mimir.cli.terminal;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;

/**
 * Turns the bytes a terminal sends into keys: plain characters, control keys and escape sequences.
 */
public final class KeyDecoder {

  private static final int ESCAPE = 0x1B;
  private static final int MAX_SEQUENCE_PARAMETER_BYTES = 16;

  private final PushbackInputStream in;

  public KeyDecoder(final InputStream in) {
    this.in = new PushbackInputStream(in, 1);
  }

  /** Blocks until a whole key has arrived. */
  public Key next() throws IOException {
    final int first = in.read();
    if (first < 0) {
      return Key.of(Key.Kind.EOF);
    }
    return switch (first) {
      case ESCAPE -> escape();
      case '\r' -> {
        swallowFollowingNewline();
        yield Key.of(Key.Kind.ENTER);
      }
      case '\n' -> Key.of(Key.Kind.ENTER);
      case 0x7F, 0x08 -> Key.of(Key.Kind.BACKSPACE);
      case '\t' -> Key.of(Key.Kind.TAB);
      case 0x01 -> Key.of(Key.Kind.CTRL_A);
      case 0x03 -> Key.of(Key.Kind.CTRL_C);
      case 0x04 -> Key.of(Key.Kind.CTRL_D);
      case 0x05 -> Key.of(Key.Kind.CTRL_E);
      case 0x0B -> Key.of(Key.Kind.CTRL_K);
      case 0x0C -> Key.of(Key.Kind.CTRL_L);
      case 0x15 -> Key.of(Key.Kind.CTRL_U);
      case 0x17 -> Key.of(Key.Kind.CTRL_W);
      default -> first < 0x20 ? Key.of(Key.Kind.UNKNOWN) : text(first);
    };
  }

  // A pipe or a pasted Windows line ending sends CR LF: that is one Enter, not two.
  private void swallowFollowingNewline() throws IOException {
    if (in.available() > 0) {
      final int next = in.read();
      if (next != '\n') {
        in.unread(next);
      }
    }
  }

  private Key text(final int first) throws IOException {
    final int extra = continuationBytes(first);
    if (extra < 0) {
      return Key.of(Key.Kind.UNKNOWN);
    }
    final byte[] bytes = new byte[extra + 1];
    bytes[0] = (byte) first;
    for (int i = 1; i <= extra; i++) {
      final int next = in.read();
      if (next < 0 || (next & 0xC0) != 0x80) {
        return Key.of(Key.Kind.UNKNOWN);
      }
      bytes[i] = (byte) next;
    }
    final String decoded = new String(bytes, StandardCharsets.UTF_8);
    final int codePoint = decoded.codePointAt(0);
    return codePoint == 0xFFFD ? Key.of(Key.Kind.UNKNOWN) : Key.character(codePoint);
  }

  /** How many bytes follow a lead byte in UTF-8, or -1 if it cannot start a character. */
  private static int continuationBytes(final int lead) {
    if (lead < 0x80) {
      return 0;
    }
    if (lead >= 0xC2 && lead <= 0xDF) {
      return 1;
    }
    if (lead >= 0xE0 && lead <= 0xEF) {
      return 2;
    }
    if (lead >= 0xF0 && lead <= 0xF4) {
      return 3;
    }
    return -1;
  }

  private Key escape() throws IOException {
    final int next = in.read();
    return switch (next) {
      case '[' -> controlSequence();
      case 'O' -> singleShift();
      default -> Key.of(Key.Kind.UNKNOWN);
    };
  }

  private Key controlSequence() throws IOException {
    final StringBuilder parameters = new StringBuilder();
    while (true) {
      final int next = in.read();
      if (next < 0) {
        return Key.of(Key.Kind.EOF);
      }
      if (next >= 0x40 && next <= 0x7E) {
        return named((char) next, parameters.toString());
      }
      parameters.append((char) next);
      if (parameters.length() > MAX_SEQUENCE_PARAMETER_BYTES) {
        return Key.of(Key.Kind.UNKNOWN);
      }
    }
  }

  private Key singleShift() throws IOException {
    final int next = in.read();
    return next < 0 ? Key.of(Key.Kind.EOF) : named((char) next, "");
  }

  private static Key named(final char finalByte, final String parameters) {
    return switch (finalByte) {
      case 'A' -> Key.of(Key.Kind.UP);
      case 'B' -> Key.of(Key.Kind.DOWN);
      case 'C' -> Key.of(Key.Kind.RIGHT);
      case 'D' -> Key.of(Key.Kind.LEFT);
      case 'H' -> Key.of(Key.Kind.HOME);
      case 'F' -> Key.of(Key.Kind.END);
      case '~' ->
          switch (parameters) {
            case "1", "7" -> Key.of(Key.Kind.HOME);
            case "3" -> Key.of(Key.Kind.DELETE);
            case "4", "8" -> Key.of(Key.Kind.END);
            default -> Key.of(Key.Kind.UNKNOWN);
          };
      default -> Key.of(Key.Kind.UNKNOWN);
    };
  }
}
