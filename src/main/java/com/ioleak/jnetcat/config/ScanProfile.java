package com.ioleak.jnetcat.config;

import java.util.Locale;

/**
 * Scan timing profiles (Nmap-style {@code -T0..-T5}): concurrency, delay between probes and
 * service-probe read timeout. Explicit {@code --jn-scan-threads}, {@code -d} and {@code -i} values
 * always take precedence over the profile.
 */
public enum ScanProfile {

  /** T0 - paranoid: one probe at a time, 1s between probes. */
  T0("paranoid", 1, 1000, 3000),
  /** T1 - sneaky: one probe at a time, 500ms between probes. */
  T1("sneaky", 1, 500, 3000),
  /** T2 - polite: 4 concurrent probes, 200ms between probes. */
  T2("polite", 4, 200, 2500),
  /** T3 - normal (default): 16 concurrent probes, no delay. */
  T3("normal", 16, 0, 1500),
  /** T4 - aggressive: 64 concurrent probes, no delay. */
  T4("aggressive", 64, 0, 1000),
  /** T5 - insane: 256 concurrent probes, no delay. */
  T5("insane", 256, 0, 500);

  private final String label;
  private final int concurrency;
  private final int delayMs;
  private final int readTimeoutMs;

  ScanProfile(String label, int concurrency, int delayMs, int readTimeoutMs) {
    this.label = label;
    this.concurrency = concurrency;
    this.delayMs = delayMs;
    this.readTimeoutMs = readTimeoutMs;
  }

  public String label() {
    return label;
  }

  public int concurrency() {
    return concurrency;
  }

  public int delayMs() {
    return delayMs;
  }

  public int readTimeoutMs() {
    return readTimeoutMs;
  }

  public static ScanProfile parse(String value) {
    String candidate = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    for (ScanProfile profile : values()) {
      if (profile.name().toLowerCase(Locale.ROOT).equals(candidate)
          || profile.label.equals(candidate)) {
        return profile;
      }
    }
    throw new IllegalArgumentException(
        "Invalid scan profile '"
            + value
            + "' (expected T0-T5 or paranoid, sneaky, polite, normal, aggressive, insane)");
  }
}
