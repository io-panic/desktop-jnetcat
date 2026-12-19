package com.ioleak.jnetcat.format;

public enum OutputFormat {
  /** Received data is written verbatim to the output stream (pipe friendly). */
  RAW,
  /** Received and sent data is displayed as a hexdump, prefixed with its direction. */
  HEX,
  /** Nothing is displayed. */
  SILENT;

  /**
   * Parses a format name (case-insensitive, surrounding spaces ignored).
   *
   * @throws IllegalArgumentException with a message naming the invalid value and the accepted ones
   */
  public static OutputFormat parse(String value) {
    String candidate = value == null ? "" : value.trim();
    for (OutputFormat format : values()) {
      if (format.name().equalsIgnoreCase(candidate)) {
        return format;
      }
    }
    throw new IllegalArgumentException("'" + value + "' (expected raw, hex or silent)");
  }
}
