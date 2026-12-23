package com.ioleak.jnetcat.config;

import java.time.Duration;

/**
 * Input/output behaviour: listening concurrency and access control, local binding, stdin/socket
 * activity, stdin mode ({@code --jn-stdin}) and EOF handling.
 */
public record IoOptions(
    boolean keepListening,
    Integer maxConnections,
    AccessPolicy access,
    String sourceAddress,
    Integer sourcePort,
    boolean readStdin,
    boolean readSocket,
    boolean shutdownOnEof,
    boolean crlf,
    Duration quitAfterEof,
    Integer scanThreads,
    Integer receiveLimit,
    StdinMode stdinMode) {

  public IoOptions {
    access = access == null ? AccessPolicy.none() : access;
    stdinMode = stdinMode == null ? StdinMode.AUTO : stdinMode;
  }
}
