package dev.ghiloufi.mimir.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TypeNamesTest {

  @ParameterizedTest
  @CsvSource({
    "Ljava/lang/String;,java.lang.String",
    "I,int",
    "Z,boolean",
    "[I,int[]",
    "[[Ljava/util/List;,java.util.List[][]",
    "Ldev/Outer$Inner;,dev.Outer$Inner",
    "V,void"
  })
  void signatures_become_source_style_names(final String signature, final String expected) {
    assertEquals(expected, TypeNames.fromSignature(signature));
  }

  @org.junit.jupiter.api.Test
  void unrecognised_signature_is_returned_unchanged() {
    assertEquals("weird", TypeNames.fromSignature("weird"));
  }
}
