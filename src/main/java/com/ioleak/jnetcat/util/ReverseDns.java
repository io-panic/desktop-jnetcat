package com.ioleak.jnetcat.util;

import java.net.InetAddress;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Best-effort PTR lookups for scan reports ({@code --jn-reverse-dns}). Lookups run concurrently on
 * virtual threads with a total time budget; failures and timeouts yield {@code null} (no PTR). A
 * lookup that returns the numeric address itself means "no PTR".
 */
public final class ReverseDns {

  public static final int DEFAULT_TIMEOUT_MS = 1000;

  private ReverseDns() {}

  /**
   * Resolves PTR names for the given addresses. The returned map has one entry per distinct
   * address; the value is the host name or {@code null} when unknown/timed out.
   */
  public static Map<InetAddress, String> resolveAll(
      Collection<InetAddress> addresses, int timeoutMs) {
    Map<InetAddress, String> result = new HashMap<>();
    if (addresses == null || addresses.isEmpty()) {
      return result;
    }
    int timeout = timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs;
    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    try {
      Map<InetAddress, Future<String>> futures = new LinkedHashMap<>();
      for (InetAddress address : new LinkedHashSet<>(addresses)) {
        futures.put(address, executor.submit(address::getHostName));
      }
      long deadline = System.nanoTime() + timeout * 1_000_000L;
      for (Map.Entry<InetAddress, Future<String>> entry : futures.entrySet()) {
        String ptr = null;
        try {
          long remaining = deadline - System.nanoTime();
          if (remaining > 0) {
            ptr = normalize(entry.getKey(), entry.getValue().get(remaining, TimeUnit.NANOSECONDS));
          } else {
            entry.getValue().cancel(true);
          }
        } catch (TimeoutException ex) {
          entry.getValue().cancel(true);
        } catch (ExecutionException ex) {
          // resolution failure: no PTR
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
        }
        result.put(entry.getKey(), ptr);
      }
    } finally {
      executor.shutdownNow();
    }
    return result;
  }

  /** Returns {@code null} when the candidate is blank or is just the numeric address. */
  static String normalize(InetAddress address, String candidate) {
    if (candidate == null || candidate.isBlank()) {
      return null;
    }
    String value = candidate.trim();
    if (address != null && value.equals(address.getHostAddress())) {
      return null;
    }
    return value;
  }
}
