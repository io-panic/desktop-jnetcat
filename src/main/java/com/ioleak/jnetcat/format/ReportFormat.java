package com.ioleak.jnetcat.format;

import java.util.Locale;

/** Format of the scan report written by {@code --jn-report}. */
public enum ReportFormat {
  /** Human readable, nmap-like tables grouped by host. */
  TEXT,
  /** Machine readable JSON document (hand written, no dependency). */
  JSON,
  /** RFC 4180 CSV, one row per scanned port. */
  CSV;

  /**
   * Parses a report format name (case-insensitive, surrounding spaces ignored, {@code txt} is
   * accepted as an alias of {@code text}).
   *
   * @throws IllegalArgumentException with a message naming the invalid value and the accepted ones
   */
  public static ReportFormat parse(String value) {
    String candidate = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return switch (candidate) {
      case "text", "txt" -> TEXT;
      case "json" -> JSON;
      case "csv" -> CSV;
      default -> throw new IllegalArgumentException("'" + value + "' (expected text, json or csv)");
    };
  }
}
