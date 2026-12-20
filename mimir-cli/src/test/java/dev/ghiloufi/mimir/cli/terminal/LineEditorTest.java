package dev.ghiloufi.mimir.cli.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ghiloufi.mimir.cli.terminal.Completer.Completion;
import dev.ghiloufi.mimir.cli.terminal.Key.Kind;
import dev.ghiloufi.mimir.cli.terminal.LineEditor.Outcome;
import java.util.List;
import org.junit.jupiter.api.Test;

class LineEditorTest {

  private static final String PROMPT = "> ";

  private final StringBuilder screen = new StringBuilder();
  private final History history = new History(50);

  private LineEditor editor(final Completer completer) {
    final LineEditor editor = new LineEditor(PROMPT, history, completer, screen::append);
    editor.start();
    return editor;
  }

  private LineEditor editor() {
    return editor(before -> Completion.none());
  }

  private static void type(final LineEditor editor, final String text) {
    text.codePoints().forEach(cp -> editor.handle(Key.character(cp)));
  }

  private static Outcome press(final LineEditor editor, final Kind... kinds) {
    Outcome last = Outcome.EDITING;
    for (final Kind kind : kinds) {
      last = editor.handle(Key.of(kind));
    }
    return last;
  }

  private String lastFrame() {
    final String text = screen.toString();
    return text.substring(text.lastIndexOf('\r') + 1);
  }

  @Test
  void typing_builds_the_line_and_each_key_redraws_the_row() {
    final LineEditor editor = editor();

    type(editor, "ab");

    assertEquals("ab", editor.text());
    assertEquals("> ab\u001b[K", lastFrame());
  }

  @Test
  void enter_accepts_the_line_and_stores_it_in_history() {
    final LineEditor editor = editor();
    type(editor, "print x");

    assertEquals(Outcome.ACCEPTED, press(editor, Kind.ENTER));

    assertEquals("print x", editor.text());
    assertEquals(List.of("print x"), history.entries());
    assertTrue(screen.toString().endsWith("\r\n"));
  }

  @Test
  void characters_are_inserted_at_the_cursor_not_appended() {
    final LineEditor editor = editor();
    type(editor, "ac");

    press(editor, Kind.LEFT);
    type(editor, "b");

    assertEquals("abc", editor.text());
    assertEquals("> abc\u001b[K\u001b[1D", lastFrame());
  }

  @Test
  void backspace_and_delete_remove_around_the_cursor() {
    final LineEditor editor = editor();
    type(editor, "abcd");
    press(editor, Kind.LEFT, Kind.LEFT);

    press(editor, Kind.BACKSPACE);
    assertEquals("acd", editor.text());
    press(editor, Kind.DELETE);
    assertEquals("ad", editor.text());
  }

  @Test
  void editing_keys_at_the_edges_ring_the_bell_and_change_nothing() {
    final LineEditor editor = editor();

    press(editor, Kind.BACKSPACE, Kind.DELETE);

    assertEquals("", editor.text());
    assertEquals(2, screen.toString().chars().filter(c -> c == 7).count());
  }

  @Test
  void home_end_and_the_ctrl_equivalents_move_to_the_ends() {
    final LineEditor editor = editor();
    type(editor, "bc");

    press(editor, Kind.HOME);
    type(editor, "a");
    press(editor, Kind.END);
    type(editor, "d");
    press(editor, Kind.CTRL_A);
    type(editor, "<");
    press(editor, Kind.CTRL_E);
    type(editor, ">");

    assertEquals("<abcd>", editor.text());
  }

  @Test
  void kill_keys_cut_to_the_end_to_the_start_and_by_word() {
    final LineEditor editor = editor();
    type(editor, "one two three");
    press(editor, Kind.CTRL_W);
    assertEquals("one two ", editor.text());
    press(editor, Kind.CTRL_W);
    assertEquals("one ", editor.text());

    type(editor, "xy");
    press(editor, Kind.LEFT, Kind.CTRL_K);
    assertEquals("one x", editor.text());
    press(editor, Kind.CTRL_U);
    assertEquals("", editor.text());
  }

  @Test
  void ctrl_u_keeps_what_is_after_the_cursor() {
    final LineEditor editor = editor();
    type(editor, "abcdef");
    press(editor, Kind.LEFT, Kind.LEFT, Kind.LEFT);

    press(editor, Kind.CTRL_U);

    assertEquals("def", editor.text());
  }

  @Test
  void characters_outside_the_basic_plane_move_and_delete_as_one_character() {
    final LineEditor editor = editor();
    type(editor, "a😀b");

    press(editor, Kind.LEFT, Kind.LEFT);
    press(editor, Kind.DELETE);

    assertEquals("ab", editor.text());
    type(editor, "é");
    assertEquals("aéb", editor.text());
  }

  @Test
  void ctrl_c_drops_the_line_and_asks_to_prompt_again() {
    final LineEditor editor = editor();
    type(editor, "half typed");

    assertEquals(Outcome.CANCELLED, press(editor, Kind.CTRL_C));

    assertEquals("", editor.text());
    assertTrue(screen.toString().contains("^C\r\n"));
    assertEquals(List.of(), history.entries());
  }

  @Test
  void ctrl_d_ends_input_on_an_empty_line_but_deletes_on_a_non_empty_one() {
    final LineEditor empty = editor();
    assertEquals(Outcome.EOF, press(empty, Kind.CTRL_D));

    final LineEditor filled = editor();
    type(filled, "ab");
    press(filled, Kind.LEFT);
    assertEquals(Outcome.EDITING, press(filled, Kind.CTRL_D));
    assertEquals("a", filled.text());
  }

  @Test
  void the_end_of_the_input_ends_editing() {
    assertEquals(Outcome.EOF, press(editor(), Kind.EOF));
  }

  @Test
  void unknown_keys_change_nothing() {
    final LineEditor editor = editor();
    type(editor, "ab");

    assertEquals(Outcome.EDITING, press(editor, Kind.UNKNOWN));

    assertEquals("ab", editor.text());
  }

  @Test
  void up_and_down_walk_the_history_and_return_to_the_unfinished_line() {
    history.add("first");
    history.add("second");
    final LineEditor editor = editor();
    type(editor, "draft");

    press(editor, Kind.UP);
    assertEquals("second", editor.text());
    press(editor, Kind.UP);
    assertEquals("first", editor.text());
    press(editor, Kind.UP);
    assertEquals("first", editor.text(), "the oldest entry is the limit");
    press(editor, Kind.DOWN, Kind.DOWN);
    assertEquals("draft", editor.text(), "walking back down restores what was being typed");
    press(editor, Kind.DOWN);
    assertEquals("draft", editor.text());
  }

  @Test
  void a_recalled_line_can_be_edited_before_accepting() {
    history.add("print total");
    final LineEditor editor = editor();

    press(editor, Kind.UP);
    press(editor, Kind.CTRL_W);
    type(editor, "count");
    press(editor, Kind.ENTER);

    assertEquals("print count", editor.text());
    assertEquals(List.of("print total", "print count"), history.entries());
  }

  private static Completer words(final int start, final String... candidates) {
    return before -> new Completion(start, List.of(candidates));
  }

  @Test
  void a_single_command_completion_is_inserted_with_a_trailing_space() {
    final LineEditor editor = editor(words(0, "breakpoints"));
    type(editor, "brea");

    press(editor, Kind.TAB);

    assertEquals("breakpoints ", editor.text());
  }

  @Test
  void a_single_completion_after_the_first_word_gets_no_space() {
    final LineEditor editor = editor(before -> new Completion(6, List.of("dev.example.Widget")));
    type(editor, "break dev");

    press(editor, Kind.TAB);

    assertEquals("break dev.example.Widget", editor.text());
  }

  @Test
  void several_candidates_extend_to_their_common_prefix() {
    final LineEditor editor = editor(words(0, "step", "stepi"));
    type(editor, "s");

    press(editor, Kind.TAB);

    assertEquals("step", editor.text());
  }

  @Test
  void when_nothing_more_is_common_the_candidates_are_listed_under_the_line() {
    final LineEditor editor = editor(words(0, "next", "n", "new"));
    type(editor, "n");

    press(editor, Kind.TAB);

    assertEquals("n", editor.text());
    assertTrue(screen.toString().contains("\r\nnext  n  new\r\n"), screen.toString());
    assertTrue(lastFrame().startsWith("> n"));
  }

  @Test
  void a_long_candidate_list_is_cut_off_with_a_count() {
    final String[] many = new String[250];
    for (int i = 0; i < many.length; i++) {
      many[i] = "c" + i;
    }
    final LineEditor editor = editor(words(0, many));
    type(editor, "c");

    press(editor, Kind.TAB);

    assertTrue(screen.toString().contains("... 150 more"), screen.toString());
  }

  @Test
  void no_candidates_rings_the_bell_and_leaves_the_line_alone() {
    final LineEditor editor = editor();
    type(editor, "zzz");

    press(editor, Kind.TAB);

    assertEquals("zzz", editor.text());
    assertTrue(screen.toString().endsWith("\u0007"));
  }

  @Test
  void completion_sees_only_the_text_before_the_cursor_and_keeps_the_rest() {
    final String[] seen = new String[1];
    final LineEditor editor =
        editor(
            before -> {
              seen[0] = before;
              return new Completion(0, List.of("print"));
            });
    type(editor, "pr x");
    press(editor, Kind.LEFT, Kind.LEFT);

    press(editor, Kind.TAB);

    assertEquals("pr", seen[0]);
    assertEquals("print  x", editor.text());
  }

  @Test
  void ctrl_l_clears_the_screen_and_redraws_the_line() {
    final LineEditor editor = editor();
    type(editor, "keep");

    press(editor, Kind.CTRL_L);

    assertTrue(screen.toString().contains("\u001b[2J\u001b[H"));
    assertEquals("> keep\u001b[K", lastFrame());
  }
}
