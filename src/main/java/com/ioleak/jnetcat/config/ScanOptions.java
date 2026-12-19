package com.ioleak.jnetcat.config;

import com.ioleak.jnetcat.format.ReportFormat;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Nmap-style scan options ({@code --jn-nmap}, {@code --jn-service}, {@code --jn-scan-profile},
 * targets/exclusions and report export). Only valid in scan mode ({@code -z}).
 */
public record ScanOptions(
    boolean nmap,
    boolean service,
    ScanProfile profile,
    List<String> targets,
    List<String> exclude,
    Path reportFile,
    ReportFormat reportFormat,
    boolean reverseDns) {

  public ScanOptions(
      boolean nmap,
      boolean service,
      ScanProfile profile,
      List<String> targets,
      List<String> exclude,
      Path reportFile,
      ReportFormat reportFormat) {
    this(nmap, service, profile, targets, exclude, reportFile, reportFormat, false);
  }

  public ScanOptions {
    targets = List.copyOf(cleanList(targets));
    exclude = List.copyOf(cleanList(exclude));
    if (reportFormat != null && reportFile == null) {
      throw new IllegalArgumentException("--jn-report-format requires --jn-report <file>");
    }
  }

  public static ScanOptions defaults() {
    return new ScanOptions(false, false, null, List.of(), List.of(), null, null, false);
  }

  private static List<String> cleanList(List<String> values) {
    if (values == null) {
      return List.of();
    }
    List<String> result = new ArrayList<>();
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        result.add(value.trim());
      }
    }
    return List.copyOf(result);
  }

  /** True when any scan-only option is set (used to reject them outside scan mode). */
  public boolean hasOptions() {
    return nmap
        || service
        || reverseDns
        || profile != null
        || !targets.isEmpty()
        || !exclude.isEmpty()
        || reportFile != null
        || reportFormat != null;
  }

  public ScanProfile effectiveProfile() {
    return profile == null ? ScanProfile.T3 : profile;
  }

  /**
   * Report format to use for {@link #reportFile()}: explicit {@code --jn-report-format}, else
   * derived from the file extension ({@code .json}, {@code .csv}), else text.
   */
  public ReportFormat effectiveReportFormat() {
    if (reportFormat != null) {
      return reportFormat;
    }
    Path fileName = reportFile == null ? null : reportFile.getFileName();
    if (fileName != null) {
      String name = fileName.toString().toLowerCase(Locale.ROOT);
      if (name.endsWith(".json")) {
        return ReportFormat.JSON;
      }
      if (name.endsWith(".csv")) {
        return ReportFormat.CSV;
      }
    }
    return ReportFormat.TEXT;
  }
}
