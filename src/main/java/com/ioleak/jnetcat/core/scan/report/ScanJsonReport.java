package com.ioleak.jnetcat.core.scan.report;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;

import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;

/**
 * JSON report written by hand (no dependency): root object with tool/version/generatedAt/
 * protocol, a {@code hosts} array (host, optional latencyMs, ports array) and a
 * {@code summary} object. Only non-null service fields are emitted; quotes and control
 * characters are escaped.
 */
public final class ScanJsonReport {

  private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ISO_INSTANT;

  private ScanJsonReport() {
  }

  public static String render(List<ScanResult> results, Protocol protocol, String toolVersion) {
    return render(results, protocol, toolVersion, Instant.now().truncatedTo(ChronoUnit.SECONDS));
  }

  public static String render(List<ScanResult> results, Protocol protocol, String toolVersion,
                              Instant generatedAt) {
    Map<String, List<ScanResult>> byHost = new LinkedHashMap<>();
    for (ScanResult result : results) {
      byHost.computeIfAbsent(result.host(), host -> new ArrayList<>()).add(result);
    }

    StringBuilder json = new StringBuilder();
    json.append("{\n");
    json.append("  \"tool\": \"jnetcat\",\n");
    json.append("  \"version\": \"").append(escape(toolVersion)).append("\",\n");
    json.append("  \"generatedAt\": \"").append(TIMESTAMP.format(generatedAt)).append("\",\n");
    json.append("  \"protocol\": \"").append(protocol.name().toLowerCase(Locale.ROOT)).append("\",\n");

    if (byHost.isEmpty()) {
      json.append("  \"hosts\": [],\n");
    } else {
      json.append("  \"hosts\": [\n");
      int hostIndex = 0;
      for (Map.Entry<String, List<ScanResult>> entry : byHost.entrySet()) {
        if (hostIndex++ > 0) {
          json.append(",\n");
        }
        appendHost(json, entry.getKey(), entry.getValue());
      }
      json.append("\n  ],\n");
    }

    long open = results.stream()
            .filter(result -> result.status() == ScanResult.Status.SUCCEEDED)
            .count();
    json.append("  \"summary\": {\n");
    json.append("    \"hosts\": ").append(byHost.size()).append(",\n");
    json.append("    \"portsScanned\": ").append(results.size()).append(",\n");
    json.append("    \"portsOpen\": ").append(open).append('\n');
    json.append("  }\n");
    json.append("}\n");
    return json.toString();
  }

  private static void appendHost(StringBuilder json, String host, List<ScanResult> results) {
    String address = null;
    LinkedHashSet<String> hostnames = new LinkedHashSet<>();
    for (ScanResult result : results) {
      if (address == null) {
        address = result.address();
      }
      if (result.ptr() != null && !result.ptr().isEmpty()) {
        hostnames.add(result.ptr());
      }
    }

    json.append("    {\n");
    json.append("      \"host\": \"").append(escape(host)).append("\",\n");
    if (address != null && !address.isEmpty()) {
      json.append("      \"address\": \"").append(escape(address)).append("\",\n");
    }
    if (!hostnames.isEmpty()) {
      json.append("      \"hostnames\": [");
      int index = 0;
      for (String name : hostnames) {
        if (index++ > 0) {
          json.append(", ");
        }
        json.append('"').append(escape(name)).append('"');
      }
      json.append("],\n");
    }
    OptionalLong latency = results.stream()
            .filter(result -> result.status() == ScanResult.Status.SUCCEEDED)
            .mapToLong(ScanResult::elapsedMs)
            .min();
    if (latency.isPresent()) {
      json.append("      \"latencyMs\": ").append(latency.getAsLong()).append(",\n");
    }
    json.append("      \"ports\": [");
    for (int index = 0; index < results.size(); index++) {
      json.append(index == 0 ? "\n" : ",\n");
      appendPort(json, results.get(index));
    }
    json.append("\n      ]\n    }");
  }

  private static void appendPort(StringBuilder json, ScanResult result) {
    json.append("        {\n");
    json.append("          \"port\": ").append(result.port()).append(",\n");
    json.append("          \"state\": \"").append(ScanTextReport.state(result)).append("\",\n");
    json.append("          \"latencyMs\": ").append(result.elapsedMs());
    ServiceInfo service = result.service();
    if (service != null) {
      appendField(json, "service", service.name());
      appendField(json, "product", service.product());
      appendField(json, "version", service.version());
      appendField(json, "banner", service.banner());
      appendField(json, "tls", service.tls());
    }
    json.append("\n        }");
  }

  private static void appendField(StringBuilder json, String name, String value) {
    if (value == null || value.isEmpty()) {
      return;
    }
    json.append(",\n          \"").append(name).append("\": \"").append(escape(value)).append('"');
  }

  static String escape(String value) {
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
