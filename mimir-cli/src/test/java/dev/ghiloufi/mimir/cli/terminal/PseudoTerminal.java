package dev.ghiloufi.mimir.cli.terminal;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

/**
 * A real pseudo-terminal pair on Linux: whatever is written to the master side arrives as if typed
 * on the slave, whose settings are the ones the code under test changes. Linux and macOS.
 */
final class PseudoTerminal implements AutoCloseable {

  private static final int O_RDWR = 2;
  private static final int LINUX_O_NOCTTY = 0x100;
  private static final int MACOS_O_NOCTTY = 0x20000;

  private static final Linker LINKER = Linker.nativeLinker();
  private static final SymbolLookup LIBC = LINKER.defaultLookup();

  private final int masterFd;
  private final int slaveFd;
  private final String slavePath;

  private PseudoTerminal(final int masterFd, final int slaveFd, final String slavePath) {
    this.masterFd = masterFd;
    this.slaveFd = slaveFd;
    this.slavePath = slavePath;
  }

  /** O_NOCTTY has a different value on each operating system, unlike O_RDWR. */
  static int noControllingTerminalFlag(final String osName) {
    if (osName.startsWith("Linux")) {
      return LINUX_O_NOCTTY;
    }
    if (osName.startsWith("Mac")) {
      return MACOS_O_NOCTTY;
    }
    throw new UnsupportedOperationException("no pseudo-terminal support for " + osName);
  }

  /** True where the pseudo-terminal helper can run. */
  static boolean isSupported(final String osName) {
    return osName.startsWith("Linux") || osName.startsWith("Mac");
  }

  private static int noControllingTerminal() {
    return noControllingTerminalFlag(System.getProperty("os.name"));
  }

  static PseudoTerminal open() throws Throwable {
    final int master =
        (int)
            call("posix_openpt", intFn(ValueLayout.JAVA_INT))
                .invokeExact(O_RDWR | noControllingTerminal());
    check(master, "posix_openpt");
    check((int) call("grantpt", intFn(ValueLayout.JAVA_INT)).invokeExact(master), "grantpt");
    check((int) call("unlockpt", intFn(ValueLayout.JAVA_INT)).invokeExact(master), "unlockpt");
    final MemorySegment name =
        (MemorySegment)
            call("ptsname", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT))
                .invokeExact(master);
    final String path = name.reinterpret(256).getString(0);
    try (Arena arena = Arena.ofConfined()) {
      // open() is variadic in C: its optional mode argument must be declared as such.
      final MethodHandle open =
          LINKER.downcallHandle(
              LIBC.find("open").orElseThrow(),
              FunctionDescriptor.of(
                  ValueLayout.JAVA_INT,
                  ValueLayout.ADDRESS,
                  ValueLayout.JAVA_INT,
                  ValueLayout.JAVA_INT),
              Linker.Option.firstVariadicArg(2));
      final int slave =
          (int) open.invokeExact(arena.allocateFrom(path), O_RDWR | noControllingTerminal(), 0);
      check(slave, "open " + path);
      return new PseudoTerminal(master, slave, path);
    }
  }

  int slaveFd() {
    return slaveFd;
  }

  String slavePath() {
    return slavePath;
  }

  /** Types these bytes: they show up on the slave's input like keystrokes. */
  void type(final byte[] bytes) throws Throwable {
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment buffer = arena.allocate(bytes.length);
      buffer.copyFrom(MemorySegment.ofArray(bytes));
      final long written =
          (long)
              call(
                      "write",
                      FunctionDescriptor.of(
                          ValueLayout.JAVA_LONG,
                          ValueLayout.JAVA_INT,
                          ValueLayout.ADDRESS,
                          ValueLayout.JAVA_LONG))
                  .invokeExact(masterFd, buffer, (long) bytes.length);
      if (written != bytes.length) {
        throw new IllegalStateException("short write to the pseudo-terminal: " + written);
      }
    }
  }

  void type(final String text) throws Throwable {
    type(text.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public void close() {
    try {
      final MethodHandle close = call("close", intFn(ValueLayout.JAVA_INT));
      final int ignoredSlave = (int) close.invokeExact(slaveFd);
      final int ignoredMaster = (int) close.invokeExact(masterFd);
    } catch (final Throwable e) {
      throw new IllegalStateException(e);
    }
  }

  private static MethodHandle call(final String name, final FunctionDescriptor descriptor) {
    return LINKER.downcallHandle(LIBC.find(name).orElseThrow(), descriptor);
  }

  private static FunctionDescriptor intFn(final java.lang.foreign.MemoryLayout... arguments) {
    return FunctionDescriptor.of(ValueLayout.JAVA_INT, arguments);
  }

  private static void check(final int result, final String what) {
    if (result < 0) {
      throw new IllegalStateException(what + " failed with " + result);
    }
  }
}
