package com.ioleak.jnetcat.config;

import java.time.Duration;

public record Timing(Duration connectTimeout, Duration idleTimeout, Duration delay) {

  public Timing {
    connectTimeout = connectTimeout == null ? Duration.ZERO : connectTimeout;
    idleTimeout = idleTimeout == null ? Duration.ZERO : idleTimeout;
    delay = delay == null ? Duration.ZERO : delay;
    if (connectTimeout.isNegative() || idleTimeout.isNegative() || delay.isNegative()) {
      throw new IllegalArgumentException("time values must be >= 0");
    }
  }

  public int connectTimeoutMs() {
    return millis(connectTimeout);
  }

  public int idleTimeoutMs() {
    return millis(idleTimeout);
  }

  public int delayMs() {
    return millis(delay);
  }

  private static int millis(Duration duration) {
    return (int) Math.min(Integer.MAX_VALUE, duration.toMillis());
  }
}
