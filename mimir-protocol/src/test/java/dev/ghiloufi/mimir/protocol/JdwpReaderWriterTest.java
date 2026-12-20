package dev.ghiloufi.mimir.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JdwpReaderWriterTest {

  private static JdwpReader reader(final JdwpWriter writer, final IdSizes sizes) {
    return new JdwpReader(writer.toByteArray(), sizes);
  }

  @Test
  void primitives_round_trip_in_big_endian() {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    out.writeByte(0xFE)
        .writeBoolean(true)
        .writeShort(0xBEEF)
        .writeInt(-2)
        .writeLong(Long.MIN_VALUE);

    assertEquals(
        "FE 01 BE EF FF FF FF FE 80 00 00 00 00 00 00 00", TestBytes.hex(out.toByteArray()));

    final JdwpReader in = reader(out, IdSizes.UNSET);
    assertEquals((byte) 0xFE, in.readByte());
    assertTrue(in.readBoolean());
    assertEquals(0xBEEF, in.readUnsignedShort());
    assertEquals(-2, in.readInt());
    assertEquals(Long.MIN_VALUE, in.readLong());
    assertEquals(0, in.remaining());
  }

  @Test
  void string_round_trips_non_ascii_and_supplementary_characters() {
    final String value = "héllo € 😀";
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET).writeString(value);

    assertEquals(value, reader(out, IdSizes.UNSET).readString());
  }

  @Test
  void empty_string_round_trips() {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET).writeString("");

    assertEquals("00 00 00 00", TestBytes.hex(out.toByteArray()));
    assertEquals("", reader(out, IdSizes.UNSET).readString());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 4, 8})
  void every_id_kind_round_trips_at_each_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    final long value = width == 1 ? 0x7F : 0x1234;
    final JdwpWriter out =
        new JdwpWriter(sizes)
            .writeObjectId(new ObjectId(value))
            .writeThreadId(new ThreadId(value))
            .writeReferenceTypeId(new ReferenceTypeId(value))
            .writeMethodId(new MethodId(value))
            .writeFieldId(new FieldId(value))
            .writeFrameId(new FrameId(value));

    assertEquals(6 * width, out.toByteArray().length);

    final JdwpReader in = reader(out, sizes);
    assertEquals(new ObjectId(value), in.readObjectId());
    assertEquals(new ThreadId(value), in.readThreadId());
    assertEquals(new ReferenceTypeId(value), in.readReferenceTypeId());
    assertEquals(new MethodId(value), in.readMethodId());
    assertEquals(new FieldId(value), in.readFieldId());
    assertEquals(new FrameId(value), in.readFrameId());
  }

  @Test
  void widths_may_differ_per_id_kind() {
    final IdSizes sizes = new IdSizes(4, 8, 2, 8, 4);
    final JdwpWriter out =
        new JdwpWriter(sizes).writeObjectId(new ObjectId(0xABCD)).writeMethodId(new MethodId(1));

    assertEquals("AB CD 00 00 00 00 00 00 00 01", TestBytes.hex(out.toByteArray()));
  }

  @Test
  void full_width_id_may_use_the_sign_bit() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter out = new JdwpWriter(sizes).writeObjectId(new ObjectId(-1L));

    assertEquals(new ObjectId(-1L), reader(out, sizes).readObjectId());
  }

  @Test
  void id_wider_than_the_negotiated_size_is_rejected() {
    final JdwpWriter out = new JdwpWriter(IdSizes.uniform(2));

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> out.writeObjectId(new ObjectId(0x1FFFF)));

    assertTrue(e.getMessage().contains("does not fit in 2 bytes"));
  }

  @Test
  void ids_cannot_be_used_before_sizes_are_known() {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    final JdwpReader in = new JdwpReader(new byte[8], IdSizes.UNSET);

    assertThrows(MimirProtocolException.class, () -> out.writeObjectId(new ObjectId(1)));
    assertThrows(MimirProtocolException.class, in::readObjectId);
  }

  @Test
  void id_sizes_outside_zero_to_eight_are_rejected() {
    assertThrows(MimirProtocolException.class, () -> IdSizes.uniform(9));
    assertThrows(MimirProtocolException.class, () -> IdSizes.uniform(-1));
  }

  @Test
  void reading_past_the_end_reports_offset_and_shortfall() {
    final JdwpReader in = new JdwpReader(new byte[] {1, 2, 3}, IdSizes.UNSET);
    in.readUnsignedByte();

    final MimirProtocolException e = assertThrows(MimirProtocolException.class, in::readInt);

    assertEquals("truncated data: need 4 bytes at offset 1, have 2", e.getMessage());
  }

  @Test
  void negative_string_length_is_rejected() {
    final JdwpReader in =
        new JdwpReader(new JdwpWriter(IdSizes.UNSET).writeInt(-1).toByteArray(), IdSizes.UNSET);

    assertThrows(MimirProtocolException.class, in::readString);
  }

  @Test
  void string_longer_than_the_remaining_data_is_rejected() {
    final byte[] data = new JdwpWriter(IdSizes.UNSET).writeInt(100).writeByte('a').toByteArray();

    assertThrows(
        MimirProtocolException.class, () -> new JdwpReader(data, IdSizes.UNSET).readString());
  }

  @Test
  void negative_element_count_is_rejected() {
    final byte[] data = new JdwpWriter(IdSizes.UNSET).writeInt(-5).toByteArray();

    assertThrows(
        MimirProtocolException.class, () -> new JdwpReader(data, IdSizes.UNSET).readCount(1));
  }

  @Test
  void element_count_larger_than_the_payload_is_rejected_before_allocating() {
    final byte[] data = new JdwpWriter(IdSizes.UNSET).writeInt(Integer.MAX_VALUE).toByteArray();

    assertThrows(
        MimirProtocolException.class, () -> new JdwpReader(data, IdSizes.UNSET).readCount(8));
  }

  @Test
  void writer_grows_beyond_its_initial_buffer() {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    for (int i = 0; i < 1000; i++) {
      out.writeInt(i);
    }

    final JdwpReader in = reader(out, IdSizes.UNSET);
    for (int i = 0; i < 1000; i++) {
      assertEquals(i, in.readInt());
    }
    assertFalse(in.remaining() > 0);
  }
}
