package com.ioleak.jnetcat.core.ping;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Outcome of pinging one target: {@code --jn-ping-count} attempts (TCP connects on a single port,
 * or ICMP echoes when {@code --jn-ping-icmp} is set), each timed and reported in milliseconds
 * (microsecond precision). A target with no successful attempt is down ({@link #succeeded()} is 0
 * and the latency fields are 0). {@code address} is the numeric address of the resolved target and
 * {@code ptr} its reverse DNS name when {@code --jn-reverse-dns} resolved one (both nullable).
 * {@code port} is 0 in ICMP mode; {@code ttl} is only reported by ICMP echo replies (null otherwise
 * and for down targets).
 */
public record PingResult(
    String host,
    String address,
    String ptr,
    int port,
    int attempts,
    int succeeded,
    double minMs,
    double avgMs,
    double medianMs,
    double maxMs,
    Integer ttl) {

  public PingResult {
    host = host == null ? "" : host;
    if (attempts < 0 || succeeded < 0 || succeeded > attempts) {
      throw new IllegalArgumentException(
          "invalid ping counters: " + succeeded + "/" + attempts + " succeeded");
    }
    if (succeeded == 0) {
      ttl = null;
    }
  }

  /** Builds a TCP result from the nanosecond samples of the successful attempts. */
  public static PingResult of(
      String host, String address, String ptr, int port, int attempts, long[] samplesNanos) {
    return of(host, address, ptr, port, attempts, samplesNanos, null);
  }

  /** Builds a result from the nanosecond samples of the successful attempts and an optional TTL. */
  public static PingResult of(
      String host,
      String address,
      String ptr,
      int port,
      int attempts,
      long[] samplesNanos,
      Integer ttl) {
    if (samplesNanos == null || samplesNanos.length == 0) {
      return new PingResult(host, address, ptr, port, attempts, 0, 0, 0, 0, 0, null);
    }
    long[] sorted = samplesNanos.clone();
    Arrays.sort(sorted);
    long sum = 0;
    for (long sample : sorted) {
      sum += sample;
    }
    int middle = sorted.length / 2;
    long medianNanos =
        sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    return new PingResult(
        host,
        address,
        ptr,
        port,
        attempts,
        sorted.length,
        roundMs(sorted[0]),
        roundMs(sum / sorted.length),
        roundMs(medianNanos),
        roundMs(sorted[sorted.length - 1]),
        ttl);
  }

  public boolean up() {
    return succeeded > 0;
  }

  /** Percentage of failed attempts (0-100, truncated). */
  public int lossPct() {
    if (attempts <= 0) {
      return 100;
    }
    return (attempts - succeeded) * 100 / attempts;
  }

  /**
   * Ranking order: reachable targets first, fastest average first (ties by median then host name),
   * then unreachable targets in their original order.
   */
  public static List<PingResult> ranked(List<PingResult> results) {
    List<PingResult> ranked = new ArrayList<>();
    results.stream()
        .filter(PingResult::up)
        .sorted(
            Comparator.comparingDouble(PingResult::avgMs)
                .thenComparingDouble(PingResult::medianMs)
                .thenComparing(PingResult::host))
        .forEach(ranked::add);
    results.stream().filter(result -> !result.up()).forEach(ranked::add);
    return List.copyOf(ranked);
  }

  private static double roundMs(long nanos) {
    return Math.round(nanos / 1_000.0) / 1000.0;
  }
}
