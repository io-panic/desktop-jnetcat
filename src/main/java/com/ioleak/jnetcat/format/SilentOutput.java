package com.ioleak.jnetcat.format;

public final class SilentOutput implements OutputSink {

  @Override
  public void onData(Direction direction, byte[] data, int offset, int length) {
    // Nothing to display
  }

  @Override
  public void flush() {
    // Nothing to flush
  }
}
