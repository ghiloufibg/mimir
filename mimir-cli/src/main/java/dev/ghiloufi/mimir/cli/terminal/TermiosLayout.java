package dev.ghiloufi.mimir.cli.terminal;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Optional;

/**
 * Where the fields of C's struct termios sit in memory, which differs between operating systems:
 * Linux uses 4-byte flag words and 32 control characters, macOS 8-byte flags and 20. Nothing here
 * calls native code, so the arithmetic is testable on any machine.
 */
public record TermiosLayout(
    int size,
    int flagBytes,
    int localFlagsOffset,
    int controlCharsOffset,
    int vminIndex,
    int vtimeIndex,
    long isig,
    long icanon,
    long echo,
    long iexten) {

  // Generously larger than either real structure, so the C library cannot write past the buffer.
  private static final int BUFFER_BYTES = 256;

  public static TermiosLayout linux() {
    return new TermiosLayout(BUFFER_BYTES, 4, 12, 17, 6, 5, 0x1, 0x2, 0x8, 0x8000);
  }

  public static TermiosLayout macos() {
    return new TermiosLayout(BUFFER_BYTES, 8, 24, 32, 16, 17, 0x80, 0x100, 0x8, 0x400);
  }

  public static Optional<TermiosLayout> forOs(final String osName) {
    if (osName.startsWith("Linux")) {
      return Optional.of(linux());
    }
    if (osName.startsWith("Mac")) {
      return Optional.of(macos());
    }
    return Optional.empty();
  }

  public long localFlags(final MemorySegment termios) {
    return flagBytes == 4
        ? termios.get(ValueLayout.JAVA_INT_UNALIGNED, localFlagsOffset) & 0xFFFFFFFFL
        : termios.get(ValueLayout.JAVA_LONG_UNALIGNED, localFlagsOffset);
  }

  private void setLocalFlags(final MemorySegment termios, final long flags) {
    if (flagBytes == 4) {
      termios.set(ValueLayout.JAVA_INT_UNALIGNED, localFlagsOffset, (int) flags);
    } else {
      termios.set(ValueLayout.JAVA_LONG_UNALIGNED, localFlagsOffset, flags);
    }
  }

  public int controlChar(final MemorySegment termios, final int index) {
    return termios.get(ValueLayout.JAVA_BYTE, controlCharsOffset + index) & 0xFF;
  }

  /**
   * No canonical line buffering, no echo, no signal keys and no extended input processing, and a
   * read waits for exactly one byte with no timeout. Output processing is left alone, so printing a
   * newline still returns the cursor.
   */
  public void applyRaw(final MemorySegment termios) {
    setLocalFlags(termios, localFlags(termios) & ~(isig | icanon | echo | iexten));
    termios.set(ValueLayout.JAVA_BYTE, controlCharsOffset + vminIndex, (byte) 1);
    termios.set(ValueLayout.JAVA_BYTE, controlCharsOffset + vtimeIndex, (byte) 0);
  }
}
