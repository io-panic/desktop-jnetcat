package com.ioleak.jnetcat.config;

import java.util.stream.IntStream;

/** A single port ({@code low == high}) or an inclusive port range (used with {@code -z}). */
public record PortRange(int low, int high) {

  public PortRange {
    if (low < 0 || low > 65535) {
      throw new IllegalArgumentException("port must be between 0 and 65535 (got " + low + ")");
    }
    if (high < 0 || high > 65535) {
      throw new IllegalArgumentException("port must be between 0 and 65535 (got " + high + ")");
    }
    if (low > high) {
      throw new IllegalArgumentException(
          "invalid port range " + low + "-" + high + " (start is greater than end)");
    }
  }

  public static PortRange of(int port) {
    return new PortRange(port, port);
  }

  public boolean isRange() {
    return low != high;
  }

  public int count() {
    return high - low + 1;
  }

  public IntStream ports() {
    return IntStream.rangeClosed(low, high);
  }
}
