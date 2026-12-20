package dev.ghiloufi.mimir.protocol;

import dev.ghiloufi.mimir.core.MimirProtocolException;

/**
 * Byte widths of VM-defined IDs, announced by VirtualMachine.IDSizes. Zero means not negotiated.
 */
public record IdSizes(
    int fieldIdSize, int methodIdSize, int objectIdSize, int referenceTypeIdSize, int frameIdSize) {

  public static final IdSizes UNSET = new IdSizes(0, 0, 0, 0, 0);

  public IdSizes {
    requireWidth("field", fieldIdSize);
    requireWidth("method", methodIdSize);
    requireWidth("object", objectIdSize);
    requireWidth("referenceType", referenceTypeIdSize);
    requireWidth("frame", frameIdSize);
  }

  public static IdSizes uniform(final int width) {
    return new IdSizes(width, width, width, width, width);
  }

  private static void requireWidth(final String kind, final int width) {
    if (width < 0 || width > Long.BYTES) {
      throw new MimirProtocolException(
          "invalid " + kind + " ID size " + width + ", expected 0 to " + Long.BYTES);
    }
  }
}
