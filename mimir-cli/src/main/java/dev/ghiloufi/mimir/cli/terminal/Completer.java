package dev.ghiloufi.mimir.cli.terminal;

import java.util.List;

/** Proposes completions for the text before the cursor. */
@FunctionalInterface
public interface Completer {

  /**
   * @param start where in the line the completed word begins, so the editor knows what to replace
   * @param candidates every full word that fits, in the order they should be shown
   */
  record Completion(int start, List<String> candidates) {
    public Completion {
      candidates = List.copyOf(candidates);
    }

    public static Completion none() {
      return new Completion(0, List.of());
    }
  }

  Completion complete(String beforeCursor);
}
