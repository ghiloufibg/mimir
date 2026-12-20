package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.id.FieldId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.Location;
import dev.ghiloufi.mimir.protocol.event.EventKind;
import dev.ghiloufi.mimir.protocol.event.SuspendPolicy;
import java.util.List;

/** Commands of the EventRequest command set (15). */
public final class EventRequestCommands {

  public static final int COMMAND_SET = 15;

  private EventRequestCommands() {}

  /** Filters narrowing which events a request reports. */
  public sealed interface Modifier
      permits Modifier.Count,
          Modifier.ThreadOnly,
          Modifier.ClassMatch,
          Modifier.ClassExclude,
          Modifier.LocationOnly,
          Modifier.ExceptionOnly,
          Modifier.FieldOnly,
          Modifier.Step {

    void write(JdwpWriter out);

    record Count(int count) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(1).writeInt(count);
      }
    }

    record ThreadOnly(ThreadId thread) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(3).writeThreadId(thread);
      }
    }

    record ClassMatch(String pattern) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(5).writeString(pattern);
      }
    }

    record ClassExclude(String pattern) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(6).writeString(pattern);
      }
    }

    record LocationOnly(Location location) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(7);
        location.write(out);
      }
    }

    /** A null exception type (zero ID) matches every exception class. */
    record ExceptionOnly(ReferenceTypeId exceptionType, boolean caught, boolean uncaught)
        implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(8)
            .writeReferenceTypeId(exceptionType)
            .writeBoolean(caught)
            .writeBoolean(uncaught);
      }
    }

    record FieldOnly(ReferenceTypeId type, FieldId field) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(9).writeReferenceTypeId(type).writeFieldId(field);
      }
    }

    record Step(ThreadId thread, StepSize size, StepDepth depth) implements Modifier {
      @Override
      public void write(final JdwpWriter out) {
        out.writeByte(10).writeThreadId(thread).writeInt(size.code).writeInt(depth.code);
      }
    }
  }

  public enum StepSize {
    MIN(0),
    LINE(1);

    private final int code;

    StepSize(final int code) {
      this.code = code;
    }
  }

  public enum StepDepth {
    INTO(0),
    OVER(1),
    OUT(2);

    private final int code;

    StepDepth(final int code) {
      this.code = code;
    }
  }

  public record Set(EventKind kind, SuspendPolicy suspendPolicy, List<Modifier> modifiers)
      implements Command<Integer> {

    public Set {
      modifiers = List.copyOf(modifiers);
    }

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
      out.writeByte(kind.code()).writeByte(suspendPolicy.code()).writeInt(modifiers.size());
      modifiers.forEach(modifier -> modifier.write(out));
    }

    /** The request ID that later events carry. */
    @Override
    public Integer decodeReply(final JdwpReader in) {
      return in.readInt();
    }
  }

  public record Clear(EventKind kind, int requestId) implements Command<Ack> {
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
      out.writeByte(kind.code()).writeInt(requestId);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }
}
