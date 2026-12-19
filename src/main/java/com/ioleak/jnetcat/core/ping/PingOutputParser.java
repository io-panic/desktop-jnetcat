package com.ioleak.jnetcat.core.ping;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the output of one OS ping echo (Windows, Linux iputils/BusyBox, macOS) without relying on
 * localized words.
 *
 * <p>Reply lines are recognised because every Windows IPv4 and Unix ping reply carries a {@code
 * TTL} token ({@code TTL=54}, {@code ttl=64}) next to the round trip time ({@code time=12ms},
 * {@code temps=12 ms}, {@code time=0.045 ms}). Windows IPv6 omits the TTL and is recognised by the
 * {@code =}/{@code <} time pattern ({@code time<1ms}, {@code time=12ms}) on a line that is not a
 * statistics summary. Summary lines ({@code Minimum = 0ms, Maximum = 0ms, Average = 0ms}, {@code
 * rtt min/avg/max/mdev = ...}, {@code round-trip min/avg/max = ...}) are skipped by keyword and by
 * the fact that they carry several time values on a single line. {@code <1ms} (and {@code <=1ms})
 * is reported as its upper bound, 1.0 ms.
 */
public final class PingOutputParser {

  /** Round trip time of one echo reply in milliseconds, and its TTL when the tool reports it. */
  public record Reply(double rttMs, Integer ttl) {}

  private static final Pattern TTL = Pattern.compile("(?i)\\bttl\\s*[=:]\\s*(\\d{1,3})\\b");
  private static final Pattern RTT =
      Pattern.compile("([<>]=?|=)\\s?(\\d+(?:[.,]\\d+)?)\\s*ms\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SUMMARY =
      Pattern.compile(
          "(?i)min/avg|mdev|round-trip|minimum|maximum|average|statist|moyenne|m[ií]nimo|m[aá]ximo");

  private PingOutputParser() {}

  /**
   * Extracts the echo reply of one ping run, or {@link Optional#empty()} when the run produced no
   * reply (timeout, unreachable host, 100% loss, unexpected output).
   */
  public static Optional<Reply> parse(String output) {
    if (output == null || output.isEmpty()) {
      return Optional.empty();
    }
    Reply fallback = null;
    for (String line : output.split("\\R")) {
      if (line.isBlank() || SUMMARY.matcher(line).find()) {
        continue;
      }
      Matcher matcher = RTT.matcher(line);
      double value = 0;
      int matches = 0;
      while (matcher.find()) {
        matches++;
        value = number(matcher.group(2));
      }
      if (matches != 1) {
        continue;
      }
      Matcher ttl = TTL.matcher(line);
      Integer ttlValue = ttl.find() ? Integer.valueOf(ttl.group(1)) : null;
      Reply reply = new Reply(round(value), ttlValue);
      if (ttlValue != null) {
        return Optional.of(reply);
      }
      if (fallback == null) {
        fallback = reply;
      }
    }
    return Optional.ofNullable(fallback);
  }

  private static double number(String text) {
    try {
      return Double.parseDouble(text.replace(',', '.'));
    } catch (NumberFormatException ex) {
      return 0.0;
    }
  }

  private static double round(double value) {
    return Math.round(value * 1000.0) / 1000.0;
  }
}
