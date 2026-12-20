package dev.ghiloufi.mimir.protocol.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.TestBytes;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineEntry;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineTable;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.LineTableOf;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.MethodInfo;
import dev.ghiloufi.mimir.protocol.command.ClassCommands.Methods;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Clear;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Modifier;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.Set;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepSize;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import dev.ghiloufi.mimir.protocol.event.EventKind;
import dev.ghiloufi.mimir.protocol.event.SuspendPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

class EventRequestAndClassCommandsTest {

  private static final IdSizes SIZES = IdSizes.uniform(8);

  private static ReplyPacket reply(final JdwpWriter data) {
    return new ReplyPacket(1, 0, data.toByteArray());
  }

  @Test
  void class_prepare_request_with_a_class_match_has_the_golden_bytes() {
    final Set set =
        new Set(
            EventKind.CLASS_PREPARE, SuspendPolicy.ALL, List.of(new Modifier.ClassMatch("a.B*")));

    final CommandPacket packet = Commands.toPacket(1, set, SIZES);

    assertEquals(15, packet.commandSet());
    assertEquals(1, packet.command());
    assertEquals("08 02 00 00 00 01 05 00 00 00 04 61 2E 42 2A", TestBytes.hex(packet.data()));
  }

  @Test
  void breakpoint_request_encodes_its_location_modifier() {
    final Location location =
        new Location(TypeTag.CLASS, new ReferenceTypeId(0x10), new MethodId(0x20), 7);
    final Set set =
        new Set(
            EventKind.BREAKPOINT,
            SuspendPolicy.EVENT_THREAD,
            List.of(new Modifier.LocationOnly(location)));

    assertEquals(
        "02 01 00 00 00 01 07 01 00 00 00 00 00 00 00 10 00 00 00 00 00 00 00 20 00 00 00 00 00 00 00 07",
        TestBytes.hex(Commands.toPacket(1, set, SIZES).data()));
  }

  @Test
  void step_request_encodes_thread_size_and_depth() {
    final Set set =
        new Set(
            EventKind.SINGLE_STEP,
            SuspendPolicy.EVENT_THREAD,
            List.of(new Modifier.Step(new ThreadId(5), StepSize.LINE, StepDepth.OVER)));

    assertEquals(
        "01 01 00 00 00 01 0A 00 00 00 00 00 00 00 05 00 00 00 01 00 00 00 01",
        TestBytes.hex(Commands.toPacket(1, set, SIZES).data()));
  }

  @Test
  void exception_request_encodes_type_and_flags() {
    final Set set =
        new Set(
            EventKind.EXCEPTION,
            SuspendPolicy.EVENT_THREAD,
            List.of(new Modifier.ExceptionOnly(new ReferenceTypeId(0), true, false)));

    assertEquals(
        "04 01 00 00 00 01 08 00 00 00 00 00 00 00 00 01 00",
        TestBytes.hex(Commands.toPacket(1, set, SIZES).data()));
  }

  @Test
  void set_reply_is_the_request_id() {
    final int id =
        Commands.decodeReply(
            new Set(EventKind.BREAKPOINT, SuspendPolicy.ALL, List.of()),
            reply(new JdwpWriter(SIZES).writeInt(42)),
            SIZES);

    assertEquals(42, id);
  }

  @Test
  void clear_encodes_kind_and_request_id() {
    assertEquals(
        "02 00 00 01 2C",
        TestBytes.hex(Commands.toPacket(1, new Clear(EventKind.BREAKPOINT, 300), SIZES).data()));
  }

  @Test
  void methods_reply_is_decoded() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeInt(2);
    data.writeMethodId(new MethodId(1))
        .writeString("main")
        .writeString("([Ljava/lang/String;)V")
        .writeInt(9);
    data.writeMethodId(new MethodId(2)).writeString("<init>").writeString("()V").writeInt(2);

    final List<MethodInfo> methods =
        Commands.decodeReply(new Methods(new ReferenceTypeId(1)), reply(data), SIZES);

    assertEquals(
        new MethodInfo(new MethodId(1), "main", "([Ljava/lang/String;)V", 9), methods.get(0));
    assertEquals("<init>", methods.get(1).name());
  }

  @Test
  void line_table_reply_is_decoded() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeLong(0).writeLong(20).writeInt(2);
    data.writeLong(0).writeInt(10).writeLong(8).writeInt(11);

    final LineTable table =
        Commands.decodeReply(
            new LineTableOf(new ReferenceTypeId(1), new MethodId(1)), reply(data), SIZES);

    assertEquals(20, table.end());
    assertEquals(List.of(new LineEntry(0, 10), new LineEntry(8, 11)), table.entries());
  }

  @Test
  void line_table_with_a_count_beyond_the_payload_is_rejected() {
    final JdwpWriter data = new JdwpWriter(SIZES).writeLong(0).writeLong(1).writeInt(1_000_000);

    assertThrows(
        MimirProtocolException.class,
        () ->
            Commands.decodeReply(
                new LineTableOf(new ReferenceTypeId(1), new MethodId(1)), reply(data), SIZES));
  }
}
