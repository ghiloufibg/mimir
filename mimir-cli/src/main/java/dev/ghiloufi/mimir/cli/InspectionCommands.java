package dev.ghiloufi.mimir.cli;

import dev.ghiloufi.mimir.core.MimirCommandException;
import dev.ghiloufi.mimir.core.MimirUsageException;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.debug.Debugger;
import dev.ghiloufi.mimir.debug.Inspector.Variable;
import dev.ghiloufi.mimir.debug.LocationDescriber.Described;
import dev.ghiloufi.mimir.debug.SourceFinder;
import dev.ghiloufi.mimir.debug.ValueRenderer;
import dev.ghiloufi.mimir.model.FanOut;
import dev.ghiloufi.mimir.model.FrameMirror;
import dev.ghiloufi.mimir.model.ThreadMirror;
import dev.ghiloufi.mimir.protocol.JdwpError;
import dev.ghiloufi.mimir.protocol.command.ThreadCommands.ThreadStatus;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Commands that look at the stopped program without changing it. */
final class InspectionCommands {

  private static final int DEFAULT_FRAME_LIMIT = 20;
  private static final int DEFAULT_THREAD_LIMIT = 20;
  private static final int SOURCE_CONTEXT = 5;
  private static final Duration FAN_OUT_DEADLINE = Duration.ofSeconds(10);

  private final Debugger debugger;
  private final PrintStream out;
  private final SourceFinder sources;
  private final Supplier<Optional<ThreadId>> stoppedThread;
  private final ValueRenderer renderer;
  private int selectedFrame;

  InspectionCommands(
      final Debugger debugger,
      final PrintStream out,
      final SourceFinder sources,
      final Supplier<Optional<ThreadId>> stoppedThread) {
    this.debugger = debugger;
    this.out = out;
    this.sources = sources;
    this.stoppedThread = stoppedThread;
    this.renderer = new ValueRenderer(debugger.inspector(), ValueRenderer.Options.defaults());
  }

  int selectedFrame() {
    return selectedFrame;
  }

  /** A new stop starts at the innermost frame again. */
  void onStop() {
    selectedFrame = 0;
  }

  void where(final List<String> args) {
    final int limit = args.isEmpty() ? DEFAULT_FRAME_LIMIT : parsePositive(args.get(0), "count");
    final ThreadMirror thread = stoppedThreadMirror();
    guard(
        () -> {
          final int total = thread.frameCount();
          final List<FrameMirror> frames = thread.frames(0, Math.min(total, limit));
          for (int i = 0; i < frames.size(); i++) {
            out.printf("#%d  %s%n", i, debugger.describer().describe(frames.get(i).location()));
          }
          if (total > frames.size()) {
            out.printf("... %d more frames (where %d shows more)%n", total - frames.size(), total);
          }
        });
  }

  void frame(final List<String> args) {
    if (args.size() != 1) {
      throw new MimirUsageException("usage: frame <number>");
    }
    final int index = parseNonNegative(args.get(0), "frame number");
    guard(
        () -> {
          final FrameMirror frame = frameAt(index);
          selectedFrame = index;
          final Described described = debugger.describer().describe(frame.location());
          out.printf("#%d  %s%n", index, described);
          printSourceLine(described);
        });
  }

  void locals(final List<String> args) {
    guard(
        () -> {
          final FrameMirror frame = frameAt(selectedFrame);
          final List<String> lines = new ArrayList<>();
          debugger
              .inspector()
              .thisObject(frame)
              .ifPresent(self -> lines.add("this = " + renderer.render(self)));
          for (final Variable variable : debugger.inspector().locals(frame)) {
            lines.add(variable.name() + " = " + renderer.render(variable.value()));
          }
          out.println(lines.isEmpty() ? "No locals" : String.join(System.lineSeparator(), lines));
        });
  }

  void list(final List<String> args) {
    guard(
        () -> {
          final Described described =
              debugger.describer().describe(frameAt(selectedFrame).location());
          if (described.line().isEmpty()) {
            throw new MimirUsageException(
                "no line information for this frame (the class was compiled without -g)");
          }
          final String file = described.file().orElse(null);
          final Optional<Path> found =
              file == null ? Optional.empty() : sources.find(described.className(), file);
          if (found.isEmpty()) {
            throw new MimirUsageException(
                "source not found: %s (searched %s)".formatted(file, sources.roots()));
          }
          final List<String> lines = sources.read(found.get()).orElseThrow();
          final int current = described.line().getAsInt();
          final int from = Math.max(1, current - SOURCE_CONTEXT);
          final int to = Math.min(lines.size(), current + SOURCE_CONTEXT);
          for (int number = from; number <= to; number++) {
            out.printf(
                "%4d %s %s%n", number, number == current ? "=>" : "  ", lines.get(number - 1));
          }
        });
  }

  void threads(final List<String> args) {
    boolean showVirtual = false;
    int limit = DEFAULT_THREAD_LIMIT;
    for (int i = 0; i < args.size(); i++) {
      switch (args.get(i)) {
        case "--virtual" -> showVirtual = true;
        case "--limit" -> {
          if (i + 1 >= args.size()) {
            throw new MimirUsageException("--limit needs a number");
          }
          limit = parsePositive(args.get(++i), "limit");
        }
        default -> throw new MimirUsageException("usage: threads [--virtual] [--limit <n>]");
      }
    }
    final List<ThreadMirror> all = debugger.vm().threads();
    final List<Boolean> virtualFlags = FanOut.map(all, ThreadMirror::isVirtual, FAN_OUT_DEADLINE);
    final List<ThreadMirror> platform = new ArrayList<>();
    final List<ThreadMirror> virtual = new ArrayList<>();
    for (int i = 0; i < all.size(); i++) {
      (virtualFlags.get(i) ? virtual : platform).add(all.get(i));
    }
    final List<ThreadStatus> statuses =
        FanOut.map(platform, ThreadMirror::status, FAN_OUT_DEADLINE);
    for (int i = 0; i < platform.size(); i++) {
      printThread(platform.get(i), statuses.get(i));
    }
    if (showVirtual) {
      final List<ThreadMirror> shown = virtual.subList(0, Math.min(limit, virtual.size()));
      shown.forEach(thread -> printThread(thread, thread.status()));
      if (virtual.size() > shown.size()) {
        out.printf("... %d more virtual threads%n", virtual.size() - shown.size());
      }
    } else if (!virtual.isEmpty()) {
      out.printf(
          "%d virtual threads (threads --virtual [--limit <n>] lists them)%n", virtual.size());
    }
  }

  private void printThread(final ThreadMirror thread, final ThreadStatus status) {
    out.printf(
        "#%d  %-30s %s%s%n",
        thread.id().value(),
        thread.name(),
        status.state(),
        status.suspended() ? " (suspended)" : "");
  }

  private void printSourceLine(final Described described) {
    if (described.line().isEmpty() || described.file().isEmpty()) {
      return;
    }
    sources
        .find(described.className(), described.file().get())
        .flatMap(sources::read)
        .filter(lines -> described.line().getAsInt() <= lines.size())
        .ifPresent(
            lines ->
                out.printf(
                    "%4d     %s%n",
                    described.line().getAsInt(), lines.get(described.line().getAsInt() - 1)));
  }

  private FrameMirror frameAt(final int index) {
    final List<FrameMirror> window;
    try {
      window = stoppedThreadMirror().frames(index, 1);
    } catch (final MimirCommandException e) {
      final JdwpError error = JdwpError.fromCode(e.errorCode());
      if (error == JdwpError.INVALID_INDEX || error == JdwpError.NO_MORE_FRAMES) {
        throw new MimirUsageException("no frame #" + index, e);
      }
      throw e;
    }
    if (window.isEmpty()) {
      throw new MimirUsageException("no frame #" + index);
    }
    return window.get(0);
  }

  private ThreadMirror stoppedThreadMirror() {
    return debugger
        .vm()
        .thread(
            stoppedThread
                .get()
                .orElseThrow(() -> new MimirUsageException("the program is not stopped")));
  }

  /** The VM refuses to inspect a running thread. Say what that means instead of an error code. */
  private void guard(final Runnable action) {
    try {
      action.run();
    } catch (final MimirCommandException e) {
      if (JdwpError.fromCode(e.errorCode()) == JdwpError.THREAD_NOT_SUSPENDED) {
        throw new MimirUsageException("the thread is running, so there is nothing to inspect", e);
      }
      throw e;
    }
  }

  private static int parsePositive(final String text, final String what) {
    final int value = parseNonNegative(text, what);
    if (value < 1) {
      throw new MimirUsageException(what + " must be at least 1");
    }
    return value;
  }

  private static int parseNonNegative(final String text, final String what) {
    try {
      final int value = Integer.parseInt(text);
      if (value < 0) {
        throw new MimirUsageException(what + " must not be negative");
      }
      return value;
    } catch (final NumberFormatException e) {
      throw new MimirUsageException(what + " must be a number, got '" + text + "'", e);
    }
  }
}
