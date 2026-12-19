package com.ioleak.jnetcat.config;

import java.nio.file.Path;

import com.ioleak.jnetcat.format.OutputFormat;

public record OutputOptions(
        OutputFormat format,
        Path outputFile,
        Path hexDumpFile,
        boolean append,
        int verbosity,
        boolean timestamp) {

  public OutputOptions(OutputFormat format, Path outputFile, Path hexDumpFile, boolean append, int verbosity) {
    this(format, outputFile, hexDumpFile, append, verbosity, false);
  }

  public OutputOptions {
    format = format == null ? OutputFormat.RAW : format;
    if (verbosity < 0) {
      throw new IllegalArgumentException("verbosity must be >= 0 (got " + verbosity + ")");
    }
  }
}
