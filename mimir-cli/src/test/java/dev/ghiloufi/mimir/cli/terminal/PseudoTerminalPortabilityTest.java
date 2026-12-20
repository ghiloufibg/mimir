package dev.ghiloufi.mimir.cli.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure logic of the pty helper, so it is checked on every machine, including ones with no ptys. */
class PseudoTerminalPortabilityTest {

  @Test
  void o_noctty_is_the_documented_value_on_each_system() {
    assertEquals(0x100, PseudoTerminal.noControllingTerminalFlag("Linux"));
    assertEquals(0x20000, PseudoTerminal.noControllingTerminalFlag("Mac OS X"));
  }

  @Test
  void the_two_systems_really_differ_which_is_why_the_flag_cannot_be_shared() {
    assertNotEquals(
        PseudoTerminal.noControllingTerminalFlag("Linux"),
        PseudoTerminal.noControllingTerminalFlag("Mac OS X"));
  }

  @Test
  void other_systems_are_refused_instead_of_getting_a_guessed_flag() {
    assertThrows(
        UnsupportedOperationException.class,
        () -> PseudoTerminal.noControllingTerminalFlag("Windows 10"));
    assertThrows(
        UnsupportedOperationException.class,
        () -> PseudoTerminal.noControllingTerminalFlag("FreeBSD"));
  }

  @Test
  void support_matches_the_systems_that_have_a_flag() {
    assertTrue(PseudoTerminal.isSupported("Linux"));
    assertTrue(PseudoTerminal.isSupported("Mac OS X"));
    assertFalse(PseudoTerminal.isSupported("Windows 10"));
    assertFalse(PseudoTerminal.isSupported("FreeBSD"));
  }
}
