package dev.ghiloufi.mimir.debug;

import com.sun.jdi.ArrayReference;
import com.sun.jdi.BooleanValue;
import com.sun.jdi.Bootstrap;
import com.sun.jdi.ByteValue;
import com.sun.jdi.CharValue;
import com.sun.jdi.DoubleValue;
import com.sun.jdi.FloatValue;
import com.sun.jdi.IntegerValue;
import com.sun.jdi.LocalVariable;
import com.sun.jdi.LongValue;
import com.sun.jdi.ObjectReference;
import com.sun.jdi.ShortValue;
import com.sun.jdi.StackFrame;
import com.sun.jdi.StringReference;
import com.sun.jdi.ThreadReference;
import com.sun.jdi.Value;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.EventRequest;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The reference answer: the JDK's own debugger API, run against the same fixture and stop point,
 * reduced to plain strings that Mimir's output can be compared with.
 */
final class JdiOracle {

  record Snapshot(
      List<String> frames, List<Map<String, String>> locals, List<String> platformThreadNames) {}

  private static final Pattern LISTENING =
      Pattern.compile("Listening for transport dt_socket at address: (\\d+)");

  private JdiOracle() {}

  static Snapshot snapshotAt(final String simpleClassName, final String marker) throws Exception {
    final String className = FixtureSource.className(simpleClassName);
    final int line = FixtureSource.line(simpleClassName, marker);
    final Path java = Path.of(System.getProperty("java.home"), "bin", "java");
    final Process process =
        new ProcessBuilder(
                java.toString(),
                "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:0",
                "-cp",
                System.getProperty("fixtures.dir"),
                className)
            .redirectErrorStream(true)
            .start();
    VirtualMachine vm = null;
    try {
      vm = attach(readPort(process));
      return stopAndCapture(vm, className, line);
    } finally {
      if (vm != null) {
        try {
          vm.dispose();
        } catch (final RuntimeException ignored) {
          // the target may already be gone
        }
      }
      process.destroyForcibly();
    }
  }

  private static Snapshot stopAndCapture(
      final VirtualMachine vm, final String className, final int line) throws Exception {
    final ClassPrepareRequest prepare = vm.eventRequestManager().createClassPrepareRequest();
    prepare.addClassFilter(className);
    prepare.setSuspendPolicy(EventRequest.SUSPEND_ALL);
    prepare.enable();
    vm.resume();
    while (true) {
      final EventSet events = vm.eventQueue().remove(30_000);
      if (events == null) {
        throw new AssertionError("JDI saw no event for 30 seconds");
      }
      for (final Event event : events) {
        if (event instanceof ClassPrepareEvent classPrepare) {
          final BreakpointRequest breakpoint =
              vm.eventRequestManager()
                  .createBreakpointRequest(
                      classPrepare.referenceType().locationsOfLine(line).get(0));
          breakpoint.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
          breakpoint.enable();
        } else if (event instanceof BreakpointEvent hit) {
          return capture(vm, hit.thread());
        }
      }
      events.resume();
    }
  }

  private static Snapshot capture(final VirtualMachine vm, final ThreadReference thread)
      throws Exception {
    final List<String> frames = new ArrayList<>();
    final List<Map<String, String>> locals = new ArrayList<>();
    for (final StackFrame frame : thread.frames()) {
      frames.add(
          frame.location().declaringType().name()
              + "."
              + frame.location().method().name()
              + ":"
              + frame.location().lineNumber());
      final Map<String, String> variables = new TreeMap<>();
      for (final LocalVariable variable : frame.visibleVariables()) {
        variables.put(
            variable.name(), variable.typeName() + "=" + normalize(frame.getValue(variable)));
      }
      locals.add(variables);
    }
    final List<String> threadNames =
        vm.allThreads().stream()
            .filter(t -> !t.isVirtual())
            .map(ThreadReference::name)
            .sorted()
            .toList();
    return new Snapshot(frames, locals, threadNames);
  }

  /**
   * The same shape Mimir's comparison helper produces: values for primitives and strings, types for
   * objects.
   */
  static String normalize(final Value value) {
    return switch (value) {
      case null -> "null";
      case BooleanValue v -> String.valueOf(v.value());
      case ByteValue v -> String.valueOf(v.value());
      case CharValue v -> "'" + v.value() + "'";
      case ShortValue v -> String.valueOf(v.value());
      case IntegerValue v -> String.valueOf(v.value());
      case LongValue v -> String.valueOf(v.value());
      case FloatValue v -> String.valueOf(v.value());
      case DoubleValue v -> String.valueOf(v.value());
      case StringReference v -> "\"" + v.value().replace("\n", "\\n") + "\"";
      case ArrayReference v ->
          v.referenceType().name().replaceFirst("\\[\\]", "[" + v.length() + "]");
      case ObjectReference v -> v.referenceType().name();
      default -> throw new IllegalStateException("unexpected value " + value);
    };
  }

  private static VirtualMachine attach(final int port) throws Exception {
    final AttachingConnector connector =
        Bootstrap.virtualMachineManager().attachingConnectors().stream()
            .filter(c -> c.name().equals("com.sun.jdi.SocketAttach"))
            .findFirst()
            .orElseThrow();
    final Map<String, Connector.Argument> arguments = connector.defaultArguments();
    arguments.get("hostname").setValue("127.0.0.1");
    arguments.get("port").setValue(String.valueOf(port));
    return connector.attach(arguments);
  }

  private static int readPort(final Process process) throws Exception {
    final BufferedReader reader =
        new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    return CompletableFuture.supplyAsync(
            () -> {
              try {
                String line;
                while ((line = reader.readLine()) != null) {
                  final Matcher matcher = LISTENING.matcher(line);
                  if (matcher.find()) {
                    return Integer.parseInt(matcher.group(1));
                  }
                }
                throw new IllegalStateException("target exited before listening");
              } catch (final java.io.IOException e) {
                throw new IllegalStateException(e);
              }
            })
        .get(30, TimeUnit.SECONDS);
  }
}
