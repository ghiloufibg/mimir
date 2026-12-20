package dev.ghiloufi.mimir.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FanOutTest {

  private static final Duration LONG = Duration.ofSeconds(5);

  @Test
  void results_keep_the_input_order_even_when_tasks_finish_out_of_order() {
    final List<Integer> result =
        FanOut.map(
            List.of(3, 2, 1),
            n -> {
              try {
                Thread.sleep(n * 30L);
              } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return n * 10;
            },
            LONG);

    assertEquals(List.of(30, 20, 10), result);
  }

  @Test
  void empty_input_gives_an_empty_result() {
    assertTrue(FanOut.map(List.<Integer>of(), n -> n, LONG).isEmpty());
  }

  @Test
  void tasks_really_run_in_parallel() {
    final CountDownLatch allStarted = new CountDownLatch(20);

    final List<Integer> result =
        FanOut.map(
            java.util.stream.IntStream.range(0, 20).boxed().toList(),
            n -> {
              allStarted.countDown();
              try {
                if (!allStarted.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                  throw new IllegalStateException("tasks ran one after another");
                }
              } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              return n;
            },
            LONG);

    assertEquals(20, result.size());
  }

  @Test
  void deadline_cancels_slow_tasks_and_reports_a_timeout() {
    final AtomicInteger interrupted = new AtomicInteger();

    final MimirTimeoutException e =
        assertThrows(
            MimirTimeoutException.class,
            () ->
                FanOut.map(
                    List.of(1, 2, 3),
                    n -> {
                      try {
                        Thread.sleep(10_000);
                      } catch (final InterruptedException ex) {
                        interrupted.incrementAndGet();
                        Thread.currentThread().interrupt();
                      }
                      return n;
                    },
                    Duration.ofMillis(150)));

    assertTrue(e.getMessage().contains("150 ms"), e.getMessage());
    final long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    while (interrupted.get() < 3 && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
    assertEquals(3, interrupted.get());
  }

  @Test
  void first_failure_propagates_with_its_original_type() {
    final MimirCommandException e =
        assertThrows(
            MimirCommandException.class,
            () ->
                FanOut.map(
                    List.of(1, 2),
                    n -> {
                      if (n == 2) {
                        throw new MimirCommandException(13, "not suspended");
                      }
                      return n;
                    },
                    LONG));

    assertEquals(13, e.errorCode());
  }

  @Test
  void unexpected_exception_is_wrapped_as_a_connection_error() {
    assertThrows(
        MimirConnectionException.class,
        () ->
            FanOut.map(
                List.of(1),
                n -> {
                  throw new IllegalStateException("bug");
                },
                LONG));
  }
}
