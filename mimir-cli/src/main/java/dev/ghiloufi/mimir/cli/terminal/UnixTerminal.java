package dev.ghiloufi.mimir.cli.terminal;

import dev.ghiloufi.mimir.core.MimirUsageException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Optional;

/**
 * Raw mode through the C library's tcgetattr and tcsetattr, called with the foreign function API.
 * Only Linux and macOS are supported: Windows has no termios, so it keeps plain line input.
 */
public final class UnixTerminal implements RawTerminal {

  private static final int STDIN = 0;
  private static final int TCSANOW = 0;

  private final int fd;
  private final TermiosLayout layout;
  private final MethodHandle tcgetattr;
  private final MethodHandle tcsetattr;

  private UnixTerminal(
      final int fd,
      final TermiosLayout layout,
      final MethodHandle tcgetattr,
      final MethodHandle tcsetattr) {
    this.fd = fd;
    this.layout = layout;
    this.tcgetattr = tcgetattr;
    this.tcsetattr = tcsetattr;
  }

  /** Empty on unsupported systems and when standard input is not a terminal. */
  public static Optional<UnixTerminal> open() {
    return open(STDIN);
  }

  static Optional<UnixTerminal> open(final int fd) {
    final Optional<TermiosLayout> layout = TermiosLayout.forOs(System.getProperty("os.name"));
    if (layout.isEmpty()) {
      return Optional.empty();
    }
    try {
      final Linker linker = Linker.nativeLinker();
      final SymbolLookup libc = linker.defaultLookup();
      final MethodHandle isatty =
          linker.downcallHandle(
              libc.find("isatty").orElseThrow(),
              FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
      if ((int) isatty.invokeExact(fd) != 1) {
        return Optional.empty();
      }
      final MethodHandle get =
          linker.downcallHandle(
              libc.find("tcgetattr").orElseThrow(),
              FunctionDescriptor.of(
                  ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
      final MethodHandle set =
          linker.downcallHandle(
              libc.find("tcsetattr").orElseThrow(),
              FunctionDescriptor.of(
                  ValueLayout.JAVA_INT,
                  ValueLayout.JAVA_INT,
                  ValueLayout.JAVA_INT,
                  ValueLayout.ADDRESS));
      return Optional.of(new UnixTerminal(fd, layout.get(), get, set));
    } catch (final Throwable e) {
      // Anything that goes wrong while probing means "no raw terminal here": plain input still
      // works.
      return Optional.empty();
    }
  }

  @Override
  public Mode enterRaw() {
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment settings = arena.allocate(layout.size());
      if (read(settings) != 0) {
        throw new MimirUsageException("cannot read the terminal settings");
      }
      final byte[] original = settings.toArray(ValueLayout.JAVA_BYTE);
      layout.applyRaw(settings);
      if (write(settings) != 0) {
        throw new MimirUsageException("cannot switch the terminal to raw mode");
      }
      return new Restore(original);
    }
  }

  /** The terminal's local mode flags right now, for tests that check what raw mode changed. */
  long localFlags() {
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment settings = arena.allocate(layout.size());
      if (read(settings) != 0) {
        throw new MimirUsageException("cannot read the terminal settings");
      }
      return layout.localFlags(settings);
    }
  }

  TermiosLayout layout() {
    return layout;
  }

  private int read(final MemorySegment settings) {
    try {
      return (int) tcgetattr.invokeExact(fd, settings);
    } catch (final RuntimeException | Error e) {
      throw e;
    } catch (final Throwable e) {
      throw new IllegalStateException(e);
    }
  }

  private int write(final MemorySegment settings) {
    try {
      return (int) tcsetattr.invokeExact(fd, TCSANOW, settings);
    } catch (final RuntimeException | Error e) {
      throw e;
    } catch (final Throwable e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Puts the saved settings back. Safe to call twice and from another thread, such as a shutdown
   * hook.
   */
  private final class Restore implements Mode {
    private final byte[] original;
    private boolean closed;

    Restore(final byte[] original) {
      this.original = original;
    }

    @Override
    public synchronized void close() {
      if (closed) {
        return;
      }
      closed = true;
      try (Arena arena = Arena.ofConfined()) {
        final MemorySegment settings = arena.allocate(layout.size());
        settings.copyFrom(MemorySegment.ofArray(original));
        write(settings);
      }
    }
  }
}
