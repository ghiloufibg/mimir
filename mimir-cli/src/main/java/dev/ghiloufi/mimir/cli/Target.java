package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirUsageException;

/** A JVM to attach to, written as host:port or just port (loopback). */
public record Target(String host, int port) {

  private static final String DEFAULT_HOST = "127.0.0.1";

  public static Target parse(final String text) {
    final int colon = text.lastIndexOf(':');
    final String host = colon < 0 ? DEFAULT_HOST : text.substring(0, colon);
    final String portText = colon < 0 ? text : text.substring(colon + 1);
    if (host.isEmpty()) {
      throw new MimirUsageException("empty host in target '" + text + "'");
    }
    final int port;
    try {
      port = Integer.parseInt(portText);
    } catch (final NumberFormatException e) {
      throw new MimirUsageException("invalid port '" + portText + "' in target '" + text + "'", e);
    }
    if (port < 1 || port > 65535) {
      throw new MimirUsageException("port " + port + " is outside 1-65535");
    }
    return new Target(host, port);
  }
}
