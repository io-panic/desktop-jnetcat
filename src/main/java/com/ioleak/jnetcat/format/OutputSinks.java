package com.ioleak.jnetcat.format;

import com.ioleak.jnetcat.config.OutputOptions;
import com.ioleak.jnetcat.util.Io;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public final class OutputSinks {

  private OutputSinks() {}

  public static OutputSink create(OutputFormat format, OutputStream out) {
    return create(format, out, false);
  }

  public static OutputSink create(OutputFormat format, OutputStream out, boolean timestamp) {
    return switch (format) {
      case RAW -> new RawOutput(out);
      case HEX -> new HexOutput(out, timestamp);
      case SILENT -> new SilentOutput();
    };
  }

  /**
   * Creates the complete output pipeline: stdout format sink, plus optional raw session dump
   * ({@code -o}) and hex dump ({@code -x}) files.
   */
  public static OutputSink create(OutputOptions options, OutputStream stdout) throws IOException {
    List<OutputSink> sinks = new ArrayList<>();
    sinks.add(create(options.format(), stdout, options.timestamp()));

    try {
      if (options.outputFile() != null) {
        OutputStream stream = Io.openOutput(options.outputFile(), options.append());
        sinks.add(new ClosingOutput(new RawOutput(stream, true), stream));
      }
      if (options.hexDumpFile() != null) {
        OutputStream stream = Io.openOutput(options.hexDumpFile(), options.append());
        sinks.add(new ClosingOutput(new HexOutput(stream), stream));
      }
    } catch (IOException ex) {
      for (OutputSink sink : sinks) {
        Io.closeQuietly(sink::close);
      }
      throw ex;
    }

    return sinks.size() == 1 ? sinks.get(0) : new CompositeSink(sinks);
  }
}
