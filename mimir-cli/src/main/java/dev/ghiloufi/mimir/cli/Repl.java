package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.cli.terminal.Completer;
import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.TypeNames;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.Breakpoints.Info;
import dev.ghiloufi.mimir.debug.Breakpoints.Spec;
import dev.ghiloufi.mimir.debug.Breakpoints.State;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.DebuggerEvent;
import dev.ghiloufi.mimir.debug.SourceFinder;
import dev.ghiloufi.mimir.debug.ValueRenderer;
import dev.ghiloufi.mimir.eval.Evaluator;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import dev.ghiloufi.mimir.protocol.command.VmCommands;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** A jdb-style read-eval-print loop over a {@link Debugger}. */
public final class Repl {

  private static final Duration EVENT_WAIT = Duration.ofSeconds(1);
  private static final Set<String> CLASS_ARGUMENT_COMMANDS =
      Set.of("break", "b", "log", "watch", "catch", "redefine");

  private final Debugger debugger;
  private final LineReader reader;
  private final PrintStream out;
  private final List<ReplCommand> commands = new ArrayList<>();
  private Optional<ThreadId> currentThread = Optional.empty();
  private boolean running = true;
  private boolean quit;
  private final InspectionCommands inspection;
  private final Evaluator evaluator;
  private final ValueRenderer renderer;
  private String restOfLine = "";

  public Repl(
      final Debugger debugger,
      final LineReader reader,
      final PrintStream out,
      final SourceFinder sources,
      final Evaluator.Options evalOptions) {
    this.debugger = debugger;
    this.reader = reader;
    this.out = out;
    this.inspection = new InspectionCommands(debugger, out, sources, () -> currentThread);
    this.evaluator = new Evaluator(debugger, evalOptions);
    this.renderer = new ValueRenderer(debugger.inspector(), ValueRenderer.Options.defaults());
    debugger.setHooks(new EvaluatorHooks(evaluator, renderer));
    registerCommands();
    reader.setCompleter(this::complete);
  }

  /** Runs until quit, end of input, or the target ends and input is exhausted. */
  public void run() {
    waitForStartup();
    while (!quit) {
      drainPendingEvents();
      final String line;
      try {
        line = reader.readLine("mimir> ");
      } catch (final IOException e) {
        break;
      }
      if (line == null) {
        break;
      }
      execute(line);
    }
  }

  void execute(final String line) {
    final List<String> words =
        Arrays.stream(line.trim().split("\\s+")).filter(w -> !w.isEmpty()).toList();
    if (words.isEmpty()) {
      return;
    }
    final String name = words.get(0);
    final List<String> arguments = words.subList(1, words.size());
    // expressions need the line as typed: collapsing spaces would change string literals
    restOfLine = line.trim().substring(name.length()).trim();
    try {
      commands.stream()
          .filter(command -> command.matches(name))
          .findFirst()
          .orElseThrow(() -> new MimirUsageException("unknown command '" + name + "', try help"))
          .action()
          .run(arguments);
    } catch (final MimirConnectionException e) {
      out.println("error: " + e.getMessage());
      running = false;
    } catch (final MimirException e) {
      out.println("error: " + e.getMessage());
    }
  }

  private void registerCommands() {
    add(
        "break",
        List.of("b"),
        "break <class>:<line> [if <condition>]",
        "set a line breakpoint, optionally only when a condition holds",
        args -> breakCommand());
    add(
        "log",
        List.of(),
        "log <class>:<line> <expression>",
        "print an expression each time the line is reached, without stopping",
        args -> logCommand());
    add(
        "redefine",
        List.of(),
        "redefine <class> <file.class>",
        "hot swap: replace the code of a loaded class",
        this::redefineCommand);
    add(
        "watch",
        List.of(),
        "watch <class>.<field> [access|modify|all]",
        "stop when a field is written (default), read, or both",
        this::watchCommand);
    add(
        "catch",
        List.of(),
        "catch <class|any> [caught|uncaught|all]",
        "stop on exceptions",
        this::catchCommand);
    add("delete", List.of("d"), "delete <id>", "remove a breakpoint", this::deleteCommand);
    add("breakpoints", List.of("bl"), "breakpoints", "list breakpoints", args -> listBreakpoints());
    add(
        "continue",
        List.of("run", "c", "r"),
        "continue",
        "resume the program",
        args -> resumeAndWait());
    add(
        "step",
        List.of("s"),
        "step",
        "step into the next line",
        args -> stepAndWait(StepDepth.INTO));
    add(
        "next",
        List.of("n"),
        "next",
        "step over the next line",
        args -> stepAndWait(StepDepth.OVER));
    add(
        "finish",
        List.of("f"),
        "finish",
        "run until the current method returns",
        args -> stepAndWait(StepDepth.OUT));
    add(
        "threads",
        List.of("t"),
        "threads [--virtual] [--limit <n>]",
        "list threads",
        inspection::threads);
    add(
        "where",
        List.of("w", "bt"),
        "where [count]",
        "show the stack of the stopped thread",
        inspection::where);
    add("frame", List.of(), "frame <number>", "select a stack frame", inspection::frame);
    add("locals", List.of(), "locals", "show variables of the selected frame", inspection::locals);
    add("list", List.of("l"), "list", "show source around the current line", inspection::list);
    add(
        "print",
        List.of("p", "eval", "e"),
        "print <expression>",
        "evaluate in the selected frame (calls run in the target and can change it)",
        args -> evaluate());
    add(
        "set",
        List.of(),
        "set <variable> = <expression>",
        "assign a variable, field or element",
        args -> evaluate());
    add("help", List.of("h", "?"), "help", "show this list", args -> printHelp());
    add("quit", List.of("q", "exit"), "quit", "end the session", args -> quit = true);
  }

  private void add(
      final String name,
      final List<String> aliases,
      final String usage,
      final String description,
      final ReplCommand.Action action) {
    commands.add(new ReplCommand(name, aliases, usage, description, action));
  }

  private void breakCommand() {
    final String usage = "usage: break <class>:<line> [if <condition>]";
    final int ifAt = restOfLine.indexOf(" if ");
    final String location = ifAt < 0 ? restOfLine : restOfLine.substring(0, ifAt);
    final String condition = ifAt < 0 ? "" : restOfLine.substring(ifAt + " if ".length()).trim();
    if (ifAt >= 0 && condition.isEmpty()) {
      throw new MimirUsageException(usage);
    }
    final String[] target = parseLocation(location, usage);
    final Info info =
        debugger
            .breakpoints()
            .setLine(
                target[0],
                parseInt(target[1], "line"),
                condition.isEmpty() ? Optional.empty() : Optional.of(condition),
                Optional.empty());
    out.println("Breakpoint " + info.id() + " " + describeState(info));
  }

  private void logCommand() {
    final String usage = "usage: log <class>:<line> <expression>";
    final String[] parts = restOfLine.split("\s+", 2);
    if (parts.length != 2 || parts[1].isBlank()) {
      throw new MimirUsageException(usage);
    }
    final String[] target = parseLocation(parts[0], usage);
    final Info info =
        debugger
            .breakpoints()
            .setLine(
                target[0],
                parseInt(target[1], "line"),
                Optional.empty(),
                Optional.of(parts[1].trim()));
    out.println("Logpoint " + info.id() + " " + describeState(info));
  }

  /** Splits "pkg.Class:42" into the class name and the line text. */
  private static String[] parseLocation(final String text, final String usage) {
    final int colon = text.trim().lastIndexOf(':');
    if (colon <= 0 || colon == text.trim().length() - 1) {
      throw new MimirUsageException(usage);
    }
    return new String[] {text.trim().substring(0, colon), text.trim().substring(colon + 1).trim()};
  }

  private void watchCommand(final List<String> args) {
    final String usage = "usage: watch <class>.<field> [access|modify|all]";
    if (args.isEmpty() || args.size() > 2) {
      throw new MimirUsageException(usage);
    }
    final int dot = args.get(0).lastIndexOf('.');
    if (dot <= 0 || dot == args.get(0).length() - 1) {
      throw new MimirUsageException(usage);
    }
    final String mode = args.size() == 2 ? args.get(1) : "modify";
    final boolean access = mode.equals("access") || mode.equals("all");
    final boolean modify = mode.equals("modify") || mode.equals("all");
    if (!access && !modify) {
      throw new MimirUsageException("watch mode must be access, modify or all, got " + mode);
    }
    final Info info =
        debugger
            .breakpoints()
            .setWatch(
                args.get(0).substring(0, dot), args.get(0).substring(dot + 1), access, modify);
    out.println("Watchpoint " + info.id() + " " + describeState(info));
  }

  private void redefineCommand(final List<String> args) {
    if (args.size() != 2) {
      throw new MimirUsageException("usage: redefine <class> <file.class>");
    }
    final byte[] bytes;
    try {
      bytes = Files.readAllBytes(Path.of(args.get(1)));
    } catch (final IOException e) {
      throw new MimirUsageException("cannot read " + args.get(1) + ": " + e.getMessage(), e);
    }
    final List<Info> reapplied = debugger.hotSwap().redefine(args.get(0), bytes);
    out.println(
        "Redefined "
            + args.get(0)
            + ". Calls made from now on run the new code, frames already running keep the old."
            + (reapplied.isEmpty()
                ? ""
                : " " + reapplied.size() + " breakpoint(s) set again against the new code."));
  }

  private void catchCommand(final List<String> args) {
    if (args.isEmpty() || args.size() > 2) {
      throw new MimirUsageException("usage: catch <class|any> [caught|uncaught|all]");
    }
    final String mode = args.size() == 2 ? args.get(1) : "all";
    final boolean caught = mode.equals("caught") || mode.equals("all");
    final boolean uncaught = mode.equals("uncaught") || mode.equals("all");
    if (!caught && !uncaught) {
      throw new MimirUsageException("catch mode must be caught, uncaught or all, got " + mode);
    }
    final Optional<String> type =
        args.get(0).equals("any") ? Optional.empty() : Optional.of(args.get(0));
    final Info info = debugger.breakpoints().setException(type, caught, uncaught);
    out.println("Breakpoint " + info.id() + " " + describeState(info));
  }

  private void deleteCommand(final List<String> args) {
    if (args.size() != 1) {
      throw new MimirUsageException("usage: delete <id>");
    }
    final int id = parseInt(args.get(0), "id");
    out.println(
        debugger.breakpoints().delete(id) ? "Deleted breakpoint " + id : "No breakpoint " + id);
  }

  private void listBreakpoints() {
    final List<Info> infos = debugger.breakpoints().list();
    if (infos.isEmpty()) {
      out.println("No breakpoints");
    }
    infos.forEach(
        info ->
            out.println(info.id() + "  " + describeSpec(info.spec()) + "  " + describeState(info)));
  }

  private void evaluate() {
    if (restOfLine.isEmpty()) {
      throw new MimirUsageException("usage: print <expression>");
    }
    final ThreadId thread =
        currentThread.orElseThrow(() -> new MimirUsageException("the program is not stopped"));
    final TaggedValue result =
        evaluator.evaluate(restOfLine, new Evaluator.Context(thread, inspection.selectedFrame()));
    out.println(result instanceof TaggedValue.VoidValue ? "(void)" : renderer.render(result));
  }

  private void resumeAndWait() {
    requireRunning();
    debugger.resume();
    awaitStop();
  }

  private void stepAndWait(final StepDepth depth) {
    requireRunning();
    final ThreadId thread =
        currentThread.orElseThrow(() -> new MimirUsageException("no stopped thread to step"));
    debugger.step(thread, depth);
    awaitStop();
  }

  private void requireRunning() {
    if (!running) {
      throw new MimirUsageException("the program is not running");
    }
  }

  private void waitForStartup() {
    debugger
        .nextEvent(Duration.ofSeconds(5))
        .ifPresent(
            event -> {
              if (!(event instanceof DebuggerEvent.VmStarted)) {
                report(event);
              }
            });
  }

  /**
   * Events that arrived while the user was at the prompt (another thread hit a breakpoint, the
   * program ended) are reported before the next prompt, never in the middle of typing.
   */
  private void drainPendingEvents() {
    while (true) {
      final Optional<DebuggerEvent> event = debugger.nextEvent(Duration.ZERO);
      if (event.isEmpty()) {
        return;
      }
      report(event.get());
    }
  }

  /** Blocks until the target stops again or ends, printing what happens on the way. */
  private void awaitStop() {
    while (true) {
      final Optional<DebuggerEvent> event = debugger.nextEvent(EVENT_WAIT);
      if (event.isEmpty()) {
        continue;
      }
      if (report(event.get())) {
        return;
      }
    }
  }

  /** Prints an event and says whether it ends the wait. */
  private boolean report(final DebuggerEvent event) {
    switch (event) {
      case DebuggerEvent.VmStarted started -> {
        return false;
      }
      case DebuggerEvent.LogPoint logged -> {
        out.println("Logpoint " + logged.breakpointId() + ": " + logged.text());
        return false;
      }
      case DebuggerEvent.BreakpointResolved resolved -> {
        out.println(
            "Breakpoint "
                + resolved.breakpoint().id()
                + " "
                + describeState(resolved.breakpoint()));
        return false;
      }
      case DebuggerEvent.Stopped stopped -> {
        final boolean otherThread =
            currentThread.isPresent() && !currentThread.get().equals(stopped.thread());
        currentThread = Optional.of(stopped.thread());
        inspection.onStop();
        out.println(describeStop(stopped));
        stopped.note().ifPresent(note -> out.println("  (" + note + ")"));
        if (otherThread) {
          out.println("Current thread is now " + debugger.vm().thread(stopped.thread()).name());
        }
        return true;
      }
      case DebuggerEvent.Exited exited -> {
        running = false;
        currentThread = Optional.empty();
        out.println("Program exited (" + exited.reason() + ")");
        return true;
      }
    }
  }

  private String describeStop(final DebuggerEvent.Stopped stop) {
    final String where = debugger.describer().describe(stop.location()).toString();
    final String thread = debugger.vm().thread(stop.thread()).name();
    return switch (stop.reason()) {
      case BREAKPOINT ->
          "Breakpoint %s hit at %s in thread %s"
              .formatted(stop.breakpointId().map(String::valueOf).orElse("?"), where, thread);
      case STEP -> "Step completed at %s in thread %s".formatted(where, thread);
      case WATCH_ACCESS ->
          "Watchpoint %s read at %s in thread %s".formatted(watchLabel(stop), where, thread);
      case WATCH_MODIFICATION ->
          "Watchpoint %s written at %s in thread %s".formatted(watchLabel(stop), where, thread);
      case EXCEPTION ->
          "Exception %s at %s in thread %s".formatted(exceptionName(stop), where, thread);
    };
  }

  private static String watchLabel(final DebuggerEvent.Stopped stop) {
    return stop.breakpointId().map(id -> id + " (" + stop.note().orElse("") + ")").orElse("?");
  }

  private String exceptionName(final DebuggerEvent.Stopped stop) {
    return stop.exception()
        .map(
            thrown -> {
              final var type =
                  debugger.session().send(new ObjectCommands.ReferenceType(thrown.id()));
              return TypeNames.fromSignature(debugger.catalog().signature(type.typeId()));
            })
        .orElse("?");
  }

  private String describeSpec(final Spec spec) {
    return switch (spec) {
      case Spec.Line line ->
          line.className()
              + ":"
              + line.line()
              + line.condition().map(c -> " if " + c).orElse("")
              + line.logExpression().map(e -> " log " + e).orElse("");
      case Spec.Watch watch ->
          "watch "
              + watch.className()
              + "."
              + watch.fieldName()
              + (watch.access() ? " access" : "")
              + (watch.modification() ? " modify" : "");
      case Spec.Exception exception ->
          "catch "
              + exception.className().orElse("any")
              + (exception.caught() ? " caught" : "")
              + (exception.uncaught() ? " uncaught" : "");
    };
  }

  private String describeState(final Info info) {
    return switch (info.state()) {
      case State.Pending pending ->
          "set at " + describeSpec(info.spec()) + " (pending: class not loaded yet)";
      case State.Resolved resolved -> resolvedText(info, resolved);
      case State.Active active -> "set: " + describeSpec(info.spec());
      case State.Failed failed -> "failed: " + failed.reason();
    };
  }

  private String resolvedText(final Info info, final State.Resolved resolved) {
    final Spec.Line spec = (Spec.Line) info.spec();
    final String base = "resolved at " + spec.className() + ":" + resolved.line();
    return resolved.snapped()
        ? base + " (line " + spec.line() + " has no code, moved to " + resolved.line() + ")"
        : base;
  }

  /**
   * The first word completes to a command. The second word of the commands that take a class
   * completes to the names of the classes loaded right now.
   */
  Completer.Completion complete(final String beforeCursor) {
    final int firstSpace = beforeCursor.indexOf(' ');
    if (firstSpace < 0) {
      return new Completer.Completion(
          0,
          commands.stream()
              .flatMap(
                  command -> Stream.concat(Stream.of(command.name()), command.aliases().stream()))
              .filter(word -> word.startsWith(beforeCursor))
              .distinct()
              .sorted()
              .toList());
    }
    final String command = beforeCursor.substring(0, firstSpace);
    final int wordStart = beforeCursor.lastIndexOf(' ') + 1;
    final String prefix = beforeCursor.substring(wordStart);
    final boolean secondWord = wordStart == firstSpace + 1;
    if (!secondWord || !CLASS_ARGUMENT_COMMANDS.contains(command) || prefix.contains(":")) {
      return Completer.Completion.none();
    }
    try {
      return new Completer.Completion(
          wordStart,
          debugger.catalog().loadedClasses().stream()
              .filter(info -> info.typeTag() != VmCommands.TypeTag.ARRAY)
              .map(info -> TypeNames.fromSignature(info.signature()))
              .filter(name -> name.startsWith(prefix))
              .distinct()
              .sorted()
              .toList());
    } catch (final MimirException e) {
      return Completer.Completion.none();
    }
  }

  private void printHelp() {
    commands.forEach(command -> out.printf("  %-42s %s%n", command.usage(), command.description()));
  }

  private static int parseInt(final String text, final String what) {
    try {
      return Integer.parseInt(text);
    } catch (final NumberFormatException e) {
      throw new MimirUsageException(what + " must be a number, got '" + text + "'", e);
    }
  }
}
