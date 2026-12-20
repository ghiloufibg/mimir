package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.protocol.event.EventBatch;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Unbounded on purpose: the reader thread must never block on a slow consumer. A stuck consumer
 * grows memory, which is acceptable for an interactive debugger.
 */
public final class EventQueue {

  public sealed interface Polled permits Polled.Batch, Polled.Timeout, Polled.Closed {
    record Batch(EventBatch batch) implements Polled {}

    record Timeout() implements Polled {}

    /** The session ended. Every later poll reports this too. */
    record Closed() implements Polled {}
  }

  private static final Object CLOSED = new Object();

  private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();

  void offer(final EventBatch batch) {
    queue.add(batch);
  }

  void close() {
    queue.add(CLOSED);
  }

  public Polled poll(final Duration timeout) {
    try {
      final Object next = queue.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
      if (next == null) {
        return new Polled.Timeout();
      }
      if (next == CLOSED) {
        queue.add(CLOSED);
        return new Polled.Closed();
      }
      return new Polled.Batch((EventBatch) next);
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      return new Polled.Timeout();
    }
  }
}
