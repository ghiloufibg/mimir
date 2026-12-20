package dev.ghiloufi.mimir.eval;

import dev.ghiloufi.mimir.core.TypeNames;

/** Helpers over JVM type signatures such as I, Ljava/lang/String; and [I. */
final class TypeSignatures {

  private TypeSignatures() {}

  static boolean isPrimitive(final String signature) {
    return signature.length() == 1;
  }

  static boolean isArray(final String signature) {
    return signature.startsWith("[");
  }

  static String display(final String signature) {
    return TypeNames.fromSignature(signature);
  }

  static String elementOf(final String arraySignature) {
    return arraySignature.substring(1);
  }

  static String ofClassName(final String className) {
    return "L" + className.replace('.', '/') + ";";
  }
}
