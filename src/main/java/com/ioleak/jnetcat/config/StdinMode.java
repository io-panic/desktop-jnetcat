package com.ioleak.jnetcat.config;

import java.util.Locale;

/**
 * How stdin is read and forwarded to the socket: {@code auto} (raw bytes when stdin is not a
 * terminal, line mode when it is), {@code lines} (Ncat-like UTF-8 lines with a trailing LF, or CRLF
 * with {@code -C}) or {@code raw} (binary safe chunks, nothing added).
 */
public enum StdinMode {
  AUTO,
  LINES,
  RAW;

  /** Parses {@code auto}, {@code lines} or {@code raw} ({@code line}/{@code binary} accepted). */
  public static StdinMode parse(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("expected auto, lines or raw");
    }
    switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "auto":
        return AUTO;
      case "lines", "line":
        return LINES;
      case "raw", "binary":
        return RAW;
      default:
        throw new IllegalArgumentException(
            "expected auto, lines or raw (got '" + value.trim() + "')");
    }
  }
}
