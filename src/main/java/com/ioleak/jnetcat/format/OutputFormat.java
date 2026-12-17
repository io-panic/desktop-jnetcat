package com.ioleak.jnetcat.format;

public enum OutputFormat {
  /** Received data is written verbatim to the output stream (pipe friendly). */
  RAW,
  /** Received and sent data is displayed as a hexdump, prefixed with its direction. */
  HEX,
  /** Nothing is displayed. */
  SILENT
}
