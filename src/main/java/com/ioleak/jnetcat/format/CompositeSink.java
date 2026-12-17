package com.ioleak.jnetcat.format;

import java.util.List;

public final class CompositeSink implements OutputSink {

  private final List<OutputSink> sinks;

  public CompositeSink(List<OutputSink> sinks) {
    this.sinks = List.copyOf(sinks);
  }

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    for (OutputSink sink : sinks) {
      sink.onData(direction, data, offset, length);
    }
  }

  @Override
  public synchronized void flush() {
    for (OutputSink sink : sinks) {
      sink.flush();
    }
  }

  @Override
  public synchronized void close() {
    for (OutputSink sink : sinks) {
      sink.close();
    }
  }
}
