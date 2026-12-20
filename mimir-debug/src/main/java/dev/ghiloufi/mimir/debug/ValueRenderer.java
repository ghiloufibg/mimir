package dev.ghiloufi.mimir.debug;

import dev.ghiloufi.mimir.core.id.ObjectId;
import dev.ghiloufi.mimir.protocol.command.InspectCommands.ArrayRegion;
import dev.ghiloufi.mimir.protocol.value.Tag;
import dev.ghiloufi.mimir.protocol.value.TaggedValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.BooleanValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ByteValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.CharValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.DoubleValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.FloatValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.IntValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.LongValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ObjectValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.ShortValue;
import dev.ghiloufi.mimir.protocol.value.TaggedValue.VoidValue;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns remote values into readable text. Depth, element and string limits keep one print from
 * reading a whole heap, and an object seen again on the current path is shown as a cycle.
 */
public final class ValueRenderer {

  public record Options(int maxDepth, int maxElements, int maxFields, int maxStringLength) {
    public static Options defaults() {
      return new Options(2, 10, 20, 200);
    }
  }

  private final Inspector inspector;
  private final Options options;

  public ValueRenderer(final Inspector inspector, final Options options) {
    this.inspector = inspector;
    this.options = options;
  }

  public String render(final TaggedValue value) {
    return render(value, options.maxDepth(), new HashSet<>());
  }

  private String render(final TaggedValue value, final int depth, final Set<ObjectId> path) {
    return switch (value) {
      case BooleanValue v -> String.valueOf(v.value());
      case ByteValue v -> String.valueOf(v.value());
      case ShortValue v -> String.valueOf(v.value());
      case IntValue v -> String.valueOf(v.value());
      case LongValue v -> String.valueOf(v.value());
      case FloatValue v -> String.valueOf(v.value());
      case DoubleValue v -> String.valueOf(v.value());
      case CharValue v -> quoteChar(v.value());
      case VoidValue v -> "void";
      case ObjectValue v -> renderObject(v, depth, path);
    };
  }

  private String renderObject(final ObjectValue value, final int depth, final Set<ObjectId> path) {
    if (value.isNull()) {
      return "null";
    }
    if (value.tag() == Tag.STRING) {
      return quoteString(inspector.stringValue(value.id()));
    }
    if (value.tag() == Tag.ARRAY) {
      return renderArray(value.id(), depth, path);
    }
    final String name = inspector.className(value.id()) + "@" + value.id().value();
    if (path.contains(value.id())) {
      return name + " <cycle>";
    }
    if (depth <= 0 || value.tag() != Tag.OBJECT) {
      return name;
    }
    path.add(value.id());
    try {
      final var fields = inspector.fields(value.id());
      if (fields.isEmpty()) {
        return name;
      }
      final List<String> parts = new ArrayList<>();
      for (final var field : fields.stream().limit(options.maxFields()).toList()) {
        parts.add(field.name() + "=" + render(field.value(), depth - 1, path));
      }
      if (fields.size() > options.maxFields()) {
        parts.add("... (" + (fields.size() - options.maxFields()) + " more fields)");
      }
      return name + " {" + String.join(", ", parts) + "}";
    } finally {
      path.remove(value.id());
    }
  }

  private String renderArray(final ObjectId array, final int depth, final Set<ObjectId> path) {
    final String typeName = inspector.className(array);
    final int length = inspector.arrayLength(array);
    final String header = typeName.substring(0, typeName.length() - 1) + length + "]";
    if (length == 0) {
      return header;
    }
    if (path.contains(array)) {
      return header + "@" + array.value() + " <cycle>";
    }
    final int shown = Math.min(length, options.maxElements());
    final ArrayRegion region = inspector.arrayElements(array, 0, shown);
    path.add(array);
    try {
      final List<String> parts = new ArrayList<>();
      for (final TaggedValue element : region.values()) {
        parts.add(render(element, depth - 1, path));
      }
      if (length > shown) {
        parts.add("... (" + (length - shown) + " more)");
      }
      return header + " {" + String.join(", ", parts) + "}";
    } finally {
      path.remove(array);
    }
  }

  private String quoteString(final String text) {
    final boolean tooLong = text.length() > options.maxStringLength();
    final String shown = tooLong ? text.substring(0, options.maxStringLength()) : text;
    return "\"" + escape(shown) + "\"" + (tooLong ? "... (" + text.length() + " chars)" : "");
  }

  private static String quoteChar(final char c) {
    return "'" + (c == '\'' ? "\\'" : escape(String.valueOf(c))) + "'";
  }

  private static String escape(final String text) {
    final StringBuilder out = new StringBuilder();
    for (final char c : text.toCharArray()) {
      switch (c) {
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        default -> out.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
      }
    }
    return out.toString();
  }
}
