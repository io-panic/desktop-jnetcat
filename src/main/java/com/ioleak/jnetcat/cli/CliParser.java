package com.ioleak.jnetcat.cli;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.DnsRecordType;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PingOptions;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RetryConfig;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.config.StartTlsProtocol;
import com.ioleak.jnetcat.config.StdinMode;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.DurationParser;
import com.ioleak.jnetcat.util.HostPort;
import com.ioleak.jnetcat.util.PortServices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses Ncat compatible command lines: {@code jnc [options] [host] [port...]} and {@code jnc -l
 * [options] <port>}. Options may be grouped ({@code -zv}) or carry an attached or equals value
 * ({@code -w5}, {@code -p=8080}, {@code --wait=5}).
 */
public final class CliParser {

  private static final Map<String, String> FLAGS = new HashMap<>();
  private static final Map<String, String> VALUE_OPTIONS = new HashMap<>();
  private static final Map<String, String> OPTIONAL_VALUE_OPTIONS = new HashMap<>();
  private static final Map<String, String> UNSUPPORTED = new HashMap<>();
  private static final List<String> UNSUPPORTED_PREFIXES =
      List.of(
          "--lua-exec",
          "--allow",
          "--deny",
          "--broker",
          "--chat",
          "--xml",
          "--sctp",
          "--max-conns");

  static {
    flag("-4", "ipv4");
    flag("-6", "ipv6");
    flag("-l", "listen");
    flag("--listen", "listen");
    flag("-k", "keep-open");
    flag("--keep-open", "keep-open");
    flag("--keep", "keep-open");
    flag("-u", "udp");
    flag("--udp", "udp");
    flag("-n", "nodns");
    flag("--nodns", "nodns");
    flag("-v", "verbose");
    flag("--verbose", "verbose");
    flag("-C", "crlf");
    flag("--crlf", "crlf");
    flag("-z", "scan");
    flag("-b", "broadcast");
    flag("--ssl", "ssl");
    flag("--ssl-verify", "ssl-verify");
    flag("--ssl-noverify", "ssl-noverify");
    flag("--insecure", "insecure");
    flag("--jn-curl", "jn-curl");
    flag("-L", "location");
    flag("--location", "location");
    flag("--include", "http-include");
    flag("--head", "http-head");
    flag("--silent", "http-silent");
    flag("--jn-timestamp", "timestamp");
    flag("--jn-nodelay", "nodelay");
    flag("--jn-keepalive", "keepalive");
    flag("--jn-reuseaddr", "reuseaddr");
    flag("--jn-gzip", "gzip");
    flag("--jn-tls-info", "ssl-info");
    flag("--jn-http", "jn-http");
    flag("--jn-nmap", "jn-nmap");
    flag("--jn-service", "jn-service");
    flag("--jn-ping", "jn-ping");
    flag("--jn-hexdump", "hexdump");
    flag("--jn-ping-icmp", "ping-icmp");
    flag("--jn-ping-loop", "ping-loop");
    flag("--jn-ping-stop-on-up", "ping-stop-on-up");
    flag("--jn-reverse-dns", "reverse-dns");
    flag("--jn-dns-servers", "jn-dns-servers");
    flag("-U", "unixsock");
    flag("--unixsock", "unixsock");
    flag("--jn-pty", "pty");
    flag("-N", "legacy-shutdown");
    flag("--no-shutdown", "no-shutdown");
    flag("--recv-only", "recv-only");
    flag("--send-only", "send-only");
    flag("--append-output", "append-output");
    flag("-h", "help");
    flag("--help", "help");
    flag("--version", "version");

    value("-p", "source-port");
    value("--source-port", "source-port");
    value("-s", "source");
    value("--source", "source");
    value("-w", "wait");
    value("--wait", "wait");
    value("-i", "idle");
    value("--idle-timeout", "idle");
    value("-d", "delay");
    value("--delay", "delay");
    value("-q", "quit-after-eof");
    value("-e", "exec");
    value("--exec", "exec");
    value("-c", "sh-exec");
    value("--sh-exec", "sh-exec");
    value("-o", "output-file");
    value("--output", "output-file");
    value("-x", "hex-dump");
    value("--hex-dump", "hex-dump");
    value("--jn-format", "jn-format");
    value("--jn-stdin", "jn-stdin");
    value("--jn-keepalive-idle", "keepalive-idle");
    value("--jn-keepalive-interval", "keepalive-interval");
    value("--jn-keepalive-count", "keepalive-count");
    value("--jn-retry", "retry");
    value("--jn-retry-interval", "retry-interval");
    value("--jn-handler", "jn-handler");
    value("--jn-quotes", "jn-quotes");
    value("--jn-root", "jn-root");
    value("--jn-profile", "jn-profile");
    value("-f", "jn-profile");
    value("--jn-bind", "jn-bind");
    value("-m", "max-conns");
    value("--max-conns", "max-conns");
    value("-I", "receive-buffer");
    value("--receive-buffer", "receive-buffer");
    value("-O", "send-buffer");
    value("--send-buffer", "send-buffer");
    value("--allow", "allow");
    value("--allowfile", "allow-file");
    value("--deny", "deny");
    value("--denyfile", "deny-file");
    value("--ssl-cert", "ssl-cert");
    value("--ssl-key", "ssl-key");
    value("--ssl-trustfile", "ssl-trustfile");
    value("--ssl-ciphers", "ssl-ciphers");
    value("--ssl-servername", "ssl-servername");
    value("--ssl-alpn", "ssl-alpn");
    value("--jn-send", "jn-send");
    value("--jn-receive", "jn-receive");
    value("--jn-send-dir", "jn-send-dir");
    value("--jn-receive-dir", "jn-receive-dir");
    value("--jn-scan-threads", "scan-threads");
    value("--jn-ports", "jn-ports");
    value("--jn-top-ports", "top-ports");
    value("--jn-scan-profile", "scan-profile");
    value("--jn-target-file", "target-file");
    value("--jn-ping-count", "ping-count");
    value("--jn-ping-interval", "ping-interval");
    value("--jn-ping-top", "ping-top");
    value("--jn-ping-fail-stop", "ping-fail-stop");
    value("--jn-ping-template", "ping-template");
    value("--jn-ping-range", "ping-range");
    value("--jn-ping-icmp-bin", "ping-icmp-bin");
    value("--jn-hash", "hash-algorithm");
    value("--jn-hash-check", "hash-check");
    value("--jn-encode", "encode-format");
    value("--jn-decode", "decode-format");
    value("--jn-exclude", "exclude");
    value("--jn-report", "report");
    value("--jn-report-format", "report-format");
    value("--jn-forward", "forward");
    value("--jn-proxy-server", "proxy-server");
    value("--proxy", "proxy");
    value("--proxy-type", "proxy-type");
    value("--proxy-auth", "proxy-auth");
    value("-W", "recv-limit");
    value("--recv-limit", "recv-limit");
    value("-X", "http-method");
    value("--request", "http-method");
    value("--data", "http-data");
    value("--data-binary", "http-data");
    value("-H", "http-header");
    value("--header", "http-header");
    value("--max-redirs", "http-max-redirs");
    value("--timeout", "http-timeout");
    value("--cacert", "ssl-trustfile");
    value("--jn-starttls", "jn-starttls");
    optional("--jn-dns", "jn-dns");
    value("--jn-dns-server", "jn-dns-server");
    value("--user", "http-user");
    value("--cookie", "http-cookie");
    value("--cookie-jar", "http-cookie-jar");
    value("--form", "http-form");
    value("-F", "http-form");

    unsupported("-t", "telnet negotiation");
    unsupported("--telnet", "telnet negotiation");
    unsupported("-g", "source routing");
    unsupported("-G", "source routing");
    unsupported("-M", "TTL");
    unsupported("-T", "TOS");
  }

  private static void flag(String name, String key) {
    FLAGS.put(name, key);
  }

  private static void value(String name, String key) {
    VALUE_OPTIONS.put(name, key);
  }

  /**
   * Option whose value may be omitted ({@code --jn-dns}: the next token is a type only if it is
   * one).
   */
  private static void optional(String name, String key) {
    OPTIONAL_VALUE_OPTIONS.put(name, key);
  }

  private static void unsupported(String name, String feature) {
    UNSUPPORTED.put(name, feature);
  }

  private static final class State {
    boolean help;
    boolean version;
    Mode mode;
    Protocol protocol;
    AddressFamily family;
    Boolean nodns;
    Boolean keepOpen;
    Boolean noShutdown;
    Boolean recvOnly;
    Boolean sendOnly;
    Boolean crlf;
    StdinMode stdinMode;
    boolean noDelay;
    boolean keepAlive;
    Duration keepAliveIdle;
    Duration keepAliveInterval;
    Integer keepAliveCount;
    boolean reuseAddress;
    Integer retry;
    Duration retryInterval;
    Boolean appendOutput;
    Integer verbosity;
    String source;
    Integer sourcePort;
    Duration connectTimeout;
    Duration idleTimeout;
    Duration delay;
    Duration quitAfterEof;
    ExecMode execMode;
    String execCommand;
    String outputFile;
    String hexDumpFile;
    OutputFormat outputFormat;
    ServerKind handlerKind;
    String quotesFile;
    String bindHost;
    String profile;
    boolean jnHttp;
    String httpRoot;
    Integer maxConnections;
    Integer receiveBufferSize;
    Integer sendBufferSize;
    boolean broadcast;
    List<String> allow;
    String allowFile;
    List<String> deny;
    String denyFile;
    boolean ssl;
    Boolean sslVerify;
    String sslCert;
    String sslKey;
    String sslTrustfile;
    List<String> sslCiphers;
    String sslServername;
    List<String> sslAlpn;
    String sendFile;
    String receiveFile;
    List<String> sendDirs = new ArrayList<>();
    String receiveDir;
    boolean gzip;
    Integer scanThreads;
    Integer receiveLimit;
    boolean timestamp;
    boolean sslInfo;
    boolean nmap;
    boolean service;
    String portsSpec;
    Integer topPorts;
    ScanProfile scanProfile;
    List<String> exclude;
    String targetFile;
    String reportFile;
    ReportFormat reportFormat;
    boolean reverseDns;
    Integer pingCount;
    Duration pingInterval;
    Integer pingTop;
    boolean pingLoop;
    boolean pingStopOnUp;
    Integer pingFailStop;
    String pingTemplate;
    String pingRange;
    boolean pingIcmp;
    String pingIcmpBin;
    HashAlgorithm hashAlgorithm;
    String hashCheck;
    CodecFormat encodeFormat;
    CodecFormat decodeFormat;
    boolean hexdump;
    List<ForwardSpec> forwards = new ArrayList<>();
    StartTlsProtocol startTls;
    boolean unixSocket;
    boolean pty;
    List<DnsRecordType> dnsTypes = List.of();
    String dnsServer;
    boolean dnsServers;
    String httpUser;
    List<String> httpCookies = new ArrayList<>();
    String httpCookieJar;
    List<String> httpForms = new ArrayList<>();
    Integer proxyServerPort;
    String proxyHost;
    Integer proxyPort;
    ProxyType proxyType;
    String proxyUsername;
    String proxyPassword;
    String modeOption;
    String sslVerifyOption;
    String httpMethod;
    List<String> httpData = new ArrayList<>();
    List<String> httpHeaders = new ArrayList<>();
    boolean httpInclude;
    boolean httpHead;
    boolean httpSilent;
    boolean httpFollow;
    Integer httpMaxRedirs;
    Duration httpTimeout;
  }

  public CliOptions parse(String[] args) {
    State state = new State();
    List<String> positionals = new ArrayList<>();
    String[] arguments = args == null ? new String[0] : args;
    boolean endOfOptions = false;

    for (int i = 0; i < arguments.length; i++) {
      String arg = arguments[i];

      if (arg == null || arg.isEmpty()) {
        throw new CliException("Empty argument is not allowed");
      }
      if (endOfOptions || !arg.startsWith("-") || arg.equals("-")) {
        positionals.add(arg);
        continue;
      }
      if (arg.equals("--")) {
        endOfOptions = true;
        continue;
      }

      if (arg.startsWith("--")) {
        String name = arg;
        String inline = null;
        int equals = arg.indexOf('=');
        if (equals > 0) {
          name = arg.substring(0, equals);
          inline = arg.substring(equals + 1);
        }
        String flagKey = FLAGS.get(name);
        if (flagKey != null) {
          if (inline != null) {
            throw new CliException("Option " + name + " does not take a value");
          }
          applyFlag(state, flagKey);
          continue;
        }
        String valueKey = VALUE_OPTIONS.get(name);
        if (valueKey != null) {
          String value = inline != null ? inline : nextValue(name, arguments, i);
          if (inline == null) {
            i++;
          }
          applyValue(state, valueKey, value);
          continue;
        }
        String optionalKey = OPTIONAL_VALUE_OPTIONS.get(name);
        if (optionalKey != null) {
          String value = inline != null ? inline : optionalType(arguments, i);
          if (inline == null && value != null) {
            i++;
          }
          applyValue(state, optionalKey, value);
          continue;
        }
        throw unsupportedOrUnknown(name);
      }

      String body = arg.substring(1);
      int equals = body.indexOf('=');
      String exact = "-" + (equals > 0 ? body.substring(0, equals) : body);

      if (VALUE_OPTIONS.containsKey(exact)) {
        String value;
        if (equals > 0) {
          value = body.substring(equals + 1);
        } else if (body.length() > 1) {
          value = body.substring(1);
        } else {
          value = nextValue(exact, arguments, i);
          i++;
        }
        applyValue(state, VALUE_OPTIONS.get(exact), value);
        continue;
      }
      if (FLAGS.containsKey(exact)) {
        if (equals > 0) {
          throw new CliException("Option " + exact + " does not take a value");
        }
        applyFlag(state, FLAGS.get(exact));
        continue;
      }

      String firstAsValue = "-" + body.charAt(0);
      if (equals < 0 && body.length() > 1 && VALUE_OPTIONS.containsKey(firstAsValue)) {
        applyValue(state, VALUE_OPTIONS.get(firstAsValue), body.substring(1));
        continue;
      }
      if (equals < 0 && body.length() > 1 && isBundleOfFlags(body)) {
        for (int index = 0; index < body.length(); index++) {
          applyFlag(state, FLAGS.get("-" + body.charAt(index)));
        }
        continue;
      }

      throw unsupportedOrUnknown(exact);
    }

    if (state.jnHttp && state.handlerKind != null && state.handlerKind != ServerKind.HTTP) {
      throw new CliException(
          "Option --jn-http cannot be combined with --jn-handler "
              + state.handlerKind.name().toLowerCase(Locale.ROOT));
    }

    return new CliOptions(
        state.help,
        state.version,
        state.mode,
        state.protocol,
        state.family,
        state.nodns,
        state.keepOpen,
        state.noShutdown,
        state.recvOnly,
        state.sendOnly,
        state.crlf,
        state.appendOutput,
        state.verbosity,
        state.source,
        state.sourcePort,
        state.connectTimeout,
        state.idleTimeout,
        state.delay,
        state.quitAfterEof,
        state.execMode,
        state.execCommand,
        state.outputFile,
        state.hexDumpFile,
        state.outputFormat,
        state.handlerKind,
        state.quotesFile,
        state.bindHost,
        state.profile,
        state.jnHttp,
        state.httpRoot,
        state.maxConnections,
        state.receiveBufferSize,
        state.sendBufferSize,
        state.broadcast,
        state.allow,
        state.allowFile,
        state.deny,
        state.denyFile,
        state.ssl,
        state.sslVerify,
        state.sslCert,
        state.sslKey,
        state.sslTrustfile,
        state.sslCiphers,
        state.sslServername,
        state.sslAlpn,
        state.sendFile,
        state.receiveFile,
        state.sendDirs,
        state.receiveDir,
        state.gzip,
        state.timestamp,
        state.sslInfo,
        state.scanThreads,
        state.receiveLimit,
        state.nmap,
        state.service,
        state.portsSpec,
        state.topPorts,
        state.scanProfile,
        state.exclude,
        state.targetFile,
        state.reportFile,
        state.reportFormat,
        state.reverseDns,
        state.forwards,
        state.proxyServerPort,
        state.proxyHost,
        state.proxyPort,
        state.proxyType,
        state.proxyUsername,
        state.proxyPassword,
        positionals,
        state.httpMethod,
        state.httpData.isEmpty() ? null : state.httpData,
        state.httpHeaders.isEmpty() ? null : state.httpHeaders,
        state.httpInclude,
        state.httpHead,
        state.httpSilent,
        state.httpFollow,
        state.httpMaxRedirs,
        state.httpTimeout,
        state.pingCount,
        state.pingInterval,
        state.pingTop,
        state.pingLoop,
        state.pingStopOnUp,
        state.pingFailStop,
        state.pingTemplate,
        state.pingRange,
        state.pingIcmp,
        state.pingIcmpBin,
        state.hashAlgorithm,
        state.hashCheck,
        state.encodeFormat,
        state.decodeFormat,
        state.hexdump,
        state.startTls,
        state.unixSocket,
        state.pty,
        state.dnsTypes,
        state.dnsServer,
        state.dnsServers,
        state.httpUser,
        state.httpCookies.isEmpty() ? null : state.httpCookies,
        state.httpCookieJar,
        state.httpForms.isEmpty() ? null : state.httpForms,
        state.stdinMode,
        state.noDelay,
        state.keepAlive,
        state.keepAliveIdle,
        state.keepAliveInterval,
        state.keepAliveCount,
        state.reuseAddress,
        state.retry,
        state.retryInterval);
  }

  private static boolean isBundleOfFlags(String body) {
    for (int index = 0; index < body.length(); index++) {
      if (!FLAGS.containsKey("-" + body.charAt(index))) {
        return false;
      }
    }
    return true;
  }

  private static void applyFlag(State state, String key) {
    switch (key) {
      case "ipv4" -> setFamily(state, AddressFamily.IPV4);
      case "ipv6" -> setFamily(state, AddressFamily.IPV6);
      case "listen" -> setMode(state, Mode.SERVER, "-l");
      case "scan" -> setMode(state, Mode.SCAN, "-z");
      case "keep-open" -> state.keepOpen = true;
      case "udp" -> state.protocol = Protocol.UDP;
      case "nodns" -> state.nodns = true;
      case "verbose" -> state.verbosity = (state.verbosity == null ? 0 : state.verbosity) + 1;
      case "crlf" -> state.crlf = true;
      case "broadcast" -> state.broadcast = true;
      case "ssl" -> state.ssl = true;
      case "ssl-verify" -> setSslVerify(state, true, "--ssl-verify");
      case "ssl-noverify" -> setSslVerify(state, false, "--ssl-noverify");
      case "insecure" -> setSslVerify(state, false, "--insecure");
      case "jn-curl" -> setMode(state, Mode.HTTP_CLIENT, "--jn-curl");
      case "location" -> state.httpFollow = true;
      case "http-include" -> state.httpInclude = true;
      case "http-head" -> state.httpHead = true;
      case "http-silent" -> state.httpSilent = true;
      case "timestamp" -> state.timestamp = true;
      case "nodelay" -> state.noDelay = true;
      case "keepalive" -> state.keepAlive = true;
      case "reuseaddr" -> state.reuseAddress = true;
      case "gzip" -> state.gzip = true;
      case "ssl-info" -> state.sslInfo = true;
      case "jn-http" -> {
        setMode(state, Mode.SERVER, "--jn-http");
        state.jnHttp = true;
        state.keepOpen = true;
      }
      case "jn-nmap" -> {
        setMode(state, Mode.SCAN, "--jn-nmap");
        state.nmap = true;
      }
      case "jn-service" -> {
        setMode(state, Mode.SCAN, "--jn-service");
        state.nmap = true;
        state.service = true;
      }
      case "jn-ping" -> setMode(state, Mode.PING, "--jn-ping");
      case "hexdump" -> {
        setMode(state, Mode.FILTER, "--jn-hexdump");
        state.hexdump = true;
      }
      case "ping-icmp" -> state.pingIcmp = true;
      case "ping-loop" -> state.pingLoop = true;
      case "ping-stop-on-up" -> state.pingStopOnUp = true;
      case "reverse-dns" -> state.reverseDns = true;
      case "jn-dns-servers" -> {
        setMode(state, Mode.DNS, "--jn-dns-servers");
        state.dnsServers = true;
      }
      case "unixsock" -> state.unixSocket = true;
      case "pty" -> state.pty = true;
      case "legacy-shutdown" -> {
        // -N: shutting down on EOF is already the default (as in Ncat)
      }
      case "no-shutdown" -> state.noShutdown = true;
      case "recv-only" -> state.recvOnly = true;
      case "send-only" -> state.sendOnly = true;
      case "append-output" -> state.appendOutput = true;
      case "help" -> state.help = true;
      case "version" -> state.version = true;
      default -> throw new IllegalStateException("Unhandled flag " + key);
    }
  }

  private static void setFamily(State state, AddressFamily family) {
    if (state.family != null && state.family != family) {
      throw new CliException("Options -4 and -6 are mutually exclusive");
    }
    state.family = family;
  }

  private static void setMode(State state, Mode mode, String option) {
    if (state.mode != null && state.mode != mode) {
      throw new CliException(
          "Options " + state.modeOption + " and " + option + " are mutually exclusive");
    }
    state.mode = mode;
    if (state.modeOption == null) {
      state.modeOption = option;
    }
  }

  private static void setSslVerify(State state, boolean verify, String option) {
    if (state.sslVerify != null && state.sslVerify != verify) {
      throw new CliException(
          "Options " + state.sslVerifyOption + " and " + option + " are mutually exclusive");
    }
    state.sslVerify = verify;
    if (state.sslVerifyOption == null) {
      state.sslVerifyOption = option;
    }
  }

  private static void applyValue(State state, String key, String value) {
    switch (key) {
      case "source-port" -> state.sourcePort = parseInt(value, "-p/--source-port", 0, 65535);
      case "source" -> state.source = requireText(value, "-s/--source");
      case "wait" -> state.connectTimeout = duration(value, "-w/--wait");
      case "idle" -> state.idleTimeout = duration(value, "-i/--idle-timeout");
      case "delay" -> state.delay = duration(value, "-d/--delay");
      case "quit-after-eof" -> state.quitAfterEof = duration(value, "-q");
      case "exec" -> setExec(state, ExecMode.EXEC, value, "-e/--exec");
      case "sh-exec" -> setExec(state, ExecMode.SH_EXEC, value, "-c/--sh-exec");
      case "output-file" -> state.outputFile = requireText(value, "-o/--output");
      case "hex-dump" -> state.hexDumpFile = requireText(value, "-x/--hex-dump");
      case "jn-format" -> state.outputFormat = parseFormat(value);
      case "jn-stdin" -> state.stdinMode = parseStdinMode(value);
      case "keepalive-idle" -> state.keepAliveIdle = duration(value, "--jn-keepalive-idle");
      case "keepalive-interval" ->
          state.keepAliveInterval = duration(value, "--jn-keepalive-interval");
      case "keepalive-count" ->
          state.keepAliveCount = parseInt(value, "--jn-keepalive-count", 1, 255);
      case "retry" -> state.retry = parseRetry(value);
      case "retry-interval" -> state.retryInterval = duration(value, "--jn-retry-interval");
      case "jn-handler" -> state.handlerKind = parseHandler(value);
      case "jn-quotes" -> state.quotesFile = requireText(value, "--jn-quotes");
      case "jn-root" -> state.httpRoot = requireText(value, "--jn-root");
      case "jn-profile" -> state.profile = requireText(value, "-f/--jn-profile");
      case "jn-bind" -> state.bindHost = requireText(value, "--jn-bind");
      case "max-conns" -> state.maxConnections = parseInt(value, "-m/--max-conns", 1, 65535);
      case "receive-buffer" ->
          state.receiveBufferSize = parseInt(value, "-I/--receive-buffer", 1, Integer.MAX_VALUE);
      case "send-buffer" ->
          state.sendBufferSize = parseInt(value, "-O/--send-buffer", 1, Integer.MAX_VALUE);
      case "allow" -> state.allow = splitList(value, "--allow");
      case "deny" -> state.deny = splitList(value, "--deny");
      case "allow-file" -> state.allowFile = requireText(value, "--allowfile");
      case "deny-file" -> state.denyFile = requireText(value, "--denyfile");
      case "ssl-cert" -> state.sslCert = requireText(value, "--ssl-cert");
      case "ssl-key" -> state.sslKey = requireText(value, "--ssl-key");
      case "ssl-trustfile" -> state.sslTrustfile = requireText(value, "--ssl-trustfile");
      case "ssl-ciphers" -> state.sslCiphers = splitList(value, "--ssl-ciphers");
      case "ssl-servername" -> state.sslServername = requireText(value, "--ssl-servername");
      case "ssl-alpn" -> state.sslAlpn = splitList(value, "--ssl-alpn");
      case "jn-send" -> state.sendFile = requireText(value, "--jn-send");
      case "jn-receive" -> state.receiveFile = requireText(value, "--jn-receive");
      case "jn-send-dir" -> state.sendDirs.add(requireText(value, "--jn-send-dir"));
      case "jn-receive-dir" -> state.receiveDir = requireText(value, "--jn-receive-dir");
      case "scan-threads" -> state.scanThreads = parseInt(value, "--jn-scan-threads", 1, 1024);
      case "recv-limit" ->
          state.receiveLimit = parseInt(value, "-W/--recv-limit", 1, Integer.MAX_VALUE);
      case "jn-ports" -> state.portsSpec = requireText(value, "--jn-ports");
      case "top-ports" ->
          state.topPorts = parseInt(value, "--jn-top-ports", 1, PortServices.size());
      case "scan-profile" -> state.scanProfile = parseScanProfile(value);
      case "target-file" -> state.targetFile = requireText(value, "--jn-target-file");
      case "ping-count" ->
          state.pingCount = parseInt(value, "--jn-ping-count", 1, PingOptions.MAX_COUNT);
      case "ping-interval" -> state.pingInterval = duration(value, "--jn-ping-interval");
      case "ping-top" -> state.pingTop = parseInt(value, "--jn-ping-top", 1, Integer.MAX_VALUE);
      case "ping-fail-stop" ->
          state.pingFailStop = parseInt(value, "--jn-ping-fail-stop", 1, Integer.MAX_VALUE);
      case "ping-template" -> state.pingTemplate = requireText(value, "--jn-ping-template");
      case "ping-range" -> state.pingRange = requireText(value, "--jn-ping-range");
      case "ping-icmp-bin" -> state.pingIcmpBin = requireText(value, "--jn-ping-icmp-bin");
      case "hash-algorithm" -> {
        setMode(state, Mode.FILTER, "--jn-hash");
        state.hashAlgorithm = parseHashAlgorithm(value);
      }
      case "hash-check" -> {
        setMode(state, Mode.FILTER, "--jn-hash-check");
        state.hashCheck = requireText(value, "--jn-hash-check");
      }
      case "encode-format" -> {
        setMode(state, Mode.FILTER, "--jn-encode");
        state.encodeFormat = parseCodecFormat(value);
      }
      case "decode-format" -> {
        setMode(state, Mode.FILTER, "--jn-decode");
        state.decodeFormat = parseCodecFormat(value);
      }
      case "exclude" -> state.exclude = splitList(value, "--jn-exclude");
      case "report" -> state.reportFile = requireText(value, "--jn-report");
      case "report-format" -> state.reportFormat = parseReportFormat(value);
      case "forward" -> {
        setMode(state, Mode.FORWARD, "--jn-forward");
        try {
          state.forwards.add(ForwardSpec.parse(value));
        } catch (IllegalArgumentException ex) {
          throw new CliException(ex.getMessage());
        }
      }
      case "proxy-server" -> {
        int port = parseInt(value, "--jn-proxy-server", 1, 65535);
        setMode(state, Mode.PROXY, "--jn-proxy-server");
        state.proxyServerPort = port;
      }
      case "proxy" -> {
        HostPort.Endpoint endpoint;
        try {
          endpoint = HostPort.parse(value, "--proxy");
        } catch (IllegalArgumentException ex) {
          throw new CliException(ex.getMessage());
        }
        state.proxyHost = endpoint.host();
        state.proxyPort = endpoint.port();
      }
      case "proxy-type" -> state.proxyType = parseProxyType(value);
      case "proxy-auth" -> {
        String[] credentials = parseProxyAuth(value);
        state.proxyUsername = credentials[0];
        state.proxyPassword = credentials[1];
      }
      case "http-method" -> state.httpMethod = CliOptions.parseHttpMethod(value);
      case "http-data" -> state.httpData.add(value == null ? "" : value);
      case "http-header" -> state.httpHeaders.add(requireText(value, "-H/--header"));
      case "http-max-redirs" -> state.httpMaxRedirs = parseInt(value, "--max-redirs", 0, 100);
      case "http-timeout" -> state.httpTimeout = duration(value, "--timeout");
      case "jn-starttls" -> state.startTls = parseStartTls(value);
      case "jn-dns" -> {
        setMode(state, Mode.DNS, "--jn-dns");
        state.dnsTypes = parseDnsTypes(value);
      }
      case "jn-dns-server" -> state.dnsServer = requireText(value, "--jn-dns-server");
      case "http-user" -> state.httpUser = requireText(value, "--user");
      case "http-cookie" -> state.httpCookies.add(requireText(value, "--cookie"));
      case "http-cookie-jar" -> state.httpCookieJar = requireText(value, "--cookie-jar");
      case "http-form" -> state.httpForms.add(requireText(value, "-F/--form"));
      default -> throw new IllegalStateException("Unhandled option " + key);
    }
  }

  private static void setExec(State state, ExecMode mode, String command, String option) {
    if (command == null || command.isBlank()) {
      throw new CliException("Option " + option + " requires a non-empty command");
    }
    if (state.execMode != null && state.execMode != mode) {
      throw new CliException("Options -e/--exec and -c/--sh-exec are mutually exclusive");
    }
    state.execMode = mode;
    state.execCommand = command;
  }

  private static List<String> splitList(String value, String option) {
    if (value == null || value.isBlank()) {
      throw new CliException("Option " + option + " requires a non-empty list");
    }
    List<String> result = new ArrayList<>();
    for (String item : value.split(",", -1)) {
      String trimmed = item.trim();
      if (trimmed.isEmpty()) {
        throw new CliException("Option " + option + " contains an empty entry in '" + value + "'");
      }
      result.add(trimmed);
    }
    return result;
  }

  private static String requireText(String value, String option) {
    if (value == null || value.isBlank()) {
      throw new CliException("Option " + option + " requires a non-empty value");
    }
    return value.trim();
  }

  private static int parseInt(String value, String option, int min, int max) {
    int parsed;
    try {
      parsed = Integer.parseInt(value.trim());
    } catch (NumberFormatException ex) {
      throw new CliException(
          "Invalid value for "
              + option
              + ": '"
              + value
              + "' (expected a number between "
              + min
              + " and "
              + max
              + ")");
    }
    if (parsed < min || parsed > max) {
      throw new CliException(
          "Invalid value for "
              + option
              + ": "
              + parsed
              + " (expected a number between "
              + min
              + " and "
              + max
              + ")");
    }
    return parsed;
  }

  private static Duration duration(String value, String option) {
    try {
      return DurationParser.parse(value, option);
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private static ScanProfile parseScanProfile(String value) {
    try {
      return ScanProfile.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --jn-scan-profile: " + ex.getMessage());
    }
  }

  private static ReportFormat parseReportFormat(String value) {
    try {
      return ReportFormat.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid format for --jn-report-format: " + ex.getMessage());
    }
  }

  private static HashAlgorithm parseHashAlgorithm(String value) {
    try {
      return HashAlgorithm.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private static CodecFormat parseCodecFormat(String value) {
    try {
      return CodecFormat.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException(ex.getMessage());
    }
  }

  private static ProxyType parseProxyType(String value) {
    try {
      return ProxyType.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --proxy-type: " + ex.getMessage());
    }
  }

  private static StartTlsProtocol parseStartTls(String value) {
    try {
      return StartTlsProtocol.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --jn-starttls: " + ex.getMessage());
    }
  }

  private static List<DnsRecordType> parseDnsTypes(String value) {
    if (value == null) {
      return List.of();
    }
    try {
      return DnsRecordType.parseList(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --jn-dns: " + ex.getMessage());
    }
  }

  /**
   * Looks at the argument following {@code --jn-dns}: it is the query type (or comma separated type
   * list) when it parses as one, otherwise it stays a positional name and the type is automatic. An
   * upper-case token that looks like a type but is unknown ({@code BOGUS}, {@code SRV}) is reported
   * as an invalid value instead of being resolved as a host name.
   */
  private static String optionalType(String[] arguments, int index) {
    if (index + 1 >= arguments.length) {
      return null;
    }
    String next = arguments[index + 1];
    if (next == null || next.isEmpty() || next.startsWith("-")) {
      return null;
    }
    try {
      DnsRecordType.parseList(next);
      return next;
    } catch (IllegalArgumentException ex) {
      if (next.matches("[A-Z][A-Z0-9]{1,8}")) {
        throw new CliException("Invalid value for --jn-dns: " + ex.getMessage());
      }
      return null;
    }
  }

  private static String[] parseProxyAuth(String value) {
    try {
      return ProxyConfig.parseAuth(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --proxy-auth: " + ex.getMessage());
    }
  }

  private static OutputFormat parseFormat(String value) {
    try {
      return OutputFormat.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid format for --jn-format: " + ex.getMessage());
    }
  }

  private static int parseRetry(String value) {
    String text = value == null ? "" : value.trim();
    if (text.equalsIgnoreCase("forever")) {
      return RetryConfig.FOREVER;
    }
    int parsed;
    try {
      parsed = Integer.parseInt(text);
    } catch (NumberFormatException ex) {
      throw new CliException(
          "Invalid value for --jn-retry: '" + value + "' (expected a number >= 1 or forever)");
    }
    if (parsed < 1) {
      throw new CliException(
          "Invalid value for --jn-retry: " + parsed + " (expected a number >= 1 or forever)");
    }
    return parsed;
  }

  private static StdinMode parseStdinMode(String value) {
    try {
      return StdinMode.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid value for --jn-stdin: " + ex.getMessage());
    }
  }

  private static ServerKind parseHandler(String value) {
    try {
      return ServerKind.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid handler for --jn-handler: " + ex.getMessage());
    }
  }

  private static CliException unsupportedOrUnknown(String name) {
    String feature = UNSUPPORTED.get(name);
    if (feature != null) {
      return new CliException("Option " + name + " (" + feature + ") is not supported by JNetcat");
    }
    for (String prefix : UNSUPPORTED_PREFIXES) {
      if (name.startsWith(prefix)) {
        return new CliException("Option " + name + " is not supported by JNetcat");
      }
    }
    return new CliException("Unknown option: " + name);
  }

  private static String nextValue(String option, String[] arguments, int index) {
    if (index + 1 >= arguments.length) {
      throw new CliException("Option " + option + " requires a value");
    }
    return arguments[index + 1];
  }
}
