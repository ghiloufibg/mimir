package dev.ghiloufi.mimir.core.id;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class IdTest {

  @Test
  void zero_id_is_null() {
    assertTrue(new ObjectId(0).isNull());
    assertFalse(new ObjectId(7).isNull());
  }

  @Test
  void ids_with_same_value_are_equal_within_a_type() {
    assertEquals(new ThreadId(5), new ThreadId(5));
  }

  @Test
  void ids_of_different_types_are_never_equal() {
    assertNotEquals((Object) new ThreadId(5), (Object) new ObjectId(5));
  }
}
