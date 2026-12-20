package dev.ghiloufi.mimir.protocol.command;

import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.JdwpReader;
import dev.ghiloufi.mimir.protocol.JdwpWriter;
import java.util.Arrays;
import java.util.List;

/** Hot swap: VirtualMachine.RedefineClasses. Needs the canRedefineClasses capability. */
public final class RedefineCommands {

  private RedefineCommands() {}

  public record ClassDefinition(ReferenceTypeId type, byte[] classFile) {
    public ClassDefinition {
      classFile = classFile.clone();
    }

    @Override
    public byte[] classFile() {
      return classFile.clone();
    }

    @Override
    public boolean equals(final Object other) {
      return other instanceof ClassDefinition that
          && type.equals(that.type)
          && Arrays.equals(classFile, that.classFile);
    }

    @Override
    public int hashCode() {
      return 31 * type.hashCode() + Arrays.hashCode(classFile);
    }

    @Override
    public String toString() {
      return "ClassDefinition[type=%s, %d bytes]".formatted(type, classFile.length);
    }
  }

  public record RedefineClasses(List<ClassDefinition> definitions) implements Command<Ack> {
    public RedefineClasses {
      definitions = List.copyOf(definitions);
    }

    @Override
    public int commandSet() {
      return 1;
    }

    @Override
    public int command() {
      return 18;
    }

    @Override
    public void encode(final JdwpWriter out) {
      out.writeInt(definitions.size());
      for (final ClassDefinition definition : definitions) {
        final byte[] bytes = definition.classFile();
        out.writeReferenceTypeId(definition.type()).writeInt(bytes.length).writeBytes(bytes);
      }
    }

    @Override
    public Ack decodeReply(final JdwpReader in) {
      return Ack.INSTANCE;
    }
  }
}
