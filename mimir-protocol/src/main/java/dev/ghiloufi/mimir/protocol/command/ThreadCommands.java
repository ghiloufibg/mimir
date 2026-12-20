package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.FrameId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import java.util.ArrayList;
import java.util.List;

/** Commands of the ThreadReference command set (11). */
public final class ThreadCommands {

  public static final int COMMAND_SET = 11;

  private ThreadCommands() {}

  public enum RunState {
    ZOMBIE(0),
    RUNNING(1),
    SLEEPING(2),
    MONITOR(3),
    WAIT(4);

    private final int code;

    RunState(final int code) {
      this.code = code;
    }

    public static RunState fromCode(final int code) {
      for (final RunState state : values()) {
        if (state.code == code) {
          return state;
        }
      }
      throw new MimirProtocolException("unknown thread status " + code);
    }
  }

  public record ThreadStatus(RunState state, boolean suspended) {}

  /** A frame as listed by the VM. The ID is only valid while the thread stays suspended. */
  public record FrameInfo(FrameId frameId, Location location) {}

  public record Name(ThreadId thread) implements Command<String> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public String decodeReply(final JdwpReader in) {
      return in.readString();
    }
  }

  public record Suspend(ThreadId thread) implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 2;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record Resume(ThreadId thread) implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 3;
    }

    @Override
    public boolean resumesExecution() {
      return true;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record Status(ThreadId thread) implements Command<ThreadStatus> {
    private static final int SUSPEND_STATUS_SUSPENDED = 1;

    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 4;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public ThreadStatus decodeReply(final JdwpReader in) {
      final RunState state = RunState.fromCode(in.readInt());
      final boolean suspended = (in.readInt() & SUSPEND_STATUS_SUSPENDED) != 0;
      return new ThreadStatus(state, suspended);
    }
  }

  public record Frames(ThreadId thread, int startFrame, int length)
      implements Command<List<FrameInfo>> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 6;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread).writeInt(startFrame).writeInt(length);
    }

    @Override
    public List<FrameInfo> decodeReply(final JdwpReader in) {
      final int minBytesPerFrame = Math.max(1, in.sizes().frameIdSize()) + 1;
      final int count = in.readCount(minBytesPerFrame);
      final List<FrameInfo> frames = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        frames.add(new FrameInfo(in.readFrameId(), Location.read(in)));
      }
      return List.copyOf(frames);
    }
  }

  public record FrameCount(ThreadId thread) implements Command<Integer> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 7;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public Integer decodeReply(final JdwpReader in) {
      return in.readInt();
    }
  }

  public record SuspendCount(ThreadId thread) implements Command<Integer> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 12;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public Integer decodeReply(final JdwpReader in) {
      return in.readInt();
    }
  }

  public record IsVirtual(ThreadId thread) implements Command<Boolean> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 15;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeThreadId(thread);
    }

    @Override
    public Boolean decodeReply(final JdwpReader in) {
      return in.readBoolean();
    }
  }
}
