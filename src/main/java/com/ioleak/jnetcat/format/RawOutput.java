package com.ioleak.jnetcat.format;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * Writes raw bytes to the output stream. By default only received bytes are written
 * (pipe friendly); {@code includeSent} also writes the bytes sent to the network (session dump).
 */
public final class RawOutput implements OutputSink {

  private final OutputStream out;
  private final boolean includeSent;

  public RawOutput(OutputStream out) {
    this(out, false);
  }

  public RawOutput(OutputStream out, boolean includeSent) {
    this.out = Objects.requireNonNull(out, "out");
    this.includeSent = includeSent;
  }

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    if (direction != Direction.IN && !includeSent) {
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
