package dev.ghiloufi.mimir.protocol;

import dev.ghiloufi.mimir.core.id.MethodId;
import dev.ghiloufi.mimir.core.id.ReferenceTypeId;
import dev.ghiloufi.mimir.protocol.command.VmCommands.TypeTag;
import java.util.Optional;

/** A position in code: a class, a method and a bytecode index, never a source line. */
public record Location(
    TypeTag typeTag, ReferenceTypeId classId, MethodId methodId, long codeIndex) {

  public static Location read(final JdwpReader in) {
    return new Location(
        TypeTag.fromCode(in.readUnsignedByte()),
        in.readReferenceTypeId(),
        in.readMethodId(),
        in.readLong());
  }

  /** The VM encodes "no location" (an uncaught exception has no catch site) as all zeros. */
  public static Optional<Location> readOptional(final JdwpReader in) {
    final int tag = in.readUnsignedByte();
    final ReferenceTypeId classId = in.readReferenceTypeId();
    final MethodId methodId = in.readMethodId();
    final long index = in.readLong();
    if (tag == 0 && classId.isNull() && methodId.isNull() && index == 0) {
      return Optional.empty();
    }
    return Optional.of(new Location(TypeTag.fromCode(tag), classId, methodId, index));
  }

  public void write(final JdwpWriter out) {
    out.writeByte(typeTag.code())
        .writeReferenceTypeId(classId)
        .writeMethodId(methodId)
        .writeLong(codeIndex);
  }
}
