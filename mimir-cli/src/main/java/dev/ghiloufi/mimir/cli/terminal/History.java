package dev.ghiloufi.mimir.cli.terminal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Lines the user has entered, oldest first. Blank lines and immediate repeats are not kept. */
public final class History {

  public static final int DEFAULT_MAX_ENTRIES = 500;

  private final List<String> entries = new ArrayList<>();
  private final int maxEntries;

  public History(final int maxEntries) {
    if (maxEntries < 1) {
      throw new IllegalArgumentException("history must keep at least one entry");
    }
    this.maxEntries = maxEntries;
  }

  public void add(final String line) {
    final String trimmed = line.strip();
    if (trimmed.isEmpty()
        || (!entries.isEmpty() && entries.get(entries.size() - 1).equals(trimmed))) {
      return;
    }
    entries.add(trimmed);
    if (entries.size() > maxEntries) {
      entries.remove(0);
    }
  }

  public int size() {
    return entries.size();
  }

  public String get(final int index) {
    return entries.get(index);
  }

  public List<String> entries() {
    return List.copyOf(entries);
  }

  /** A missing or unreadable file is an empty history: losing it must never stop a session. */
  public static History load(final Path file, final int maxEntries) {
    final History history = new History(maxEntries);
    try {
      if (Files.isRegularFile(file)) {
        Files.readAllLines(file, StandardCharsets.UTF_8).forEach(history::add);
      }
    } catch (final IOException | RuntimeException ignored) {
      // an unreadable or malformed history file is not worth failing over
    }
    return history;
  }

  /** Returns whether the file could be written. */
  public boolean save(final Path file) {
    try {
      final Path parent = file.toAbsolutePath().getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      Files.write(file, entries, StandardCharsets.UTF_8);
      return true;
    } catch (final IOException e) {
      return false;
    }
  }
}
