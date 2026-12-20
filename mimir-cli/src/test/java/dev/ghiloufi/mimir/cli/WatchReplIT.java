package dev.ghiloufi.mimir.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WatchReplIT {

  private static final String WATCHED = "dev.ghiloufi.mimir.fixtures.Watched";

  private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
  private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

  private int launch(final String... script) {
    final String input = String.join("\n", script) + "\n";
    return Main.run(
        new String[] {"launch", "--cp", System.getProperty("fixtures.dir"), WATCHED},
        new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
        new PrintStream(outBytes, true, StandardCharsets.UTF_8),
        new PrintStream(errBytes, true, StandardCharsets.UTF_8));
  }

  private String out() {
    return outBytes.toString(StandardCharsets.UTF_8);
  }

  private static String start() {
    return "break " + WATCHED + ":" + FixtureLines.of("Watched", "write");
  }

  private static String at(final String marker) {
    return "Watched.java:" + FixtureLines.of("Watched", marker) + ")";
  }

  @Test
  void a_modification_watch_stops_at_every_write_with_the_value_about_to_be_stored() {
    final int exit =
        launch(
            start(),
            "run",
            "watch " + WATCHED + ".count",
            "continue",
            "continue",
            "continue",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("Watchpoint 2 set: watch " + WATCHED + ".count modify"), out);
    assertTrue(out.contains("written at " + WATCHED + ".main(" + at("write")), out);
    assertTrue(out.contains("about to become 1"), out);
    assertTrue(out.contains("written at " + WATCHED + ".main(" + at("update")), out);
    assertTrue(out.contains("about to become 3"), out);
    assertTrue(out.contains("Program exited"), out);
  }

  @Test
  void an_access_watch_stops_on_reads_but_not_on_writes() {
    final int exit =
        launch(
            start(), "run", "watch " + WATCHED + ".count access", "continue", "continue", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("read at " + WATCHED + ".main(" + at("read")), out);
    assertTrue(!out.contains("written at"), out);
  }

  @Test
  void a_static_field_can_be_watched_and_the_instance_slot_is_null() {
    final int exit = launch(start(), "run", "watch " + WATCHED + ".total", "continue", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(out().contains("about to become 11"), out());
    assertTrue(out().contains("written at " + WATCHED + ".main(" + at("read")), out());
  }

  @Test
  void a_deleted_watchpoint_stops_reporting() {
    final int exit =
        launch(start(), "run", "watch " + WATCHED + ".count all", "delete 2", "continue", "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    assertTrue(!out().contains("Watchpoint 2 written"), out());
    assertTrue(!out().contains("Watchpoint 2 read"), out());
    assertTrue(out().contains("Program exited"), out());
  }

  @Test
  void watch_errors_are_one_line_messages() {
    final int exit =
        launch(
            "watch " + WATCHED + ".count",
            start(),
            "run",
            "watch " + WATCHED + ".nosuch",
            "watch NoSuchClass.x",
            "watch justaname",
            "watch " + WATCHED + ".count sometimes",
            "breakpoints",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("error: class " + WATCHED + " is not loaded yet"), out);
    assertTrue(out.contains("error: no field 'nosuch' in " + WATCHED), out);
    assertTrue(out.contains("error: class NoSuchClass is not loaded yet"), out);
    assertTrue(out.contains("error: usage: watch <class>.<field> [access|modify|all]"), out);
    assertTrue(out.contains("error: watch mode must be access, modify or all, got sometimes"), out);
  }

  @Test
  void a_write_stops_before_it_happens_so_the_field_still_holds_the_old_value() {
    final int exit =
        launch(
            start(),
            "run",
            "watch " + WATCHED + ".count",
            "continue",
            "print w.count",
            "continue",
            "print w.count",
            "quit");

    assertEquals(0, exit, errBytes.toString(StandardCharsets.UTF_8));
    final String out = out();
    assertTrue(out.contains("about to become 1"), out);
    assertTrue(
        out.lines().anyMatch(line -> line.equals("mimir> 0")),
        "old value at the first write: " + out);
    assertTrue(out.contains("about to become 3"), out);
    assertTrue(
        out.lines().anyMatch(line -> line.equals("mimir> 1")),
        "old value at the second write: " + out);
  }
}
