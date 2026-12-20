package dev.ghiloufi.mimir.protocol.event;

import dev.ghiloufi.mimir.core.MimirProtocolException;

public enum SuspendPolicy {
  NONE(0),
  EVENT_THREAD(1),
  ALL(2);

  private final int code;

  SuspendPolicy(final int code) {
    this.code = code;
  }

  public int code() {
    return code;
  }

  public static SuspendPolicy fromCode(final int code) {
    for (final SuspendPolicy policy : values()) {
      if (policy.code == code) {
        return policy;
      }
    }
    throw new MimirProtocolException("unknown suspend policy " + code);
  }
}
