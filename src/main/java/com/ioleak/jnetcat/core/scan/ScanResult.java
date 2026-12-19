package com.ioleak.jnetcat.core.scan;

/**
 * Outcome of probing one (host, port) pair. {@code SUCCEEDED} is an open port, {@code FAILED} a
 * closed (or actively refused) port and {@code TIMED_OUT} a filtered one. {@code service} is only
 * present when service detection ran ({@code --jn-service}). {@code address} is the numeric address
 * of the scanned target and {@code ptr} its reverse DNS name when {@code --jn-reverse-dns} resolved
 * one (both nullable for synthetic results).
 */
public record ScanResult(
    String host,
    int port,
    Status status,
    long elapsedMs,
    ServiceInfo service,
    String address,
    String ptr) {

  public enum Status {
    SUCCEEDED,
    FAILED,
    TIMED_OUT
  }

  public ScanResult(String host, int port, Status status, long elapsedMs) {
    this(host, port, status, elapsedMs, null, null, null);
  }

  public ScanResult(String host, int port, Status status, long elapsedMs, ServiceInfo service) {
    this(host, port, status, elapsedMs, service, null, null);
  }
}
