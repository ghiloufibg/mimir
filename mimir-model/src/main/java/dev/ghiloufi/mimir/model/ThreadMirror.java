package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.FrameInfo;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.ThreadStatus;
import java.util.List;

public final class ThreadMirror {

  private final VmMirror vm;
  private final ThreadId id;
  private volatile String name;
  private volatile CachedFrames cachedFrames;

  private record CachedFrames(long epoch, List<FrameMirror> frames) {}

  ThreadMirror(final VmMirror vm, final ThreadId id) {
    this.vm = vm;
    this.id = id;
  }

  public ThreadId id() {
    return id;
  }

  /** Thread names are cached; a renamed thread keeps showing its first name. */
  public String name() {
    String known = name;
    if (known == null) {
      known = vm.session().send(new ThreadCommands.Name(id));
      name = known;
    }
    return known;
  }

  public ThreadStatus status() {
    return vm.session().send(new ThreadCommands.Status(id));
  }

  public boolean isVirtual() {
    return vm.session().send(new ThreadCommands.IsVirtual(id));
  }

  public int frameCount() {
    return vm.session().send(new ThreadCommands.FrameCount(id));
  }

  /**
   * All frames of a suspended thread, newest first. The result is reused until the thread resumes.
   * Fails with a command exception if the thread is not suspended.
   */
  public List<FrameMirror> frames() {
    final long epoch = vm.epochOf(id);
    final CachedFrames cached = cachedFrames;
    if (cached != null && cached.epoch() == epoch) {
      return cached.frames();
    }
    final List<FrameInfo> infos = vm.session().send(new ThreadCommands.Frames(id, 0, -1));
    final List<FrameMirror> frames =
        infos.stream().map(info -> new FrameMirror(vm, this, info, epoch)).toList();
    cachedFrames = new CachedFrames(epoch, frames);
    return frames;
  }

  /** A window of the stack, so a deep recursion is never read whole. Not cached. */
  public List<FrameMirror> frames(final int start, final int length) {
    final long epoch = vm.epochOf(id);
    return vm.session().send(new ThreadCommands.Frames(id, start, length)).stream()
        .map(info -> new FrameMirror(vm, this, info, epoch))
        .toList();
  }

  long currentEpoch() {
    return vm.epochOf(id);
  }
}
