package com.ioleak.jnetcat.format;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;

/** Wraps a sink bound to a file stream and closes that stream with the session. */
public final class ClosingOutput implements OutputSink {

  private final OutputSink delegate;
  private final OutputStream stream;

  public ClosingOutput(OutputSink delegate, OutputStream stream) {
    this.delegate = delegate;
    this.stream = stream;
  }

  @Override
  public void onData(Direction direction, byte[] data, int offset, int length) {
    delegate.onData(direction, data, offset, length);
  }

  @Override
  public void flush() {
    delegate.flush();
  }

  @Override
  public void close() {
    try {
      delegate.flush();
    } finally {
      try {
        stream.close();
      } catch (IOException ex) {
        throw new UncheckedIOException("Cannot close output file", ex);
      }
    }
  }
}
