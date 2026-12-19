package com.ioleak.jnetcat.format;

/** Format of the scan report written by {@code --jn-report}. */
public enum ReportFormat {
  /** Human readable, nmap-like tables grouped by host. */
  TEXT,
  /** Machine readable JSON document (hand written, no dependency). */
  JSON,
  /** RFC 4180 CSV, one row per scanned port. */
  CSV
}
