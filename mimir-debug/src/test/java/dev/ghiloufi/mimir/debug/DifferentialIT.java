package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.debug.Inspector.Variable;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.model.ThreadMirror;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Differential tests: the same fixture at the same stop point, asked of Mimir and of the JDK's own
 * JDI. Only plain strings are compared, since the two clients hold different object IDs.
 */
class DifferentialIT {

  private final ValueRendererHolder renderers = new ValueRendererHolder();

  private static final class ValueRendererHolder {
    ValueRenderer of(final DebugTarget target) {
      return new ValueRenderer(target.debugger.inspector(), ValueRenderer.Options.defaults());
    }
  }

  private JdiOracle.Snapshot mimir(
      final String fixture, final String marker, final boolean withThreads) {
    try (DebugTarget target = DebugTarget.start(fixture)) {
      target.awaitVmStarted();
      target
          .debugger
          .breakpoints()
          .setLine(FixtureSource.className(fixture), FixtureSource.line(fixture, marker));
      target.debugger.resume();
      final Stopped stop = target.nextStop();
      final ThreadMirror thread = target.debugger.vm().thread(stop.thread());

      final List<String> frames = new ArrayList<>();
      final List<Map<String, String>> locals = new ArrayList<>();
      for (final FrameMirror frame : thread.frames()) {
        final var described = target.debugger.describer().describe(frame.location());
        frames.add(
            described.className()
                + "."
                + described.methodName()
                + ":"
                + described.line().orElseThrow());
        final Map<String, String> variables = new TreeMap<>();
        for (final Variable variable : target.debugger.inspector().locals(frame)) {
          variables.put(
              variable.name(), variable.typeName() + "=" + normalize(target, variable.value()));
        }
        locals.add(variables);
      }
      final List<String> threadNames =
          withThreads
              ? target.debugger.vm().threads().stream()
                  .filter(t -> !t.isVirtual())
                  .map(ThreadMirror::name)
                  .sorted()
                  .toList()
              : List.of();
      return new JdiOracle.Snapshot(frames, locals, threadNames);
    }
  }

  /** Values and strings in full, objects and arrays reduced to their type, like the oracle. */
  private String normalize(final DebugTarget target, final TaggedValue value) {
    if (value instanceof ObjectValue object && !object.isNull() && object.tag() != Tag.STRING) {
      final Inspector inspector = target.debugger.inspector();
      final String className = inspector.className(object.id());
      return object.tag() == Tag.ARRAY
          ? className.replaceFirst("\\[\\]", "[" + inspector.arrayLength(object.id()) + "]")
          : className;
    }
    return renderers.of(target).render(value);
  }

  @Test
  void frames_and_locals_match_jdi_for_every_variable_kind() throws Exception {
    final JdiOracle.Snapshot expected = JdiOracle.snapshotAt("Locals", "inspect");

    final JdiOracle.Snapshot actual = mimir("Locals", "inspect", false);

    assertEquals(expected.frames(), actual.frames());
    assertEquals(expected.locals(), actual.locals());
    assertTrue(actual.locals().get(1).containsKey("bigArray"), actual.locals().toString());
  }

  @Test
  void platform_threads_match_jdi() throws Exception {
    final JdiOracle.Snapshot expected = JdiOracle.snapshotAt("Threads", "ready");

    final JdiOracle.Snapshot actual = mimir("Threads", "ready", true);

    assertEquals(
        userThreads(expected.platformThreadNames()), userThreads(actual.platformThreadNames()));
    assertTrue(userThreads(actual.platformThreadNames()).contains("worker-platform"));
  }

  // JIT compiler threads come and go with timing, so only threads the fixture owns are compared.
  private static List<String> userThreads(final List<String> names) {
    return names.stream().filter(n -> n.equals("main") || n.startsWith("worker")).toList();
  }
}
