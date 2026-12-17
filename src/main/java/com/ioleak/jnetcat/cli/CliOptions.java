package com.ioleak.jnetcat.cli;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.util.PortRanges;

/**
 * Values explicitly provided on the command line. {@code null} means "not provided".
 */
public record CliOptions(
        boolean help,
        boolean version,
        Mode mode,
        Protocol protocol,
        AddressFamily family,
        Boolean nodns,
        Boolean keepOpen,
        Boolean noShutdown,
        Boolean recvOnly,
        Boolean sendOnly,
        Boolean crlf,
        Boolean appendOutput,
        Integer verbosity,
        String source,
        Integer sourcePort,
        Duration connectTimeout,
        Duration idleTimeout,
        Duration delay,
        Duration quitAfterEof,
        ExecMode execMode,
        String execCommand,
        String outputFile,
        String hexDumpFile,
        OutputFormat outputFormat,
        ServerKind handlerKind,
        String quotesFile,
        String bindHost,
        String profile,
        List<String> positionals) {

  public CliOptions {
    positionals = positionals == null ? List.of() : List.copyOf(positionals);
  }

  /**
   * Applies the explicit CLI values on top of the builder (which already holds defaults + profile),
   * including positional arguments whose meaning depends on the resulting mode.
   */
  public void applyTo(RunConfig.Builder builder) {
    if (mode != null) { builder.mode(mode); }
    if (protocol != null) { builder.protocol(protocol); }
    if (family != null) { builder.family(family); }
    if (Boolean.TRUE.equals(nodns)) { builder.resolveDns(false); }
    if (keepOpen != null) { builder.keepListening(keepOpen); }
    if (noShutdown != null) { builder.shutdownOnEof(!noShutdown); }
    if (Boolean.TRUE.equals(recvOnly)) { builder.readStdin(false); }
    if (Boolean.TRUE.equals(sendOnly)) { builder.readSocket(false); }
    if (crlf != null) { builder.crlf(crlf); }
    if (appendOutput != null) { builder.appendOutput(appendOutput); }
    if (verbosity != null) { builder.verbosity(verbosity); }
    if (source != null) { builder.sourceAddress(source); }
    if (connectTimeout != null) { builder.connectTimeout(connectTimeout); }
    if (idleTimeout != null) { builder.idleTimeout(idleTimeout); }
    if (delay != null) { builder.delay(delay); }
    if (quitAfterEof != null) { builder.quitAfterEof(quitAfterEof); }
    if (execMode != null) {
      builder.execMode(execMode);
      builder.execCommand(execCommand);
    }
    if (outputFile != null) { builder.outputFile(Path.of(outputFile)); }
    if (hexDumpFile != null) { builder.hexDumpFile(Path.of(hexDumpFile)); }
    if (outputFormat != null) { builder.outputFormat(outputFormat); }
    if (handlerKind != null) { builder.serverKind(handlerKind); }
    if (quotesFile != null) { builder.quotesFile(Path.of(quotesFile)); }

    if (bindHost != null) {
      if (builder.mode() != Mode.SERVER) {
        throw new CliException("--jn-bind is only valid in listen mode (-l)");
      }
      builder.host(bindHost);
    }

    Mode effectiveMode = builder.mode();
    boolean portsFromPositionals = applyPositionals(builder, effectiveMode);

    if (sourcePort != null) {
      if (effectiveMode == Mode.SERVER) {
        if (portsFromPositionals) {
          throw new CliException("Listen port specified twice (-p and positional argument)");
        }
        builder.ports(List.of(PortRange.of(sourcePort)));
      } else {
        builder.sourcePort(sourcePort);
      }
    }
  }

  private boolean applyPositionals(RunConfig.Builder builder, Mode effectiveMode) {
    if (positionals.isEmpty()) {
      return false;
    }

    return switch (effectiveMode) {
      case SERVER -> {
        if (positionals.size() > 1) {
          throw new CliException("Listen mode accepts a single port argument (got: "
                  + String.join(" ", positionals) + ")");
        }
        PortRange range = parsePortToken(positionals.get(0));
        if (range.isRange()) {
          throw new CliException("Port ranges are only supported with -z (scan mode)");
        }
        builder.ports(List.of(range));
        yield true;
      }
      case CLIENT -> {
        if (positionals.size() > 2) {
          throw new CliException("Too many arguments: " + String.join(" ", positionals));
        }
        builder.host(positionals.get(0));
        if (positionals.size() == 2) {
          PortRange range = parsePortToken(positionals.get(1));
          if (range.isRange()) {
            throw new CliException("Port ranges are only supported with -z (scan mode)");
          }
          builder.ports(List.of(range));
          yield true;
        }
        yield false;
      }
      case SCAN -> {
        builder.host(positionals.get(0));
        if (positionals.size() > 1) {
          builder.ports(parsePortTokens(positionals.subList(1, positionals.size())));
          yield true;
        }
        yield false;
      }
    };
  }

  private static PortRange parsePortToken(String token) {
    try {
      return PortRanges.parse(token);
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private static List<PortRange> parsePortTokens(List<String> tokens) {
    try {
      return PortRanges.parseAll(tokens);
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }
}
