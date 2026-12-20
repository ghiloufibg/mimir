package dev.ghiloufi.mimir.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceFinderTest {

  @TempDir Path temp;

  private Path write(final String relative, final String content) throws IOException {
    final Path file = temp.resolve(relative);
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
  }

  @Test
  void file_is_found_through_the_package_directory() throws IOException {
    final Path expected = write("src/a/b/Foo.java", "class Foo {}");

    final SourceFinder finder = new SourceFinder(List.of(temp.resolve("src")));

    assertEquals(Optional.of(expected), finder.find("a.b.Foo", "Foo.java"));
  }

  @Test
  void nested_class_resolves_to_the_file_of_its_outer_class() throws IOException {
    final Path expected = write("src/a/Outer.java", "class Outer {}");

    final SourceFinder finder = new SourceFinder(List.of(temp.resolve("src")));

    assertEquals(Optional.of(expected), finder.find("a.Outer$Inner", "Outer.java"));
  }

  @Test
  void default_package_classes_are_found_in_the_root() throws IOException {
    final Path expected = write("src/Main.java", "class Main {}");

    assertEquals(
        Optional.of(expected),
        new SourceFinder(List.of(temp.resolve("src"))).find("Main", "Main.java"));
  }

  @Test
  void first_root_that_has_the_file_wins() throws IOException {
    final Path first = write("one/p/X.java", "1");
    write("two/p/X.java", "2");

    final SourceFinder finder = new SourceFinder(List.of(temp.resolve("one"), temp.resolve("two")));

    assertEquals(Optional.of(first), finder.find("p.X", "X.java"));
  }

  @Test
  void missing_source_is_empty_not_an_error() {
    assertTrue(new SourceFinder(List.of(temp)).find("p.Nope", "Nope.java").isEmpty());
  }

  @Test
  void path_string_is_split_on_the_platform_separator() {
    final SourceFinder finder = SourceFinder.fromPath("a" + File.pathSeparator + "b");

    assertEquals(List.of(Path.of("a"), Path.of("b")), finder.roots());
  }
}
