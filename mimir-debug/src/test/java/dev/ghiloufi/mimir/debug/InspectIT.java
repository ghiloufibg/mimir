package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirStaleHandleException;
import dev.ghiloufi.mimir.debug.DebuggerEvent.Stopped;
import dev.ghiloufi.mimir.debug.Inspector.Variable;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.model.ThreadMirror;
import dev.ghiloufi.mimir.protocol.command.EventRequestCommands.StepDepth;
import dev.ghiloufi.mimir.protocol.command.ObjectCommands;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InspectIT {

  private static Stopped stopAt(
      final DebugTarget target, final String fixture, final String marker) {
    target.awaitVmStarted();
    target
        .debugger
        .breakpoints()
        .setLine(FixtureSource.className(fixture), FixtureSource.line(fixture, marker));
    target.debugger.resume();
    return target.nextStop();
  }

  private static List<FrameMirror> frames(final DebugTarget target, final Stopped stop) {
    return target.debugger.vm().thread(stop.thread()).frames();
  }

  private static Map<String, String> renderedLocals(
      final DebugTarget target, final FrameMirror frame) {
    final ValueRenderer renderer =
        new ValueRenderer(target.debugger.inspector(), ValueRenderer.Options.defaults());
    final Map<String, String> rendered = new LinkedHashMap<>();
    for (final Variable variable : target.debugger.inspector().locals(frame)) {
      rendered.put(variable.name(), renderer.render(variable.value()));
    }
    return rendered;
  }

  @Test
  void locals_of_every_kind_render_as_expected() {
    try (DebugTarget target = DebugTarget.start("Locals")) {
      final Stopped stop = stopAt(target, "Locals", "here");

      final Map<String, String> locals = renderedLocals(target, frames(target, stop).get(0));

      assertEquals("42", locals.get("count"));
      assertEquals("9000000000", locals.get("big"));
      assertEquals("2.5", locals.get("ratio"));
      assertEquals("1.5", locals.get("small"));
      assertEquals("true", locals.get("flag"));
      assertEquals("'q'", locals.get("letter"));
      assertEquals("-5", locals.get("tiny"));
      assertEquals("300", locals.get("mid"));
      assertEquals("\"hello\\nworld\"", locals.get("text"));
      assertEquals("null", locals.get("nothing"));
      assertEquals("int[3] {1, 2, 3}", locals.get("numbers"));
      assertEquals("java.lang.String[3] {\"a\", null, \"c\"}", locals.get("words"));
      assertEquals("int[25] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, ... (15 more)}", locals.get("bigArray"));
    }
  }

  @Test
  void objects_show_inherited_fields_and_cycles_are_marked() {
    try (DebugTarget target = DebugTarget.start("Locals")) {
      final Stopped stop = stopAt(target, "Locals", "here");
      final FrameMirror frame = frames(target, stop).get(0);
      final Map<String, String> locals = renderedLocals(target, frame);

      final String first = locals.get("first");
      assertTrue(first.contains("name=\"first\""), first);
      assertTrue(first.contains("name=\"second\""), first);
      assertTrue(first.contains("<cycle>"), first);

      final String child = locals.get("child");
      assertTrue(child.contains("label=\"child\""), child);
      assertTrue(child.contains("nothing=null"), child);
      assertTrue(child.contains("baseValue=7"), child);
      assertTrue(!child.contains("counter"), "static fields are not instance state: " + child);
    }
  }

  @Test
  void static_fields_are_read_separately_from_instance_fields() {
    try (DebugTarget target = DebugTarget.start("Locals")) {
      final Stopped stop = stopAt(target, "Locals", "here");
      final Inspector inspector = target.debugger.inspector();
      final ObjectValue child =
          (ObjectValue)
              inspector.locals(frames(target, stop).get(0)).stream()
                  .filter(v -> v.name().equals("child"))
                  .findFirst()
                  .orElseThrow()
                  .value();
      final var type = target.debugger.session().send(new ObjectCommands.ReferenceType(child.id()));

      final List<Variable> statics = inspector.staticFields(type.typeId());

      assertEquals(1, statics.size());
      assertEquals("counter", statics.get(0).name());
      assertEquals(
          "3",
          new ValueRenderer(inspector, ValueRenderer.Options.defaults())
              .render(statics.get(0).value()));
    }
  }

  @Test
  void arguments_and_caller_frames_are_readable_and_static_methods_have_no_this() {
    try (DebugTarget target = DebugTarget.start("Locals")) {
      final Stopped stop = stopAt(target, "Locals", "inspect");
      final List<FrameMirror> frames = frames(target, stop);

      assertEquals(2, frames.size());
      final Map<String, String> inner = renderedLocals(target, frames.get(0));
      assertEquals("42", inner.get("number"));
      assertEquals("\"hello\\nworld\"", inner.get("name"));
      assertEquals("84", inner.get("doubled"));
      assertEquals(Optional.empty(), target.debugger.inspector().thisObject(frames.get(0)));

      final Map<String, String> outer = renderedLocals(target, frames.get(1));
      assertEquals("42", outer.get("count"));
      assertEquals("'q'", outer.get("letter"));
    }
  }

  @Test
  void frames_become_stale_when_the_thread_resumes() {
    try (DebugTarget target = DebugTarget.start("Locals")) {
      final Stopped stop = stopAt(target, "Locals", "inspect");
      final FrameMirror before = frames(target, stop).get(0);
      assertEquals("42", renderedLocals(target, before).get("number"));

      target.debugger.step(stop.thread(), StepDepth.OVER);
      target.nextStop();

      assertThrows(
          MimirStaleHandleException.class, () -> target.debugger.inspector().locals(before));
      assertEquals("42", renderedLocals(target, frames(target, stop).get(0)).get("number"));
    }
  }

  @Test
  void class_compiled_without_debug_info_exposes_only_numbered_arguments(@TempDir final Path dir)
      throws IOException {
    final Path source =
        Path.of(System.getProperty("fixtures.src.dir"))
            .resolve("dev/ghiloufi/mimir/fixtures/Crash.java");
    final int status =
        ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-g:none", "-d", dir.toString(), source.toString());
    assertEquals(0, status);

    try (DebugTarget target =
        DebugTarget.startOn(dir.toString(), FixtureSource.className("Crash"))) {
      target.awaitVmStarted();
      target.debugger.breakpoints().setException(Optional.empty(), false, true);
      target.debugger.resume();
      final Stopped stop = target.nextStop();

      final Map<String, String> locals = renderedLocals(target, frames(target, stop).get(0));

      assertEquals("{arg0=7, arg1=\"failed with \"}", locals.toString());
    }
  }

  @Test
  void threads_are_told_apart_into_platform_and_virtual() {
    try (DebugTarget target = DebugTarget.start("Threads")) {
      stopAt(target, "Threads", "ready");

      final List<ThreadMirror> threads = target.debugger.vm().threads();
      final List<String> platform =
          threads.stream().filter(t -> !t.isVirtual()).map(ThreadMirror::name).toList();
      final List<String> virtual =
          threads.stream()
              .filter(ThreadMirror::isVirtual)
              .map(ThreadMirror::name)
              .sorted()
              .toList();

      assertTrue(platform.contains("main"), platform.toString());
      assertTrue(platform.contains("worker-platform"), platform.toString());
      assertEquals(List.of("virtual-0", "virtual-1", "virtual-2"), virtual);
    }
  }
}
