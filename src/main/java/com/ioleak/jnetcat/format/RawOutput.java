package com.ioleak.jnetcat.format;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * Writes received bytes verbatim to the output stream so that output can be piped.
 * Sent data is not displayed (use {@link HexOutput} to see both directions).
 */
public final class RawOutput implements OutputSink {

  private final OutputStream out;

  public RawOutput(OutputStream out) {
    this.out = Objects.requireNonNull(out, "out");
  }

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    if (direction != Direction.IN) {
      return;
    }

    try {
      out.write(data, offset, length);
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
