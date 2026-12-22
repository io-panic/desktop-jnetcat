package com.ioleak.jnetcat.config;

import java.nio.file.Path;
import java.util.List;

/**
 * File and directory transfer mode ({@code --jn-send} / {@code --jn-receive} / {@code
 * --jn-send-dir} / {@code --jn-receive-dir}), TCP only. A directory is streamed as a tar archive;
 * {@link Compression#GZIP} ({@code --jn-gzip}) wraps the stream in gzip.
 */
public record TransferConfig(
    Path sendFile,
    Path receiveFile,
    List<Path> sendDirs,
    Path receiveDir,
    Compression compression) {

  public TransferConfig {
    sendDirs = sendDirs == null ? List.of() : List.copyOf(sendDirs);
    compression = compression == null ? Compression.NONE : compression;
  }

  /** Convenience constructor without directory transfers and without compression. */
  public TransferConfig(Path sendFile, Path receiveFile) {
    this(sendFile, receiveFile, List.of(), null, Compression.NONE);
  }

  public static TransferConfig none() {
    return new TransferConfig(null, null, List.of(), null, Compression.NONE);
  }

  public boolean isSend() {
    return sendFile != null;
  }

  public boolean isReceive() {
    return receiveFile != null;
  }

  public boolean isSendDir() {
    return !sendDirs.isEmpty();
  }

  public boolean isReceiveDir() {
    return receiveDir != null;
  }

  public boolean isActive() {
    return isSend() || isReceive() || isSendDir() || isReceiveDir();
  }

  public boolean gzip() {
    return compression == Compression.GZIP;
  }
}
