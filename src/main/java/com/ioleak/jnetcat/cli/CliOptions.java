package com.ioleak.jnetcat.cli;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.HttpClientOptions;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.HostTemplate;
import com.ioleak.jnetcat.util.ListFiles;
import com.ioleak.jnetcat.util.PortRanges;
import com.ioleak.jnetcat.util.PortServices;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
    List<String> positionals,
    String httpMethod,
    List<String> httpData,
    List<String> httpHeaders,
    Boolean httpInclude,
    Boolean httpHead,
    Boolean httpSilent,
    Boolean httpFollow,
    Integer httpMaxRedirs,
    Duration httpTimeout,
    Integer pingCount,
    Duration pingInterval,
    Integer pingTop,
    boolean pingLoop,
    boolean pingStopOnUp,
    Integer pingFailStop,
    String pingTemplate,
    String pingRange,
    boolean pingIcmp,
    String pingIcmpBin,
    HashAlgorithm hashAlgorithm,
    String hashCheck,
    CodecFormat encodeFormat,
    CodecFormat decodeFormat) {

  private static final int DEFAULT_NMAP_TOP_PORTS = 100;

  public CliOptions {
    allow = allow == null ? null : List.copyOf(allow);
    deny = deny == null ? null : List.copyOf(deny);
    sslCiphers = sslCiphers == null ? null : List.copyOf(sslCiphers);
    sslAlpn = sslAlpn == null ? null : List.copyOf(sslAlpn);
    exclude = exclude == null ? null : List.copyOf(exclude);
    forwards = forwards == null ? List.of() : List.copyOf(forwards);
    positionals = positionals == null ? List.of() : List.copyOf(positionals);
    httpData = httpData == null ? null : List.copyOf(httpData);
    httpHeaders = httpHeaders == null ? null : List.copyOf(httpHeaders);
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
    if (pingCount != null) {
      builder.pingCount(pingCount);
    }
    if (pingInterval != null) {
      builder.pingInterval(pingInterval);
    }
    if (pingTop != null) {
      builder.pingTop(pingTop);
    }
    if (pingLoop) {
      builder.pingLoop(true);
    }
    if (pingStopOnUp) {
      builder.pingStopOnUp(true);
    }
    if (pingFailStop != null) {
      builder.pingFailStop(pingFailStop);
    }
    if (pingTemplate != null || pingRange != null) {
      if (pingTemplate == null || pingRange == null) {
        throw new CliException(
            "Options --jn-ping-template and --jn-ping-range must be used together");
      }
      try {
        builder.pingTemplate(HostTemplate.parse(pingTemplate, pingRange));
      } catch (IllegalArgumentException ex) {
        throw new CliException(ex.getMessage());
      }
    }
    if (pingIcmp) {
      builder.pingIcmp(true);
    }
    if (pingIcmpBin != null) {
      builder.pingIcmpBinary(pingIcmpBin);
    }
    if (hashAlgorithm != null) {
      builder.hashAlgorithm(hashAlgorithm);
    }
    if (hashCheck != null) {
      builder.hashCheck(hashCheck);
    }
    if (encodeFormat != null) {
      builder.encodeFormat(encodeFormat);
    }
    if (decodeFormat != null) {
      builder.decodeFormat(decodeFormat);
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
    boolean pingMode = effectiveMode == Mode.PING;
    if (reverseDns) {
      if (!builder.isScanNmap() && !pingMode) {
        throw new CliException("--jn-reverse-dns requires --jn-nmap or --jn-ping");
      }
      if (Boolean.TRUE.equals(nodns)) {
        throw new CliException("--jn-reverse-dns cannot be combined with -n/--nodns");
      }
    }
    validateScanOptions(effectiveMode);
    validatePingOptions(builder, effectiveMode);
    validateFilterOptions(effectiveMode);
    validateProxyOptions(builder, effectiveMode);
    if (effectiveMode == Mode.HTTP_CLIENT) {
      applyHttpClientOptions(builder);
      return;
    }
    if (effectiveMode == Mode.FILTER) {
      applyFilterOptions(builder);
      return;
    }
    boolean nmapMode = builder.isScanNmap();
    if ((exclude != null || targetFile != null) && !(nmapMode || pingMode)) {
      throw new CliException(
          "Options --jn-exclude and --jn-target-file require --jn-nmap or --jn-ping");
    }
    if (reportFormat != null && reportFile == null) {
      throw new CliException("--jn-report-format requires --jn-report <file>");
    }
    if (portsSpec != null && topPorts != null) {
      throw new CliException("Options --jn-ports and --jn-top-ports are mutually exclusive");
    }

    boolean portsFromPositionals =
        (nmapMode || pingMode)
            ? applyMultiTargets(builder, positionals, pingMode)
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

    applyScanPorts(builder, portsFromPositionals, nmapMode, pingMode);

    if (jnHttp && !builder.hasPorts()) {
      builder.port(RunConfig.DEFAULT_HTTP_PORT);
    }
  }

  private void validateScanOptions(Mode effectiveMode) {
    if (effectiveMode == Mode.SCAN || effectiveMode == Mode.PING) {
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

  private void validatePingOptions(RunConfig.Builder builder, Mode effectiveMode) {
    if (effectiveMode != Mode.PING) {
      List<String> pingOnly = new ArrayList<>();
      if (pingCount != null) {
        pingOnly.add("--jn-ping-count");
      }
      if (pingInterval != null) {
        pingOnly.add("--jn-ping-interval");
      }
      if (pingTop != null) {
        pingOnly.add("--jn-ping-top");
      }
      if (pingLoop) {
        pingOnly.add("--jn-ping-loop");
      }
      if (pingStopOnUp) {
        pingOnly.add("--jn-ping-stop-on-up");
      }
      if (pingFailStop != null) {
        pingOnly.add("--jn-ping-fail-stop");
      }
      if (pingTemplate != null) {
        pingOnly.add("--jn-ping-template");
      }
      if (pingRange != null) {
        pingOnly.add("--jn-ping-range");
      }
      if (pingIcmp) {
        pingOnly.add("--jn-ping-icmp");
      }
      if (pingIcmpBin != null) {
        pingOnly.add("--jn-ping-icmp-bin");
      }
      if (!pingOnly.isEmpty()) {
        throw new CliException(
            "Options " + String.join(", ", pingOnly) + " require --jn-ping (TCP ping mode)");
      }
      return;
    }
    if (nmap || service) {
      throw new CliException("--jn-nmap/--jn-service cannot be used with --jn-ping");
    }
    if (topPorts != null) {
      throw new CliException(
          "--jn-top-ports cannot be used with --jn-ping (use --jn-ports <port>)");
    }
    if (builder.pingIcmp() && portsSpec != null) {
      throw new CliException("--jn-ports is not used with --jn-ping-icmp (ICMP has no port)");
    }
  }

  private void validateFilterOptions(Mode effectiveMode) {
    if (effectiveMode == Mode.FILTER) {
      return;
    }
    if (hashCheck != null) {
      throw new CliException("--jn-hash-check requires --jn-hash <algorithm>");
    }
    List<String> filterOnly = new ArrayList<>();
    if (hashAlgorithm != null) {
      filterOnly.add("--jn-hash");
    }
    if (encodeFormat != null) {
      filterOnly.add("--jn-encode");
    }
    if (decodeFormat != null) {
      filterOnly.add("--jn-decode");
    }
    if (!filterOnly.isEmpty()) {
      throw new CliException(
          "Options "
              + String.join(", ", filterOnly)
              + " require --jn-hash, --jn-encode or --jn-decode");
    }
  }

  private void applyFilterOptions(RunConfig.Builder builder) {
    rejectUnsupportedFilterOptions();
    builder.filterInputs(positionals);
  }

  private void rejectUnsupportedFilterOptions() {
    List<String> unsupported = new ArrayList<>();
    if (protocol == Protocol.UDP) {
      unsupported.add("-u/--udp");
    }
    if (family != null) {
      unsupported.add("-4/-6");
    }
    if (Boolean.TRUE.equals(nodns)) {
      unsupported.add("-n/--nodns");
    }
    if (Boolean.TRUE.equals(keepOpen)) {
      unsupported.add("-k/--keep-open");
    }
    if (Boolean.TRUE.equals(noShutdown)) {
      unsupported.add("--no-shutdown");
    }
    if (Boolean.TRUE.equals(recvOnly)) {
      unsupported.add("--recv-only");
    }
    if (Boolean.TRUE.equals(sendOnly)) {
      unsupported.add("--send-only");
    }
    if (Boolean.TRUE.equals(crlf)) {
      unsupported.add("-C/--crlf");
    }
    if (source != null) {
      unsupported.add("-s/--source");
    }
    if (sourcePort != null) {
      unsupported.add("-p/--source-port");
    }
    if (idleTimeout != null) {
      unsupported.add("-i/--idle-timeout");
    }
    if (delay != null) {
      unsupported.add("-d/--delay");
    }
    if (quitAfterEof != null) {
      unsupported.add("-q");
    }
    if (execMode != null) {
      unsupported.add("-e/-c");
    }
    if (hexDumpFile != null) {
      unsupported.add("-x/--hex-dump");
    }
    if (outputFormat != null) {
      unsupported.add("--jn-format");
    }
    if (handlerKind != null) {
      unsupported.add("--jn-handler");
    }
    if (quotesFile != null) {
      unsupported.add("--jn-quotes");
    }
    if (httpRoot != null) {
      unsupported.add("--jn-root");
    }
    if (maxConnections != null) {
      unsupported.add("-m/--max-conns");
    }
    if (receiveBufferSize != null) {
      unsupported.add("-I/--receive-buffer");
    }
    if (sendBufferSize != null) {
      unsupported.add("-O/--send-buffer");
    }
    if (broadcast) {
      unsupported.add("-b");
    }
    if (allow != null || allowFile != null) {
      unsupported.add("--allow/--allowfile");
    }
    if (deny != null || denyFile != null) {
      unsupported.add("--deny/--denyfile");
    }
    if (ssl) {
      unsupported.add("--ssl");
    }
    if (sslServername != null) {
      unsupported.add("--ssl-servername");
    }
    if (sslAlpn != null) {
      unsupported.add("--ssl-alpn");
    }
    if (sendFile != null) {
      unsupported.add("--jn-send");
    }
    if (receiveFile != null) {
      unsupported.add("--jn-receive");
    }
    if (timestamp) {
      unsupported.add("--jn-timestamp");
    }
    if (sslInfo) {
      unsupported.add("--jn-tls-info");
    }
    if (receiveLimit != null) {
      unsupported.add("-W/--recv-limit");
    }
    if (proxyHost != null) {
      unsupported.add("--proxy");
    }
    if (proxyType != null) {
      unsupported.add("--proxy-type");
    }
    if (proxyUsername != null) {
      unsupported.add("--proxy-auth");
    }
    if (proxyServerPort != null) {
      unsupported.add("--jn-proxy-server");
    }
    if (!forwards.isEmpty()) {
      unsupported.add("--jn-forward");
    }
    if (httpMethod != null || httpData != null || httpHeaders != null) {
      unsupported.add("-X/--data/-H");
    }
    if (httpTimeout != null) {
      unsupported.add("--timeout");
    }
    if (!unsupported.isEmpty()) {
      throw new CliException(
          "Options "
              + String.join(", ", unsupported)
              + " are not supported with --jn-hash/--jn-encode/--jn-decode");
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

  private void applyHttpClientOptions(RunConfig.Builder builder) {
    rejectUnsupportedHttpOptions();
    if (positionals.isEmpty()) {
      throw new CliException(
          "HTTP request mode requires a URL (e.g. jnc --jn-curl http://host/path)");
    }
    if (positionals.size() > 1) {
      throw new CliException(
          "HTTP request mode accepts a single URL argument (got: "
              + String.join(" ", positionals)
              + ")");
    }
    URI url = parseHttpUrl(positionals.get(0));
    boolean hasBody = httpData != null && !httpData.isEmpty();
    String method;
    if (Boolean.TRUE.equals(httpHead)) {
      if (httpMethod != null && !"HEAD".equals(httpMethod)) {
        throw new CliException(
            "Options --head and --request " + httpMethod + " are mutually exclusive");
      }
      method = "HEAD";
    } else if (httpMethod != null) {
      method = httpMethod;
    } else {
      method = hasBody ? "POST" : "GET";
    }

    boolean include = Boolean.TRUE.equals(httpInclude) || Boolean.TRUE.equals(httpHead);
    int maxRedirs = httpMaxRedirs == null ? HttpClientOptions.DEFAULT_MAX_REDIRECTS : httpMaxRedirs;
    try {
      builder.httpClient(
          new HttpClientOptions(
              url,
              method,
              resolveHttpBody(),
              resolveHttpHeaders(),
              include,
              Boolean.TRUE.equals(httpSilent),
              Boolean.TRUE.equals(httpFollow),
              maxRedirs,
              httpTimeout));
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private void rejectUnsupportedHttpOptions() {
    List<String> unsupported = new ArrayList<>();
    if (protocol == Protocol.UDP) {
      unsupported.add("-u/--udp");
    }
    if (family != null) {
      unsupported.add("-4/-6");
    }
    if (Boolean.TRUE.equals(nodns)) {
      unsupported.add("-n/--nodns");
    }
    if (Boolean.TRUE.equals(keepOpen)) {
      unsupported.add("-k/--keep-open");
    }
    if (Boolean.TRUE.equals(noShutdown)) {
      unsupported.add("--no-shutdown");
    }
    if (Boolean.TRUE.equals(recvOnly)) {
      unsupported.add("--recv-only");
    }
    if (Boolean.TRUE.equals(sendOnly)) {
      unsupported.add("--send-only");
    }
    if (Boolean.TRUE.equals(crlf)) {
      unsupported.add("-C/--crlf");
    }
    if (source != null) {
      unsupported.add("-s/--source");
    }
    if (sourcePort != null) {
      unsupported.add("-p/--source-port");
    }
    if (idleTimeout != null) {
      unsupported.add("-i/--idle-timeout (use --timeout)");
    }
    if (delay != null) {
      unsupported.add("-d/--delay");
    }
    if (quitAfterEof != null) {
      unsupported.add("-q");
    }
    if (execMode != null) {
      unsupported.add("-e/-c");
    }
    if (hexDumpFile != null) {
      unsupported.add("-x/--hex-dump");
    }
    if (outputFormat != null) {
      unsupported.add("--jn-format");
    }
    if (handlerKind != null) {
      unsupported.add("--jn-handler");
    }
    if (quotesFile != null) {
      unsupported.add("--jn-quotes");
    }
    if (httpRoot != null) {
      unsupported.add("--jn-root");
    }
    if (maxConnections != null) {
      unsupported.add("-m/--max-conns");
    }
    if (receiveBufferSize != null) {
      unsupported.add("-I/--receive-buffer");
    }
    if (sendBufferSize != null) {
      unsupported.add("-O/--send-buffer");
    }
    if (broadcast) {
      unsupported.add("-b");
    }
    if (allow != null || allowFile != null) {
      unsupported.add("--allow/--allowfile");
    }
    if (deny != null || denyFile != null) {
      unsupported.add("--deny/--denyfile");
    }
    if (ssl) {
      unsupported.add("--ssl (TLS is selected by an https:// URL)");
    }
    if (sslServername != null) {
      unsupported.add("--ssl-servername");
    }
    if (sslAlpn != null) {
      unsupported.add("--ssl-alpn");
    }
    if (sendFile != null) {
      unsupported.add("--jn-send");
    }
    if (receiveFile != null) {
      unsupported.add("--jn-receive");
    }
    if (timestamp) {
      unsupported.add("--jn-timestamp");
    }
    if (sslInfo) {
      unsupported.add("--jn-tls-info");
    }
    if (receiveLimit != null) {
      unsupported.add("-W/--recv-limit");
    }
    if (!unsupported.isEmpty()) {
      throw new CliException(
          "Options " + String.join(", ", unsupported) + " are not supported with --jn-curl");
    }
    if (proxyType != null && proxyType != ProxyType.HTTP) {
      throw new CliException(
          "--proxy-type "
              + proxyType.name().toLowerCase(Locale.ROOT)
              + " is not supported with --jn-curl (HTTP proxy only)");
    }
  }

  private static URI parseHttpUrl(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new CliException("HTTP request mode requires a URL");
    }
    String text = raw.trim();
    boolean explicitScheme = text.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*");
    String candidate = explicitScheme ? text : "http://" + text;
    int hash = candidate.indexOf('#');
    if (hash >= 0) {
      candidate = candidate.substring(0, hash);
    }
    URI uri;
    try {
      uri = new URI(candidate);
    } catch (URISyntaxException ex) {
      throw new CliException("Invalid URL '" + raw + "': " + ex.getMessage());
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw new CliException(
          "Unsupported URL scheme '" + uri.getScheme() + "' (expected http:// or https://)");
    }
    if (!scheme.equals(uri.getScheme())) {
      candidate = scheme + candidate.substring(uri.getScheme().length());
      uri = URI.create(candidate);
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      throw new CliException("Invalid URL '" + raw + "': missing host");
    }
    if (uri.getRawUserInfo() != null) {
      throw new CliException(
          "Invalid URL '"
              + raw
              + "': credentials in the URL are not supported (use --header 'Authorization: ...')");
    }
    if (uri.getRawPath() == null || uri.getRawPath().isEmpty()) {
      int query = candidate.indexOf('?');
      candidate =
          query < 0
              ? candidate + "/"
              : candidate.substring(0, query) + "/" + candidate.substring(query);
      uri = URI.create(candidate);
    }
    return uri;
  }

  static String parseHttpMethod(String value) {
    String method = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    if (!method.matches("[A-Z][A-Z0-9-]*")) {
      throw new CliException("Invalid method for --request: '" + value + "'");
    }
    return method;
  }

  private HttpClientOptions.Body resolveHttpBody() {
    if (httpData == null || httpData.isEmpty()) {
      return HttpClientOptions.Body.none();
    }
    if (httpData.size() == 1) {
      return bodyFromToken(httpData.get(0));
    }
    for (String token : httpData) {
      if (token.startsWith("@")) {
        throw new CliException(
            "Options --data/--data-binary @file or @- cannot be combined with other data options");
      }
    }
    return HttpClientOptions.Body.text(String.join("&", httpData));
  }

  private static HttpClientOptions.Body bodyFromToken(String token) {
    if ("@-".equals(token)) {
      return HttpClientOptions.Body.stdin();
    }
    if (token.startsWith("@")) {
      String file = token.substring(1);
      if (file.isBlank()) {
        throw new CliException("Option --data-binary @file requires a file name (or @- for stdin)");
      }
      return HttpClientOptions.Body.file(Path.of(file));
    }
    return HttpClientOptions.Body.text(token);
  }

  private List<HttpClientOptions.Header> resolveHttpHeaders() {
    if (httpHeaders == null || httpHeaders.isEmpty()) {
      return List.of();
    }
    List<HttpClientOptions.Header> headers = new ArrayList<>();
    for (String raw : httpHeaders) {
      int colon = raw.indexOf(':');
      if (colon <= 0) {
        throw new CliException("Invalid header '" + raw + "' (expected 'Name: value')");
      }
      try {
        headers.add(
            new HttpClientOptions.Header(raw.substring(0, colon), raw.substring(colon + 1)));
      } catch (IllegalArgumentException ex) {
        throw new CliException(ex.getMessage());
      }
    }
    return headers;
  }

  private boolean applyMultiTargets(
      RunConfig.Builder builder, List<String> positionals, boolean pingMode) {
    if (pingMode) {
      if (builder.isScanNmap()) {
        throw new CliException("--jn-nmap/--jn-service cannot be used with --jn-ping");
      }
      if (builder.pingTemplate() != null) {
        if (!positionals.isEmpty() || targetFile != null) {
          throw new CliException(
              "Options --jn-ping-template/--jn-ping-range cannot be combined with positional "
                  + "targets or --jn-target-file");
        }
        return false;
      }
    }
    for (String positional : positionals) {
      if (positional.matches("[0-9,\\-]+")) {
        throw new CliException(
            "Target '"
                + positional
                + "' looks like a port list; in "
                + (pingMode ? "ping" : "nmap")
                + " mode use --jn-ports (-p is the source port)");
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
            pingMode
                ? "TCP ping requires at least one target (positional host, --jn-target-file "
                    + "or --jn-ping-template/--jn-ping-range)"
                : "Nmap-style scan mode requires at least one target "
                    + "(e.g. jnc --jn-nmap 192.168.1.0/24 --jn-top-ports 100)");
      }
      return false;
    }
    builder.scanTargets(targets);
    builder.host(targets.get(0));
    return false;
  }

  private void applyScanPorts(
      RunConfig.Builder builder, boolean portsFromPositionals, boolean nmapMode, boolean pingMode) {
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
      if (pingMode) {
        throw new CliException(
            "--jn-top-ports cannot be used with --jn-ping (use --jn-ports <port>)");
      }
      builder.ports(topPortList(topPorts));
    } else if (nmapMode && !builder.hasPorts()) {
      builder.ports(topPortList(DEFAULT_NMAP_TOP_PORTS));
    } else if (pingMode && !builder.pingIcmp() && !builder.hasPorts()) {
      builder.port(RunConfig.DEFAULT_PING_PORT);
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
      case HTTP_CLIENT ->
          throw new CliException(
              "HTTP request mode accepts a single URL argument (use --jn-curl <url>)");
      case PING -> throw new CliException("Ping mode arguments are handled as multi-targets");
      case FILTER -> throw new CliException("Filter mode arguments are handled separately");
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
