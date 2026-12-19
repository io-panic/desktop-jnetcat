package com.ioleak.jnetcat.cli;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.ListFiles;
import com.ioleak.jnetcat.util.PortRanges;
import com.ioleak.jnetcat.util.PortServices;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Values explicitly provided on the command line. {@code null} means "not provided". */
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
    boolean jnHttp,
    String httpRoot,
    Integer maxConnections,
    Integer receiveBufferSize,
    Integer sendBufferSize,
    boolean broadcast,
    List<String> allow,
    String allowFile,
    List<String> deny,
    String denyFile,
    boolean ssl,
    Boolean sslVerify,
    String sslCert,
    String sslKey,
    String sslTrustfile,
    List<String> sslCiphers,
    String sslServername,
    List<String> sslAlpn,
    String sendFile,
    String receiveFile,
    boolean timestamp,
    boolean sslInfo,
    Integer scanThreads,
    Integer receiveLimit,
    boolean nmap,
    boolean service,
    String portsSpec,
    Integer topPorts,
    ScanProfile scanProfile,
    List<String> exclude,
    String targetFile,
    String reportFile,
    ReportFormat reportFormat,
    boolean reverseDns,
    List<ForwardSpec> forwards,
    Integer proxyServerPort,
    String proxyHost,
    Integer proxyPort,
    ProxyType proxyType,
    String proxyUsername,
    String proxyPassword,
    List<String> positionals) {

  private static final int DEFAULT_NMAP_TOP_PORTS = 100;

  public CliOptions {
    allow = allow == null ? null : List.copyOf(allow);
    deny = deny == null ? null : List.copyOf(deny);
    sslCiphers = sslCiphers == null ? null : List.copyOf(sslCiphers);
    sslAlpn = sslAlpn == null ? null : List.copyOf(sslAlpn);
    exclude = exclude == null ? null : List.copyOf(exclude);
    forwards = forwards == null ? List.of() : List.copyOf(forwards);
    positionals = positionals == null ? List.of() : List.copyOf(positionals);
  }

  /**
   * Applies the explicit CLI values on top of the builder (which already holds defaults + profile),
   * including positional arguments whose meaning depends on the resulting mode.
   */
  public void applyTo(RunConfig.Builder builder) {
    if (mode != null) {
      builder.mode(mode);
    }
    if (protocol != null) {
      builder.protocol(protocol);
    }
    if (family != null) {
      builder.family(family);
    }
    if (Boolean.TRUE.equals(nodns)) {
      builder.resolveDns(false);
    }
    if (keepOpen != null) {
      builder.keepListening(keepOpen);
    }
    if (noShutdown != null) {
      builder.shutdownOnEof(!noShutdown);
    }
    if (Boolean.TRUE.equals(recvOnly)) {
      builder.readStdin(false);
    }
    if (Boolean.TRUE.equals(sendOnly)) {
      builder.readSocket(false);
    }
    if (crlf != null) {
      builder.crlf(crlf);
    }
    if (appendOutput != null) {
      builder.appendOutput(appendOutput);
    }
    if (verbosity != null) {
      builder.verbosity(verbosity);
    }
    if (source != null) {
      builder.sourceAddress(source);
    }
    if (connectTimeout != null) {
      builder.connectTimeout(connectTimeout);
    }
    if (idleTimeout != null) {
      builder.idleTimeout(idleTimeout);
    }
    if (delay != null) {
      builder.delay(delay);
    }
    if (quitAfterEof != null) {
      builder.quitAfterEof(quitAfterEof);
    }
    if (execMode != null) {
      builder.execMode(execMode);
      builder.execCommand(execCommand);
    }
    if (outputFile != null) {
      builder.outputFile(Path.of(outputFile));
    }
    if (hexDumpFile != null) {
      builder.hexDumpFile(Path.of(hexDumpFile));
    }
    if (outputFormat != null) {
      builder.outputFormat(outputFormat);
    }
    if (handlerKind != null) {
      builder.serverKind(handlerKind);
    }
    if (jnHttp) {
      builder.mode(Mode.SERVER);
      builder.serverKind(ServerKind.HTTP);
      builder.keepListening(true);
    }
    if (quotesFile != null) {
      builder.quotesFile(Path.of(quotesFile));
    }
    if (httpRoot != null) {
      builder.httpRoot(Path.of(httpRoot));
    }
    if (maxConnections != null) {
      builder.maxConnections(maxConnections);
    }
    if (receiveBufferSize != null) {
      builder.receiveBufferSize(receiveBufferSize);
    }
    if (sendBufferSize != null) {
      builder.sendBufferSize(sendBufferSize);
    }
    if (broadcast) {
      builder.broadcast(true);
    }
    applyAccessPolicy(builder);

    if (ssl) {
      builder.ssl(true);
    }
    if (sslVerify != null) {
      builder.sslVerify(sslVerify);
    }
    if (sslCert != null) {
      builder.sslCert(Path.of(sslCert));
    }
    if (sslKey != null) {
      builder.sslKey(Path.of(sslKey));
    }
    if (sslTrustfile != null) {
      builder.sslTrustfile(Path.of(sslTrustfile));
    }
    if (sslCiphers != null) {
      builder.sslCiphers(sslCiphers);
    }
    if (sslServername != null) {
      builder.sslServername(sslServername);
    }
    if (sslAlpn != null) {
      builder.sslAlpn(sslAlpn);
    }
    if (sendFile != null) {
      builder.sendFile(Path.of(sendFile));
    }
    if (receiveFile != null) {
      builder.receiveFile(Path.of(receiveFile));
    }
    if (timestamp) {
      builder.timestamp(true);
    }
    if (sslInfo) {
      builder.sslInfo(true);
    }
    if (scanThreads != null) {
      builder.scanThreads(scanThreads);
    }
    if (receiveLimit != null) {
      builder.receiveLimit(receiveLimit);
    }
    if (nmap) {
      builder.mode(Mode.SCAN);
      builder.scanNmap(true);
    }
    if (service) {
      builder.mode(Mode.SCAN);
      builder.scanNmap(true);
      builder.scanService(true);
    }
    if (scanProfile != null) {
      builder.scanProfile(scanProfile);
    }
    if (exclude != null) {
      builder.scanExclude(exclude);
    }
    if (reportFile != null) {
      builder.scanReportFile(Path.of(reportFile));
    }
    if (reportFormat != null) {
      builder.scanReportFormat(reportFormat);
    }
    if (reverseDns) {
      builder.scanReverseDns(true);
    }
    if (!forwards.isEmpty()) {
      builder.forwards(forwards);
    }
    if (proxyServerPort != null) {
      builder.port(proxyServerPort);
    }
    if (proxyHost != null) {
      builder.proxyHost(proxyHost);
    }
    if (proxyPort != null) {
      builder.proxyPort(proxyPort);
    }
    if (proxyType != null) {
      builder.proxyType(proxyType);
    }
    if (proxyUsername != null) {
      builder.proxyUsername(proxyUsername);
      builder.proxyPassword(proxyPassword);
    }

    if (bindHost != null) {
      if (!builder.mode().isListener()) {
        throw new CliException(
            "--jn-bind is only valid in listen mode (-l), forward mode or proxy mode");
      }
      builder.host(bindHost);
    }

    Mode effectiveMode = builder.mode();
    if (reverseDns) {
      if (!builder.isScanNmap()) {
        throw new CliException("--jn-reverse-dns requires --jn-nmap");
      }
      if (Boolean.TRUE.equals(nodns)) {
        throw new CliException("--jn-reverse-dns cannot be combined with -n/--nodns");
      }
    }
    validateScanOptions(effectiveMode);
    validateProxyOptions(builder, effectiveMode);
    boolean nmapMode = builder.isScanNmap();
    if ((exclude != null || targetFile != null) && !nmapMode) {
      throw new CliException("Options --jn-exclude and --jn-target-file require --jn-nmap");
    }
    if (reportFormat != null && reportFile == null) {
      throw new CliException("--jn-report-format requires --jn-report <file>");
    }
    if (portsSpec != null && topPorts != null) {
      throw new CliException("Options --jn-ports and --jn-top-ports are mutually exclusive");
    }

    boolean portsFromPositionals =
        nmapMode
            ? applyNmapTargets(builder, positionals)
            : applyPositionals(builder, effectiveMode);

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

    applyScanPorts(builder, portsFromPositionals, nmapMode);

    if (jnHttp && !builder.hasPorts()) {
      builder.port(RunConfig.DEFAULT_HTTP_PORT);
    }
  }

  private void validateScanOptions(Mode effectiveMode) {
    if (effectiveMode == Mode.SCAN) {
      return;
    }
    List<String> scanOnly = new ArrayList<>();
    if (portsSpec != null) {
      scanOnly.add("--jn-ports");
    }
    if (topPorts != null) {
      scanOnly.add("--jn-top-ports");
    }
    if (scanProfile != null) {
      scanOnly.add("--jn-scan-profile");
    }
    if (exclude != null) {
      scanOnly.add("--jn-exclude");
    }
    if (targetFile != null) {
      scanOnly.add("--jn-target-file");
    }
    if (reportFile != null) {
      scanOnly.add("--jn-report");
    }
    if (reportFormat != null) {
      scanOnly.add("--jn-report-format");
    }
    if (!scanOnly.isEmpty()) {
      throw new CliException("Options " + String.join(", ", scanOnly) + " require -z (scan mode)");
    }
  }

  private void validateProxyOptions(RunConfig.Builder builder, Mode effectiveMode) {
    boolean hasEffectiveProxy = proxyHost != null || builder.proxyHost() != null;
    if (effectiveMode == Mode.PROXY) {
      if (proxyHost != null) {
        throw new CliException("--proxy is only valid in client or scan mode");
      }
      if (proxyType != null) {
        throw new CliException("--proxy-type requires --proxy <host:port>");
      }
      return;
    }
    if (proxyType != null && !hasEffectiveProxy && proxyServerPort == null) {
      throw new CliException("--proxy-type requires --proxy <host:port>");
    }
    if (proxyUsername != null && !hasEffectiveProxy && proxyServerPort == null) {
      throw new CliException("--proxy-auth requires --proxy <host:port>");
    }
  }

  private boolean applyNmapTargets(RunConfig.Builder builder, List<String> positionals) {
    for (String positional : positionals) {
      if (positional.matches("[0-9,\\-]+")) {
        throw new CliException(
            "Target '"
                + positional
                + "' looks like a port list; in nmap mode use "
                + "--jn-ports (-p is the source port)");
      }
    }
    List<String> targets = new ArrayList<>(positionals);
    if (targetFile != null) {
      try {
        targets.addAll(ListFiles.readLines(Path.of(targetFile)));
      } catch (IOException ex) {
        throw new CliException(
            "Cannot read --jn-target-file '" + targetFile + "': " + ex.getMessage());
      }
    }
    if (targets.isEmpty()) {
      if (builder.host() == null) {
        throw new CliException(
            "Nmap-style scan mode requires at least one target "
                + "(e.g. jnc --jn-nmap 192.168.1.0/24 --jn-top-ports 100)");
      }
      return false;
    }
    builder.scanTargets(targets);
    builder.host(targets.get(0));
    return false;
  }

  private void applyScanPorts(
      RunConfig.Builder builder, boolean portsFromPositionals, boolean nmapMode) {
    if (portsFromPositionals && (portsSpec != null || topPorts != null)) {
      String option = portsSpec != null ? "--jn-ports" : "--jn-top-ports";
      throw new CliException("Ports specified twice (" + option + " and positional argument)");
    }
    if (portsSpec != null) {
      try {
        builder.ports(PortRanges.parseSpec(portsSpec));
      } catch (IllegalArgumentException ex) {
        throw new CliException(ex.getMessage());
      }
    } else if (topPorts != null) {
      builder.ports(topPortList(topPorts));
    } else if (nmapMode && !builder.hasPorts()) {
      builder.ports(topPortList(DEFAULT_NMAP_TOP_PORTS));
    }
  }

  private static List<PortRange> topPortList(int count) {
    try {
      return PortServices.top(count).stream().map(PortRange::of).toList();
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private void applyAccessPolicy(RunConfig.Builder builder) {
    List<String> allowList = mergeAccess(allow, allowFile, "--allowfile");
    List<String> denyList = mergeAccess(deny, denyFile, "--denyfile");
    if (allowList.isEmpty() && denyList.isEmpty()) {
      return;
    }
    try {
      builder.accessPolicy(new AccessPolicy(allowList, denyList));
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private static List<String> mergeAccess(List<String> inline, String file, String option) {
    List<String> result = new ArrayList<>();
    if (inline != null) {
      result.addAll(inline);
    }
    if (file != null) {
      try {
        result.addAll(ListFiles.readLines(Path.of(file)));
      } catch (IOException ex) {
        throw new CliException("Cannot read " + option + " '" + file + "': " + ex.getMessage());
      }
    }
    return result;
  }

  private boolean applyPositionals(RunConfig.Builder builder, Mode effectiveMode) {
    if (positionals.isEmpty()) {
      return false;
    }

    return switch (effectiveMode) {
      case SERVER -> {
        if (positionals.size() > 1) {
          throw new CliException(
              "Listen mode accepts a single port argument (got: "
                  + String.join(" ", positionals)
                  + ")");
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
      case FORWARD ->
          throw new CliException(
              "Forward mode does not accept positional arguments (use --jn-forward <local>=<host>:<port>)");
      case PROXY ->
          throw new CliException(
              "Proxy mode does not accept positional arguments (use --jn-proxy-server <port>)");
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
