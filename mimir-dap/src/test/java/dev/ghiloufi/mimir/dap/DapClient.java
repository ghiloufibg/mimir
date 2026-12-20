package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.dap.Json.Obj;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** A scripted DAP client plus the server under test, joined by a real loopback socket. */
final class DapClient implements AutoCloseable {

  private static final Duration WAIT = Duration.ofSeconds(30);

  private final Socket clientSide;
  private final Thread serverThread;
  private final DapChannel channel;
  private final LinkedBlockingQueue<Obj> inbox = new LinkedBlockingQueue<>();
  private final List<Obj> backlog = new ArrayList<>();
  private final List<Obj> everything = new ArrayList<>();
  private int sequence = 1;

  DapClient() {
    try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      clientSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
      final Socket serverSide = listener.accept();
      final DapServer server =
          new DapServer(serverSide.getInputStream(), serverSide.getOutputStream());
      serverThread = Thread.ofVirtual().name("dap-server-under-test").start(server::run);
      channel = new DapChannel(clientSide.getInputStream(), clientSide.getOutputStream());
    } catch (final IOException e) {
      throw new IllegalStateException(e);
    }
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                Optional<Obj> next;
                while ((next = channel.read()).isPresent()) {
                  inbox.add(next.get());
                }
              } catch (final RuntimeException ignored) {
                // the socket closes when the test ends
              }
            });
  }

  /** Sends a request and returns its response, keeping any events that arrive meanwhile. */
  Obj request(final String command, final Obj arguments) {
    final int id = sequence++;
    channel.write(
        Json.object()
            .with("seq", (long) id)
            .with("type", "request")
            .with("command", command)
            .with("arguments", arguments));
    return await(
        message ->
            "response".equals(message.string("type")) && message.integer("request_seq", -1) == id);
  }

  Obj ok(final String command, final Obj arguments) {
    final Obj response = request(command, arguments);
    if (!response.bool("success", false)) {
      throw new AssertionError(command + " failed: " + response.string("message"));
    }
    return response.object("body");
  }

  Obj event(final String name) {
    return await(
        message -> "event".equals(message.string("type")) && name.equals(message.string("event")));
  }

  Obj event(final String name, final Predicate<Obj> bodyMatches) {
    return await(
        message ->
            "event".equals(message.string("type"))
                && name.equals(message.string("event"))
                && bodyMatches.test(message.object("body")));
  }

  /** Every message seen so far, in arrival order, for assertions about what was sent. */
  synchronized List<Obj> seen() {
    return List.copyOf(everything);
  }

  boolean sawOutputContaining(final String text) {
    return seen().stream()
        .filter(message -> "output".equals(message.string("event")))
        .anyMatch(message -> message.object("body").string("output", "").contains(text));
  }

  private synchronized Obj await(final Predicate<Obj> matches) {
    final long deadline = System.nanoTime() + WAIT.toNanos();
    while (true) {
      for (int i = 0; i < backlog.size(); i++) {
        if (matches.test(backlog.get(i))) {
          return backlog.remove(i);
        }
      }
      final long left = deadline - System.nanoTime();
      if (left <= 0) {
        throw new AssertionError("no matching DAP message within " + WAIT + ", saw " + everything);
      }
      try {
        final Obj next = inbox.poll(Math.min(left, 100_000_000L), TimeUnit.NANOSECONDS);
        if (next != null) {
          backlog.add(next);
          everything.add(next);
        }
      } catch (final InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError("interrupted", e);
      }
    }
  }

  @Override
  public void close() {
    try {
      clientSide.close();
    } catch (final IOException ignored) {
      // already closed
    }
    try {
      serverThread.join(10_000);
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    if (serverThread.isAlive()) {
      throw new AssertionError("the server did not stop after the client went away");
    }
  }
}
