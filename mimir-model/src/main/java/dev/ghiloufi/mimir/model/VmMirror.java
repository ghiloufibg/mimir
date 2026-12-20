package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.command.Command;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands.ClassInfo;
import dev.ghiloufi.mimir.session.Session;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Root of the client-side view of the target. It owns the one place where cached knowledge about
 * suspended threads is invalidated: the resume hook of the session.
 */
public final class VmMirror {

  private final Session session;
  private final ConcurrentHashMap<ThreadId, ThreadMirror> threads = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<ThreadId, AtomicLong> threadEpochs = new ConcurrentHashMap<>();
  private final AtomicLong vmEpoch = new AtomicLong();

  public VmMirror(final Session session) {
    this.session = session;
    // runs before the resume command is written, so nothing can use a frame the target is about to
    // invalidate
    session.addResumeListener(this::onResume);
  }

  public Session session() {
    return session;
  }

  public List<ThreadMirror> threads() {
    return session.send(new VmCommands.AllThreads()).stream().map(this::thread).toList();
  }

  public ThreadMirror thread(final ThreadId id) {
    return threads.computeIfAbsent(id, key -> new ThreadMirror(this, key));
  }

  public List<ClassInfo> classes() {
    return session.send(new VmCommands.AllClassesWithGeneric());
  }

  /** Changes whenever the thread may have run since it was last observed suspended. */
  long epochOf(final ThreadId thread) {
    final AtomicLong own = threadEpochs.get(thread);
    return vmEpoch.get() + (own == null ? 0 : own.get());
  }

  private void onResume(final Command<?> command) {
    switch (command) {
      case ThreadCommands.Resume resume ->
          threadEpochs.computeIfAbsent(resume.thread(), key -> new AtomicLong()).incrementAndGet();
      default -> vmEpoch.incrementAndGet();
    }
  }
}
