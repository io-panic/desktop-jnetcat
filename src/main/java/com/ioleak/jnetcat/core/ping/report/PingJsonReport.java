package com.ioleak.jnetcat.core.ping.report;

import com.ioleak.jnetcat.core.ping.PingResult;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/**
 * JSON report written by hand (no dependency): root object with tool/version/generatedAt/protocol/
 * port/count, a {@code hosts} array in ranked order (rank only for reachable targets, latency
 * fields only when at least one attempt succeeded, optional TTL) and a {@code summary} object.
 * {@code port} is only emitted for TCP pings; quotes and control characters are escaped.
 */
public final class PingJsonReport {

  private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ISO_INSTANT;

  private PingJsonReport() {}

  public static String render(
      List<PingResult> results, int port, int count, String protocol, String toolVersion) {
    return render(
        results, port, count, protocol, toolVersion, Instant.now().truncatedTo(ChronoUnit.SECONDS));
  }

  public static String render(
      List<PingResult> results,
      int port,
      int count,
      String protocol,
      String toolVersion,
      Instant generatedAt) {
    List<PingResult> ranked = PingResult.ranked(results);
    StringBuilder json = new StringBuilder();
    json.append("{\n");
    json.append("  \"tool\": \"jnetcat\",\n");
    json.append("  \"version\": \"").append(escape(toolVersion)).append("\",\n");
    json.append("  \"generatedAt\": \"").append(TIMESTAMP.format(generatedAt)).append("\",\n");
    json.append("  \"protocol\": \"").append(escape(protocol)).append("\",\n");
    if (port > 0) {
      json.append("  \"port\": ").append(port).append(",\n");
    }
    json.append("  \"count\": ").append(count).append(",\n");

    if (ranked.isEmpty()) {
      json.append("  \"hosts\": [],\n");
    } else {
      json.append("  \"hosts\": [\n");
      int rank = 0;
      for (int index = 0; index < ranked.size(); index++) {
        if (index > 0) {
          json.append(",\n");
        }
        PingResult result = ranked.get(index);
        if (result.up()) {
          rank++;
        }
        appendHost(json, result, result.up() ? rank : null);
      }
      json.append("\n  ],\n");
    }

    long reachable = ranked.stream().filter(PingResult::up).count();
    json.append("  \"summary\": {\n");
    json.append("    \"hosts\": ").append(ranked.size()).append(",\n");
    json.append("    \"reachable\": ").append(reachable).append('\n');
    json.append("  }\n");
    json.append("}\n");
    return json.toString();
  }

  private static void appendHost(StringBuilder json, PingResult result, Integer rank) {
    json.append("    {\n");
    if (rank != null) {
      json.append("      \"rank\": ").append(rank).append(",\n");
    }
    json.append("      \"host\": \"").append(escape(result.host())).append("\",\n");
    if (result.address() != null && !result.address().isEmpty()) {
      json.append("      \"address\": \"").append(escape(result.address())).append("\",\n");
    }
    if (result.ptr() != null && !result.ptr().isEmpty()) {
      json.append("      \"ptr\": \"").append(escape(result.ptr())).append("\",\n");
    }
    if (result.port() > 0) {
      json.append("      \"port\": ").append(result.port()).append(",\n");
    }
    if (result.ttl() != null) {
      json.append("      \"ttl\": ").append(result.ttl()).append(",\n");
    }
    json.append("      \"attempts\": ").append(result.attempts()).append(",\n");
    json.append("      \"succeeded\": ").append(result.succeeded()).append(",\n");
    json.append("      \"lossPct\": ").append(result.lossPct());
    if (result.up()) {
      json.append(",\n");
      json.append("      \"minMs\": ").append(number(result.minMs())).append(",\n");
      json.append("      \"avgMs\": ").append(number(result.avgMs())).append(",\n");
      json.append("      \"medianMs\": ").append(number(result.medianMs())).append(",\n");
      json.append("      \"maxMs\": ").append(number(result.maxMs())).append('\n');
    } else {
      json.append('\n');
    }
    json.append("    }");
  }

  private static String number(double value) {
    return String.format(Locale.ROOT, "%.3f", value);
  }

  private static String escape(String value) {
    if (value == null) {
      return "";
    }
    StringBuilder escaped = new StringBuilder(value.length() + 8);
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      switch (character) {
        case '"' -> escaped.append("\\\"");
        case '\\' -> escaped.append("\\\\");
        case '\b' -> escaped.append("\\b");
        case '\f' -> escaped.append("\\f");
        case '\n' -> escaped.append("\\n");
        case '\r' -> escaped.append("\\r");
        case '\t' -> escaped.append("\\t");
        default -> {
          if (character < 0x20) {
            escaped.append(String.format(Locale.ROOT, "\\u%04x", (int) character));
          } else {
            escaped.append(character);
          }
        }
      }
    }
    return escaped.toString();
  }
}
