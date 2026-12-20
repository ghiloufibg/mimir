package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.session.FakeVm;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

final class ModelFixtures {

  static final IdSizes SIZES = IdSizes.uniform(8);
  static final int THREAD_SET = 11;
  static final int OBJECT_SET = 9;
  static final int VM_SET = 1;

  private ModelFixtures() {}

  /** A VM with threads 1 and 2, one frame each, and optional extra behaviour per command. */
  static FakeVm vm(final Function<CommandPacket, List<byte[]>> extra) {
    return new FakeVm(
        command -> {
          final List<byte[]> custom = extra.apply(command);
          if (custom != null) {
            return custom;
          }
          final int id = command.id();
          if (command.commandSet() == VM_SET && command.command() == 4) {
            return List.of(
                FakeVm.reply(
                    id,
                    0,
                    new JdwpWriter(SIZES)
                        .writeInt(2)
                        .writeThreadId(new ThreadId(1))
                        .writeThreadId(new ThreadId(2))
                        .toByteArray()));
          }
          if (command.commandSet() == THREAD_SET && command.command() == 1) {
            return List.of(
                FakeVm.reply(id, 0, new JdwpWriter(SIZES).writeString("main").toByteArray()));
          }
          if (command.commandSet() == THREAD_SET && command.command() == 6) {
            return List.of(FakeVm.reply(id, 0, framesData(100)));
          }
          if (command.commandSet() == VM_SET && command.command() == 9) {
            return List.of(FakeVm.reply(id, 0, new byte[0]));
          }
          if (command.commandSet() == THREAD_SET && command.command() == 3) {
            return List.of(FakeVm.reply(id, 0, new byte[0]));
          }
          return FakeVm.healthy(command);
        });
  }

  static byte[] framesData(final long firstFrameId) {
    final Location location =
        new Location(TypeTag.CLASS, new ReferenceTypeId(7), new MethodId(3), 5);
    final JdwpWriter out = new JdwpWriter(SIZES).writeInt(2);
    final List<Long> ids = new ArrayList<>(List.of(firstFrameId, firstFrameId + 1));
    for (final long id : ids) {
      out.writeFrameId(new FrameId(id));
      location.write(out);
    }
    return out.toByteArray();
  }

  static long countOf(final FakeVm vm, final int commandSet, final int command) {
    return vm.received().stream()
        .filter(c -> c.commandSet() == commandSet && c.command() == command)
        .count();
  }
}
