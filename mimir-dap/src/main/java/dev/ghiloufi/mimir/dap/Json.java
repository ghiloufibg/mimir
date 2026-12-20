package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.core.MimirProtocolException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader and writer. Objects become {@link Obj}, arrays {@link List}, numbers {@link
 * Long} when integral and {@link Double} otherwise.
 */
public final class Json {

  private static final int MAX_DEPTH = 64;

  private Json() {}

  /** An insertion-ordered JSON object with typed, null-safe accessors. */
  public static final class Obj extends LinkedHashMap<String, Object> {

    private static final long serialVersionUID = 1L;

    public Obj with(final String key, final Object value) {
      put(key, value);
      return this;
    }

    public String string(final String key) {
      return get(key) instanceof String text ? text : null;
    }

    public String string(final String key, final String fallback) {
      final String text = string(key);
      return text == null ? fallback : text;
    }

    public int integer(final String key, final int fallback) {
      return get(key) instanceof Number number ? number.intValue() : fallback;
    }

    public boolean bool(final String key, final boolean fallback) {
      return get(key) instanceof Boolean value ? value : fallback;
    }

    public Obj object(final String key) {
      return get(key) instanceof Obj nested ? nested : new Obj();
    }

    public List<Object> list(final String key) {
      return get(key) instanceof List<?> items ? List.copyOf(items) : List.of();
    }
  }

  public static Obj object() {
    return new Obj();
  }

  public static Object parse(final String text) {
    final Reader reader = new Reader(text);
    final Object value = reader.value(0);
    reader.skipWhitespace();
    if (!reader.atEnd()) {
      throw reader.error("unexpected trailing content");
    }
    return value;
  }

  public static Obj parseObject(final String text) {
    if (parse(text) instanceof Obj object) {
      return object;
    }
    throw new MimirProtocolException("expected a JSON object");
  }

  public static String write(final Object value) {
    final StringBuilder out = new StringBuilder();
    write(value, out);
    return out.toString();
  }

  private static void write(final Object value, final StringBuilder out) {
    switch (value) {
      case null -> out.append("null");
      case String text -> writeString(text, out);
      case Boolean bool -> out.append(bool);
      case Double number -> out.append(finite(number));
      case Float number -> out.append(finite(number.doubleValue()));
      case Number number -> out.append(number.longValue());
      case Map<?, ?> map -> {
        out.append('{');
        boolean first = true;
        for (final Map.Entry<?, ?> entry : map.entrySet()) {
          if (!first) {
            out.append(',');
          }
          first = false;
          writeString(String.valueOf(entry.getKey()), out);
          out.append(':');
          write(entry.getValue(), out);
        }
        out.append('}');
      }
      case List<?> items -> {
        out.append('[');
        for (int i = 0; i < items.size(); i++) {
          if (i > 0) {
            out.append(',');
          }
          write(items.get(i), out);
        }
        out.append(']');
      }
      default -> throw new IllegalArgumentException("cannot write " + value.getClass());
    }
  }

  // JSON has no NaN or infinity, so they would produce an invalid document.
  private static String finite(final double number) {
    if (Double.isNaN(number) || Double.isInfinite(number)) {
      throw new IllegalArgumentException("JSON cannot represent " + number);
    }
    return Double.toString(number);
  }

  private static void writeString(final String text, final StringBuilder out) {
    out.append('"');
    for (int i = 0; i < text.length(); i++) {
      final char c = text.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  private static final class Reader {
    private final String text;
    private int position;

    Reader(final String text) {
      this.text = text;
    }

    boolean atEnd() {
      return position >= text.length();
    }

    MimirProtocolException error(final String message) {
      return new MimirProtocolException("invalid JSON at offset " + position + ": " + message);
    }

    void skipWhitespace() {
      while (!atEnd() && " \t\r\n".indexOf(text.charAt(position)) >= 0) {
        position++;
      }
    }

    Object value(final int depth) {
      if (depth > MAX_DEPTH) {
        throw error("nesting is deeper than " + MAX_DEPTH);
      }
      skipWhitespace();
      if (atEnd()) {
        throw error("unexpected end of input");
      }
      final char c = text.charAt(position);
      return switch (c) {
        case '{' -> object(depth);
        case '[' -> array(depth);
        case '"' -> string();
        case 't' -> literal("true", Boolean.TRUE);
        case 'f' -> literal("false", Boolean.FALSE);
        case 'n' -> literal("null", null);
        default -> {
          if (c == '-' || Character.isDigit(c)) {
            yield number();
          }
          throw error("unexpected '" + c + "'");
        }
      };
    }

    private Object literal(final String word, final Object value) {
      if (!text.startsWith(word, position)) {
        throw error("expected " + word);
      }
      position += word.length();
      return value;
    }

    private Obj object(final int depth) {
      final Obj result = new Obj();
      position++;
      skipWhitespace();
      if (!atEnd() && text.charAt(position) == '}') {
        position++;
        return result;
      }
      while (true) {
        skipWhitespace();
        if (atEnd() || text.charAt(position) != '"') {
          throw error("expected a string key");
        }
        final String key = string();
        skipWhitespace();
        expect(':');
        result.put(key, value(depth + 1));
        skipWhitespace();
        if (consumeIf(',')) {
          continue;
        }
        expect('}');
        return result;
      }
    }

    private List<Object> array(final int depth) {
      final List<Object> result = new ArrayList<>();
      position++;
      skipWhitespace();
      if (!atEnd() && text.charAt(position) == ']') {
        position++;
        return result;
      }
      while (true) {
        result.add(value(depth + 1));
        skipWhitespace();
        if (consumeIf(',')) {
          continue;
        }
        expect(']');
        return result;
      }
    }

    private String string() {
      position++;
      final StringBuilder out = new StringBuilder();
      while (true) {
        if (atEnd()) {
          throw error("unterminated string");
        }
        final char c = text.charAt(position++);
        if (c == '"') {
          return out.toString();
        }
        if (c < 0x20) {
          throw error("control character in string");
        }
        if (c != '\\') {
          out.append(c);
          continue;
        }
        if (atEnd()) {
          throw error("unterminated escape");
        }
        final char escaped = text.charAt(position++);
        switch (escaped) {
          case '"', '\\', '/' -> out.append(escaped);
          case 'n' -> out.append('\n');
          case 'r' -> out.append('\r');
          case 't' -> out.append('\t');
          case 'b' -> out.append('\b');
          case 'f' -> out.append('\f');
          case 'u' -> out.append(unicode());
          default -> throw error("unknown escape \\" + escaped);
        }
      }
    }

    private char unicode() {
      if (position + 4 > text.length()) {
        throw error("incomplete unicode escape");
      }
      try {
        final char value = (char) Integer.parseInt(text.substring(position, position + 4), 16);
        position += 4;
        return value;
      } catch (final NumberFormatException e) {
        throw error("malformed unicode escape");
      }
    }

    private Object number() {
      final int start = position;
      if (text.charAt(position) == '-') {
        position++;
      }
      boolean floating = false;
      while (!atEnd() && "0123456789.eE+-".indexOf(text.charAt(position)) >= 0) {
        floating |= ".eE".indexOf(text.charAt(position)) >= 0;
        position++;
      }
      final String digits = text.substring(start, position);
      try {
        return floating ? (Object) Double.parseDouble(digits) : (Object) Long.parseLong(digits);
      } catch (final NumberFormatException e) {
        position = start;
        throw error("malformed number '" + digits + "'");
      }
    }

    private boolean consumeIf(final char expected) {
      if (!atEnd() && text.charAt(position) == expected) {
        position++;
        return true;
      }
      return false;
    }

    private void expect(final char expected) {
      if (!consumeIf(expected)) {
        throw error("expected '" + expected + "'");
      }
    }
  }
}
