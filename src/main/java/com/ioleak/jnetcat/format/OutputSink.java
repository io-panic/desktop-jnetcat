package com.ioleak.jnetcat.format;

public interface OutputSink {

  /**
   * Called for every chunk of data received from or sent to the network.
   *
   * @param length number of valid bytes in {@code data}, starting at {@code offset}
   */
  void onData(Direction direction, byte[] data, int offset, int length);

  void flush();

  /** Releases the underlying resources (file dumps). Default: nothing to do. */
  default void close() {
  }
}
