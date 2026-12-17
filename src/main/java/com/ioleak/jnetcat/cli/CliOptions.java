package com.ioleak.jnetcat.cli;

import java.nio.file.Path;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;

/**
 * Values explicitly provided on the command line. {@code null} means "not provided".
 */
public record CliOptions(
        boolean help,
        boolean version,
        Mode mode,
        Protocol protocol,
        String host,
        Integer port,
        ServerKind serverKind,
        OutputFormat output,
        Integer soTimeoutMs,
        Boolean keepListening,
        Boolean interactive,
        String quotesFile,
        String profile) {

  public void applyTo(RunConfig.Builder builder) {
    if (mode != null) {
      builder.mode(mode);
    }
    if (protocol != null) {
      builder.protocol(protocol);
    }
    if (host != null) {
      builder.host(host);
    }
    if (port != null) {
      builder.port(port);
    }
    if (serverKind != null) {
      builder.serverKind(serverKind);
    }
    if (output != null) {
      builder.output(output);
    }
    if (soTimeoutMs != null) {
      builder.soTimeoutMs(soTimeoutMs);
    }
    if (keepListening != null) {
      builder.keepListening(keepListening);
    }
    if (interactive != null) {
      builder.interactive(interactive);
    }
    if (quotesFile != null) {
      builder.quotesFile(Path.of(quotesFile));
    }
  }
}
