package com.ioleak.jnetcat.config;

import java.time.Duration;

/**
 * Client reconnection and listen bind retry ({@code --jn-retry <n|forever>} and {@code
 * --jn-retry-interval <time>}): the total number of attempts (1 = no retry, {@link #FOREVER} =
 * unlimited) and the fixed pause between two attempts.
 */
public record RetryConfig(int maxAttempts, Duration interval) {

  /** Unlimited attempts ({@code --jn-retry forever}). */
  public static final int FOREVER = 0;

  public static final Duration DEFAULT_INTERVAL = Duration.ofSeconds(1);

  /** No retry: a single attempt (the default). */
  public static final RetryConfig NONE = new RetryConfig(1, DEFAULT_INTERVAL);

  public RetryConfig {
    if (maxAttempts < FOREVER) {
      throw new IllegalArgumentException(
          "retry count must be >= 1 or forever (got " + maxAttempts + ")");
    }
    interval = interval == null ? DEFAULT_INTERVAL : interval;
    if (interval.isNegative()) {
      throw new IllegalArgumentException("retry interval must be >= 0 (got " + interval + ")");
    }
  }

  public static RetryConfig defaults() {
    return NONE;
  }

  public boolean forever() {
    return maxAttempts == FOREVER;
  }

  public boolean enabled() {
    return forever() || maxAttempts > 1;
  }

  /** True when another attempt is allowed after {@code attemptsMade} attempts. */
  public boolean hasAttemptsLeft(int attemptsMade) {
    return forever() || attemptsMade < maxAttempts;
  }

  /** {@code forever} or the attempt count, for log lines. */
  public String limitLabel() {
    return forever() ? "forever" : Integer.toString(maxAttempts);
  }
}
