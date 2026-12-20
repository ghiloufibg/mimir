package dev.ghiloufi.mimir.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class JdwpErrorTest {

  @Test
  void known_codes_map_to_their_constants() {
    assertEquals(JdwpError.INVALID_OBJECT, JdwpError.fromCode(20));
    assertEquals(JdwpError.THREAD_NOT_SUSPENDED, JdwpError.fromCode(13));
    assertEquals(JdwpError.ABSENT_INFORMATION, JdwpError.fromCode(101));
    assertEquals(JdwpError.INVALID_COUNT, JdwpError.fromCode(512));
  }

  @Test
  void unknown_code_maps_to_unknown() {
    assertEquals(JdwpError.UNKNOWN, JdwpError.fromCode(9999));
    assertEquals(JdwpError.UNKNOWN, JdwpError.fromCode(-1));
  }

  @Test
  void every_constant_except_unknown_round_trips_through_its_code() {
    for (final JdwpError error : JdwpError.values()) {
      if (error != JdwpError.UNKNOWN) {
        assertEquals(error, JdwpError.fromCode(error.code()));
      }
    }
  }
}
