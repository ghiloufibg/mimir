package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.dap.DapServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

/**
 * Runs the Debug Adapter Protocol server. Over standard input and output by default, which is how
 * editors start a debug adapter, or on a loopback port for a client that connects by itself.
 */
final class DapCommand {

  private DapCommand() {}

  static void run(
      final List<String> arguments,
      final InputStream stdin,
      final OutputStream stdout,
      final PrintStream err) {
    if (arguments.isEmpty()) {
      new DapServer(stdin, stdout).run();
      return;
    }
    if (arguments.size() != 2 || !arguments.get(0).equals("--port")) {
      throw new MimirUsageException("usage: mimir dap [--port <number>]");
    }
    serveOnPort(parsePort(arguments.get(1)), err);
  }

  private static void serveOnPort(final int port, final PrintStream err) {
    try (ServerSocket listener = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
      // Printed to stderr: on stdout it would be mistaken for protocol data by a wrapping tool.
      err.println("mimir: debug adapter listening on 127.0.0.1:" + listener.getLocalPort());
      try (Socket client = listener.accept()) {
        new DapServer(client.getInputStream(), client.getOutputStream()).run();
      }
    } catch (final IOException e) {
      throw new MimirConnectionException(
          "cannot serve the debug adapter on port " + port + ": " + e.getMessage(), e);
    }
  }

  private static int parsePort(final String text) {
    try {
      final int port = Integer.parseInt(text);
      if (port < 0 || port > 65535) {
        throw new MimirUsageException("port " + port + " is outside 0-65535");
      }
      return port;
    } catch (final NumberFormatException e) {
      throw new MimirUsageException("invalid port '" + text + "'", e);
    }
  }
}
