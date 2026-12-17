package com.ioleak.jnetcat.format;

import java.io.OutputStream;

public final class OutputSinks {

  private OutputSinks() {
  }

  public static OutputSink create(OutputFormat format, OutputStream out) {
    return switch (format) {
      case RAW -> new RawOutput(out);
      case HEX -> new HexOutput(out);
      case SILENT -> new SilentOutput();
    };
  }
}
