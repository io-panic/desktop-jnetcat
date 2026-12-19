package com.ioleak.jnetcat.format;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

/**
 * Human readable hexdump of both directions: {@code IN 00000000 41 42 43 ... ABC...} With {@code
 * timestamp}, each chunk is prefixed by {@code [HH:mm:ss.SSS +D.DDDs]} (wall clock time and delta
 * since the previous chunk); continuation lines of the same chunk are indented so the hex columns
 * stay aligned.
 */
public final class HexOutput implements OutputSink {

  private static final int BYTES_PER_LINE = 16;
  private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

  private final OutputStream out;
  private final boolean timestamp;

  private long offsetIn;
  private long offsetOut;
  private Long lastChunkNanos;

  public HexOutput(OutputStream out) {
    this(out, false);
  }

  public HexOutput(OutputStream out, boolean timestamp) {
    this.out = Objects.requireNonNull(out, "out");
    this.timestamp = timestamp;
  }

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    if (length <= 0) {
      return;
    }

    String firstPrefix = "";
    String continuationPrefix = "";
    if (timestamp) {
      long now = System.nanoTime();
      double deltaSeconds = lastChunkNanos == null ? 0.0 : (now - lastChunkNanos) / 1_000_000_000.0;
      lastChunkNanos = now;
      firstPrefix =
          String.format(
              Locale.ROOT, "[%s +%.3fs] ", LocalTime.now().format(TIME_FORMAT), deltaSeconds);
      continuationPrefix = " ".repeat(firstPrefix.length());
    }

    long baseOffset = direction == Direction.IN ? offsetIn : offsetOut;
    StringBuilder text = new StringBuilder();

    for (int pos = 0; pos < length; pos += BYTES_PER_LINE) {
      int lineLength = Math.min(BYTES_PER_LINE, length - pos);

      text.append(pos == 0 ? firstPrefix : continuationPrefix)
          .append(direction.label())
          .append(' ')
          .append(String.format(Locale.ROOT, "%08X", baseOffset + pos))
          .append("  ");

      for (int i = 0; i < BYTES_PER_LINE; i++) {
        if (i < lineLength) {
          text.append(String.format(Locale.ROOT, "%02X ", data[offset + pos + i] & 0xFF));
        } else {
          text.append("   ");
        }
      }

      text.append(' ');
      for (int i = 0; i < lineLength; i++) {
        int value = data[offset + pos + i] & 0xFF;
        text.append(value >= 0x20 && value <= 0x7E ? (char) value : '.');
      }
      text.append(System.lineSeparator());
    }

    if (direction == Direction.IN) {
      offsetIn += length;
    } else {
      offsetOut += length;
    }

    try {
      out.write(text.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException ex) {
      throw new UncheckedIOException("Cannot write to output", ex);
    }
  }

  @Override
  public synchronized void flush() {
    try {
      out.flush();
    } catch (IOException ex) {
      throw new UncheckedIOException("Cannot flush output", ex);
    }
  }
}
