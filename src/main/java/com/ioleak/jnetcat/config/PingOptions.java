package com.ioleak.jnetcat.config;

import com.ioleak.jnetcat.util.HostTemplate;
import java.time.Duration;

/**
 * Ping / benchmark options ({@code --jn-ping}): repeated timing per target (TCP connect by default,
 * ICMP echo through the OS {@code ping} binary with {@code --jn-ping-icmp}), latency ranking and an
 * optional watchdog loop. Only valid in ping mode; targets, the port, exclusions, concurrency and
 * report export reuse the scan options ({@code --jn-ports}, {@code --jn-exclude}, {@code
 * --jn-target-file}, {@code --jn-scan-threads}, {@code --jn-report}...).
 */
public record PingOptions(
    int count,
    Duration interval,
    Integer top,
    boolean loop,
    boolean stopOnUp,
    Integer failStop,
    HostTemplate hostTemplate,
    boolean icmp,
    String icmpBinary) {

  public static final int DEFAULT_COUNT = 5;
  public static final int MAX_COUNT = 100;
  public static final Duration DEFAULT_LOOP_INTERVAL = Duration.ofSeconds(5);

  public PingOptions {
    if (count < 1 || count > MAX_COUNT) {
      throw new IllegalArgumentException(
          "ping count must be between 1 and " + MAX_COUNT + " (got " + count + ")");
    }
    interval = interval == null ? Duration.ZERO : interval;
    if (interval.isNegative()) {
      throw new IllegalArgumentException("ping interval must be >= 0");
    }
    if (top != null && top < 1) {
      throw new IllegalArgumentException("ping top must be >= 1 (got " + top + ")");
    }
    if (failStop != null && failStop < 1) {
      throw new IllegalArgumentException("ping fail-stop must be >= 1 (got " + failStop + ")");
    }
    if (failStop != null && !loop) {
      throw new IllegalArgumentException("--jn-ping-fail-stop requires --jn-ping-loop");
    }
    if (stopOnUp && !loop) {
      throw new IllegalArgumentException("--jn-ping-stop-on-up requires --jn-ping-loop");
    }
    if (icmpBinary != null) {
      icmpBinary = icmpBinary.trim();
      if (icmpBinary.isEmpty()) {
        throw new IllegalArgumentException("--jn-ping-icmp-bin requires a non-empty value");
      }
    }
    if (!icmp && icmpBinary != null) {
      throw new IllegalArgumentException("--jn-ping-icmp-bin requires --jn-ping-icmp");
    }
  }

  public static PingOptions defaults() {
    return new PingOptions(
        DEFAULT_COUNT, Duration.ZERO, null, false, false, null, null, false, null);
  }

  /** True when any ping-only option is set (used to reject them outside ping mode). */
  public boolean hasOptions() {
    return count != DEFAULT_COUNT
        || !interval.isZero()
        || top != null
        || loop
        || stopOnUp
        || failStop != null
        || hostTemplate != null
        || icmp
        || icmpBinary != null;
  }

  /** Pause between two attempts of the same target in milliseconds (0 = back to back). */
  public int intervalMs() {
    return (int) Math.min(Integer.MAX_VALUE, interval.toMillis());
  }

  /** Watchdog period: {@code --jn-ping-interval}, or 5s when {@code --jn-ping-loop} has none. */
  public long loopIntervalMs() {
    Duration period = interval.isZero() ? DEFAULT_LOOP_INTERVAL : interval;
    return Math.max(1L, Math.min(Integer.MAX_VALUE, period.toMillis()));
  }
}
