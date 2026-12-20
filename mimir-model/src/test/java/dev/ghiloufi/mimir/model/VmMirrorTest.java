package dev.ghiloufi.mimir.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirStaleHandleException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.session.FakeVm;
import dev.ghiloufi.mimir.session.Session;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class VmMirrorTest {

  private final List<AutoCloseable> toClose = new ArrayList<>();

  @AfterEach
  void closeAll() throws Exception {
    for (final AutoCloseable closeable : toClose) {
      closeable.close();
    }
  }

  private VmMirror mirror(final FakeVm vm) {
    final Session session = Session.start(vm, Duration.ofSeconds(5));
    toClose.add(session);
    return new VmMirror(session);
  }

  @Test
  void threads_are_listed_and_the_same_id_gives_the_same_mirror() {
    final VmMirror vm = mirror(ModelFixtures.vm(c -> null));

    final List<ThreadMirror> first = vm.threads();
    final List<ThreadMirror> second = vm.threads();

    assertEquals(
        List.of(new ThreadId(1), new ThreadId(2)), first.stream().map(ThreadMirror::id).toList());
    assertSame(first.get(0), second.get(0));
  }

  @Test
  void thread_name_is_fetched_once() {
    final FakeVm fake = ModelFixtures.vm(c -> null);
    final VmMirror vm = mirror(fake);
    final ThreadMirror thread = vm.thread(new ThreadId(1));

    assertEquals("main", thread.name());
    assertEquals("main", thread.name());

    assertEquals(1, ModelFixtures.countOf(fake, ModelFixtures.THREAD_SET, 1));
  }

  @Test
  void frames_are_cached_until_the_thread_resumes() {
    final FakeVm fake = ModelFixtures.vm(c -> null);
    final VmMirror vm = mirror(fake);
    final ThreadMirror thread = vm.thread(new ThreadId(1));

    final List<FrameMirror> first = thread.frames();
    final List<FrameMirror> second = thread.frames();

    assertSame(first, second);
    assertEquals(1, ModelFixtures.countOf(fake, ModelFixtures.THREAD_SET, 6));
  }

  @Test
  void vm_resume_makes_every_frame_stale_without_a_round_trip() {
    final FakeVm fake = ModelFixtures.vm(c -> null);
    final VmMirror vm = mirror(fake);
    final FrameMirror frame = vm.thread(new ThreadId(1)).frames().get(0);
    final FrameMirror otherThreadFrame = vm.thread(new ThreadId(2)).frames().get(0);
    assertEquals(100, frame.frameId().value());

    vm.session().send(new VmCommands.Resume());
    final int sentBefore = fake.received().size();

    final MimirStaleHandleException e =
        assertThrows(MimirStaleHandleException.class, frame::frameId);
    assertTrue(e.getMessage().contains("thread 1 has resumed"), e.getMessage());
    assertThrows(MimirStaleHandleException.class, frame::location);
    assertTrue(otherThreadFrame.isStale());
    assertEquals(sentBefore, fake.received().size());
  }

  @Test
  void resuming_one_thread_leaves_other_threads_frames_valid() {
    final VmMirror vm = mirror(ModelFixtures.vm(c -> null));
    final FrameMirror resumed = vm.thread(new ThreadId(1)).frames().get(0);
    final FrameMirror untouched = vm.thread(new ThreadId(2)).frames().get(0);

    vm.session().send(new ThreadCommands.Resume(new ThreadId(1)));

    assertTrue(resumed.isStale());
    assertFalse(untouched.isStale());
    assertEquals(100, untouched.frameId().value());
  }

  @Test
  void frames_are_refetched_after_a_resume_and_the_new_ones_are_fresh() {
    final FakeVm fake = ModelFixtures.vm(c -> null);
    final VmMirror vm = mirror(fake);
    final ThreadMirror thread = vm.thread(new ThreadId(1));
    final List<FrameMirror> before = thread.frames();

    vm.session().send(new VmCommands.Resume());
    final List<FrameMirror> after = thread.frames();

    assertNotSame(before, after);
    assertFalse(after.get(0).isStale());
    assertTrue(before.get(0).isStale());
    assertEquals(2, ModelFixtures.countOf(fake, ModelFixtures.THREAD_SET, 6));
  }

  @Test
  void non_resuming_commands_do_not_invalidate_frames() {
    final VmMirror vm = mirror(ModelFixtures.vm(c -> null));
    final FrameMirror frame = vm.thread(new ThreadId(1)).frames().get(0);

    vm.thread(new ThreadId(1)).name();
    vm.threads();

    assertFalse(frame.isStale());
  }

  @Test
  void frames_of_a_running_thread_surface_the_vm_error() {
    final VmMirror vm =
        mirror(
            ModelFixtures.vm(
                c ->
                    c.commandSet() == ModelFixtures.THREAD_SET && c.command() == 6
                        ? List.of(FakeVm.reply(c.id(), 13, new byte[0]))
                        : null));

    final MimirCommandException e =
        assertThrows(MimirCommandException.class, () -> vm.thread(new ThreadId(1)).frames());

    assertEquals(13, e.errorCode());
  }
}
