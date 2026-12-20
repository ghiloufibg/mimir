package dev.ghiloufi.mimir.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.session.FakeVm;
import dev.ghiloufi.mimir.session.Session;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PinScopeTest {

  private Session session;

  @AfterEach
  void close() {
    if (session != null) {
      session.close();
    }
  }

  private FakeVm start(final java.util.function.Function<CommandPacket, List<byte[]>> extra) {
    final FakeVm fake = ModelFixtures.vm(extra);
    session = Session.start(fake, Duration.ofSeconds(5));
    return fake;
  }

  private static List<byte[]> ack(final CommandPacket c) {
    return c.commandSet() == ModelFixtures.OBJECT_SET
        ? List.of(FakeVm.reply(c.id(), 0, new byte[0]))
        : null;
  }

  private static long enableCount(final FakeVm fake) {
    return ModelFixtures.countOf(fake, ModelFixtures.OBJECT_SET, 8);
  }

  @Test
  void every_pinned_object_is_released_on_close() {
    final FakeVm fake = start(PinScopeTest::ack);

    try (PinScope pins = new PinScope(session)) {
      assertTrue(pins.pin(new ObjectId(1)));
      assertTrue(pins.pin(new ObjectId(2)));
      assertEquals(2, pins.size());
    }

    assertEquals(2, ModelFixtures.countOf(fake, ModelFixtures.OBJECT_SET, 7));
    assertEquals(2, enableCount(fake));
  }

  @Test
  void pinning_twice_or_pinning_null_sends_nothing_extra() {
    final FakeVm fake = start(PinScopeTest::ack);

    try (PinScope pins = new PinScope(session)) {
      pins.pin(new ObjectId(5));
      pins.pin(new ObjectId(5));
      pins.pin(new ObjectId(0));
      assertEquals(1, pins.size());
    }

    assertEquals(1, ModelFixtures.countOf(fake, ModelFixtures.OBJECT_SET, 7));
  }

  @Test
  void pins_beyond_the_cap_are_refused() {
    start(PinScopeTest::ack);

    try (PinScope pins = new PinScope(session, 2)) {
      assertTrue(pins.pin(new ObjectId(1)));
      assertTrue(pins.pin(new ObjectId(2)));
      assertFalse(pins.pin(new ObjectId(3)));
      assertEquals(2, pins.size());
    }
  }

  @Test
  void failed_pin_is_not_recorded_so_it_is_not_released() {
    final FakeVm fake =
        start(
            c ->
                c.commandSet() == ModelFixtures.OBJECT_SET && c.command() == 7
                    ? List.of(FakeVm.reply(c.id(), 20, new byte[0]))
                    : ack(c));

    try (PinScope pins = new PinScope(session)) {
      assertThrows(MimirCommandException.class, () -> pins.pin(new ObjectId(9)));
      assertEquals(0, pins.size());
    }

    assertEquals(0, enableCount(fake));
  }

  @Test
  void release_continues_after_one_object_is_already_collected() {
    final FakeVm fake =
        start(
            c ->
                c.commandSet() == ModelFixtures.OBJECT_SET && c.command() == 8
                    ? List.of(FakeVm.reply(c.id(), 20, new byte[0]))
                    : ack(c));

    try (PinScope pins = new PinScope(session)) {
      pins.pin(new ObjectId(1));
      pins.pin(new ObjectId(2));
    }

    assertEquals(2, enableCount(fake));
  }

  @Test
  void close_after_the_vm_is_gone_does_not_throw() {
    final FakeVm fake = start(PinScopeTest::ack);
    final PinScope pins = new PinScope(session);
    pins.pin(new ObjectId(1));

    fake.disconnect();
    session.close();

    pins.close();
    assertEquals(0, pins.size());
  }
}
