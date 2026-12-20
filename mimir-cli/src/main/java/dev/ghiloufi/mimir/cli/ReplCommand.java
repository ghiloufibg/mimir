package dev.ghiloufi.mimir.cli;

import java.util.List;

/** One REPL command. The registry of these drives dispatch, help and later tab completion. */
record ReplCommand(
    String name, List<String> aliases, String usage, String description, Action action) {

  @FunctionalInterface
  interface Action {
    void run(List<String> arguments);
  }

  ReplCommand {
    aliases = List.copyOf(aliases);
  }

  boolean matches(final String word) {
    return name.equals(word) || aliases.contains(word);
  }
}
