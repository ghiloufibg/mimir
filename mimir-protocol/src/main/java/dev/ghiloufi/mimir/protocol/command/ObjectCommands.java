package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;

/** Commands of the ObjectReference (9) and StringReference (10) command sets. */
public final class ObjectCommands {

  public static final int OBJECT_COMMAND_SET = 9;
  public static final int STRING_COMMAND_SET = 10;

  private ObjectCommands() {}

  public record TypeOfObject(TypeTag typeTag, ReferenceTypeId typeId) {}

  public record ReferenceType(ObjectId object) implements Command<TypeOfObject> {
    @Override
    public int commandSet() {
      return OBJECT_COMMAND_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object);
    }

    @Override
    public TypeOfObject decodeReply(final JdwpReader in) {
      return new TypeOfObject(TypeTag.fromCode(in.readUnsignedByte()), in.readReferenceTypeId());
    }
  }

  /** Stops the VM from collecting the object until {@link EnableCollection}. */
  public record DisableCollection(ObjectId object) implements Command<Ack> {
    @Override
    public int commandSet() {
      return OBJECT_COMMAND_SET;
    }

    @Override
    public int command() {
      return 7;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record EnableCollection(ObjectId object) implements Command<Ack> {
    @Override
    public int commandSet() {
      return OBJECT_COMMAND_SET;
    }

    @Override
    public int command() {
      return 8;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object);
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }

  public record IsCollected(ObjectId object) implements Command<Boolean> {
    @Override
    public int commandSet() {
      return OBJECT_COMMAND_SET;
    }

    @Override
    public int command() {
      return 9;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(object);
    }

    @Override
    public Boolean decodeReply(final JdwpReader in) {
      return in.readBoolean();
    }
  }

  public record StringValue(ObjectId string) implements Command<String> {
    @Override
    public int commandSet() {
      return STRING_COMMAND_SET;
    }

    @Override
    public int command() {
      return 1;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeObjectId(string);
    }

    @Override
    public String decodeReply(final JdwpReader in) {
      return in.readString();
    }
  }
}
