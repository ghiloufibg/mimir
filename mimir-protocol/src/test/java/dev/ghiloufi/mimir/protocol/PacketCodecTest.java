package dev.ghiloufi.mimir.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import org.junit.jupiter.api.Test;

class PacketCodecTest {

  @Test
  void id_sizes_command_matches_the_golden_bytes() {
    final CommandPacket packet = new CommandPacket(1, 1, 7, new byte[0]);

    assertEquals("00 00 00 0B 00 00 00 01 00 01 07", TestBytes.hex(PacketCodec.encode(packet)));
  }

  @Test
  void command_with_data_round_trips() {
    final CommandPacket packet = new CommandPacket(0x01020304, 11, 2, new byte[] {9, 8, 7});

    final Packet decoded = PacketCodec.decode(PacketCodec.encode(packet));

    assertEquals(packet, decoded);
  }

  @Test
  void reply_decodes_error_code_from_two_bytes() {
    final byte[] bytes = TestBytes.hex("00 00 00 0B 00 00 00 05 80 01 F6");

    final ReplyPacket reply = assertInstanceOf(ReplyPacket.class, PacketCodec.decode(bytes));

    assertEquals(5, reply.id());
    assertEquals(502, reply.errorCode());
    assertEquals(0, reply.data().length);
  }

  @Test
  void reply_with_data_round_trips() {
    final ReplyPacket reply = new ReplyPacket(77, 0, new byte[] {1, 2, 3, 4});

    assertEquals(reply, PacketCodec.decode(PacketCodec.encode(reply)));
  }

  @Test
  void ids_with_the_high_bit_set_survive() {
    final CommandPacket packet = new CommandPacket(-1, 255, 255, new byte[0]);

    assertEquals(packet, PacketCodec.decode(PacketCodec.encode(packet)));
  }

  @Test
  void packet_shorter_than_the_header_is_rejected() {
    assertThrows(MimirProtocolException.class, () -> PacketCodec.decode(new byte[10]));
  }

  @Test
  void length_field_must_match_the_actual_size() {
    final byte[] bytes = TestBytes.hex("00 00 00 0C 00 00 00 01 00 01 07");

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> PacketCodec.decode(bytes));

    assertEquals("packet length field 12 does not match actual size 11", e.getMessage());
  }

  @Test
  void packet_data_is_defensively_copied() {
    final byte[] source = {1, 2, 3};
    final CommandPacket packet = new CommandPacket(1, 1, 1, source);

    source[0] = 99;
    packet.data()[1] = 99;

    assertArrayEquals(new byte[] {1, 2, 3}, packet.data());
  }
}
