package dev.ghiloufi.mimir.core;

/** Converts JVM type signatures such as Ljava/lang/String; or [I into source-style names. */
public final class TypeNames {

  private TypeNames() {}

  public static String fromSignature(final String signature) {
    int dimensions = 0;
    while (dimensions < signature.length() && signature.charAt(dimensions) == '[') {
      dimensions++;
    }
    final String element = signature.substring(dimensions);
    final String base =
        switch (element) {
          case "B" -> "byte";
          case "C" -> "char";
          case "D" -> "double";
          case "F" -> "float";
          case "I" -> "int";
          case "J" -> "long";
          case "S" -> "short";
          case "Z" -> "boolean";
          case "V" -> "void";
          default -> objectName(element);
        };
    return base + "[]".repeat(dimensions);
  }

  private static String objectName(final String element) {
    if (element.length() > 2 && element.startsWith("L") && element.endsWith(";")) {
      return element.substring(1, element.length() - 1).replace('/', '.');
    }
    return element;
  }
}
