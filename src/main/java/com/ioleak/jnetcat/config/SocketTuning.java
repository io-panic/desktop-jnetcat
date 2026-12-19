package com.ioleak.jnetcat.config;

/**
 * Low-level socket tuning: TCP buffer sizes ({@code -I} / {@code -O}) and UDP broadcast ({@code
 * -b}). Sizes are requests to the operating system, which may round or clamp them.
 */
public record SocketTuning(Integer receiveBufferSize, Integer sendBufferSize, boolean broadcast) {

  public SocketTuning {
    if (receiveBufferSize != null && receiveBufferSize < 1) {
      throw new IllegalArgumentException(
          "receive buffer size must be >= 1 (got " + receiveBufferSize + ")");
    }
    if (sendBufferSize != null && sendBufferSize < 1) {
      throw new IllegalArgumentException(
          "send buffer size must be >= 1 (got " + sendBufferSize + ")");
    }
  }

  public static SocketTuning none() {
    return new SocketTuning(null, null, false);
  }

  public boolean isEmpty() {
    return receiveBufferSize == null && sendBufferSize == null && !broadcast;
  }
}
