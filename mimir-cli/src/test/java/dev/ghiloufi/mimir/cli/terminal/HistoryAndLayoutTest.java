package dev.ghiloufi.mimir.cli.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HistoryAndLayoutTest {

  @Test
  void blank_lines_and_immediate_repeats_are_not_kept() {
    final History history = new History(10);

    history.add("a");
    history.add("  ");
    history.add("a");
    history.add(" a ");
    history.add("b");
    history.add("a");

    assertEquals(List.of("a", "b", "a"), history.entries());
  }

  @Test
  void the_oldest_entries_are_dropped_past_the_limit() {
    final History history = new History(3);

    for (final String line : List.of("1", "2", "3", "4", "5")) {
      history.add(line);
    }

    assertEquals(List.of("3", "4", "5"), history.entries());
  }

  @Test
  void a_history_must_keep_at_least_one_entry() {
    assertThrows(IllegalArgumentException.class, () -> new History(0));
  }

  @Test
  void history_survives_a_round_trip_through_a_file(@TempDir final Path dir) {
    final Path file = dir.resolve("deep").resolve("er").resolve("history");
    final History original = new History(10);
    original.add("break A:1");
    original.add("print é€");

    assertTrue(original.save(file));
    final History loaded = History.load(file, 10);

    assertEquals(List.of("break A:1", "print é€"), loaded.entries());
  }

  @Test
  void loading_respects_the_limit_and_keeps_the_newest(@TempDir final Path dir) throws IOException {
    final Path file = Files.writeString(dir.resolve("h"), "1\n2\n3\n4\n");

    assertEquals(List.of("3", "4"), History.load(file, 2).entries());
  }

  @Test
  void a_missing_or_unreadable_history_is_just_empty(@TempDir final Path dir) {
    assertEquals(0, History.load(dir.resolve("nope"), 5).size());
    assertEquals(0, History.load(dir, 5).size(), "a directory in place of the file is not fatal");
  }

  @Test
  void a_history_that_cannot_be_saved_reports_it_instead_of_throwing(@TempDir final Path dir)
      throws IOException {
    final Path blocker = Files.writeString(dir.resolve("file"), "x");

    assertFalse(new History(5).save(blocker.resolve("inside")));
  }

  @Test
  void layouts_exist_for_linux_and_macos_only() {
    assertTrue(TermiosLayout.forOs("Linux").isPresent());
    assertTrue(TermiosLayout.forOs("Mac OS X").isPresent());
    assertEquals(Optional.empty(), TermiosLayout.forOs("Windows 10"));
    assertEquals(Optional.empty(), TermiosLayout.forOs("FreeBSD"));
  }

  @Test
  void raw_mode_clears_exactly_the_four_local_flags_and_sets_one_byte_reads_on_linux() {
    final TermiosLayout linux = TermiosLayout.linux();
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment termios = arena.allocate(linux.size());
      termios.set(ValueLayout.JAVA_INT_UNALIGNED, 12, 0x8A3B | 0x8000);
      termios.set(ValueLayout.JAVA_BYTE, 17 + 6, (byte) 0);
      termios.set(ValueLayout.JAVA_BYTE, 17 + 5, (byte) 9);
      final long before = linux.localFlags(termios);

      linux.applyRaw(termios);

      final long expected = before & ~(0x1L | 0x2L | 0x8L | 0x8000L);
      assertEquals(expected, linux.localFlags(termios));
      assertEquals(1, linux.controlChar(termios, 6), "VMIN is 1: wait for one byte");
      assertEquals(0, linux.controlChar(termios, 5), "VTIME is 0: wait forever");
    }
  }

  @Test
  void raw_mode_uses_the_wider_fields_and_other_indexes_on_macos() {
    final TermiosLayout mac = TermiosLayout.macos();
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment termios = arena.allocate(mac.size());
      termios.set(
          ValueLayout.JAVA_LONG_UNALIGNED, 24, 0x1_0000_0000L | 0x80 | 0x100 | 0x8 | 0x400 | 0x20);

      mac.applyRaw(termios);

      assertEquals(0x1_0000_0000L | 0x20, mac.localFlags(termios));
      assertEquals(1, mac.controlChar(termios, 16));
      assertEquals(0, mac.controlChar(termios, 17));
    }
  }

  @Test
  void raw_mode_does_not_touch_the_input_and_output_flags() {
    final TermiosLayout linux = TermiosLayout.linux();
    try (Arena arena = Arena.ofConfined()) {
      final MemorySegment termios = arena.allocate(linux.size());
      termios.set(ValueLayout.JAVA_INT_UNALIGNED, 0, 0x1234);
      termios.set(ValueLayout.JAVA_INT_UNALIGNED, 4, 0x5678);
      termios.set(ValueLayout.JAVA_INT_UNALIGNED, 8, 0x9ABC);

      linux.applyRaw(termios);

      assertEquals(0x1234, termios.get(ValueLayout.JAVA_INT_UNALIGNED, 0));
      assertEquals(0x5678, termios.get(ValueLayout.JAVA_INT_UNALIGNED, 4));
      assertEquals(0x9ABC, termios.get(ValueLayout.JAVA_INT_UNALIGNED, 8));
    }
  }

  @Test
  void the_buffer_is_larger_than_either_real_structure() {
    assertTrue(TermiosLayout.linux().size() >= 60);
    assertTrue(TermiosLayout.macos().size() >= 72);
  }
}
