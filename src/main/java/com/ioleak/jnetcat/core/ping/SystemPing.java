package com.ioleak.jnetcat.core.ping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Builds the OS {@code ping} command line for a single ICMP echo. No privileges are needed: the
 * system binary already uses ICMP (Windows {@code ping.exe}, iputils/BusyBox {@code ping}, BSD
 * {@code ping}). The resolved numeric address is passed so the external tool never resolves names
 * (the address literal also selects IPv4 or IPv6 without extra flags).
 *
 * <p>Flags: Windows {@code -n 1 -w <ms>}; Linux/BusyBox {@code -c 1 -W <sec>}; macOS/BSD {@code -c
 * 1 -W <ms>}.
 */
public final class SystemPing {

  /** Wait used when the connect timeout is 0 (no timeout): the external process needs a bound. */
  public static final int DEFAULT_TIMEOUT_MS = 10_000;

  /** Extra time granted to the external process for startup and output flushing. */
  public static final int PROCESS_MARGIN_MS = 2_000;

  public enum Os {
    WINDOWS,
    MAC,
    UNIX
  }

  private SystemPing() {}

  public static Os currentOs() {
    String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (name.contains("win")) {
      return Os.WINDOWS;
    }
    if (name.contains("mac") || name.contains("darwin") || name.contains("bsd")) {
      return Os.MAC;
    }
    return Os.UNIX;
  }

  /** Exact argv to run one echo against the numeric {@code address} with the given timeout. */
  public static List<String> command(String binary, Os os, int timeoutMs, String address) {
    String executable = binary == null || binary.isBlank() ? defaultBinary(os) : binary.trim();
    int timeout = timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs;
    List<String> command = new ArrayList<>(8);
    command.add(executable);
    switch (os) {
      case WINDOWS -> {
        command.add("-n");
        command.add("1");
        command.add("-w");
        command.add(String.valueOf(timeout));
      }
      case MAC -> {
        command.add("-c");
        command.add("1");
        command.add("-W");
        command.add(String.valueOf(timeout));
      }
      case UNIX -> {
        command.add("-c");
        command.add("1");
        command.add("-W");
        command.add(String.valueOf(Math.max(1, (timeout + 999) / 1000)));
      }
    }
    command.add(address);
    return List.copyOf(command);
  }

  /** Default ping binary: {@code ping} (Windows prefers {@code %SystemRoot%\System32\ping.exe}). */
  public static String defaultBinary(Os os) {
    if (os == Os.WINDOWS) {
      String systemRoot = System.getenv("SystemRoot");
      if (systemRoot != null && !systemRoot.isBlank()) {
        Path candidate = Path.of(systemRoot, "System32", "ping.exe");
        if (Files.isRegularFile(candidate)) {
          return candidate.toString();
        }
      }
    }
    return "ping";
  }

  /** Total wait handed to {@link ProcessRunner}: the echo timeout plus a startup margin. */
  public static int processTimeoutMs(int timeoutMs) {
    int timeout = timeoutMs <= 0 ? DEFAULT_TIMEOUT_MS : timeoutMs;
    return timeout + PROCESS_MARGIN_MS;
  }
}
