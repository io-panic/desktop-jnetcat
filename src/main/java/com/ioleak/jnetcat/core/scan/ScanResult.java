package com.ioleak.jnetcat.core.scan;

public record ScanResult(String host, int port, Status status, long elapsedMs) {

  public enum Status {
    SUCCEEDED,
    FAILED,
    TIMED_OUT
  }
}
