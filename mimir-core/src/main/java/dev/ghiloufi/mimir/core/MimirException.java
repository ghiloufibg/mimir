package dev.ghiloufi.mimir.core;

public abstract sealed class MimirException extends RuntimeException
    permits MimirConnectionException,
        MimirProtocolException,
        MimirCommandException,
        MimirStaleHandleException,
        MimirEvaluationException,
        MimirTimeoutException,
        MimirConfigException,
        MimirUsageException {

  protected MimirException(final String message) {
    super(message);
  }

  protected MimirException(final String message, final Throwable cause) {
    super(message, cause);
  }
}
