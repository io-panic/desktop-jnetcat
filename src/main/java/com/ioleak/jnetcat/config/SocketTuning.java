package com.ioleak.jnetcat.config;

/**
 * Low-level socket tuning: TCP buffer sizes ({@code -I} / {@code -O}), UDP broadcast ({@code -b}),
 * {@code TCP_NODELAY} ({@code --jn-nodelay}), TCP keepalive ({@code --jn-keepalive}) and {@code
 * SO_REUSEADDR} ({@code --jn-reuseaddr}). Sizes and times are requests to the operating system,
 * which may round or clamp them.
 */
public record SocketTuning(
    Integer receiveBufferSize,
    Integer sendBufferSize,
    boolean broadcast,
    boolean noDelay,
    KeepAlive keepAlive,
    boolean reuseAddress) {

  /** TCP keepalive parameters in seconds ({@code SO_KEEPALIVE} plus the platform limits). */
  public record KeepAlive(Integer idleSeconds, Integer intervalSeconds, Integer count) {

    public KeepAlive {
      if (idleSeconds != null && idleSeconds < 1) {
        throw new IllegalArgumentException(
            "keepalive idle time must be >= 1 second (got " + idleSeconds + ")");
      }
      if (intervalSeconds != null && intervalSeconds < 1) {
        throw new IllegalArgumentException(
            "keepalive interval must be >= 1 second (got " + intervalSeconds + ")");
      }
      if (count != null && (count < 1 || count > 255)) {
        throw new IllegalArgumentException(
            "keepalive count must be between 1 and 255 (got " + count + ")");
      }
    }

    /** Keepalive with the operating system defaults (idle, interval and count not overridden). */
    public static KeepAlive enabled() {
      return new KeepAlive(null, null, null);
    }
  }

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

  /** Buffer sizes and UDP broadcast only (no socket-level flags). */
  public SocketTuning(Integer receiveBufferSize, Integer sendBufferSize, boolean broadcast) {
    this(receiveBufferSize, sendBufferSize, broadcast, false, null, false);
  }

  public static SocketTuning none() {
    return new SocketTuning(null, null, false, false, null, false);
  }

  public boolean isEmpty() {
    return receiveBufferSize == null
        && sendBufferSize == null
        && !broadcast
        && !noDelay
        && keepAlive == null
        && !reuseAddress;
  }
}
