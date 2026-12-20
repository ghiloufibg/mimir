package dev.ghiloufi.mimir.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import org.junit.jupiter.api.Test;

class MimirExceptionTest {

  @Test
  void command_exception_carries_jdwp_error_code() {
    final MimirCommandException e = new MimirCommandException(20, "invalid object");

    assertEquals(20, e.errorCode());
    assertEquals("invalid object", e.getMessage());
  }

  @Test
  void every_exception_is_unchecked_and_shares_one_parent() {
    final Throwable cause = new IllegalStateException("boom");
    final List<MimirException> all =
        List.of(
            new MimirConnectionException("c", cause),
            new MimirProtocolException("p", cause),
            new MimirStaleHandleException("s", cause),
            new MimirEvaluationException("e", cause),
            new MimirTimeoutException("t", cause),
            new MimirConfigException("f", cause));

    for (final MimirException e : all) {
      assertInstanceOf(RuntimeException.class, e);
      assertSame(cause, e.getCause());
    }
  }
}
