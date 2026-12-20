package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * DAP names threads, frames and variable containers with small integers. Thread numbers last for
 * the whole session. Frame and variable numbers describe one stop, so they are forgotten when the
 * program runs again, which is also when the debugger itself would consider them stale.
 */
final class DapHandles {

  record FrameRef(ThreadId thread, int index) {}

  sealed interface Container permits Container.Locals, Container.Fields {
    /** The local variables of one frame. */
    record Locals(FrameRef frame) implements Container {}

    /** The instance fields of an object, or the elements of an array. */
    record Fields(ObjectId object, boolean array) implements Container {}
  }

  private final Map<ThreadId, Integer> threadNumbers = new HashMap<>();
  private final Map<Integer, ThreadId> threadsByNumber = new HashMap<>();
  private final Map<Integer, FrameRef> frames = new HashMap<>();
  private final Map<Integer, Container> containers = new HashMap<>();
  private int nextThread = 1;
  private int nextFrame = 1;
  private int nextContainer = 1;

  synchronized int thread(final ThreadId id) {
    return threadNumbers.computeIfAbsent(
        id,
        key -> {
          final int number = nextThread++;
          threadsByNumber.put(number, key);
          return number;
        });
  }

  synchronized Optional<ThreadId> thread(final int number) {
    return Optional.ofNullable(threadsByNumber.get(number));
  }

  synchronized int frame(final FrameRef frame) {
    final int number = nextFrame++;
    frames.put(number, frame);
    return number;
  }

  synchronized Optional<FrameRef> frame(final int number) {
    return Optional.ofNullable(frames.get(number));
  }

  synchronized int container(final Container container) {
    final int number = nextContainer++;
    containers.put(number, container);
    return number;
  }

  synchronized Optional<Container> container(final int number) {
    return Optional.ofNullable(containers.get(number));
  }

  synchronized void forgetStop() {
    frames.clear();
    containers.clear();
  }
}
