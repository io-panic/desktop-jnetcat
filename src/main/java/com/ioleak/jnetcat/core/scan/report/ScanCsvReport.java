package com.ioleak.jnetcat.core.scan.report;

import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;
import java.util.List;
import java.util.Locale;

/** RFC 4180 CSV report: one row per scanned port, empty fields when unknown. */
public final class ScanCsvReport {

  private static final String HEADER =
      "host,port,protocol,state,latencyMs,service,product,version,banner,tls,address,ptr";

  private ScanCsvReport() {}

  public static String render(List<ScanResult> results, Protocol protocol) {
    String protocolName = protocol.name().toLowerCase(Locale.ROOT);
    StringBuilder csv = new StringBuilder(HEADER).append('\n');
    for (ScanResult result : results) {
      ServiceInfo service = result.service();
      csv.append(quote(result.host()))
          .append(',')
          .append(result.port())
          .append(',')
          .append(protocolName)
          .append(',')
          .append(ScanTextReport.state(result))
          .append(',')
          .append(result.elapsedMs())
          .append(',')
          .append(quote(service == null ? null : service.name()))
          .append(',')
          .append(quote(service == null ? null : service.product()))
          .append(',')
          .append(quote(service == null ? null : service.version()))
          .append(',')
          .append(quote(service == null ? null : service.banner()))
          .append(',')
          .append(quote(service == null ? null : service.tls()))
          .append(',')
          .append(quote(result.address()))
          .append(',')
          .append(quote(result.ptr()))
          .append('\n');
    }
    return csv.toString();
  }

  static String quote(String value) {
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
