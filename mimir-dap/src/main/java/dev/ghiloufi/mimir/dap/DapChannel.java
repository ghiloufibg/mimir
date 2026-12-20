package dev.ghiloufi.mimir.dap;

import dev.ghiloufi.mimir.core.MimirConnectionException;
import dev.ghiloufi.mimir.core.MimirProtocolException;
import dev.ghiloufi.mimir.dap.Json.Obj;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Debug Adapter Protocol framing: a "Content-Length: n" header block, a blank line, then n bytes of
 * UTF-8 JSON. Reads come from one thread, writes from several, so writes are serialized.
 */
public final class DapChannel {

  public static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;

  private static final String LENGTH_HEADER = "content-length";

  private final InputStream in;
  private final OutputStream out;
  private final Object writeLock = new Object();

  public DapChannel(final InputStream in, final OutputStream out) {
    this.in = in;
    this.out = out;
  }

  /** Empty when the client closed the stream cleanly between messages. */
  public Optional<Obj> read() {
    try {
      final int length = readHeaders();
      if (length < 0) {
        return Optional.empty();
      }
      final byte[] body = in.readNBytes(length);
      if (body.length < length) {
        throw new MimirConnectionException("truncated message: stream ended mid-body");
      }
      return Optional.of(Json.parseObject(new String(body, StandardCharsets.UTF_8)));
    } catch (final IOException e) {
      throw new MimirConnectionException("read failed: " + e.getMessage(), e);
    }
  }

  public void write(final Obj message) {
    final byte[] body = Json.write(message).getBytes(StandardCharsets.UTF_8);
    final byte[] header =
        ("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
    synchronized (writeLock) {
      try {
        out.write(header);
        out.write(body);
        out.flush();
      } catch (final IOException e) {
        throw new MimirConnectionException("write failed: " + e.getMessage(), e);
      }
    }
  }

  /** Returns the declared body length, or -1 at a clean end of stream. */
  private int readHeaders() throws IOException {
    int length = -1;
    boolean sawAnyHeader = false;
    while (true) {
      final String line = readLine();
      if (line == null) {
        if (sawAnyHeader) {
          throw new MimirConnectionException("truncated message: stream ended in the headers");
        }
        return -1;
      }
      if (line.isEmpty()) {
        if (length < 0) {
          throw new MimirProtocolException("message has no Content-Length header");
        }
        return length;
      }
      sawAnyHeader = true;
      final int colon = line.indexOf(':');
      if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(LENGTH_HEADER)) {
        length = parseLength(line.substring(colon + 1).trim());
      }
    }
  }

  private static int parseLength(final String text) {
    try {
      final int length = Integer.parseInt(text);
      if (length < 0 || length > MAX_MESSAGE_BYTES) {
        throw new MimirProtocolException(
            "Content-Length %d is outside 0 to %d".formatted(length, MAX_MESSAGE_BYTES));
      }
      return length;
    } catch (final NumberFormatException e) {
      throw new MimirProtocolException("Content-Length is not a number: " + text);
    }
  }

  /** Reads up to and including CRLF (a bare LF is accepted too). Null at end of stream. */
  private String readLine() throws IOException {
    final ByteArrayOutputStream line = new ByteArrayOutputStream();
    while (true) {
      final int next = in.read();
      if (next < 0) {
        return line.size() == 0 ? null : line.toString(StandardCharsets.US_ASCII);
      }
      if (next == '\n') {
        final String text = line.toString(StandardCharsets.US_ASCII);
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
      }
      line.write(next);
      if (line.size() > 8192) {
        throw new MimirProtocolException("header line is longer than 8192 bytes");
      }
    }
  }
}
