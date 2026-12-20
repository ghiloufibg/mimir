package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.protocol.Location;
import java.util.List;
import java.util.Optional;

/** Public value types describing user breakpoints. */
public final class Breakpoints {

  private Breakpoints() {}

  public sealed interface Spec permits Spec.Line, Spec.Exception, Spec.Watch {
    /** Stops when the field is read and/or written, on any instance. */
    record Watch(String className, String fieldName, boolean access, boolean modification)
        implements Spec {}

    /**
     * With a condition the program only stops when it is true. With a log expression it never
     * stops: the expression is evaluated and printed each time the line is reached.
     */
    record Line(
        String className, int line, Optional<String> condition, Optional<String> logExpression)
        implements Spec {
      public Line(final String className, final int line) {
        this(className, line, Optional.empty(), Optional.empty());
      }
    }

    /** An empty class name matches every exception type. */
    record Exception(Optional<String> className, boolean caught, boolean uncaught)
        implements Spec {}
  }

  public sealed interface State permits State.Pending, State.Resolved, State.Active, State.Failed {

    /** Waiting for the class to load. */
    record Pending() implements State {}

    /** The line may be a later one: {@code snapped} says the requested line has no code. */
    record Resolved(List<Location> locations, int line, boolean snapped) implements State {
      public Resolved {
        locations = List.copyOf(locations);
      }
    }

    /** Exception breakpoints have no locations, they are simply armed. */
    record Active() implements State {}

    record Failed(String reason) implements State {}
  }

  public record Info(int id, Spec spec, State state) {}
}
