package com.ioleak.jnetcat.config;

import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.HostTemplate;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable, validated configuration of one JNetcat run. Built from built-in defaults, then an
 * optional profile file, then the command line.
 */
public record RunConfig(
    Mode mode,
    Protocol protocol,
    Endpoint endpoint,
    HandlerConfig handler,
    IoOptions io,
    Timing timing,
    SocketTuning tuning,
    TlsConfig tls,
    TransferConfig transfer,
    OutputOptions output,
    ScanOptions scan,
    PingOptions ping,
    ForwardConfig forward,
    ProxyConfig proxy,
    HttpClientOptions http,
    FilterOptions filter,
    DnsOptions dns,
    RetryConfig retry) {

  public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
  public static final Path DEFAULT_QUOTES_FILE = Path.of("conf", "quotes.txt");
  public static final Path DEFAULT_HTTP_ROOT = Path.of(".");
  public static final int DEFAULT_HTTP_PORT = 8000;
  public static final int DEFAULT_PING_PORT = 443;

  public RunConfig {
    if (mode == null) {
      throw new IllegalArgumentException(
          "mode is required (client, server, scan, forward or proxy)");
    }
    if (protocol == null) {
      throw new IllegalArgumentException("protocol is required (tcp or udp)");
    }
    if (endpoint == null
        || handler == null
        || io == null
        || timing == null
        || tuning == null
        || tls == null
        || transfer == null
        || output == null
        || scan == null
        || ping == null
        || forward == null
        || proxy == null
        || http == null
        || filter == null
        || dns == null
        || retry == null) {
      throw new IllegalArgumentException(
          "endpoint, handler, io, timing, tuning, tls, transfer, output, scan, ping, forward, proxy, http, filter, dns and retry configurations are required");
    }
    if (endpoint.ports().isEmpty()
        && mode != Mode.FORWARD
        && mode != Mode.HTTP_CLIENT
        && mode != Mode.FILTER
        && mode != Mode.DNS
        && !endpoint.unix()
        && !(mode == Mode.PING && ping.icmp())) {
      throw new IllegalArgumentException("port is required");
    }

    switch (mode) {
      case SERVER -> {
        if (endpoint.unix()) {
          if (endpoint.host() == null || endpoint.host().isBlank()) {
            throw new IllegalArgumentException(
                "Unix socket path is required in listen mode (e.g. jnc -lU /tmp/jnc.sock)");
          }
        } else if (endpoint.ports().size() != 1 || endpoint.ports().get(0).isRange()) {
          throw new IllegalArgumentException("listen mode accepts a single port");
        }
      }
      case CLIENT -> {
        if (endpoint.host() == null || endpoint.host().isBlank()) {
          throw new IllegalArgumentException(
              endpoint.unix()
                  ? "Unix socket path is required in client mode (e.g. jnc -U /tmp/jnc.sock)"
                  : "host is required in client mode");
        }
        if (!endpoint.unix()) {
          validateSingleConcretePort("client", endpoint.ports());
        }
      }
      case DNS -> {
        if (dns.showServers()) {
          if (!dns.names().isEmpty() || !dns.types().isEmpty()) {
            throw new IllegalArgumentException(
                "--jn-dns-servers does not accept a query type or names");
          }
          if (dns.serverHost() != null) {
            throw new IllegalArgumentException(
                "--jn-dns-servers does not use --jn-dns-server (it reports the system resolver)");
          }
        } else if (dns.names().isEmpty()) {
          throw new IllegalArgumentException(
              "DNS mode requires at least one name to query (e.g. jnc --jn-dns example.com)");
        }
      }
      case SCAN -> {
        if (endpoint.host() == null || endpoint.host().isBlank()) {
          throw new IllegalArgumentException("host is required in scan mode");
        }
        for (PortRange range : endpoint.ports()) {
          if (range.low() < 1) {
            throw new IllegalArgumentException(
                "port must be between 1 and 65535 in scan mode (got " + range.low() + ")");
          }
        }
      }
      case FORWARD -> {
        if (forward.specs().isEmpty()) {
          throw new IllegalArgumentException(
              "forward mode requires at least one --jn-forward <local>=<host>:<port>");
        }
      }
      case PROXY -> {
        if (endpoint.ports().size() != 1 || endpoint.ports().get(0).isRange()) {
          throw new IllegalArgumentException(
              "proxy mode requires a single port (--jn-proxy-server <port>)");
        }
      }
      case HTTP_CLIENT -> {
        if (!http.enabled()) {
          throw new IllegalArgumentException(
              "HTTP request mode requires a URL (e.g. jnc --jn-curl http://host/path)");
        }
      }
      case PING -> {
        if (ping.hostTemplate() == null && (endpoint.host() == null || endpoint.host().isBlank())) {
          throw new IllegalArgumentException(
              "host is required in ping mode (a target host, --jn-target-file or "
                  + "--jn-ping-template/--jn-ping-range)");
        }
        if (protocol != Protocol.TCP) {
          throw new IllegalArgumentException("--jn-ping is only supported over TCP");
        }
        if (ping.icmp()) {
          if (!endpoint.ports().isEmpty()) {
            throw new IllegalArgumentException(
                "--jn-ping-icmp does not use a port (remove --jn-ports)");
          }
        } else {
          if (endpoint.ports().size() != 1 || endpoint.ports().get(0).isRange()) {
            throw new IllegalArgumentException("--jn-ping requires a single port (use --jn-ports)");
          }
          if (endpoint.ports().get(0).low() < 1) {
            throw new IllegalArgumentException("port is required in ping mode (1-65535)");
          }
        }
      }
    }

    if (mode != Mode.SCAN && mode != Mode.PING && scan.hasOptions()) {
      throw new IllegalArgumentException(
          "scan options (--jn-nmap, --jn-service, --jn-reverse-dns, "
              + "--jn-scan-profile, --jn-target-file, --jn-exclude, --jn-report) require -z (scan mode) or --jn-ping");
    }
    if (mode != Mode.PING && ping.hasOptions()) {
      throw new IllegalArgumentException(
          "ping options (--jn-ping-count, --jn-ping-interval, --jn-ping-top, --jn-ping-loop, "
              + "--jn-ping-stop-on-up, --jn-ping-fail-stop, --jn-ping-template, --jn-ping-range) "
              + "require --jn-ping (TCP ping mode)");
    }
    if (mode == Mode.SCAN) {
      if (scan.service() && !scan.nmap()) {
        throw new IllegalArgumentException("--jn-service requires --jn-nmap");
      }
      if (!scan.exclude().isEmpty() && !scan.nmap()) {
        throw new IllegalArgumentException("--jn-exclude requires --jn-nmap");
      }
      if (!scan.targets().isEmpty() && !scan.nmap()) {
        throw new IllegalArgumentException("--jn-target-file requires --jn-nmap");
      }
      if (scan.reverseDns() && !scan.nmap()) {
        throw new IllegalArgumentException("--jn-reverse-dns requires --jn-nmap");
      }
      if (scan.service() && protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-service is only supported over TCP");
      }
    }
    if (mode == Mode.PING) {
      if (scan.nmap() || scan.service()) {
        throw new IllegalArgumentException("--jn-nmap/--jn-service cannot be used with --jn-ping");
      }
      if (ping.hostTemplate() != null && !scan.targets().isEmpty()) {
        throw new IllegalArgumentException(
            "--jn-ping-template/--jn-ping-range cannot be combined with --jn-target-file or positional targets");
      }
      if (ping.loop()) {
        long count =
            ping.hostTemplate() != null ? ping.hostTemplate().count() : scan.targets().size();
        if (count > 1) {
          throw new IllegalArgumentException("--jn-ping-loop requires a single target");
        }
      }
      if (tls.enabled()) {
        throw new IllegalArgumentException("--ssl is not supported with --jn-ping");
      }
      if (ping.icmp()) {
        if (proxy.enabled()) {
          throw new IllegalArgumentException("--proxy is not supported with --jn-ping-icmp");
        }
        if (io.sourceAddress() != null && !io.sourceAddress().isBlank()) {
          throw new IllegalArgumentException("-s/--source is not supported with --jn-ping-icmp");
        }
        if (tuning.receiveBufferSize() != null || tuning.sendBufferSize() != null) {
          throw new IllegalArgumentException(
              "-I/-O socket buffers are not supported with --jn-ping-icmp");
        }
      }
    }
    if (scan.reverseDns() && !endpoint.resolveDns()) {
      throw new IllegalArgumentException("--jn-reverse-dns cannot be combined with -n/--nodns");
    }

    if (mode == Mode.FILTER) {
      if (filter.algorithm() == null && filter.codec() == null && !filter.hexdump()) {
        throw new IllegalArgumentException(
            "filter mode requires --jn-hash <algorithm>, --jn-encode <format>, --jn-decode"
                + " <format> or --jn-hexdump");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException(
            "--jn-hash/--jn-encode/--jn-decode/--jn-hexdump do not use -u/--udp");
      }
      if (tls.enabled()) {
        throw new IllegalArgumentException(
            "--ssl is not supported with --jn-hash/--jn-encode/--jn-decode/--jn-hexdump");
      }
      if (proxy.enabled()) {
        throw new IllegalArgumentException(
            "--proxy is not supported with --jn-hash/--jn-encode/--jn-decode/--jn-hexdump");
      }
    }
    if (mode != Mode.FILTER && filter.hasOptions()) {
      throw new IllegalArgumentException(
          "filter options (--jn-hash, --jn-hash-check, --jn-encode, --jn-decode, --jn-hexdump)"
              + " require --jn-hash, --jn-encode, --jn-decode or --jn-hexdump");
    }

    if (mode == Mode.DNS) {
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-dns does not use -u/--udp");
      }
      if (tls.enabled()) {
        throw new IllegalArgumentException("--ssl is not supported with --jn-dns");
      }
      if (proxy.enabled()) {
        throw new IllegalArgumentException("--proxy is not supported with --jn-dns");
      }
    }
    // --jn-dns-server alone is also accepted with --jn-reverse-dns (scan reports and ping)
    boolean reverseDnsServer =
        dns.serverHost() != null
            && dns.types().isEmpty()
            && dns.names().isEmpty()
            && !dns.showServers()
            && scan.reverseDns();
    if (mode != Mode.DNS && dns.hasOptions() && !reverseDnsServer) {
      throw new IllegalArgumentException(
          "DNS options (--jn-dns, --jn-dns-servers, --jn-dns-server) require --jn-dns");
    }

    if (retry.enabled()) {
      if (mode != Mode.CLIENT && mode != Mode.SERVER) {
        throw new IllegalArgumentException(
            "--jn-retry is only valid in client mode or listen mode (-l)");
      }
      if (mode == Mode.CLIENT && protocol != Protocol.TCP) {
        throw new IllegalArgumentException(
            "--jn-retry is only supported over TCP and Unix sockets (not -u/--udp)");
      }
      if (transfer.isActive()) {
        throw new IllegalArgumentException(
            "--jn-retry cannot be combined with --jn-send, --jn-receive, --jn-send-dir or"
                + " --jn-receive-dir");
      }
    }
    if (endpoint.unix()) {
      if (mode != Mode.CLIENT && mode != Mode.SERVER) {
        throw new IllegalArgumentException(
            "-U/--unixsock is only valid in client mode or listen mode (-l)");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("-U/--unixsock is only supported over TCP");
      }
      if (tls.enabled()) {
        throw new IllegalArgumentException("--ssl is not supported with -U/--unixsock");
      }
      if (proxy.enabled()) {
        throw new IllegalArgumentException("--proxy is not supported with -U/--unixsock");
      }
      if (handler.hasExec()) {
        throw new IllegalArgumentException("-e/-c is not supported with -U/--unixsock");
      }
      if (!io.access().isEmpty()) {
        throw new IllegalArgumentException(
            "--allow/--deny are not supported with -U/--unixsock (no peer addresses)");
      }
      if (io.sourceAddress() != null || io.sourcePort() != null) {
        throw new IllegalArgumentException("-s/-p are not supported with -U/--unixsock");
      }
      if (endpoint.family() != AddressFamily.ANY) {
        throw new IllegalArgumentException("-4/-6 are not supported with -U/--unixsock");
      }
      if (!timing.idleTimeout().isZero() && !timing.idleTimeout().isNegative()) {
        throw new IllegalArgumentException("-i/--idle-timeout is not supported with -U/--unixsock");
      }
    }
    if (tls.startTls() != null && mode != Mode.CLIENT) {
      throw new IllegalArgumentException("--jn-starttls is only valid in client mode");
    }
    if (tls.startTls() != null && protocol != Protocol.TCP) {
      throw new IllegalArgumentException("--jn-starttls is only supported over TCP");
    }
    if (handler.pty() && !handler.hasExec()) {
      throw new IllegalArgumentException("--jn-pty requires -e/--exec or -c/--sh-exec");
    }

    if (!forward.specs().isEmpty() && mode != Mode.FORWARD) {
      throw new IllegalArgumentException("--jn-forward is only valid in forward mode");
    }
    if (mode == Mode.FORWARD || mode == Mode.PROXY) {
      if (protocol != Protocol.TCP && mode == Mode.PROXY) {
        throw new IllegalArgumentException("--jn-proxy-server is only supported over TCP");
      }
      if (handler.hasExec()) {
        throw new IllegalArgumentException("-e/-c cannot be used in forward or proxy mode");
      }
      if (output.outputFile() != null || output.hexDumpFile() != null) {
        throw new IllegalArgumentException("-o/-x are not supported in forward or proxy mode yet");
      }
      if (io.sourcePort() != null) {
        throw new IllegalArgumentException(
            "-p/--source-port is not supported in forward or proxy mode");
      }
    }
    if (proxy.enabled()
        && !(mode == Mode.CLIENT
            || mode == Mode.SCAN
            || mode == Mode.PING
            || mode == Mode.HTTP_CLIENT)) {
      throw new IllegalArgumentException(
          "--proxy is only valid in client, scan, ping or HTTP request mode");
    }
    if (proxy.enabled() && protocol != Protocol.TCP) {
      throw new IllegalArgumentException("--proxy is only supported over TCP");
    }
    if (proxy.hasAuth() && !proxy.enabled() && mode != Mode.PROXY) {
      throw new IllegalArgumentException("--proxy-auth requires --proxy <host:port>");
    }

    if (mode != Mode.SERVER && handler.kind() != ServerKind.BASIC) {
      throw new IllegalArgumentException(
          handler.kind().name().toLowerCase() + " handler is only available in listen mode (-l)");
    }
    if (handler.kind() == ServerKind.QUOTE && protocol != Protocol.UDP) {
      throw new IllegalArgumentException("the quote server is only available over UDP");
    }
    if (handler.kind() == ServerKind.HTTP) {
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("the http handler is only available over TCP");
      }
      if (endpoint.unix()) {
        throw new IllegalArgumentException("the http handler is not supported with -U/--unixsock");
      }
      if (handler.hasExec()) {
        throw new IllegalArgumentException("the http handler cannot be combined with -e/-c");
      }
      if (!io.keepListening()) {
        throw new IllegalArgumentException(
            "the http handler requires -k/--keep-open (or use --jn-http)");
      }
    }
    if (handler.httpRoot() != null && handler.kind() != ServerKind.HTTP) {
      throw new IllegalArgumentException(
          "--jn-root requires the http handler (use --jn-http or --jn-handler http)");
    }
    if (handler.hasExec() && (handler.execCommand() == null || handler.execCommand().isBlank())) {
      throw new IllegalArgumentException("-e/-c requires a non-empty command");
    }
    if (handler.hasExec() && protocol != Protocol.TCP) {
      throw new IllegalArgumentException("exec (-e/-c) is only supported over TCP");
    }
    if (!io.readStdin() && !io.readSocket()) {
      throw new IllegalArgumentException(
          "options --recv-only and --send-only are mutually exclusive");
    }
    if (io.stdinMode() != StdinMode.AUTO && mode != Mode.CLIENT && mode != Mode.SERVER) {
      throw new IllegalArgumentException(
          "--jn-stdin is only valid in client mode or listen mode (-l)");
    }
    if (io.crlf() && io.stdinMode() == StdinMode.RAW) {
      throw new IllegalArgumentException(
          "-C/--crlf converts lines and cannot be combined with --jn-stdin raw");
    }
    if (io.sourcePort() != null && (io.sourcePort() < 0 || io.sourcePort() > 65535)) {
      throw new IllegalArgumentException(
          "source port must be between 0 and 65535 (got " + io.sourcePort() + ")");
    }
    if (io.keepListening() && !mode.isListener()) {
      throw new IllegalArgumentException(
          "-k/--keep-open is only valid in listen mode (-l), forward mode (--jn-forward) or proxy mode (--jn-proxy-server)");
    }
    if (io.maxConnections() != null) {
      if (!mode.isListener()) {
        throw new IllegalArgumentException(
            "-m/--max-conns is only valid in listen mode (-l), forward mode or proxy mode");
      }
      if (mode == Mode.SERVER && !io.keepListening()) {
        throw new IllegalArgumentException("-m/--max-conns requires -k/--keep-open");
      }
      if (protocol != Protocol.TCP && mode != Mode.FORWARD) {
        throw new IllegalArgumentException("-m/--max-conns is only supported over TCP");
      }
      if (io.maxConnections() < 1) {
        throw new IllegalArgumentException(
            "max connections must be >= 1 (got " + io.maxConnections() + ")");
      }
    }
    if (!io.access().isEmpty() && !mode.isListener()) {
      throw new IllegalArgumentException(
          "--allow/--deny are only valid in listen mode (-l), forward mode or proxy mode");
    }
    if (tuning.broadcast() && protocol != Protocol.UDP) {
      throw new IllegalArgumentException("-b is only valid with -u (UDP)");
    }
    if (tuning.noDelay() || tuning.keepAlive() != null) {
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException(
            "--jn-nodelay and --jn-keepalive are only supported over TCP");
      }
      if (endpoint.unix()) {
        throw new IllegalArgumentException(
            "--jn-nodelay and --jn-keepalive are not supported with -U/--unixsock");
      }
      if (mode != Mode.CLIENT && mode != Mode.SERVER) {
        throw new IllegalArgumentException(
            "--jn-nodelay and --jn-keepalive are only valid in client mode or listen mode (-l)");
      }
    }
    if (tuning.reuseAddress() && !mode.isListener()) {
      throw new IllegalArgumentException(
          "--jn-reuseaddr is only valid in listen mode (-l), forward mode (--jn-forward) or"
              + " proxy mode (--jn-proxy-server)");
    }
    if (mode == Mode.HTTP_CLIENT) {
      validateHttpClient(mode, protocol, proxy, tls);
    }
    if (tls.hasOptionsWithoutTls() && mode != Mode.HTTP_CLIENT) {
      throw new IllegalArgumentException(
          "TLS options (--ssl-cert, --ssl-key, --ssl-trustfile, --ssl-verify/"
              + "--ssl-noverify, --ssl-ciphers, --ssl-servername, --ssl-alpn) require --ssl");
    }
    if (tls.enabled() && protocol != Protocol.TCP) {
      throw new IllegalArgumentException("--ssl is only supported over TCP");
    }
    if (tls.enabled() && mode == Mode.FORWARD) {
      throw new IllegalArgumentException(
          "--ssl is not supported in forward mode yet (tunnels are plain TCP)");
    }
    if (tls.enabled()
        && (mode == Mode.SERVER || mode == Mode.PROXY)
        && (tls.certFile() == null || tls.keyFile() == null)) {
      throw new IllegalArgumentException("TLS listen mode requires --ssl-cert and --ssl-key");
    }
    if (output.timestamp() && output.format() != OutputFormat.HEX) {
      throw new IllegalArgumentException("--jn-timestamp requires --jn-format hex");
    }
    if (io.scanThreads() != null) {
      if (mode != Mode.SCAN && mode != Mode.PING) {
        throw new IllegalArgumentException(
            "--jn-scan-threads is only valid with -z (scan mode) or --jn-ping");
      }
      if (io.scanThreads() < 1 || io.scanThreads() > 1024) {
        throw new IllegalArgumentException(
            "scan threads must be between 1 and 1024 (got " + io.scanThreads() + ")");
      }
    }
    int transferModes =
        (transfer.isSend() ? 1 : 0)
            + (transfer.isReceive() ? 1 : 0)
            + (transfer.isSendDir() ? 1 : 0)
            + (transfer.isReceiveDir() ? 1 : 0);
    if (transferModes > 1) {
      throw new IllegalArgumentException(
          "--jn-send, --jn-receive, --jn-send-dir and --jn-receive-dir are mutually exclusive");
    }
    if (transfer.isSend()) {
      if (mode != Mode.CLIENT) {
        throw new IllegalArgumentException("--jn-send is only valid in client mode");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-send is only supported over TCP");
      }
      requireBasicHandler(handler, "--jn-send");
    }
    if (transfer.isReceive()) {
      if (mode != Mode.SERVER) {
        throw new IllegalArgumentException("--jn-receive is only valid in listen mode (-l)");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-receive is only supported over TCP");
      }
      requireBasicHandler(handler, "--jn-receive");
    }
    if (transfer.isSendDir()) {
      if (mode != Mode.CLIENT) {
        throw new IllegalArgumentException("--jn-send-dir is only valid in client mode");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-send-dir is only supported over TCP");
      }
      requireBasicHandler(handler, "--jn-send-dir");
    }
    if (transfer.isReceiveDir()) {
      if (mode != Mode.SERVER) {
        throw new IllegalArgumentException("--jn-receive-dir is only valid in listen mode (-l)");
      }
      if (protocol != Protocol.TCP) {
        throw new IllegalArgumentException("--jn-receive-dir is only supported over TCP");
      }
      requireBasicHandler(handler, "--jn-receive-dir");
    }
    if (transfer.gzip() && !transfer.isActive()) {
      throw new IllegalArgumentException(
          "--jn-gzip requires --jn-send, --jn-receive, --jn-send-dir or --jn-receive-dir");
    }
    if (io.receiveLimit() != null) {
      if (mode != Mode.CLIENT || protocol != Protocol.TCP) {
        throw new IllegalArgumentException("-W/--recv-limit is only supported for TCP clients");
      }
      if (io.receiveLimit() < 1) {
        throw new IllegalArgumentException(
            "receive limit must be >= 1 byte (got " + io.receiveLimit() + ")");
      }
      if (transfer.isActive()) {
        throw new IllegalArgumentException(
            "-W/--recv-limit cannot be used with --jn-send/--jn-receive");
      }
    }

    String host =
        endpoint.host() == null || endpoint.host().isBlank() ? null : endpoint.host().trim();
    endpoint =
        new Endpoint(
            host, endpoint.ports(), endpoint.family(), endpoint.resolveDns(), endpoint.unix());

    String source =
        io.sourceAddress() == null || io.sourceAddress().isBlank()
            ? null
            : io.sourceAddress().trim();
    io =
        new IoOptions(
            io.keepListening(),
            io.maxConnections(),
            io.access(),
            source,
            io.sourcePort(),
            io.readStdin(),
            io.readSocket(),
            io.shutdownOnEof(),
            io.crlf(),
            io.quitAfterEof(),
            io.scanThreads(),
            io.receiveLimit(),
            io.stdinMode());
  }

  private static void requireBasicHandler(HandlerConfig handler, String option) {
    if (handler.kind() != ServerKind.BASIC || handler.hasExec()) {
      throw new IllegalArgumentException(
          option + " cannot be combined with a server handler or -e/-c");
    }
  }

  private static void validateHttpClient(
      Mode mode, Protocol protocol, ProxyConfig proxy, TlsConfig tls) {
    if (mode != Mode.HTTP_CLIENT) {
      return;
    }
    if (protocol != Protocol.TCP) {
      throw new IllegalArgumentException("--jn-curl is only supported over TCP");
    }
    if (proxy.enabled() && proxy.type() != ProxyType.HTTP) {
      throw new IllegalArgumentException(
          "--jn-curl supports HTTP proxies only (use --proxy-type http)");
    }
    if (tls.enabled()) {
      throw new IllegalArgumentException(
          "--jn-curl does not use --ssl: TLS is selected by an https:// URL "
              + "(--ssl-noverify/--insecure, --ssl-trustfile/--cacert, --ssl-cert/--ssl-key "
              + "and --ssl-ciphers apply without --ssl)");
    }
    if (tls.serverName() != null) {
      throw new IllegalArgumentException("--ssl-servername is not supported with --jn-curl");
    }
    if (!tls.alpn().isEmpty()) {
      throw new IllegalArgumentException("--ssl-alpn is not supported with --jn-curl");
    }
    if (tls.info()) {
      throw new IllegalArgumentException("--jn-tls-info is not supported with --jn-curl");
    }
  }

  private static void validateSingleConcretePort(String label, List<PortRange> ports) {
    if (ports.size() != 1 || ports.get(0).isRange()) {
      throw new IllegalArgumentException(
          "multiple ports or ranges are only supported with -z (scan mode)");
    }
    if (ports.get(0).low() < 1) {
      throw new IllegalArgumentException("port is required in " + label + " mode (1-65535)");
    }
  }

  public boolean isServer() {
    return mode == Mode.SERVER;
  }

  public boolean isScan() {
    return mode == Mode.SCAN;
  }

  public boolean isForward() {
    return mode == Mode.FORWARD;
  }

  public boolean isProxy() {
    return mode == Mode.PROXY;
  }

  public boolean isHttpClient() {
    return mode == Mode.HTTP_CLIENT;
  }

  public boolean isPing() {
    return mode == Mode.PING;
  }

  public boolean isFilter() {
    return mode == Mode.FILTER;
  }

  public boolean isDns() {
    return mode == Mode.DNS;
  }

  /** Single destination or listen port (client and server modes). */
  public int port() {
    return endpoint.ports().get(0).low();
  }

  public Path effectiveQuotesFile() {
    return handler.quotesFile() != null ? handler.quotesFile() : DEFAULT_QUOTES_FILE;
  }

  public Path effectiveHttpRoot() {
    return handler.httpRoot() != null ? handler.httpRoot() : DEFAULT_HTTP_ROOT;
  }

  /**
   * Effective maximum number of simultaneous listen-mode connections (100 with -k, 1 otherwise).
   */
  public int maxConnections() {
    if (io.maxConnections() != null) {
      return io.maxConnections();
    }
    if (mode == Mode.FORWARD || mode == Mode.PROXY) {
      return 100;
    }
    return io.keepListening() ? 100 : 1;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {

    private Mode mode = Mode.CLIENT;
    private Protocol protocol = Protocol.TCP;
    private String host;
    private List<PortRange> ports;
    private AddressFamily family = AddressFamily.ANY;
    private boolean resolveDns = true;
    private boolean keepListening;
    private Integer maxConnections;
    private AccessPolicy accessPolicy = AccessPolicy.none();
    private String sourceAddress;
    private Integer sourcePort;
    private boolean readStdin = true;
    private boolean readSocket = true;
    private boolean shutdownOnEof = true;
    private boolean crlf;
    private StdinMode stdinMode = StdinMode.AUTO;
    private Duration quitAfterEof;
    private ServerKind serverKind = ServerKind.BASIC;
    private ExecMode execMode = ExecMode.NONE;
    private String execCommand;
    private Path quotesFile;
    private Path httpRoot;
    private Duration connectTimeout = DEFAULT_CONNECT_TIMEOUT;
    private Duration idleTimeout = Duration.ZERO;
    private Duration delay = Duration.ZERO;
    private Integer receiveBufferSize;
    private Integer sendBufferSize;
    private boolean broadcast;
    private boolean noDelay;
    private boolean keepAlive;
    private Duration keepAliveIdle;
    private Duration keepAliveInterval;
    private Integer keepAliveCount;
    private boolean reuseAddress;
    private boolean ssl;
    private Path sslCert;
    private Path sslKey;
    private Path sslTrustfile;
    private Boolean sslVerify;
    private List<String> sslCiphers;
    private String sslServername;
    private List<String> sslAlpn;
    private boolean sslInfo;
    private Path sendFile;
    private Path receiveFile;
    private List<Path> sendDirs;
    private Path receiveDir;
    private boolean gzip;
    private Integer scanThreads;
    private Integer receiveLimit;
    private OutputFormat outputFormat = OutputFormat.RAW;
    private Path outputFile;
    private Path hexDumpFile;
    private boolean appendOutput;
    private boolean timestamp;
    private int verbosity;
    private boolean scanNmap;
    private boolean scanService;
    private ScanProfile scanProfile;
    private List<String> scanTargets;
    private List<String> scanExclude;
    private Path scanReportFile;
    private ReportFormat scanReportFormat;
    private boolean scanReverseDns;
    private int pingCount = PingOptions.DEFAULT_COUNT;
    private Duration pingInterval = Duration.ZERO;
    private Integer pingTop;
    private boolean pingLoop;
    private boolean pingStopOnUp;
    private Integer pingFailStop;
    private HostTemplate pingTemplate;
    private boolean pingIcmp;
    private String pingIcmpBinary;
    private HashAlgorithm filterHash;
    private String filterHashCheck;
    private CodecFormat filterEncode;
    private CodecFormat filterDecode;
    private boolean filterHexdump;
    private List<String> filterInputs;
    private List<ForwardSpec> forwards;
    private ProxyType proxyType;
    private String proxyHost;
    private Integer proxyPort;
    private String proxyUsername;
    private String proxyPassword;
    private HttpClientOptions httpClient = HttpClientOptions.disabled();
    private StartTlsProtocol startTls;
    private boolean unixSocket;
    private boolean pty;
    private DnsOptions dns = DnsOptions.defaults();
    private RetryConfig retry = RetryConfig.NONE;

    private Builder() {}

    public Mode mode() {
      return mode;
    }

    public Protocol protocol() {
      return protocol;
    }

    public String host() {
      return host;
    }

    public boolean isScanNmap() {
      return scanNmap;
    }

    public Builder mode(Mode v) {
      this.mode = v;
      return this;
    }

    public Builder protocol(Protocol v) {
      this.protocol = v;
      return this;
    }

    public Builder host(String v) {
      this.host = v;
      return this;
    }

    public Builder port(int v) {
      this.ports = List.of(PortRange.of(v));
      return this;
    }

    public Builder ports(List<PortRange> v) {
      this.ports = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder family(AddressFamily v) {
      this.family = v;
      return this;
    }

    public Builder resolveDns(boolean v) {
      this.resolveDns = v;
      return this;
    }

    public Builder keepListening(boolean v) {
      this.keepListening = v;
      return this;
    }

    public Builder maxConnections(Integer v) {
      this.maxConnections = v;
      return this;
    }

    public Builder accessPolicy(AccessPolicy v) {
      this.accessPolicy = v == null ? AccessPolicy.none() : v;
      return this;
    }

    public Builder receiveBufferSize(Integer v) {
      this.receiveBufferSize = v;
      return this;
    }

    public Builder sendBufferSize(Integer v) {
      this.sendBufferSize = v;
      return this;
    }

    public Builder broadcast(boolean v) {
      this.broadcast = v;
      return this;
    }

    public Builder noDelay(boolean v) {
      this.noDelay = v;
      return this;
    }

    public Builder keepAlive(boolean v) {
      this.keepAlive = v;
      return this;
    }

    public Builder keepAliveIdle(Duration v) {
      this.keepAlive = true;
      this.keepAliveIdle = v;
      return this;
    }

    public Builder keepAliveInterval(Duration v) {
      this.keepAlive = true;
      this.keepAliveInterval = v;
      return this;
    }

    public Builder keepAliveCount(Integer v) {
      this.keepAlive = true;
      this.keepAliveCount = v;
      return this;
    }

    public Builder reuseAddress(boolean v) {
      this.reuseAddress = v;
      return this;
    }

    public Builder ssl(boolean v) {
      this.ssl = v;
      return this;
    }

    public Builder sslCert(Path v) {
      this.sslCert = v;
      return this;
    }

    public Builder sslKey(Path v) {
      this.sslKey = v;
      return this;
    }

    public Builder sslTrustfile(Path v) {
      this.sslTrustfile = v;
      return this;
    }

    public Builder sslVerify(Boolean v) {
      this.sslVerify = v;
      return this;
    }

    public Builder sslCiphers(List<String> v) {
      this.sslCiphers = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder sslServername(String v) {
      this.sslServername = v;
      return this;
    }

    public Builder sslAlpn(List<String> v) {
      this.sslAlpn = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder sourceAddress(String v) {
      this.sourceAddress = v;
      return this;
    }

    public Builder sourcePort(Integer v) {
      this.sourcePort = v;
      return this;
    }

    public Builder readStdin(boolean v) {
      this.readStdin = v;
      return this;
    }

    public Builder readSocket(boolean v) {
      this.readSocket = v;
      return this;
    }

    public Builder shutdownOnEof(boolean v) {
      this.shutdownOnEof = v;
      return this;
    }

    public Builder crlf(boolean v) {
      this.crlf = v;
      return this;
    }

    public Builder stdinMode(StdinMode v) {
      this.stdinMode = v == null ? StdinMode.AUTO : v;
      return this;
    }

    public Builder quitAfterEof(Duration v) {
      this.quitAfterEof = v;
      return this;
    }

    public Builder serverKind(ServerKind v) {
      this.serverKind = v;
      return this;
    }

    public Builder execMode(ExecMode v) {
      this.execMode = v;
      return this;
    }

    public Builder execCommand(String v) {
      this.execCommand = v;
      return this;
    }

    public Builder quotesFile(Path v) {
      this.quotesFile = v;
      return this;
    }

    public Builder httpRoot(Path v) {
      this.httpRoot = v;
      return this;
    }

    /** True when a port (or port list) has been configured on this builder. */
    public boolean hasPorts() {
      return ports != null && !ports.isEmpty();
    }

    public Builder connectTimeout(Duration v) {
      this.connectTimeout = v;
      return this;
    }

    public Builder idleTimeout(Duration v) {
      this.idleTimeout = v;
      return this;
    }

    public Builder delay(Duration v) {
      this.delay = v;
      return this;
    }

    public Builder outputFormat(OutputFormat v) {
      this.outputFormat = v;
      return this;
    }

    public Builder outputFile(Path v) {
      this.outputFile = v;
      return this;
    }

    public Builder hexDumpFile(Path v) {
      this.hexDumpFile = v;
      return this;
    }

    public Builder appendOutput(boolean v) {
      this.appendOutput = v;
      return this;
    }

    public Builder verbosity(int v) {
      this.verbosity = v;
      return this;
    }

    public Builder timestamp(boolean v) {
      this.timestamp = v;
      return this;
    }

    public Builder sslInfo(boolean v) {
      this.sslInfo = v;
      return this;
    }

    public Builder sendFile(Path v) {
      this.sendFile = v;
      return this;
    }

    public Builder receiveFile(Path v) {
      this.receiveFile = v;
      return this;
    }

    /** Adds one directory to send ({@code --jn-send-dir}, repeatable). */
    public Builder sendDir(Path v) {
      if (this.sendDirs == null) {
        this.sendDirs = new ArrayList<>();
      }
      this.sendDirs.add(v);
      return this;
    }

    public Builder receiveDir(Path v) {
      this.receiveDir = v;
      return this;
    }

    public Builder gzip(boolean v) {
      this.gzip = v;
      return this;
    }

    public Builder scanThreads(Integer v) {
      this.scanThreads = v;
      return this;
    }

    public Builder receiveLimit(Integer v) {
      this.receiveLimit = v;
      return this;
    }

    public Builder scanNmap(boolean v) {
      this.scanNmap = v;
      return this;
    }

    public Builder scanService(boolean v) {
      this.scanService = v;
      return this;
    }

    public Builder scanProfile(ScanProfile v) {
      this.scanProfile = v;
      return this;
    }

    public Builder scanTargets(List<String> v) {
      this.scanTargets = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder scanExclude(List<String> v) {
      this.scanExclude = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder scanReportFile(Path v) {
      this.scanReportFile = v;
      return this;
    }

    public Builder scanReportFormat(ReportFormat v) {
      this.scanReportFormat = v;
      return this;
    }

    public Builder scanReverseDns(boolean v) {
      this.scanReverseDns = v;
      return this;
    }

    public Builder pingCount(int v) {
      this.pingCount = v;
      return this;
    }

    public Builder pingInterval(Duration v) {
      this.pingInterval = v == null ? Duration.ZERO : v;
      return this;
    }

    public Builder pingTop(Integer v) {
      this.pingTop = v;
      return this;
    }

    public Builder pingLoop(boolean v) {
      this.pingLoop = v;
      return this;
    }

    public Builder pingStopOnUp(boolean v) {
      this.pingStopOnUp = v;
      return this;
    }

    public Builder pingFailStop(Integer v) {
      this.pingFailStop = v;
      return this;
    }

    public Builder pingTemplate(HostTemplate v) {
      this.pingTemplate = v;
      return this;
    }

    public HostTemplate pingTemplate() {
      return pingTemplate;
    }

    public Builder pingIcmp(boolean v) {
      this.pingIcmp = v;
      return this;
    }

    public boolean pingIcmp() {
      return pingIcmp;
    }

    public Builder pingIcmpBinary(String v) {
      this.pingIcmpBinary = v;
      return this;
    }

    public Builder hashAlgorithm(HashAlgorithm v) {
      this.filterHash = v;
      return this;
    }

    public Builder hashCheck(String v) {
      this.filterHashCheck = v;
      return this;
    }

    public Builder encodeFormat(CodecFormat v) {
      this.filterEncode = v;
      return this;
    }

    public Builder decodeFormat(CodecFormat v) {
      this.filterDecode = v;
      return this;
    }

    public Builder hexdump(boolean v) {
      this.filterHexdump = v;
      return this;
    }

    public Builder filterInputs(List<String> v) {
      this.filterInputs = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder forwards(List<ForwardSpec> v) {
      this.forwards = v == null ? null : List.copyOf(v);
      return this;
    }

    public Builder proxyType(ProxyType v) {
      this.proxyType = v;
      return this;
    }

    public Builder proxyHost(String v) {
      this.proxyHost = v;
      return this;
    }

    public Builder proxyPort(Integer v) {
      this.proxyPort = v;
      return this;
    }

    public Builder proxyUsername(String v) {
      this.proxyUsername = v;
      return this;
    }

    public Builder proxyPassword(String v) {
      this.proxyPassword = v;
      return this;
    }

    public String proxyHost() {
      return proxyHost;
    }

    public Builder httpClient(HttpClientOptions v) {
      this.httpClient = v == null ? HttpClientOptions.disabled() : v;
      return this;
    }

    public Builder startTls(StartTlsProtocol v) {
      this.startTls = v;
      return this;
    }

    public Builder unixSocket(boolean v) {
      this.unixSocket = v;
      return this;
    }

    public Builder pty(boolean v) {
      this.pty = v;
      return this;
    }

    public Builder dns(DnsOptions v) {
      this.dns = v == null ? DnsOptions.defaults() : v;
      return this;
    }

    public Builder retry(Integer maxAttempts, Duration interval) {
      this.retry =
          new RetryConfig(
              maxAttempts == null ? 1 : maxAttempts,
              interval == null ? RetryConfig.DEFAULT_INTERVAL : interval);
      return this;
    }

    public RunConfig build() {
      TlsConfig tlsConfig =
          new TlsConfig(
              ssl || startTls != null,
              sslCert,
              sslKey,
              sslTrustfile,
              sslVerify == null || sslVerify,
              sslCiphers,
              sslServername,
              sslAlpn,
              sslInfo,
              startTls);

      return new RunConfig(
          mode,
          protocol,
          new Endpoint(host, ports, family, resolveDns, unixSocket),
          new HandlerConfig(serverKind, execMode, execCommand, quotesFile, httpRoot, pty),
          new IoOptions(
              keepListening,
              maxConnections,
              accessPolicy,
              sourceAddress,
              sourcePort,
              readStdin,
              readSocket,
              shutdownOnEof,
              crlf,
              quitAfterEof,
              scanThreads,
              receiveLimit,
              stdinMode),
          new Timing(connectTimeout, idleTimeout, delay),
          new SocketTuning(
              receiveBufferSize,
              sendBufferSize,
              broadcast,
              noDelay,
              keepAliveTuning(),
              reuseAddress),
          tlsConfig,
          new TransferConfig(
              sendFile,
              receiveFile,
              sendDirs == null ? List.of() : sendDirs,
              receiveDir,
              gzip ? Compression.GZIP : Compression.NONE),
          new OutputOptions(
              outputFormat, outputFile, hexDumpFile, appendOutput, verbosity, timestamp),
          new ScanOptions(
              scanNmap,
              scanService,
              scanProfile,
              scanTargets,
              scanExclude,
              scanReportFile,
              scanReportFormat,
              scanReverseDns),
          new PingOptions(
              pingCount,
              pingInterval,
              pingTop,
              pingLoop,
              pingStopOnUp,
              pingFailStop,
              pingTemplate,
              pingIcmp,
              pingIcmpBinary),
          new ForwardConfig(forwards),
          new ProxyConfig(proxyType, proxyHost, proxyPort, proxyUsername, proxyPassword),
          httpClient,
          filterOptions(),
          dns,
          retry);
    }

    private SocketTuning.KeepAlive keepAliveTuning() {
      if (!keepAlive
          && keepAliveIdle == null
          && keepAliveInterval == null
          && keepAliveCount == null) {
        return null;
      }
      return new SocketTuning.KeepAlive(
          keepAliveSeconds("--jn-keepalive-idle", keepAliveIdle),
          keepAliveSeconds("--jn-keepalive-interval", keepAliveInterval),
          keepAliveCount);
    }

    private static Integer keepAliveSeconds(String option, Duration value) {
      if (value == null) {
        return null;
      }
      if (value.toMillis() < 1000) {
        throw new IllegalArgumentException(option + " must be at least 1s (got " + value + ")");
      }
      return (int) Math.min(Integer.MAX_VALUE, value.getSeconds());
    }

    private FilterOptions filterOptions() {
      if (filterEncode != null && filterDecode != null) {
        throw new IllegalArgumentException(
            "Options --jn-encode and --jn-decode are mutually exclusive");
      }
      CodecFormat codec = filterEncode != null ? filterEncode : filterDecode;
      boolean decode = filterDecode != null;
      return new FilterOptions(
          filterHash, filterHashCheck, codec, decode, filterHexdump, filterInputs);
    }
  }
}
