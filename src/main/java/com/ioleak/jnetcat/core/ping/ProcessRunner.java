package com.ioleak.jnetcat.core.ping;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs one external command (the OS {@code ping} binary) and captures its merged stdout/stderr.
 * Injected in tests so the ICMP pinger can be exercised without a real ping executable.
 */
@FunctionalInterface
public interface ProcessRunner {

  /** Outcome of one command: exit code (-1 when timed out or interrupted), output, timeout flag. */
  record Outcome(int exitCode, String output, boolean timedOut) {}

  /**
   * Runs the command and waits at most {@code timeoutMs} milliseconds. On timeout the process is
   * killed and {@link Outcome#timedOut()} is true. {@link IOException} means the process could not
   * be started (missing binary, ...).
   */
  Outcome run(List<String> command, int timeoutMs) throws IOException;

  /** Default runner: {@code ProcessBuilder}, forced timeout, merged output, {@code LC_ALL=C}. */
  static ProcessRunner system() {
    return (command, timeoutMs) -> {
      ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
      if (SystemPing.currentOs() != SystemPing.Os.WINDOWS) {
        Map<String, String> environment = builder.environment();
        environment.put("LC_ALL", "C");
        environment.put("LANG", "C");
      }
      Process process = builder.start();
      boolean finished;
      try {
        finished = process.waitFor(Math.max(1, timeoutMs), TimeUnit.MILLISECONDS);
        if (!finished) {
          process.destroyForcibly();
          process.waitFor(2, TimeUnit.SECONDS);
        }
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        process.destroyForcibly();
        return new Outcome(-1, "", true);
      }
      String output = read(process);
      int exitCode = finished ? process.exitValue() : -1;
      return new Outcome(exitCode, output, !finished);
    };
  }

  private static String read(Process process) {
    try (InputStream input = process.getInputStream()) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      return "";
    }
  }
}
