package dev.ghiloufi.mimir.cli.terminal;

import dev.ghiloufi.mimir.cli.terminal.Completer.Completion;
import java.util.List;
import java.util.function.Consumer;

/**
 * Edits one line, a key at a time. It only changes its own state and writes ANSI text to a sink, so
 * it can be tested without a terminal. The line is redrawn whole after each key, which keeps it
 * correct for a line that fits on one terminal row.
 */
public final class LineEditor {

  public enum Outcome {
    EDITING,
    ACCEPTED,
    /** Ctrl-C: the line is dropped and the caller should prompt again. */
    CANCELLED,
    /** Ctrl-D on an empty line, or the input ended. */
    EOF
  }

  private static final int MAX_SHOWN_CANDIDATES = 100;
  private static final String BELL = "\u0007";

  private final String prompt;
  private final History history;
  private final Completer completer;
  private final Consumer<String> out;
  private final StringBuilder text = new StringBuilder();
  private int cursor;
  private int historyIndex;
  private String draft = "";

  public LineEditor(
      final String prompt,
      final History history,
      final Completer completer,
      final Consumer<String> out) {
    this.prompt = prompt;
    this.history = history;
    this.completer = completer;
    this.out = out;
    this.historyIndex = history.size();
  }

  public void start() {
    redraw();
  }

  public String text() {
    return text.toString();
  }

  public Outcome handle(final Key key) {
    switch (key.kind()) {
      case CHAR -> insert(key.codePoint());
      case BACKSPACE -> backspace();
      case DELETE -> deleteAtCursor();
      case LEFT -> moveTo(cursor > 0 ? text.offsetByCodePoints(cursor, -1) : cursor);
      case RIGHT -> moveTo(cursor < text.length() ? text.offsetByCodePoints(cursor, 1) : cursor);
      case HOME, CTRL_A -> moveTo(0);
      case END, CTRL_E -> moveTo(text.length());
      case CTRL_K -> {
        text.setLength(cursor);
        redraw();
      }
      case CTRL_U -> {
        text.delete(0, cursor);
        cursor = 0;
        redraw();
      }
      case CTRL_W -> deletePreviousWord();
      case UP -> recall(-1);
      case DOWN -> recall(1);
      case TAB -> complete();
      case CTRL_L -> {
        out.accept("\u001b[2J\u001b[H");
        redraw();
      }
      case CTRL_D -> {
        if (text.isEmpty()) {
          out.accept("\r\n");
          return Outcome.EOF;
        }
        deleteAtCursor();
      }
      case CTRL_C -> {
        out.accept("^C\r\n");
        text.setLength(0);
        cursor = 0;
        return Outcome.CANCELLED;
      }
      case ENTER -> {
        out.accept("\r\n");
        history.add(text.toString());
        return Outcome.ACCEPTED;
      }
      case EOF -> {
        return Outcome.EOF;
      }
      case UNKNOWN -> {}
    }
    return Outcome.EDITING;
  }

  private void insert(final int codePoint) {
    text.insert(cursor, Character.toChars(codePoint));
    cursor += Character.charCount(codePoint);
    redraw();
  }

  private void backspace() {
    if (cursor == 0) {
      out.accept(BELL);
      return;
    }
    final int previous = text.offsetByCodePoints(cursor, -1);
    text.delete(previous, cursor);
    cursor = previous;
    redraw();
  }

  private void deleteAtCursor() {
    if (cursor >= text.length()) {
      out.accept(BELL);
      return;
    }
    text.delete(cursor, text.offsetByCodePoints(cursor, 1));
    redraw();
  }

  private void deletePreviousWord() {
    int start = cursor;
    while (start > 0 && Character.isWhitespace(text.charAt(start - 1))) {
      start--;
    }
    while (start > 0 && !Character.isWhitespace(text.charAt(start - 1))) {
      start--;
    }
    text.delete(start, cursor);
    cursor = start;
    redraw();
  }

  private void moveTo(final int position) {
    cursor = position;
    redraw();
  }

  /** Walks the history. Going up from a fresh line keeps what was typed, to come back to it. */
  private void recall(final int direction) {
    final int target = historyIndex + direction;
    if (target < 0 || target > history.size()) {
      out.accept(BELL);
      return;
    }
    if (historyIndex == history.size()) {
      draft = text.toString();
    }
    historyIndex = target;
    replaceWith(historyIndex == history.size() ? draft : history.get(historyIndex));
  }

  private void replaceWith(final String line) {
    text.setLength(0);
    text.append(line);
    cursor = text.length();
    redraw();
  }

  private void complete() {
    final Completion completion = completer.complete(text.substring(0, cursor));
    final List<String> candidates = completion.candidates();
    if (candidates.isEmpty()) {
      out.accept(BELL);
      return;
    }
    final String typed = text.substring(completion.start(), cursor);
    final String common = commonPrefix(candidates);
    if (common.length() > typed.length() || candidates.size() == 1) {
      final boolean finished = candidates.size() == 1 && completion.start() == 0;
      text.replace(completion.start(), cursor, common + (finished ? " " : ""));
      cursor = completion.start() + common.length() + (finished ? 1 : 0);
      redraw();
      return;
    }
    showCandidates(candidates);
  }

  private void showCandidates(final List<String> candidates) {
    final StringBuilder listing = new StringBuilder("\r\n");
    final int shown = Math.min(candidates.size(), MAX_SHOWN_CANDIDATES);
    listing.append(String.join("  ", candidates.subList(0, shown)));
    if (candidates.size() > shown) {
      listing.append("  ... ").append(candidates.size() - shown).append(" more");
    }
    out.accept(listing.append("\r\n").toString());
    redraw();
  }

  private static String commonPrefix(final List<String> words) {
    String prefix = words.get(0);
    for (final String word : words) {
      int length = 0;
      while (length < prefix.length()
          && length < word.length()
          && prefix.charAt(length) == word.charAt(length)) {
        length++;
      }
      prefix = prefix.substring(0, length);
    }
    return prefix;
  }

  /** Rewrites the whole row, then puts the cursor back where it belongs. */
  private void redraw() {
    final StringBuilder frame =
        new StringBuilder("\r").append(prompt).append(text).append("\u001b[K");
    final int behind = text.codePointCount(cursor, text.length());
    if (behind > 0) {
      frame.append("\u001b[").append(behind).append('D');
    }
    out.accept(frame.toString());
  }
}
