package com.ioleak.jnetcat.core.ping.report;

import com.ioleak.jnetcat.core.ping.PingResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Text ranking of a ping benchmark: reachable targets sorted by average latency (rank 1 is the
 * fastest), then the unreachable targets. {@code top} (nullable) limits how many reachable rows are
 * printed; the others are summarized, and unreachable targets are only counted (the report file
 * always contains every target). {@code PORT} shows {@code -} in ICMP mode (port 0) and a {@code
 * TTL} column is added only when at least one ICMP reply reported a TTL.
 */
public final class PingTextReport {

  private static final String[] BASE_HEADERS = {
    "RANK", "HOST", "ADDRESS", "PORT", "OK/N", "LOSS", "MIN", "AVG", "MEDIAN", "MAX"
  };

  private PingTextReport() {}

  public static String render(List<PingResult> results, Integer top) {
    List<PingResult> ranked = PingResult.ranked(results);
    List<PingResult> up = ranked.stream().filter(PingResult::up).toList();
    List<PingResult> down = ranked.stream().filter(result -> !result.up()).toList();
    List<PingResult> shown = top == null || top >= up.size() ? up : up.subList(0, top);

    if (shown.isEmpty() && down.isEmpty()) {
      return "";
    }

    boolean showTtl = shown.stream().anyMatch(result -> result.ttl() != null);
    String[] headers =
        showTtl ? Arrays.copyOf(BASE_HEADERS, BASE_HEADERS.length + 1) : BASE_HEADERS;
    if (showTtl) {
      headers[BASE_HEADERS.length] = "TTL";
    }

    StringBuilder text = new StringBuilder();
    List<String[]> rows = new ArrayList<>();
    int rank = 0;
    for (PingResult result : shown) {
      rank++;
      rows.add(row(result, rank, showTtl));
    }
    appendTable(text, headers, rows);

    if (top != null && up.size() > shown.size()) {
      text.append("... ")
          .append(up.size() - shown.size())
          .append(" more reachable target(s) not shown (use --jn-report <file> for the full list)")
          .append('\n');
    }

    if (!down.isEmpty()) {
      text.append('\n');
      if (top != null) {
        text.append("Unreachable: ")
            .append(down.size())
            .append(" target(s) with no successful attempt\n");
      } else {
        text.append("Unreachable targets:\n");
        for (PingResult result : down) {
          text.append("  ").append(result.host());
          if (result.address() != null && !result.address().equals(result.host())) {
            text.append(" (").append(result.address()).append(')');
          }
          text.append("  0/")
              .append(result.attempts())
              .append(" (")
              .append(result.lossPct())
              .append("% loss)\n");
        }
      }
    }
    return text.toString();
  }

  private static String[] row(PingResult result, int rank, boolean showTtl) {
    String[] base = {
      String.valueOf(rank),
      result.host(),
      address(result),
      result.port() > 0 ? String.valueOf(result.port()) : "-",
      result.succeeded() + "/" + result.attempts(),
      result.lossPct() + "%",
      ms(result.minMs()),
      ms(result.avgMs()),
      ms(result.medianMs()),
      ms(result.maxMs())
    };
    if (!showTtl) {
      return base;
    }
    String[] withTtl = Arrays.copyOf(base, base.length + 1);
    withTtl[base.length] = result.ttl() == null ? "-" : String.valueOf(result.ttl());
    return withTtl;
  }

  private static void appendTable(StringBuilder text, String[] headers, List<String[]> rows) {
    if (rows.isEmpty()) {
      return;
    }
    int[] widths = new int[headers.length];
    for (int column = 0; column < headers.length; column++) {
      widths[column] = headers[column].length();
    }
    for (String[] row : rows) {
      for (int column = 0; column < row.length; column++) {
        widths[column] = Math.max(widths[column], row[column].length());
      }
    }
    appendRow(text, headers, widths);
    for (String[] row : rows) {
      appendRow(text, row, widths);
    }
  }

  private static void appendRow(StringBuilder text, String[] row, int[] widths) {
    for (int column = 0; column < row.length; column++) {
      String value = row[column];
      int padding = widths[column] - value.length();
      if (column > 0) {
        text.append("  ");
      }
      if (column >= 3) {
        text.append(" ".repeat(padding));
        text.append(value);
      } else {
        text.append(value);
        if (column < row.length - 1) {
          text.append(" ".repeat(padding));
        }
      }
    }
    text.append('\n');
  }

  private static String address(PingResult result) {
    return result.address() == null || result.address().isEmpty() ? "-" : result.address();
  }

  private static String ms(double value) {
    return String.format(Locale.ROOT, "%.1fms", value);
  }
}
