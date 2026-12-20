package dev.ghiloufi.mimir.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.MimirTimeoutException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.command.VmCommands.AllThreads;
import dev.ghiloufi.mimir.protocol.command.VmCommands.IdSizesQuery;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Resume;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Version;
import dev.ghiloufi.mimir.protocol.command.VmCommands.VmVersion;
import dev.ghiloufi.mimir.protocol.event.Event.VmDeath;
import dev.ghiloufi.mimir.protocol.event.Event.VmStart;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SessionTest {

  private static final Duration SHORT = Duration.ofSeconds(5);
  private static final IdSizes SIZES = IdSizes.uniform(8);

  private final List<AutoCloseable> toClose = new ArrayList<>();

  @AfterEach
  void closeAll() throws Exception {
    for (final AutoCloseable closeable : toClose) {
      closeable.close();
    }
  }

  private Session start(final FakeVm vm, final Duration timeout) {
    final Session session = Session.start(vm, timeout);
    toClose.add(session);
    return session;
  }

  private static byte[] emptyThreadList() {
    return new JdwpWriter(SIZES).writeInt(0).toByteArray();
  }

  private static byte[] vmDeathEvent() {
    return FakeVm.event(
        0x5000,
        new JdwpWriter(SIZES).writeByte(0).writeInt(1).writeByte(99).writeInt(0).toByteArray());
  }

  private static byte[] vmStartEvent() {
    return FakeVm.event(
        0x5001,
        new JdwpWriter(SIZES)
            .writeByte(2)
            .writeInt(1)
            .writeByte(90)
            .writeInt(0)
            .writeThreadId(new ThreadId(1))
            .toByteArray());
  }

  private static CommandPacket lastReceived(final FakeVm vm) {
    return vm.received().get(vm.received().size() - 1);
  }

  private static void awaitReceived(final FakeVm vm, final int count) throws InterruptedException {
    final long deadline = System.nanoTime() + SHORT.toNanos();
    while (vm.received().size() < count && System.nanoTime() < deadline) {
      Thread.sleep(5);
    }
    assertTrue(vm.received().size() >= count, "VM never received " + count + " commands");
  }

  @Test
  void reply_completes_the_request_even_when_it_arrives_before_the_write_returns() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4
                    ? List.of(FakeVm.reply(command.id(), 0, emptyThreadList()))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    // the fake replies inside writeFrame, so a reply registered too late would be dropped
    for (int i = 0; i < 300; i++) {
      assertTrue(session.send(new AllThreads()).isEmpty());
    }
  }

  @Test
  void startup_facts_are_available_on_the_session() {
    final Session session = start(new FakeVm(FakeVm::healthy), SHORT);

    assertEquals(SIZES, session.info().idSizes());
    assertEquals("OpenJDK 64-Bit Server VM", session.info().version().vmName());
    assertTrue(session.isConnected());
  }

  @Test
  void replies_arriving_out_of_order_reach_the_right_callers() throws Exception {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    final CompletableFuture<VmVersion> version =
        CompletableFuture.supplyAsync(() -> session.send(new Version()));
    awaitReceived(vm, 4);
    final CompletableFuture<List<ThreadId>> threads =
        CompletableFuture.supplyAsync(() -> session.send(new AllThreads()));
    awaitReceived(vm, 5);

    final int versionId = vm.received().get(3).id();
    final int threadsId = vm.received().get(4).id();
    vm.push(FakeVm.reply(threadsId, 0, emptyThreadList()));
    vm.push(FakeVm.reply(versionId, 0, FakeVm.versionData()));

    assertEquals("OpenJDK 64-Bit Server VM", version.get(5, TimeUnit.SECONDS).vmName());
    assertTrue(threads.get(5, TimeUnit.SECONDS).isEmpty());
  }

  @Test
  void events_interleaved_with_replies_go_to_the_queue_not_to_callers() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4
                    ? List.of(vmStartEvent(), FakeVm.reply(command.id(), 0, emptyThreadList()))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    assertTrue(session.send(new AllThreads()).isEmpty());

    final EventQueue.Polled polled = session.events().poll(SHORT);
    final EventQueue.Polled.Batch batch = assertInstanceOf(EventQueue.Polled.Batch.class, polled);
    assertEquals(new VmStart(0, new ThreadId(1)), batch.batch().events().get(0));
  }

  @Test
  void events_received_during_startup_are_queued_for_the_consumer() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 7
                    ? List.of(vmStartEvent(), FakeVm.reply(command.id(), 0, FakeVm.idSizesData(8)))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    assertInstanceOf(EventQueue.Polled.Batch.class, session.events().poll(SHORT));
  }

  @Test
  void late_reply_after_a_timeout_is_dropped_and_the_session_keeps_working() throws Exception {
    final AtomicBoolean answer = new AtomicBoolean(false);
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4 && answer.get()
                    ? List.of(FakeVm.reply(command.id(), 0, emptyThreadList()))
                    : FakeVm.healthy(command));
    final Session session = start(vm, Duration.ofMillis(150));

    final MimirTimeoutException e =
        assertThrows(MimirTimeoutException.class, () -> session.send(new AllThreads()));
    assertTrue(e.getMessage().startsWith("AllThreads timed out after 150 ms"), e.getMessage());
    vm.push(FakeVm.reply(lastReceived(vm).id(), 0, emptyThreadList()));
    answer.set(true);

    assertTrue(session.send(new AllThreads()).isEmpty());
    assertTrue(session.isConnected());
  }

  @Test
  void error_reply_fails_only_that_call() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4
                    ? List.of(FakeVm.reply(command.id(), 20, new byte[0]))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    final MimirCommandException e =
        assertThrows(MimirCommandException.class, () -> session.send(new AllThreads()));

    assertEquals(20, e.errorCode());
    assertTrue(session.isConnected());
  }

  @Test
  void malformed_reply_data_fails_only_that_call() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4
                    ? List.of(FakeVm.reply(command.id(), 0, new byte[] {0, 0}))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    assertThrows(MimirProtocolException.class, () -> session.send(new AllThreads()));
    assertTrue(session.isConnected());
  }

  @Test
  void disconnect_while_a_command_is_waiting_fails_it_and_every_later_call() throws Exception {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    final CompletableFuture<List<ThreadId>> waiting =
        CompletableFuture.supplyAsync(() -> session.send(new AllThreads()));
    awaitReceived(vm, 4);

    vm.disconnect();

    final var failure =
        assertThrows(
            java.util.concurrent.ExecutionException.class, () -> waiting.get(5, TimeUnit.SECONDS));
    assertInstanceOf(MimirConnectionException.class, failure.getCause());
    assertInstanceOf(EventQueue.Polled.Closed.class, session.events().poll(SHORT));
    assertFalse(session.isConnected());
    final MimirConnectionException later =
        assertThrows(MimirConnectionException.class, () -> session.send(new AllThreads()));
    assertTrue(later.getMessage().startsWith("not connected"), later.getMessage());
  }

  @Test
  void closed_queue_keeps_reporting_closed() {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);

    session.close();

    assertInstanceOf(EventQueue.Polled.Closed.class, session.events().poll(SHORT));
    assertInstanceOf(EventQueue.Polled.Closed.class, session.events().poll(SHORT));
  }

  @Test
  void vm_death_event_is_delivered_then_pending_calls_fail_and_the_queue_closes() throws Exception {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    final CompletableFuture<List<ThreadId>> waiting =
        CompletableFuture.supplyAsync(() -> session.send(new AllThreads()));
    awaitReceived(vm, 4);

    vm.push(vmDeathEvent());

    final EventQueue.Polled.Batch batch =
        assertInstanceOf(EventQueue.Polled.Batch.class, session.events().poll(SHORT));
    assertEquals(new VmDeath(0), batch.batch().events().get(0));
    assertInstanceOf(EventQueue.Polled.Closed.class, session.events().poll(SHORT));
    assertThrows(
        java.util.concurrent.ExecutionException.class, () -> waiting.get(5, TimeUnit.SECONDS));
    assertEquals("target VM terminated", session.disconnectReason());
  }

  @Test
  void undecodable_event_is_skipped_and_the_stream_stays_in_sync() {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    final byte[] unknownKind =
        FakeVm.event(
            0x6000,
            new JdwpWriter(SIZES).writeByte(0).writeInt(1).writeByte(77).writeInt(0).toByteArray());
    vm.push(unknownKind);
    vm.push(vmStartEvent());

    final EventQueue.Polled.Batch batch =
        assertInstanceOf(EventQueue.Polled.Batch.class, session.events().poll(SHORT));

    assertInstanceOf(VmStart.class, batch.batch().events().get(0));
    assertTrue(session.isConnected());
  }

  @Test
  void resume_listeners_run_before_the_resume_command_is_written() {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    final List<Integer> receivedAtCallback = new ArrayList<>();
    session.addResumeListener(command -> receivedAtCallback.add(vm.received().size()));
    final int before = vm.received().size();

    assertThrows(
        MimirTimeoutException.class, () -> session.send(new Resume(), Duration.ofMillis(100)));

    assertEquals(List.of(before), receivedAtCallback);
    assertEquals(before + 1, vm.received().size());
  }

  @Test
  void non_resuming_commands_do_not_trigger_resume_listeners() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 4
                    ? List.of(FakeVm.reply(command.id(), 0, emptyThreadList()))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);
    final List<Object> calls = new ArrayList<>();
    session.addResumeListener(calls::add);

    session.send(new AllThreads());

    assertTrue(calls.isEmpty());
  }

  @Test
  void write_failure_disconnects_the_session() {
    final FakeVm vm = new FakeVm(FakeVm::healthy);
    final Session session = start(vm, SHORT);
    vm.close();

    assertThrows(MimirConnectionException.class, () -> session.send(new AllThreads()));
    assertFalse(session.isConnected());
  }

  @Test
  void startup_failure_closes_the_transport() {
    final FakeVm vm = new FakeVm(command -> List.of());
    vm.disconnect();

    assertThrows(MimirConnectionException.class, () -> Session.start(vm, SHORT));
    assertFalse(vm.isOpen());
  }

  @Test
  void id_sizes_query_still_works_through_the_session_for_diagnostics() {
    final FakeVm vm =
        new FakeVm(
            command ->
                command.command() == 7
                    ? List.of(FakeVm.reply(command.id(), 0, FakeVm.idSizesData(8)))
                    : FakeVm.healthy(command));
    final Session session = start(vm, SHORT);

    assertEquals(SIZES, session.send(new IdSizesQuery()));
  }
}
