package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.core.MimirEvaluationException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.dap.DapHandles.Container;
import dev.ghiloufi.mimir.dap.DapHandles.FrameRef;
import dev.ghiloufi.mimir.dap.Json.Obj;
import dev.ghiloufi.mimir.debug.BreakpointHooks;
import dev.ghiloufi.mimir.debug.Breakpoints;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.DebuggerEvent;
import dev.ghiloufi.mimir.debug.Inspector;
import dev.ghiloufi.mimir.debug.Inspector.Variable;
import dev.ghiloufi.mimir.debug.LocationDescriber.Described;
import dev.ghiloufi.mimir.debug.SourceFinder;
import dev.ghiloufi.mimir.debug.ValueRenderer;
import dev.ghiloufi.mimir.eval.Evaluator;
import dev.ghiloufi.mimir.model.FanOut;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.model.ThreadMirror;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayRegion;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.session.LaunchSpec;
import dev.ghiloufi.mimir.session.Launcher;
import dev.ghiloufi.mimir.session.Session;
import dev.ghiloufi.mimir.transport.SocketTransport;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A Debug Adapter Protocol server: lets VS Code and other DAP clients use Mimir as their debugger.
 * Requests are handled one at a time on the calling thread, debugger events are pushed from a
 * second thread.
 */
public final class DapServer {

  private static final int MAX_FRAMES = 100;
  private static final int MAX_ELEMENTS = 100;
  private static final Duration FAN_OUT_DEADLINE = Duration.ofSeconds(10);

  private final DapChannel channel;
  private final DapHandles handles = new DapHandles();
  private final AtomicInteger sequence = new AtomicInteger(1);
  private final Map<String, List<Integer>> sourceBreakpoints = new HashMap<>();
  private final List<Runnable> afterResponse = new ArrayList<>();
  private final List<LineSink> sinks = new ArrayList<>();
  private Optional<Integer> exceptionBreakpoint = Optional.empty();
  private SourceFinder sources = SourceFinder.fromPath(SourceFinder.DEFAULT_PATH);
  private Debugger debugger;
  private Launcher.Launched launched;
  private Evaluator evaluator;
  private ValueRenderer renderer;
  private volatile ThreadId lastStopped;
  private volatile boolean finished;
  private boolean configured;

  public DapServer(final InputStream in, final OutputStream out) {
    this.channel = new DapChannel(in, out);
  }

  /** Serves one client until it disconnects or the stream ends. */
  public void run() {
    try {
      while (!finished) {
        final Optional<Obj> message = channel.read();
        if (message.isEmpty()) {
          break;
        }
        handle(message.get());
      }
    } finally {
      shutDown(launched != null);
    }
  }

  // ---- dispatch -----------------------------------------------------------------------------

  private void handle(final Obj request) {
    final String command = request.string("command", "");
    final int requestSeq = request.integer("seq", 0);
    if (!"request".equals(request.string("type"))) {
      respondError(requestSeq, command, "expected a request message");
      return;
    }
    try {
      final Obj body = dispatch(command, request.object("arguments"));
      respond(requestSeq, command, body);
    } catch (final MimirException e) {
      respondError(requestSeq, command, e.getMessage());
    } catch (final RuntimeException e) {
      respondError(requestSeq, command, "internal error: " + e);
    }
    final List<Runnable> actions = List.copyOf(afterResponse);
    afterResponse.clear();
    actions.forEach(Runnable::run);
  }

  private Obj dispatch(final String command, final Obj args) {
    return switch (command) {
      case "initialize" -> capabilities();
      case "launch" -> launch(args);
      case "attach" -> attach(args);
      case "setBreakpoints" -> setBreakpoints(args);
      case "setExceptionBreakpoints" -> setExceptionBreakpoints(args);
      case "configurationDone" -> configurationDone();
      case "threads" -> threads();
      case "stackTrace" -> stackTrace(args);
      case "scopes" -> scopes(args);
      case "variables" -> variables(args);
      case "evaluate" -> evaluate(args);
      case "setVariable" -> setVariable(args);
      case "continue" -> resume();
      case "next" -> step(args, StepDepth.OVER);
      case "stepIn" -> step(args, StepDepth.INTO);
      case "stepOut" -> step(args, StepDepth.OUT);
      case "disconnect", "terminate" -> disconnect(args);
      case "pause" ->
          throw new MimirUsageException(
              "pause is not supported: the program stops only at breakpoints and steps");
      default -> throw new MimirUsageException("unsupported request '" + command + "'");
    };
  }

  private static Obj capabilities() {
    return Json.object()
        .with("supportsConfigurationDoneRequest", true)
        .with("supportsConditionalBreakpoints", true)
        .with("supportsLogPoints", true)
        .with("supportsSetVariable", true)
        .with("supportsTerminateRequest", true)
        .with(
            "exceptionBreakpointFilters",
            List.of(
                Json.object()
                    .with("filter", "caught")
                    .with("label", "Caught exceptions")
                    .with("default", false),
                Json.object()
                    .with("filter", "uncaught")
                    .with("label", "Uncaught exceptions")
                    .with("default", true)));
  }

  // ---- session start and end ----------------------------------------------------------------

  private Obj launch(final Obj args) {
    requireNoSession();
    final String mainClass = args.string("mainClass");
    if (mainClass == null || mainClass.isBlank()) {
      throw new MimirUsageException("launch needs a mainClass");
    }
    useSourcePath(args);
    final LaunchSpec spec =
        new LaunchSpec(
            LaunchSpec.currentJava(),
            strings(args.list("vmArgs")),
            args.string("classpath", args.string("cp", ".")),
            mainClass,
            strings(args.list("args")),
            Duration.ofSeconds(20));
    final LineSink stdout = sink("stdout");
    final LineSink stderr = sink("stderr");
    launched =
        Launcher.launch(
            spec,
            new PrintStream(stdout, true, StandardCharsets.UTF_8),
            new PrintStream(stderr, true, StandardCharsets.UTF_8),
            Session.DEFAULT_TIMEOUT,
            SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    startDebugging(launched.session());
    return null;
  }

  private Obj attach(final Obj args) {
    requireNoSession();
    useSourcePath(args);
    final int port = args.integer("port", -1);
    if (port < 1 || port > 65535) {
      throw new MimirUsageException("attach needs a port between 1 and 65535");
    }
    final SocketTransport transport =
        SocketTransport.connect(
            args.string("host", "127.0.0.1"),
            port,
            Duration.ofSeconds(10),
            SocketTransport.DEFAULT_MAX_FRAME_BYTES);
    startDebugging(Session.start(transport, Session.DEFAULT_TIMEOUT));
    return null;
  }

  private void startDebugging(final Session session) {
    debugger = new Debugger(session);
    evaluator = new Evaluator(debugger, Evaluator.Options.defaults());
    renderer = new ValueRenderer(debugger.inspector(), new ValueRenderer.Options(0, 10, 20, 200));
    debugger.setHooks(new Hooks());
    Thread.ofVirtual().name("mimir-dap-events").start(this::pump);
    // Breakpoints may only be sent once the client has been told the adapter is ready for them.
    afterResponse.add(() -> event("initialized", null));
  }

  private void requireNoSession() {
    if (debugger != null) {
      throw new MimirUsageException("a debug session is already running");
    }
  }

  private Obj disconnect(final Obj args) {
    shutDown(args.bool("terminateDebuggee", launched != null));
    finished = true;
    return null;
  }

  private void shutDown(final boolean terminate) {
    final Debugger current = debugger;
    if (current == null) {
      return;
    }
    debugger = null;
    try {
      if (launched != null) {
        if (terminate) {
          launched.close();
        } else {
          current.session().detach();
        }
      } else if (terminate) {
        current.session().send(new VmCommands.Exit(0));
        current.close();
      } else {
        current.session().detach();
      }
    } catch (final MimirException e) {
      // the target may already be gone, which is what was asked for anyway
      current.close();
    }
    sinks.forEach(LineSink::flushPending);
  }

  // ---- breakpoints --------------------------------------------------------------------------

  private Obj setBreakpoints(final Obj args) {
    final Debugger active = requireDebugger();
    final Path file = Path.of(requirePath(args.object("source"))).toAbsolutePath().normalize();
    final String className = SourceClassNames.of(file);
    final String key = file.toString();
    for (final int id : sourceBreakpoints.getOrDefault(key, List.of())) {
      active.breakpoints().delete(id);
    }
    final List<Integer> ids = new ArrayList<>();
    final List<Object> results = new ArrayList<>();
    for (final Obj wanted : requestedBreakpoints(args)) {
      try {
        final String message = wanted.string("logMessage");
        final String condition = wanted.string("condition");
        final Breakpoints.Info info =
            active
                .breakpoints()
                .setLine(
                    className,
                    wanted.integer("line", 0),
                    condition == null || condition.isBlank()
                        ? Optional.empty()
                        : Optional.of(condition),
                    message == null || message.isEmpty()
                        ? Optional.empty()
                        : Optional.of(LogMessages.toExpression(message)));
        ids.add(info.id());
        results.add(describeBreakpoint(info));
      } catch (final MimirException e) {
        results.add(Json.object().with("verified", false).with("message", e.getMessage()));
      }
    }
    sourceBreakpoints.put(key, ids);
    return Json.object().with("breakpoints", results);
  }

  private static List<Obj> requestedBreakpoints(final Obj args) {
    final List<Obj> wanted = new ArrayList<>();
    for (final Object item : args.list("breakpoints")) {
      if (item instanceof Obj breakpoint) {
        wanted.add(breakpoint);
      }
    }
    for (final Object line : args.list("lines")) {
      if (line instanceof Number number) {
        wanted.add(Json.object().with("line", number.longValue()));
      }
    }
    return wanted;
  }

  private static Obj describeBreakpoint(final Breakpoints.Info info) {
    final Obj result = Json.object().with("id", (long) info.id());
    return switch (info.state()) {
      case Breakpoints.State.Resolved resolved ->
          result.with("verified", true).with("line", (long) resolved.line());
      case Breakpoints.State.Pending pending ->
          result.with("verified", false).with("message", "the class is not loaded yet");
      case Breakpoints.State.Failed failed ->
          result.with("verified", false).with("message", failed.reason());
      case Breakpoints.State.Active active -> result.with("verified", true);
    };
  }

  private Obj setExceptionBreakpoints(final Obj args) {
    final Debugger active = requireDebugger();
    exceptionBreakpoint.ifPresent(active.breakpoints()::delete);
    exceptionBreakpoint = Optional.empty();
    final List<String> filters = strings(args.list("filters"));
    final boolean caught = filters.contains("caught");
    final boolean uncaught = filters.contains("uncaught");
    if (caught || uncaught) {
      exceptionBreakpoint =
          Optional.of(active.breakpoints().setException(Optional.empty(), caught, uncaught).id());
    }
    return Json.object();
  }

  private Obj configurationDone() {
    final Debugger active = requireDebugger();
    if (!configured) {
      configured = true;
      active.resume();
    }
    return null;
  }

  // ---- stopped program ----------------------------------------------------------------------

  private Obj threads() {
    final Debugger active = requireDebugger();
    final List<ThreadMirror> all = active.vm().threads();
    final List<Boolean> virtual = FanOut.map(all, ThreadMirror::isVirtual, FAN_OUT_DEADLINE);
    final List<Object> result = new ArrayList<>();
    for (int i = 0; i < all.size(); i++) {
      if (!virtual.get(i)) {
        result.add(
            Json.object()
                .with("id", (long) handles.thread(all.get(i).id()))
                .with("name", all.get(i).name()));
      }
    }
    return Json.object().with("threads", result);
  }

  private Obj stackTrace(final Obj args) {
    final Debugger active = requireDebugger();
    final ThreadId thread = requireThread(args.integer("threadId", 0));
    final int start = args.integer("startFrame", 0);
    final int levels = args.integer("levels", 0);
    final ThreadMirror mirror = active.vm().thread(thread);
    final int total = mirror.frameCount();
    final int count = Math.min(total - start, levels > 0 ? levels : MAX_FRAMES);
    final List<Object> frames = new ArrayList<>();
    if (count > 0) {
      final List<FrameMirror> window = mirror.frames(start, count);
      for (int i = 0; i < window.size(); i++) {
        final Described described = active.describer().describe(window.get(i).location());
        final Obj frame =
            Json.object()
                .with("id", (long) handles.frame(new FrameRef(thread, start + i)))
                .with("name", described.className() + "." + described.methodName())
                .with("line", (long) described.line().orElse(0))
                .with("column", 1L);
        described.file().ifPresent(file -> frame.with("source", source(described, file)));
        frames.add(frame);
      }
    }
    return Json.object().with("stackFrames", frames).with("totalFrames", (long) total);
  }

  private Obj source(final Described described, final String file) {
    final Obj source = Json.object().with("name", file);
    sources
        .find(described.className(), file)
        .ifPresent(path -> source.with("path", path.toAbsolutePath().normalize().toString()));
    return source;
  }

  private Obj scopes(final Obj args) {
    final Debugger active = requireDebugger();
    final FrameRef ref = requireFrame(args.integer("frameId", 0));
    final List<Object> scopes = new ArrayList<>();
    scopes.add(
        Json.object()
            .with("name", "Locals")
            .with("variablesReference", (long) handles.container(new Container.Locals(ref)))
            .with("expensive", false));
    active
        .inspector()
        .thisObject(frameMirror(ref))
        .ifPresent(
            self ->
                scopes.add(
                    Json.object()
                        .with("name", "This")
                        .with(
                            "variablesReference",
                            (long) handles.container(new Container.Fields(self.id(), false)))
                        .with("expensive", false)));
    return Json.object().with("scopes", scopes);
  }

  private Obj variables(final Obj args) {
    final Debugger active = requireDebugger();
    final int reference = args.integer("variablesReference", 0);
    final Container container =
        handles
            .container(reference)
            .orElseThrow(
                () ->
                    new MimirUsageException(
                        "unknown variables reference: the program has run since it was listed"));
    final List<Object> result = new ArrayList<>();
    final Inspector inspector = active.inspector();
    switch (container) {
      case Container.Locals locals ->
          inspector
              .locals(frameMirror(locals.frame()))
              .forEach(variable -> result.add(variable(variable.name(), variable)));
      case Container.Fields fields when !fields.array() ->
          inspector
              .fields(fields.object())
              .forEach(variable -> result.add(variable(variable.name(), variable)));
      case Container.Fields fields -> {
        final int length = inspector.arrayLength(fields.object());
        final int start = Math.max(0, args.integer("start", 0));
        final int wanted = args.integer("count", 0);
        final int count = Math.min(length - start, wanted > 0 ? wanted : MAX_ELEMENTS);
        if (count > 0) {
          final ArrayRegion region = inspector.arrayElements(fields.object(), start, count);
          for (int i = 0; i < region.values().size(); i++) {
            result.add(variableOf("[" + (start + i) + "]", region.values().get(i)));
          }
        }
      }
    }
    return Json.object().with("variables", result);
  }

  private Obj variable(final String name, final Variable variable) {
    return variableOf(name, variable.value()).with("type", variable.typeName());
  }

  private Obj variableOf(final String name, final TaggedValue value) {
    return Json.object()
        .with("name", name)
        .with("value", summary(value))
        .with("variablesReference", (long) expandable(value));
  }

  /** A reference the client can expand, or 0 for values with nothing inside. */
  private int expandable(final TaggedValue value) {
    if (!(value instanceof ObjectValue object) || object.isNull()) {
      return 0;
    }
    return switch (object.tag()) {
      case OBJECT -> handles.container(new Container.Fields(object.id(), false));
      case ARRAY ->
          debugger.inspector().arrayLength(object.id()) > 0
              ? handles.container(new Container.Fields(object.id(), true))
              : 0;
      default -> 0;
    };
  }

  /** One line per value: contents are reached by expanding, not by printing everything. */
  private String summary(final TaggedValue value) {
    if (value instanceof ObjectValue object && !object.isNull() && object.tag() != Tag.STRING) {
      final String typeName = debugger.inspector().className(object.id());
      if (object.tag() == Tag.ARRAY) {
        return typeName.replaceFirst(
            "\\[\\]", "[" + debugger.inspector().arrayLength(object.id()) + "]");
      }
      return typeName + "@" + object.id().value();
    }
    return renderer.render(value);
  }

  private Obj evaluate(final Obj args) {
    requireDebugger();
    final FrameRef ref =
        args.get("frameId") instanceof Number number
            ? requireFrame(number.intValue())
            : new FrameRef(
                Optional.ofNullable(lastStopped)
                    .orElseThrow(
                        () ->
                            new MimirUsageException(
                                "evaluation needs a program stopped at a frame")),
                0);
    final String expression = args.string("expression", "");
    final TaggedValue result =
        evaluator.evaluate(expression, new Evaluator.Context(ref.thread(), ref.index()));
    return Json.object()
        .with("result", summary(result))
        .with("variablesReference", (long) expandable(result));
  }

  private Obj setVariable(final Obj args) {
    requireDebugger();
    final Container container =
        handles
            .container(args.integer("variablesReference", 0))
            .orElseThrow(() -> new MimirUsageException("unknown variables reference"));
    if (!(container instanceof Container.Locals locals)) {
      throw new MimirUsageException("only local variables can be changed");
    }
    final String expression = args.string("name", "") + " = " + args.string("value", "");
    final TaggedValue result =
        evaluator.evaluate(
            expression, new Evaluator.Context(locals.frame().thread(), locals.frame().index()));
    return Json.object()
        .with("value", summary(result))
        .with("variablesReference", (long) expandable(result));
  }

  private Obj resume() {
    final Debugger active = requireDebugger();
    handles.forgetStop();
    active.resume();
    return Json.object().with("allThreadsContinued", true);
  }

  private Obj step(final Obj args, final StepDepth depth) {
    final Debugger active = requireDebugger();
    final ThreadId thread = requireThread(args.integer("threadId", 0));
    handles.forgetStop();
    active.step(thread, depth);
    return null;
  }

  // ---- debugger events ----------------------------------------------------------------------

  private void pump() {
    final Debugger active = debugger;
    while (active != null) {
      final Optional<DebuggerEvent> next = active.nextEvent(Duration.ofSeconds(1));
      if (next.isPresent() && !publish(next.get())) {
        return;
      }
      if (debugger == null) {
        return;
      }
    }
  }

  /** Returns false once the program has ended and nothing more will arrive. */
  private boolean publish(final DebuggerEvent event) {
    switch (event) {
      case DebuggerEvent.VmStarted started -> {}
      case DebuggerEvent.Stopped stopped -> {
        handles.forgetStop();
        lastStopped = stopped.thread();
        stopped.note().ifPresent(note -> output("console", note + "\n"));
        event(
            "stopped",
            Json.object()
                .with("reason", reason(stopped.reason()))
                .with("threadId", (long) handles.thread(stopped.thread()))
                .with("allThreadsStopped", false));
      }
      case DebuggerEvent.BreakpointResolved resolved ->
          event(
              "breakpoint",
              Json.object()
                  .with("reason", "changed")
                  .with("breakpoint", describeBreakpoint(resolved.breakpoint())));
      case DebuggerEvent.LogPoint logged -> output("console", logged.text() + "\n");
      case DebuggerEvent.Exited exited -> {
        sinks.forEach(LineSink::flushPending);
        event("exited", Json.object().with("exitCode", 0L));
        event("terminated", Json.object());
        return false;
      }
    }
    return true;
  }

  private static String reason(final DebuggerEvent.StopReason reason) {
    return switch (reason) {
      case BREAKPOINT -> "breakpoint";
      case STEP -> "step";
      case EXCEPTION -> "exception";
      case WATCH_ACCESS, WATCH_MODIFICATION -> "data breakpoint";
    };
  }

  private void output(final String category, final String text) {
    event("output", Json.object().with("category", category).with("output", text));
  }

  // ---- messages -----------------------------------------------------------------------------

  private void respond(final int requestSeq, final String command, final Obj body) {
    final Obj response =
        Json.object()
            .with("seq", (long) sequence.getAndIncrement())
            .with("type", "response")
            .with("request_seq", (long) requestSeq)
            .with("success", true)
            .with("command", command);
    if (body != null) {
      response.with("body", body);
    }
    channel.write(response);
  }

  private void respondError(final int requestSeq, final String command, final String message) {
    channel.write(
        Json.object()
            .with("seq", (long) sequence.getAndIncrement())
            .with("type", "response")
            .with("request_seq", (long) requestSeq)
            .with("success", false)
            .with("command", command)
            .with("message", message));
  }

  private void event(final String name, final Obj body) {
    final Obj event =
        Json.object()
            .with("seq", (long) sequence.getAndIncrement())
            .with("type", "event")
            .with("event", name);
    if (body != null) {
      event.with("body", body);
    }
    channel.write(event);
  }

  // ---- helpers ------------------------------------------------------------------------------

  private Debugger requireDebugger() {
    final Debugger active = debugger;
    if (active == null) {
      throw new MimirUsageException("no debug session: send launch or attach first");
    }
    return active;
  }

  private ThreadId requireThread(final int number) {
    return handles
        .thread(number)
        .orElseThrow(() -> new MimirUsageException("unknown thread " + number));
  }

  private FrameRef requireFrame(final int number) {
    return handles
        .frame(number)
        .orElseThrow(
            () ->
                new MimirUsageException(
                    "unknown frame " + number + ": the program has run since it was listed"));
  }

  private FrameMirror frameMirror(final FrameRef ref) {
    final List<FrameMirror> window = debugger.vm().thread(ref.thread()).frames(ref.index(), 1);
    if (window.isEmpty()) {
      throw new MimirUsageException("no frame #" + ref.index());
    }
    return window.get(0);
  }

  private static String requirePath(final Obj source) {
    final String path = source.string("path");
    if (path == null || path.isBlank()) {
      throw new MimirUsageException("the source has no path");
    }
    return path;
  }

  private void useSourcePath(final Obj args) {
    final String path = args.string("sourcePath");
    if (path != null && !path.isBlank()) {
      sources = SourceFinder.fromPath(path);
    }
  }

  private static List<String> strings(final List<Object> items) {
    return items.stream().filter(String.class::isInstance).map(String.class::cast).toList();
  }

  private LineSink sink(final String category) {
    final LineSink sink = new LineSink(category);
    sinks.add(sink);
    return sink;
  }

  /** Turns the target's console output into DAP output events, one per line. */
  private final class LineSink extends OutputStream {
    private final String category;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

    LineSink(final String category) {
      this.category = category;
    }

    @Override
    public synchronized void write(final int b) {
      pending.write(b);
      if (b == '\n') {
        flushPending();
      }
    }

    @Override
    public synchronized void write(final byte[] bytes, final int offset, final int length) {
      for (int i = offset; i < offset + length; i++) {
        write(bytes[i]);
      }
    }

    synchronized void flushPending() {
      if (pending.size() > 0) {
        output(category, pending.toString(StandardCharsets.UTF_8));
        pending.reset();
      }
    }
  }

  /** Conditions and logpoints are evaluated like any other expression, on the stopped thread. */
  private final class Hooks implements BreakpointHooks {
    @Override
    public boolean holds(final ThreadId thread, final String condition) {
      final TaggedValue value = evaluator.evaluate(condition, new Evaluator.Context(thread, 0));
      if (value instanceof BooleanValue bool) {
        return bool.value();
      }
      throw new MimirEvaluationException("a condition must be a boolean");
    }

    @Override
    public String describe(final ThreadId thread, final String expression) {
      final TaggedValue value = evaluator.evaluate(expression, new Evaluator.Context(thread, 0));
      if (value instanceof ObjectValue object && !object.isNull() && object.tag() == Tag.STRING) {
        return debugger.inspector().stringValue(object.id());
      }
      return renderer.render(value);
    }
  }
}
