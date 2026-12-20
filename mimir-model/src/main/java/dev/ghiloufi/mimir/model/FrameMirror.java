package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.MimirStaleHandleException;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.FrameInfo;

/**
 * A stack frame, valid only while its thread stays suspended. Staleness is detected on the client
 * from the thread epoch, so a stale handle fails without a round trip and without ever reaching the
 * VM with a dead frame ID.
 */
public final class FrameMirror {

  private final ThreadMirror thread;
  private final FrameInfo info;
  private final long epoch;

  FrameMirror(
      final VmMirror vm, final ThreadMirror thread, final FrameInfo info, final long epoch) {
    this.thread = thread;
    this.info = info;
    this.epoch = epoch;
  }

  public ThreadMirror thread() {
    return thread;
  }

  public boolean isStale() {
    return thread.currentEpoch() != epoch;
  }

  public Location location() {
    requireFresh();
    return info.location();
  }

  public FrameId frameId() {
    requireFresh();
    return info.frameId();
  }

  private void requireFresh() {
    if (isStale()) {
      throw new MimirStaleHandleException(
          "frame is stale: thread " + thread.id().value() + " has resumed since it was read");
    }
  }
}
