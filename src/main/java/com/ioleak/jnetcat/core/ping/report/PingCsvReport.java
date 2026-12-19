package com.ioleak.jnetcat.core.ping.report;

import com.ioleak.jnetcat.core.ping.PingResult;
import java.util.List;
import java.util.Locale;

/**
 * RFC 4180 CSV report of a ping benchmark: one row per target in ranked order (reachable targets
 * first, fastest average first, then unreachable ones with an empty rank and latency fields).
 * {@code port} is empty in ICMP mode and {@code ttl} is only filled when the tool reported one.
 */
public final class PingCsvReport {

  private static final String HEADER =
      "rank,host,address,port,attempts,succeeded,lossPct,minMs,avgMs,medianMs,maxMs,ptr,ttl";

  private PingCsvReport() {}

  public static String render(List<PingResult> results) {
    StringBuilder csv = new StringBuilder(HEADER).append('\n');
    int rank = 0;
    for (PingResult result : PingResult.ranked(results)) {
      boolean up = result.up();
      if (up) {
        rank++;
      }
      csv.append(up ? String.valueOf(rank) : "")
          .append(',')
          .append(quote(result.host()))
          .append(',')
          .append(quote(result.address()))
          .append(',')
          .append(result.port() > 0 ? String.valueOf(result.port()) : "")
          .append(',')
          .append(result.attempts())
          .append(',')
          .append(result.succeeded())
          .append(',')
          .append(result.lossPct())
          .append(',')
          .append(up ? ms(result.minMs()) : "")
          .append(',')
          .append(up ? ms(result.avgMs()) : "")
          .append(',')
          .append(up ? ms(result.medianMs()) : "")
          .append(',')
          .append(up ? ms(result.maxMs()) : "")
          .append(',')
          .append(quote(result.ptr()))
          .append(',')
          .append(result.ttl() == null ? "" : String.valueOf(result.ttl()))
          .append('\n');
    }
    return csv.toString();
  }

  private static String ms(double value) {
    return String.format(Locale.ROOT, "%.3f", value);
  }

  private static String quote(String value) {
    if (value == null || value.isEmpty()) {
      return "";
    }
    boolean needsQuotes = false;
    StringBuilder escaped = new StringBuilder(value.length() + 8);
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      if (character == '"') {
        needsQuotes = true;
        escaped.append("\"\"");
      } else {
        if (character == ',' || character == '\r' || character == '\n') {
          needsQuotes = true;
        }
        escaped.append(character);
      }
    }
    return needsQuotes ? "\"" + escaped + "\"" : escaped.toString();
  }
}
