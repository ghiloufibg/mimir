package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import java.util.ArrayList;
import java.util.List;

/** Commands of the ReferenceType (2) and Method (6) command sets. */
public final class ClassCommands {

  public static final int REFERENCE_TYPE_SET = 2;
  public static final int METHOD_SET = 6;

  private ClassCommands() {}

  public record MethodInfo(MethodId id, String name, String signature, int modifiers) {}

  /** One line table row: code from this index on belongs to the source line. */
  public record LineEntry(long codeIndex, int line) {}

  public record LineTable(long start, long end, List<LineEntry> entries) {
    public LineTable {
      entries = List.copyOf(entries);
    }
  }

  public record Signature(ReferenceTypeId type) implements Command<String> {
    @Override
    public int commandSet() {
      return REFERENCE_TYPE_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public String decodeReply(final JdwpReader in) {
      return in.readString();
    }
  }

  /** Fails with ABSENT_INFORMATION when the class has no source file attribute. */
  public record SourceFile(ReferenceTypeId type) implements Command<String> {
    @Override
    public int commandSet() {
      return REFERENCE_TYPE_SET;
    }

    @Override
    public int command() {
      return 7;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public String decodeReply(final JdwpReader in) {
      return in.readString();
    }
  }

  public record Methods(ReferenceTypeId type) implements Command<List<MethodInfo>> {
    private static final int MIN_BYTES_PER_METHOD = 4 + 4 + 4;

    @Override
    public int commandSet() {
      return REFERENCE_TYPE_SET;
    }

    @Override
    public int command() {
      return 5;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type);
    }

    @Override
    public List<MethodInfo> decodeReply(final JdwpReader in) {
      final int count = in.readCount(MIN_BYTES_PER_METHOD + in.sizes().methodIdSize());
      final List<MethodInfo> methods = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        methods.add(
            new MethodInfo(in.readMethodId(), in.readString(), in.readString(), in.readInt()));
      }
      return List.copyOf(methods);
    }
  }

  /**
   * Fails with ABSENT_INFORMATION for classes compiled without line numbers and with NATIVE_METHOD
   * for native methods.
   */
  public record LineTableOf(ReferenceTypeId type, MethodId method) implements Command<LineTable> {
    private static final int BYTES_PER_ENTRY = 8 + 4;

    @Override
    public int commandSet() {
      return METHOD_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeReferenceTypeId(type).writeMethodId(method);
    }

    @Override
    public LineTable decodeReply(final JdwpReader in) {
      final long start = in.readLong();
      final long end = in.readLong();
      final int count = in.readCount(BYTES_PER_ENTRY);
      final List<LineEntry> entries = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        entries.add(new LineEntry(in.readLong(), in.readInt()));
      }
      return new LineTable(start, end, entries);
    }
  }
}
