package com.ioleak.jnetcat.core.scan.report;

import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Nmap-like text report: one block per host ({@code Scan report for <host>}, latency line and a
 * {@code PORT STATE SERVICE [VERSION]} table). With verbosity 0 only open ports and hosts with at
 * least one open port are shown; verbose output adds closed and filtered rows.
 */
public final class ScanTextReport {

  private ScanTextReport() {}

  public static String render(List<ScanResult> results, Protocol protocol, int verbosity) {
    Map<String, List<ScanResult>> byHost = new LinkedHashMap<>();
    for (ScanResult result : results) {
      byHost.computeIfAbsent(result.host(), host -> new ArrayList<>()).add(result);
    }

    StringBuilder text = new StringBuilder();
    String suffix = "/" + protocol.name().toLowerCase(Locale.ROOT);
    boolean verbose = verbosity > 0;
    for (Map.Entry<String, List<ScanResult>> entry : byHost.entrySet()) {
      List<ScanResult> hostResults = entry.getValue();
      List<ScanResult> open =
          hostResults.stream()
              .filter(result -> result.status() == ScanResult.Status.SUCCEEDED)
              .toList();
      if (open.isEmpty() && !verbose) {
        continue;
      }
      if (text.length() > 0) {
        text.append('\n');
      }
      text.append("Scan report for ").append(hostTitle(entry.getKey(), hostResults)).append('\n');
      if (open.isEmpty()) {
        text.append("Host appears down (no open port responded).\n");
      } else {
        long latencyMs = open.stream().mapToLong(ScanResult::elapsedMs).min().orElse(0L);
        text.append("Host is up (")
            .append(String.format(Locale.ROOT, "%.3fs", latencyMs / 1000.0))
            .append(" latency).\n");
      }
      appendTable(text, verbose ? hostResults : open, suffix);
    }
    return text.toString();
  }

  static String state(ScanResult result) {
    return switch (result.status()) {
      case SUCCEEDED -> "open";
      case FAILED -> "closed";
      case TIMED_OUT -> "filtered";
    };
  }

  /** {@code ptr (address)} when a PTR was resolved, {@code label (address)} when they differ. */
  private static String hostTitle(String label, List<ScanResult> results) {
    String address = null;
    String ptr = null;
    for (ScanResult result : results) {
      if (address == null) {
        address = result.address();
      }
      if (ptr == null) {
        ptr = result.ptr();
      }
    }
    if (ptr != null && !ptr.equals(label)) {
      return address == null ? ptr : ptr + " (" + address + ")";
    }
    if (address != null && !address.equals(label)) {
      return label + " (" + address + ")";
    }
    return label;
  }

  private static void appendTable(StringBuilder text, List<ScanResult> rows, String suffix) {
    if (rows.isEmpty()) {
      return;
    }
    List<String[]> cells = new ArrayList<>();
    for (ScanResult result : rows) {
      cells.add(
          new String[] {
            result.port() + suffix, state(result), serviceName(result), serviceVersion(result)
          });
    }
    boolean versions = cells.stream().anyMatch(row -> !row[3].isEmpty());
    String[] headers = {"PORT", "STATE", "SERVICE", "VERSION"};
    int columns = versions ? 4 : 3;
    int[] widths = new int[columns];
    for (int column = 0; column < columns; column++) {
      widths[column] = headers[column].length();
      for (String[] row : cells) {
        widths[column] = Math.max(widths[column], row[column].length());
      }
    }
    appendRow(text, headers, widths, columns);
    for (String[] row : cells) {
      appendRow(text, row, widths, columns);
    }
  }

  private static void appendRow(StringBuilder text, String[] row, int[] widths, int columns) {
    for (int column = 0; column < columns; column++) {
      String value = row[column];
      text.append(value);
      if (column < columns - 1) {
        for (int pad = value.length(); pad < widths[column]; pad++) {
          text.append(' ');
        }
        text.append("  ");
      }
    }
    text.append('\n');
  }

  private static String serviceName(ScanResult result) {
    ServiceInfo service = result.service();
    return service == null || service.name() == null ? "-" : service.name();
  }

  private static String serviceVersion(ScanResult result) {
    ServiceInfo service = result.service();
    if (service == null) {
      return "";
    }
    String product = service.product();
    String version = service.version();
    if (product != null && version != null) {
      return product + " " + version;
    }
    if (product != null) {
      return product;
    }
    return version == null ? "" : version;
  }
}
