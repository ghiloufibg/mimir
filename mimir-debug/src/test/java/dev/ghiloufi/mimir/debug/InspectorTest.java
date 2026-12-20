package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirStaleHandleException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.session.FakeVm;
import dev.ghiloufi.mimir.session.Session;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InspectorTest {

  private Session session;

  @AfterEach
  void close() {
    if (session != null) {
      session.close();
    }
  }

  private Inspector inspectorAnswering(final int objectErrorCode) {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.commandSet() == 10 || command.commandSet() == 13
                    ? List.of(FakeVm.reply(command.id(), objectErrorCode, new byte[0]))
                    : FakeVm.healthy(command));
    session = Session.start(vm, Duration.ofSeconds(5));
    return new Inspector(session, new ClassCatalog(session));
  }

  @Test
  void reading_a_collected_string_is_reported_as_a_stale_handle() {
    final Inspector inspector = inspectorAnswering(20);

    final MimirStaleHandleException e =
        assertThrows(
            MimirStaleHandleException.class, () -> inspector.stringValue(new ObjectId(77)));

    assertEquals("object #77 was garbage collected", e.getMessage());
  }

  @Test
  void reading_a_collected_array_is_reported_as_a_stale_handle() {
    final Inspector inspector = inspectorAnswering(20);

    assertThrows(MimirStaleHandleException.class, () -> inspector.arrayLength(new ObjectId(5)));
  }

  @Test
  void other_vm_errors_keep_their_error_code() {
    final Inspector inspector = inspectorAnswering(112);

    final MimirCommandException e =
        assertThrows(MimirCommandException.class, () -> inspector.stringValue(new ObjectId(1)));

    assertEquals(112, e.errorCode());
  }

  @Test
  void method_signatures_are_split_into_parameter_signatures() {
    assertEquals(
        List.of("I", "Ljava/lang/String;", "[[J", "[Ljava/util/List;", "D"),
        Inspector.parameterSignatures("(ILjava/lang/String;[[J[Ljava/util/List;D)V"));
    assertTrue(Inspector.parameterSignatures("()V").isEmpty());
  }
}
