package dev.ghiloufi.mimir.model;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * Runs independent reads in parallel on virtual threads under one shared deadline. The first
 * failure or the deadline cancels everything still running. A stand-in for StructuredTaskScope,
 * which is still a preview API.
 */
public final class FanOut {

  private FanOut() {}

  /** Results keep the order of the input. */
  public static <T, R> List<R> map(
      final Collection<T> items, final Function<T, R> task, final Duration deadline) {
    final long end = System.nanoTime() + deadline.toNanos();
    final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    final List<Future<R>> futures = new ArrayList<>(items.size());
    try {
      for (final T item : items) {
        futures.add(executor.submit(() -> task.apply(item)));
      }
      final List<R> results = new ArrayList<>(futures.size());
      for (final Future<R> future : futures) {
        results.add(future.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS));
      }
      return List.copyOf(results);
    } catch (final TimeoutException e) {
      throw new MimirTimeoutException(
          "parallel read exceeded its " + deadline.toMillis() + " ms deadline", e);
    } catch (final ExecutionException e) {
      if (e.getCause() instanceof MimirException mimir) {
        throw mimir;
      }
      throw new MimirConnectionException("parallel read failed: " + e.getCause(), e.getCause());
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MimirConnectionException("interrupted during parallel read", e);
    } finally {
      futures.forEach(future -> future.cancel(true));
      executor.shutdownNow();
    }
  }
}
