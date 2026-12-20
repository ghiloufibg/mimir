package dev.ghiloufi.mimir.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Capability;
import java.util.List;
import org.junit.jupiter.api.Test;

class StartupSequenceTest {

  private static List<byte[]> healthy(final CommandPacket command) {
    final int id = command.id();
    return switch (command.command()) {
      case 7 -> List.of(FakeVm.reply(id, 0, FakeVm.idSizesData(8)));
      case 1 -> List.of(FakeVm.reply(id, 0, FakeVm.versionData()));
      case 17 -> List.of(FakeVm.reply(id, 0, FakeVm.capabilitiesData(2, 7)));
      default -> List.of();
    };
  }

  @Test
  void commands_are_sent_in_the_required_order_with_id_sizes_first() {
    final FakeVm vm = new FakeVm(StartupSequenceTest::healthy);

    StartupSequence.run(vm);

    assertEquals(List.of(7, 1, 17), vm.received().stream().map(CommandPacket::command).toList());
    assertEquals(List.of(1, 2, 3), vm.received().stream().map(CommandPacket::id).toList());
  }

  @Test
  void vm_info_collects_sizes_version_and_capabilities() {
    final VmInfo info = StartupSequence.run(new FakeVm(StartupSequenceTest::healthy)).info();

    assertEquals(IdSizes.uniform(8), info.idSizes());
    assertEquals("OpenJDK 64-Bit Server VM", info.version().vmName());
    assertEquals(21, info.version().jdwpMajor());
    assertTrue(info.capabilities().has(Capability.CAN_GET_BYTECODES));
    assertTrue(info.capabilities().has(Capability.CAN_REDEFINE_CLASSES));
  }

  @Test
  void event_arriving_before_a_reply_is_kept_not_dropped() {
    final byte[] earlyEvent = FakeVm.event(0x7000, new byte[] {1, 2, 3});
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 7
                    ? List.of(earlyEvent, FakeVm.reply(command.id(), 0, FakeVm.idSizesData(4)))
                    : healthy(command));

    final StartupSequence.Result result = StartupSequence.run(vm);

    assertEquals(IdSizes.uniform(4), result.info().idSizes());
    final List<CommandPacket> events = result.channel().takeEvents();
    assertEquals(1, events.size());
    assertEquals(0x7000, events.get(0).id());
    assertTrue(result.channel().takeEvents().isEmpty());
  }

  @Test
  void error_reply_during_startup_carries_the_jdwp_code() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 17
                    ? List.of(FakeVm.reply(command.id(), 99, new byte[0]))
                    : healthy(command));

    final MimirCommandException e =
        assertThrows(MimirCommandException.class, () -> StartupSequence.run(vm));

    assertEquals(99, e.errorCode());
    assertTrue(e.getMessage().contains("NOT_IMPLEMENTED"), e.getMessage());
  }

  @Test
  void disconnect_before_the_first_reply_is_a_connection_error() {
    final FakeVm vm = new FakeVm(command -> List.of());
    vm.disconnect();

    assertThrows(MimirConnectionException.class, () -> StartupSequence.run(vm));
  }

  @Test
  void disconnect_between_commands_is_a_connection_error() {
    final FakeVm[] holder = new FakeVm[1];
    holder[0] =
        new FakeVm(
            command -> {
              if (command.command() == 1) {
                holder[0].disconnect();
                return List.of();
              }
              return healthy(command);
            });

    assertThrows(MimirConnectionException.class, () -> StartupSequence.run(holder[0]));
  }

  @Test
  void reply_with_an_unexpected_id_is_a_protocol_error() {
    final FakeVm vm = new FakeVm(command -> List.of(FakeVm.reply(999, 0, FakeVm.idSizesData(8))));

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> StartupSequence.run(vm));

    assertTrue(e.getMessage().contains("unknown request id 999"), e.getMessage());
  }

  @Test
  void malformed_id_sizes_reply_is_a_protocol_error() {
    final FakeVm vm = new FakeVm(command -> List.of(FakeVm.reply(command.id(), 0, new byte[7])));

    assertThrows(MimirProtocolException.class, () -> StartupSequence.run(vm));
  }

  @Test
  void garbage_frame_from_the_vm_is_a_protocol_error() {
    final FakeVm vm = new FakeVm(command -> List.of(new byte[] {0, 0, 0, 3, 1}));

    assertThrows(MimirProtocolException.class, () -> StartupSequence.run(vm));
  }
}
