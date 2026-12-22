package com.ioleak.jnetcat.config;

/**
 * Compression layer of a file or directory transfer ({@code --jn-gzip}). The sender compresses the
 * stream when the option is set; the receiver only decompresses what the sender produced (for
 * directories the format is auto-detected, for a single file the receiver needs the option).
 */
public enum Compression {

  /** Plain stream: raw file bytes, or a tar archive for a directory. */
  NONE,
  /** Gzip-compressed stream ({@code java.util.zip.GZIPOutputStream}). */
  GZIP;

  /** Marker inserted before {@code sha256} in the transfer log lines (empty when not gzipped). */
  public String logMarker() {
    return this == GZIP ? "gzip, " : "";
  }
}
