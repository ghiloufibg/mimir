package dev.ghiloufi.mimir.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PacketFormatterTest {

  @Test
  void command_without_data_says_so() {
    assertEquals(
        "command id=1 set=1 cmd=7 (no data)",
        PacketFormatter.format(new CommandPacket(1, 1, 7, new byte[0])));
  }

  @Test
  void reply_shows_error_code_and_hex_data() {
    assertEquals(
        "reply   id=2 error=20 0A FF",
        PacketFormatter.format(new ReplyPacket(2, 20, new byte[] {0x0A, (byte) 0xFF})));
  }

  @Test
  void long_data_is_truncated_with_its_total_size() {
    final String line = PacketFormatter.format(new ReplyPacket(2, 0, new byte[200]));

    assertTrue(line.endsWith("... (200 bytes)"), line);
  }
}
