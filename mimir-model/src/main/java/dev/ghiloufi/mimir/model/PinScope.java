package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import dev.ghiloufi.mimir.session.Session;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Keeps objects alive in the target while the user inspects them. Every pin is released on close,
 * otherwise the debugger would leak memory in the debuggee.
 */
public final class PinScope implements AutoCloseable {

  public static final int DEFAULT_MAX_PINS = 256;

  private static final System.Logger LOG = System.getLogger("mimir.model");

  private final Session session;
  private final int maxPins;
  private final Set<ObjectId> pinned = new LinkedHashSet<>();

  public PinScope(final Session session) {
    this(session, DEFAULT_MAX_PINS);
  }

  public PinScope(final Session session, final int maxPins) {
    this.session = session;
    this.maxPins = maxPins;
  }

  /** Pinning the same object twice, or null, is a no-op. Beyond the cap it refuses to pin more. */
  public boolean pin(final ObjectId object) {
    if (object.isNull() || pinned.contains(object)) {
      return true;
    }
    if (pinned.size() >= maxPins) {
      return false;
    }
    session.send(new ObjectCommands.DisableCollection(object));
    pinned.add(object);
    return true;
  }

  public int size() {
    return pinned.size();
  }

  @Override
  public void close() {
    for (final ObjectId object : pinned) {
      try {
        session.send(new ObjectCommands.EnableCollection(object));
      } catch (final MimirConnectionException e) {
        // the VM is gone, so there is nothing left to release
        break;
      } catch (final MimirException e) {
        LOG.log(System.Logger.Level.DEBUG, "could not release {0}: {1}", object, e.getMessage());
      }
    }
    pinned.clear();
  }
}
