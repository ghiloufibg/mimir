package dev.ghiloufi.mimir.protocol.value;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ByteValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ShortValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.VoidValue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValueCodecTest {

  private static List<TaggedValue> samples() {
    return List.of(
        new BooleanValue(true),
        new ByteValue((byte) -3),
        new CharValue('€'),
        new ShortValue((short) -30000),
        new IntValue(Integer.MIN_VALUE),
        new LongValue(Long.MAX_VALUE),
        new FloatValue(1.5f),
        new DoubleValue(-2.25),
        new ObjectValue(Tag.OBJECT, new ObjectId(0x42)),
        new ObjectValue(Tag.STRING, new ObjectId(7)),
        new ObjectValue(Tag.ARRAY, new ObjectId(9)),
        new ObjectValue(Tag.THREAD, new ObjectId(1)),
        new VoidValue());
  }

  @ParameterizedTest
  @ValueSource(ints = {2, 4, 8})
  void tagged_values_round_trip_at_each_id_width(final int width) {
    final IdSizes sizes = IdSizes.uniform(width);
    for (final TaggedValue value : samples()) {
      final JdwpWriter out = new JdwpWriter(sizes);
      ValueCodec.writeTagged(out, value);

      final JdwpReader in = new JdwpReader(out.toByteArray(), sizes);

      assertEquals(value, ValueCodec.readTagged(in));
      assertEquals(0, in.remaining());
    }
  }

  @Test
  void untagged_value_is_read_with_the_tag_known_from_context() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter out = new JdwpWriter(sizes);
    ValueCodec.writeUntagged(out, new IntValue(5));

    assertEquals("00 00 00 05", TestBytes.hex(out.toByteArray()));
    assertEquals(
        new IntValue(5),
        ValueCodec.readUntagged(new JdwpReader(out.toByteArray(), sizes), Tag.INT));
  }

  @Test
  void null_reference_is_an_object_value_with_zero_id() {
    final IdSizes sizes = IdSizes.uniform(8);
    final JdwpWriter out = new JdwpWriter(sizes).writeByte('L').writeLong(0);

    final TaggedValue value = ValueCodec.readTagged(new JdwpReader(out.toByteArray(), sizes));

    assertTrue(((ObjectValue) value).isNull());
  }

  @Test
  void float_nan_survives_the_bit_level_round_trip() {
    final JdwpWriter out = new JdwpWriter(IdSizes.UNSET);
    ValueCodec.writeTagged(out, new FloatValue(Float.NaN));

    final FloatValue value =
        (FloatValue) ValueCodec.readTagged(new JdwpReader(out.toByteArray(), IdSizes.UNSET));

    assertTrue(Float.isNaN(value.value()));
  }

  @Test
  void unknown_tag_is_rejected() {
    final JdwpReader in = new JdwpReader(new byte[] {'?', 0, 0, 0, 0}, IdSizes.UNSET);

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> ValueCodec.readTagged(in));

    assertEquals("unknown value tag 63", e.getMessage());
  }

  @Test
  void object_value_rejects_a_primitive_tag() {
    assertThrows(MimirProtocolException.class, () -> new ObjectValue(Tag.INT, new ObjectId(1)));
  }

  @Test
  void truncated_value_is_rejected() {
    final JdwpReader in = new JdwpReader(new byte[] {'J', 0, 0}, IdSizes.UNSET);

    assertThrows(MimirProtocolException.class, () -> ValueCodec.readTagged(in));
  }
}
