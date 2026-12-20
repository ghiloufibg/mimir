package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.config.MimirConfig;
import dev.ghiloufi.mimir.session.Session;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.time.Duration;

/** Opens a session to an already running JVM using the timeouts from the configuration. */
final class Connection {

  private Connection() {}

  static Session attach(final Target target, final MimirConfig config) {
    final Duration connectTimeout =
        Duration.ofSeconds(config.getInt("connect.timeout.seconds", 10));
    final Duration requestTimeout =
        Duration.ofSeconds(
            config.getInt("request.timeout.seconds", (int) Session.DEFAULT_TIMEOUT.toSeconds()));
    final int maxFrame = config.getInt("max.frame.bytes", SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    final SocketTransport transport =
        SocketTransport.connect(target.host(), target.port(), connectTimeout, maxFrame);
    return Session.start(transport, requestTimeout);
  }
}
