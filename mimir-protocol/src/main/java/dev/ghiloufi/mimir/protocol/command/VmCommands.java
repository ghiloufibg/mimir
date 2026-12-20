package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.core.id.ThreadId;
import dev.ghiloufi.mimir.protocol.IdSizes;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Commands of the VirtualMachine command set (1). */
public final class VmCommands {

  public static final int COMMAND_SET = 1;

  private VmCommands() {}

  public record VmVersion(
      String description, int jdwpMajor, int jdwpMinor, String vmVersion, String vmName) {}

  public enum TypeTag {
    CLASS(1),
    INTERFACE(2),
    ARRAY(3);

    private final int code;

    TypeTag(final int code) {
      this.code = code;
    }

    public int code() {
      return code;
    }

    public static TypeTag fromCode(final int code) {
      for (final TypeTag tag : values()) {
        if (tag.code == code) {
          return tag;
        }
      }
      throw new MimirProtocolException("unknown type tag " + code);
    }
  }

  public enum ClassStatus {
    VERIFIED(1),
    PREPARED(2),
    INITIALIZED(4),
    ERROR(8);

    private final int bit;

    ClassStatus(final int bit) {
      this.bit = bit;
    }

    public static Set<ClassStatus> fromBits(final int bits) {
      final Set<ClassStatus> result = EnumSet.noneOf(ClassStatus.class);
      for (final ClassStatus status : values()) {
        if ((bits & status.bit) != 0) {
          result.add(status);
        }
      }
      return Set.copyOf(result);
    }
  }

  public record ClassInfo(
      TypeTag typeTag,
      ReferenceTypeId typeId,
      String signature,
      String genericSignature,
      Set<ClassStatus> status) {}

  /** Declaration order is the wire order of the CapabilitiesNew reply. */
  public enum Capability {
    CAN_WATCH_FIELD_MODIFICATION,
    CAN_WATCH_FIELD_ACCESS,
    CAN_GET_BYTECODES,
    CAN_GET_SYNTHETIC_ATTRIBUTE,
    CAN_GET_OWNED_MONITOR_INFO,
    CAN_GET_CURRENT_CONTENDED_MONITOR,
    CAN_GET_MONITOR_INFO,
    CAN_REDEFINE_CLASSES,
    CAN_ADD_METHOD,
    CAN_UNRESTRICTEDLY_REDEFINE_CLASSES,
    CAN_POP_FRAMES,
    CAN_USE_INSTANCE_FILTERS,
    CAN_GET_SOURCE_DEBUG_EXTENSION,
    CAN_REQUEST_VM_DEATH_EVENT,
    CAN_SET_DEFAULT_STRATUM,
    CAN_GET_INSTANCE_INFO,
    CAN_REQUEST_MONITOR_EVENTS,
    CAN_GET_MONITOR_FRAME_INFO,
    CAN_USE_SOURCE_NAME_FILTERS,
    CAN_GET_CONSTANT_POOL,
    CAN_FORCE_EARLY_RETURN
  }

  public record Capabilities(Set<Capability> supported) {

    public Capabilities {
      supported = Set.copyOf(supported);
    }

    public boolean has(final Capability capability) {
      return supported.contains(capability);
    }
  }

  public record Version() implements Command<VmVersion> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public VmVersion decodeReply(final JdwpReader in) {
      final String description = in.readString();
      final int major = in.readInt();
      final int minor = in.readInt();
      return new VmVersion(description, major, minor, in.readString(), in.readString());
    }
  }

  /** Must be the first command after the handshake: every other codec depends on its reply. */
  public record IdSizesQuery() implements Command<IdSizes> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 7;
    }

    @Override
    public IdSizes decodeReply(final JdwpReader in) {
      return new IdSizes(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
    }
  }

  public record AllThreads() implements Command<List<ThreadId>> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 4;
    }

    @Override
    public List<ThreadId> decodeReply(final JdwpReader in) {
      final int count = in.readCount(Math.max(1, in.sizes().objectIdSize()));
      final List<ThreadId> threads = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        threads.add(in.readThreadId());
      }
      return List.copyOf(threads);
    }
  }

  public record AllClassesWithGeneric() implements Command<List<ClassInfo>> {
    private static final int MIN_BYTES_PER_CLASS = 1 + 1 + 4 + 4 + 4;

    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 20;
    }

    @Override
    public List<ClassInfo> decodeReply(final JdwpReader in) {
      final int count = in.readCount(MIN_BYTES_PER_CLASS);
      final List<ClassInfo> classes = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        final TypeTag tag = TypeTag.fromCode(in.readUnsignedByte());
        final ReferenceTypeId id = in.readReferenceTypeId();
        final String signature = in.readString();
        final String generic = in.readString();
        classes.add(new ClassInfo(tag, id, signature, generic, ClassStatus.fromBits(in.readInt())));
      }
      return List.copyOf(classes);
    }
  }

  public record CapabilitiesNew() implements Command<Capabilities> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 17;
    }

    // Older VMs send fewer flags and newer ones may send more: unknown trailing flags are ignored
    // and missing ones count as unsupported.
    @Override
    public Capabilities decodeReply(final JdwpReader in) {
      final Set<Capability> supported = EnumSet.noneOf(Capability.class);
      for (final Capability capability : Capability.values()) {
        if (in.remaining() == 0) {
          break;
        }
        if (in.readBoolean()) {
          supported.add(capability);
        }
      }
      return new Capabilities(supported);
    }
  }

  public record Suspend() implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 8;
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record Resume() implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 9;
    }

    @Override
    public boolean resumesExecution() {
      return true;
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record Dispose() implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 6;
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record Exit(int exitCode) implements Command<Ack> {
    @Override
    public int commandSet() {
      return COMMAND_SET;
    }

    @Override
    public int command() {
      return 10;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeInt(exitCode);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }
}
