package dev.ghiloufi.mimir.protocol;

import java.util.HexFormat;

public final class TestBytes {

  private TestBytes() {}

  public static byte[] hex(final String spaced) {
    return HexFormat.of().parseHex(spaced.replace(" ", ""));
  }

  public static String hex(final byte[] bytes) {
    return HexFormat.ofDelimiter(" ").withUpperCase().formatHex(bytes);
  }
}
