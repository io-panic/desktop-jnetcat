package com.ioleak.jnetcat.config;

import java.time.Duration;

/**
 * Input/output behaviour: local binding, stdin/socket activity and EOF handling.
 */
public record IoOptions(
        boolean keepListening,
        String sourceAddress,
        Integer sourcePort,
        boolean readStdin,
        boolean readSocket,
        boolean shutdownOnEof,
        boolean crlf,
        Duration quitAfterEof) {
}
