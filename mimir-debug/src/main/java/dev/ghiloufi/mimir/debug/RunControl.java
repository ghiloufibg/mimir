package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.session.Session;

/** The only place that resumes the target, so the session resume hook cannot be bypassed. */
public final class RunControl {

  private final Session session;

  public RunControl(final Session session) {
    this.session = session;
  }

  public void resumeAll() {
    session.send(new VmCommands.Resume());
  }

  public void resumeThread(final ThreadId thread) {
    session.send(new ThreadCommands.Resume(thread));
  }
}
