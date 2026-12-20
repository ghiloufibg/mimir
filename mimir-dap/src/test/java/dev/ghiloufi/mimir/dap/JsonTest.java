package dev.ghiloufi.mimir.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.dap.Json.Obj;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonTest {

  @Test
  void scalars_are_parsed_to_their_java_types() {
    assertEquals(42L, Json.parse("42"));
    assertEquals(-7L, Json.parse("-7"));
    assertEquals(1.5, Json.parse("1.5"));
    assertEquals(1000.0, Json.parse("1e3"));
    assertEquals(true, Json.parse("true"));
    assertEquals(false, Json.parse(" false "));
    assertNull(Json.parse("null"));
    assertEquals("hi", Json.parse("\"hi\""));
  }

  @Test
  void nested_documents_keep_their_structure_and_key_order() {
    final Obj object =
        Json.parseObject("{\"b\": [1, {\"c\": null}, \"x\"], \"a\": {\"d\": true}, \"e\": []}");

    assertEquals(List.of("b", "a", "e"), List.copyOf(object.keySet()));
    assertEquals(3, object.list("b").size());
    assertTrue(object.object("a").bool("d", false));
    assertEquals(List.of(), object.list("e"));
  }

  @Test
  void string_escapes_including_unicode_and_surrogate_pairs_are_decoded() {
    assertEquals(
        "a\"b\\c/d\n\t\u00e9\uD83D\uDE00",
        Json.parse("\"a\\\"b\\\\c\\/d\\n\\t\\u00e9\\ud83d\\ude00\""));
  }

  @Test
  void writing_then_parsing_gives_the_same_value() {
    final Obj original =
        Json.object()
            .with("text", "line1\nline2 \"quoted\" \\ back \u0001 \u00e9")
            .with("number", 12L)
            .with("float", 2.5)
            .with("flag", false)
            .with("none", null)
            .with("list", List.of(1, "two", List.of()))
            .with("nested", Json.object().with("k", "v"));

    final Object reparsed = Json.parse(Json.write(original));

    assertEquals(Json.write(original), Json.write(reparsed));
    assertEquals("line1\nline2 \"quoted\" \\ back \u0001 \u00e9", ((Obj) reparsed).string("text"));
  }

  @Test
  void control_characters_are_written_as_unicode_escapes() {
    assertEquals("\"\\u0001\\n\"", Json.write("\u0001\n"));
  }

  @Test
  void typed_accessors_fall_back_on_missing_or_wrongly_typed_values() {
    final Obj object = Json.parseObject("{\"n\": \"not a number\", \"s\": 5}");

    assertEquals(9, object.integer("n", 9));
    assertEquals(9, object.integer("missing", 9));
    assertNull(object.string("s"));
    assertEquals("dflt", object.string("s", "dflt"));
    assertEquals(0, object.object("missing").size());
    assertTrue(object.bool("missing", true));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "{",
        "[1,",
        "{\"a\" 1}",
        "{\"a\":}",
        "{1: 2}",
        "[1 2]",
        "\"open",
        "\"bad \\q escape\"",
        "\"\\u12\"",
        "\"\\uZZZZ\"",
        "tru",
        "nul",
        "-",
        "1.2.3",
        "{} extra",
        "\"tab\tinside\"",
        "@"
      })
  void malformed_documents_are_rejected_with_an_offset(final String text) {
    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> Json.parse(text));

    assertTrue(e.getMessage().startsWith("invalid JSON at offset"), e.getMessage());
  }

  @Test
  void excessive_nesting_is_rejected_instead_of_overflowing_the_stack() {
    final String deep = "[".repeat(100_000) + "]".repeat(100_000);

    final MimirProtocolException e =
        assertThrows(MimirProtocolException.class, () -> Json.parse(deep));

    assertTrue(e.getMessage().contains("nesting is deeper"), e.getMessage());
  }

  @Test
  void a_non_object_where_an_object_is_required_is_rejected() {
    assertThrows(MimirProtocolException.class, () -> Json.parseObject("[1]"));
    assertInstanceOf(List.class, Json.parse("[1]"));
  }

  @Test
  void numbers_that_json_cannot_hold_are_refused_when_writing() {
    assertThrows(IllegalArgumentException.class, () -> Json.write(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> Json.write(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> Json.write(new Object()));
  }
}
