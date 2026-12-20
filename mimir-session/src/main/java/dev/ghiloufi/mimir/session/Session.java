package dev.ghiloufi.mimir.session;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.MimirTimeoutException;
import dev.ghiloufi.mimir.protocol.CommandPacket;
import dev.ghiloufi.mimir.protocol.Packet;
import dev.ghiloufi.mimir.protocol.PacketCodec;
import dev.ghiloufi.mimir.protocol.PacketFormatter;
import dev.ghiloufi.mimir.protocol.ReplyPacket;
import dev.ghiloufi.mimir.protocol.command.Command;
import dev.ghiloufi.mimir.protocol.command.Commands;
import dev.ghiloufi.mimir.protocol.command.VmCommands.Dispose;
import dev.ghiloufi.mimir.protocol.event.Event.VmDeath;
import dev.ghiloufi.mimir.protocol.event.EventBatch;
import dev.ghiloufi.mimir.protocol.event.EventCodec;
import dev.ghiloufi.mimir.transport.JdwpTransport;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * One reader virtual thread demultiplexes the socket: replies complete the future registered under
 * their packet id, VM-initiated events go to the {@link EventQueue}. Callers block on their own
 * virtual threads.
 */
public final class Session implements AutoCloseable {

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  private static final System.Logger LOG = System.getLogger("mimir.session");
  private static final System.Logger WIRE = System.getLogger("mimir.wire");

  private final JdwpTransport transport;
  private final VmInfo info;
  private final Duration requestTimeout;
  private final ConcurrentHashMap<Integer, CompletableFuture<ReplyPacket>> pending =
      new ConcurrentHashMap<>();
  private final AtomicInteger nextId;
  private final EventQueue events = new EventQueue();
  private final List<Consumer<Command<?>>> resumeListeners = new CopyOnWriteArrayList<>();
  private final AtomicBoolean disconnecting = new AtomicBoolean();
  private volatile boolean connected = true;
  private volatile String disconnectReason = "";

  private Session(
      final JdwpTransport transport,
      final VmInfo info,
      final Duration requestTimeout,
      final int firstRequestId) {
    this.transport = transport;
    this.info = info;
    this.requestTimeout = requestTimeout;
    this.nextId = new AtomicInteger(firstRequestId);
  }

  /** Runs the startup sequence synchronously, then hands the transport to the reader thread. */
  public static Session start(final JdwpTransport transport, final Duration requestTimeout) {
    final StartupSequence.Result startup;
    try {
      startup = StartupSequence.run(transport);
    } catch (final RuntimeException e) {
      transport.close();
      throw e;
    }
    final Session session =
        new Session(transport, startup.info(), requestTimeout, startup.channel().nextRequestId());
    startup.channel().takeEvents().forEach(session::handleEvent);
    Thread.ofVirtual().name("mimir-reader").start(session::readLoop);
    return session;
  }

  public VmInfo info() {
    return info;
  }

  public EventQueue events() {
    return events;
  }

  public boolean isConnected() {
    return connected;
  }

  public String disconnectReason() {
    return disconnectReason;
  }

  /**
   * Called synchronously before a resuming command is written, so caches are invalidated before the
   * target can run.
   */
  public void addResumeListener(final Consumer<Command<?>> listener) {
    resumeListeners.add(listener);
  }

  public <R> R send(final Command<R> command) {
    return send(command, requestTimeout);
  }

  public <R> R send(final Command<R> command, final Duration timeout) {
    if (!connected) {
      throw notConnected();
    }
    final int id = nextId.getAndIncrement();
    final CompletableFuture<ReplyPacket> future = new CompletableFuture<>();
    // Registered before writing: a fast reply could otherwise reach the reader first and be
    // dropped.
    pending.put(id, future);
    try {
      // disconnect() clears the flag before failing pending futures, so a future registered after
      // that point is caught here instead of waiting for the timeout.
      if (!connected) {
        throw notConnected();
      }
      if (command.resumesExecution()) {
        resumeListeners.forEach(listener -> listener.accept(command));
      }
      final CommandPacket request = Commands.toPacket(id, command, info.idSizes());
      WIRE.log(System.Logger.Level.TRACE, () -> ">> " + PacketFormatter.format(request));
      write(request);
      final ReplyPacket reply = future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
      return Commands.decodeReply(command, reply, info.idSizes());
    } catch (final TimeoutException e) {
      throw new MimirTimeoutException(
          "%s timed out after %d ms; the target may still be running it"
              .formatted(command.getClass().getSimpleName(), timeout.toMillis()),
          e);
    } catch (final ExecutionException e) {
      if (e.getCause() instanceof MimirException mimir) {
        throw mimir;
      }
      throw new MimirConnectionException("request failed: " + e.getCause(), e.getCause());
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MimirConnectionException(
          "interrupted while waiting for " + command.getClass().getSimpleName(), e);
    } finally {
      pending.remove(id);
    }
  }

  /** Tells the VM to drop this debugger, which lets a suspended target run on, then closes. */
  public void detach() {
    try {
      if (connected) {
        send(new Dispose());
      }
    } finally {
      close();
    }
  }

  @Override
  public void close() {
    disconnect("session closed", null);
  }

  private void write(final CommandPacket request) {
    try {
      transport.writeFrame(PacketCodec.encode(request));
    } catch (final MimirConnectionException e) {
      disconnect(e.getMessage(), e);
      throw e;
    }
  }

  private void readLoop() {
    try {
      while (connected) {
        dispatch(PacketCodec.decode(transport.readFrame()));
      }
    } catch (final MimirConnectionException e) {
      disconnect(e.getMessage(), e);
    } catch (final RuntimeException e) {
      disconnect("reader failed: " + e, e);
    }
  }

  private void dispatch(final Packet packet) {
    WIRE.log(System.Logger.Level.TRACE, () -> "<< " + PacketFormatter.format(packet));
    switch (packet) {
      case ReplyPacket reply -> {
        final CompletableFuture<ReplyPacket> waiting = pending.remove(reply.id());
        if (waiting == null) {
          LOG.log(
              System.Logger.Level.DEBUG,
              "dropping reply {0}: no request is waiting (late after a timeout, or unknown)",
              reply.id());
        } else {
          waiting.complete(reply);
        }
      }
      case CommandPacket command -> handleEvent(command);
    }
  }

  // A packet that fails to decode is skipped, not fatal: framing is intact so the stream stays in
  // sync.
  private void handleEvent(final CommandPacket packet) {
    final EventBatch batch;
    try {
      batch = EventCodec.decode(packet, info.idSizes());
    } catch (final MimirProtocolException e) {
      LOG.log(
          System.Logger.Level.WARNING,
          "skipping undecodable event packet {0}: {1}. If it suspended the VM, resume it manually.",
          packet.id(),
          e.getMessage());
      return;
    }
    events.offer(batch);
    if (batch.events().stream().anyMatch(VmDeath.class::isInstance)) {
      disconnect("target VM terminated", null);
    }
  }

  private void disconnect(final String reason, final Throwable cause) {
    if (!disconnecting.compareAndSet(false, true)) {
      return;
    }
    disconnectReason = reason;
    connected = false;
    final MimirConnectionException failure = new MimirConnectionException(reason, cause);
    pending.values().forEach(future -> future.completeExceptionally(failure));
    pending.clear();
    events.close();
    transport.close();
    LOG.log(System.Logger.Level.DEBUG, "session disconnected: {0}", reason);
  }

  private MimirConnectionException notConnected() {
    return new MimirConnectionException("not connected: " + disconnectReason);
  }
}
