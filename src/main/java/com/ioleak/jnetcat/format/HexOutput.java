package com.ioleak.jnetcat.format;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * Human readable hexdump of both directions:
 * {@code IN  00000000  41 42 43 ...  ABC...}
 */
public final class HexOutput implements OutputSink {

  private static final int BYTES_PER_LINE = 16;

  private final OutputStream out;

  private long offsetIn;
  private long offsetOut;

  public HexOutput(OutputStream out) {
    this.out = Objects.requireNonNull(out, "out");
  }

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    if (length <= 0) {
      return;
    }

    long baseOffset = direction == Direction.IN ? offsetIn : offsetOut;
    StringBuilder text = new StringBuilder();

    for (int pos = 0; pos < length; pos += BYTES_PER_LINE) {
      int lineLength = Math.min(BYTES_PER_LINE, length - pos);

      text.append(direction.label())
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
