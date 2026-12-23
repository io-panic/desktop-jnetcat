package com.ioleak.jnetcat.config;

import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.DurationParser;
import com.ioleak.jnetcat.util.HostPort;
import com.ioleak.jnetcat.util.HostTemplate;
import com.ioleak.jnetcat.util.ListFiles;
import com.ioleak.jnetcat.util.PortRanges;
import com.ioleak.jnetcat.util.PortServices;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/**
 * Loads an optional {@code .properties} profile (flat {@code key=value}, {@code #} comments,
 * UTF-8). Every field is optional; missing fields keep their default value, and the command line
 * still has the last word. Lists are comma separated.
 */
public final class ProfileLoader {

  private static final Set<String> KEYS =
      Set.of(
          "mode",
          "protocol",
          "host",
          "ports",
          "addressFamily",
          "nodns",
          "handler",
          "exec",
          "shExec",
          "quotesFile",
          "httpRoot",
          "keepOpen",
          "maxConnections",
          "allow",
          "deny",
          "allowFile",
          "denyFile",
          "sourceAddress",
          "sourcePort",
          "readStdin",
          "readSocket",
          "shutdownOnEof",
          "crlf",
          "stdin",
          "quitAfterEof",
          "connectTimeout",
          "idleTimeout",
          "delay",
          "receiveBufferSize",
          "sendBufferSize",
          "broadcast",
          "noDelay",
          "keepAlive",
          "keepAliveIdle",
          "keepAliveInterval",
          "keepAliveCount",
          "reuseAddress",
          "retry",
          "retryInterval",
          "ssl",
          "sslCert",
          "sslKey",
          "sslTrustfile",
          "sslVerify",
          "sslCiphers",
          "sslServername",
          "sslAlpn",
          "format",
          "outputFile",
          "hexDumpFile",
          "appendOutput",
          "verbosity",
          "sendFile",
          "receiveFile",
          "sendDir",
          "receiveDir",
          "gzip",
          "timestamp",
          "sslInfo",
          "scanThreads",
          "receiveLimit",
          "nmap",
          "service",
          "topPorts",
          "scanProfile",
          "targets",
          "targetFile",
          "exclude",
          "reportFile",
          "reportFormat",
          "reverseDns",
          "pingCount",
          "pingInterval",
          "pingTop",
          "pingLoop",
          "pingStopOnUp",
          "pingFailStop",
          "pingTemplate",
          "pingRange",
          "pingIcmp",
          "pingIcmpBin",
          "hash",
          "hashCheck",
          "encode",
          "decode",
          "hexdump",
          "forward",
          "proxy",
          "proxyType",
          "proxyAuth",
          "startTls",
          "unixSocket",
          "pty",
          "dns",
          "dnsServer");

  private ProfileLoader() {}

  public static final class ProfileException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProfileException(String message) {
      super(message);
    }
  }

  public static void apply(Path profileFile, RunConfig.Builder builder) {
    if (profileFile == null) {
      return;
    }
    if (!Files.isRegularFile(profileFile)) {
      throw new ProfileException("Profile file not found: " + profileFile);
    }

    Properties properties = read(profileFile);
    for (String key : properties.stringPropertyNames()) {
      if (!KEYS.contains(key)) {
        throw new ProfileException("Unknown profile field '" + key + "' in " + profileFile);
      }
    }

    if (has(properties, "mode")) {
      builder.mode(enumValue(Mode.class, properties, "mode", profileFile));
    }
    if (has(properties, "protocol")) {
      builder.protocol(enumValue(Protocol.class, properties, "protocol", profileFile));
    }
    if (has(properties, "host")) {
      builder.host(text(properties, "host", profileFile));
    }
    if (has(properties, "ports")) {
      builder.ports(ports(properties, profileFile));
    }
    if (has(properties, "addressFamily")) {
      builder.family(enumValue(AddressFamily.class, properties, "addressFamily", profileFile));
    }
    if (has(properties, "nodns")) {
      builder.resolveDns(!bool(properties, "nodns", profileFile));
    }
    if (has(properties, "handler")) {
      builder.serverKind(handler(text(properties, "handler", profileFile), profileFile));
    }
    if (has(properties, "exec") && has(properties, "shExec")) {
      throw new ProfileException(
          "Profile " + profileFile + " cannot define both 'exec' and 'shExec'");
    }
    if (has(properties, "exec")) {
      builder.execMode(ExecMode.EXEC).execCommand(text(properties, "exec", profileFile));
    }
    if (has(properties, "shExec")) {
      builder.execMode(ExecMode.SH_EXEC).execCommand(text(properties, "shExec", profileFile));
    }
    if (has(properties, "quotesFile")) {
      builder.quotesFile(Path.of(text(properties, "quotesFile", profileFile)));
    }
    if (has(properties, "httpRoot")) {
      builder.httpRoot(Path.of(text(properties, "httpRoot", profileFile)));
    }
    if (has(properties, "keepOpen")) {
      builder.keepListening(bool(properties, "keepOpen", profileFile));
    }
    if (has(properties, "maxConnections")) {
      builder.maxConnections(integer(properties, "maxConnections", profileFile));
    }
    applyAccess(properties, builder, profileFile);
    if (has(properties, "sourceAddress")) {
      builder.sourceAddress(text(properties, "sourceAddress", profileFile));
    }
    if (has(properties, "sourcePort")) {
      builder.sourcePort(integer(properties, "sourcePort", profileFile));
    }
    if (has(properties, "readStdin")) {
      builder.readStdin(bool(properties, "readStdin", profileFile));
    }
    if (has(properties, "readSocket")) {
      builder.readSocket(bool(properties, "readSocket", profileFile));
    }
    if (has(properties, "shutdownOnEof")) {
      builder.shutdownOnEof(bool(properties, "shutdownOnEof", profileFile));
    }
    if (has(properties, "crlf")) {
      builder.crlf(bool(properties, "crlf", profileFile));
    }
    if (has(properties, "stdin")) {
      try {
        builder.stdinMode(StdinMode.parse(text(properties, "stdin", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'stdin' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    if (has(properties, "quitAfterEof")) {
      builder.quitAfterEof(duration(properties, "quitAfterEof", profileFile));
    }
    if (has(properties, "connectTimeout")) {
      builder.connectTimeout(duration(properties, "connectTimeout", profileFile));
    }
    if (has(properties, "idleTimeout")) {
      builder.idleTimeout(duration(properties, "idleTimeout", profileFile));
    }
    if (has(properties, "delay")) {
      builder.delay(duration(properties, "delay", profileFile));
    }
    if (has(properties, "receiveBufferSize")) {
      builder.receiveBufferSize(integer(properties, "receiveBufferSize", profileFile));
    }
    if (has(properties, "sendBufferSize")) {
      builder.sendBufferSize(integer(properties, "sendBufferSize", profileFile));
    }
    if (has(properties, "broadcast")) {
      builder.broadcast(bool(properties, "broadcast", profileFile));
    }
    if (has(properties, "noDelay")) {
      builder.noDelay(bool(properties, "noDelay", profileFile));
    }
    if (has(properties, "keepAlive")) {
      builder.keepAlive(bool(properties, "keepAlive", profileFile));
    }
    if (has(properties, "keepAliveIdle")) {
      builder.keepAliveIdle(duration(properties, "keepAliveIdle", profileFile));
    }
    if (has(properties, "keepAliveInterval")) {
      builder.keepAliveInterval(duration(properties, "keepAliveInterval", profileFile));
    }
    if (has(properties, "keepAliveCount")) {
      builder.keepAliveCount(integer(properties, "keepAliveCount", profileFile));
    }
    if (has(properties, "reuseAddress")) {
      builder.reuseAddress(bool(properties, "reuseAddress", profileFile));
    }
    if (has(properties, "retry") || has(properties, "retryInterval")) {
      Integer attempts =
          has(properties, "retry")
              ? retryAttempts(text(properties, "retry", profileFile), profileFile)
              : null;
      Duration interval =
          has(properties, "retryInterval")
              ? duration(properties, "retryInterval", profileFile)
              : null;
      Integer effectiveAttempts = attempts == null ? Integer.valueOf(1) : attempts;
      builder.retry(effectiveAttempts, interval);
    }
    if (has(properties, "ssl")) {
      builder.ssl(bool(properties, "ssl", profileFile));
    }
    if (has(properties, "sslCert")) {
      builder.sslCert(Path.of(text(properties, "sslCert", profileFile)));
    }
    if (has(properties, "sslKey")) {
      builder.sslKey(Path.of(text(properties, "sslKey", profileFile)));
    }
    if (has(properties, "sslTrustfile")) {
      builder.sslTrustfile(Path.of(text(properties, "sslTrustfile", profileFile)));
    }
    if (has(properties, "sslVerify")) {
      builder.sslVerify(bool(properties, "sslVerify", profileFile));
    }
    if (has(properties, "sslCiphers")) {
      builder.sslCiphers(list(properties, "sslCiphers", profileFile));
    }
    if (has(properties, "sslServername")) {
      builder.sslServername(text(properties, "sslServername", profileFile));
    }
    if (has(properties, "sslAlpn")) {
      builder.sslAlpn(list(properties, "sslAlpn", profileFile));
    }
    if (has(properties, "format")) {
      builder.outputFormat(format(text(properties, "format", profileFile), profileFile));
    }
    if (has(properties, "outputFile")) {
      builder.outputFile(Path.of(text(properties, "outputFile", profileFile)));
    }
    if (has(properties, "hexDumpFile")) {
      builder.hexDumpFile(Path.of(text(properties, "hexDumpFile", profileFile)));
    }
    if (has(properties, "appendOutput")) {
      builder.appendOutput(bool(properties, "appendOutput", profileFile));
    }
    if (has(properties, "verbosity")) {
      builder.verbosity(integer(properties, "verbosity", profileFile));
    }
    if (has(properties, "sendFile")) {
      builder.sendFile(Path.of(text(properties, "sendFile", profileFile)));
    }
    if (has(properties, "receiveFile")) {
      builder.receiveFile(Path.of(text(properties, "receiveFile", profileFile)));
    }
    if (has(properties, "sendDir")) {
      builder.sendDir(Path.of(text(properties, "sendDir", profileFile)));
    }
    if (has(properties, "receiveDir")) {
      builder.receiveDir(Path.of(text(properties, "receiveDir", profileFile)));
    }
    if (has(properties, "gzip")) {
      builder.gzip(bool(properties, "gzip", profileFile));
    }
    if (has(properties, "timestamp")) {
      builder.timestamp(bool(properties, "timestamp", profileFile));
    }
    if (has(properties, "sslInfo")) {
      builder.sslInfo(bool(properties, "sslInfo", profileFile));
    }
    if (has(properties, "scanThreads")) {
      builder.scanThreads(integer(properties, "scanThreads", profileFile));
    }
    if (has(properties, "receiveLimit")) {
      builder.receiveLimit(integer(properties, "receiveLimit", profileFile));
    }
    applyScan(properties, builder, profileFile);
    applyPing(properties, builder, profileFile);
    applyFilter(properties, builder, profileFile);
    applyPivot(properties, builder, profileFile);
    applyTransport(properties, builder, profileFile);
    applyDns(properties, builder, profileFile);
  }

  private static int retryAttempts(String value, Path profileFile) {
    String text = value.trim();
    if (text.equalsIgnoreCase("forever")) {
      return RetryConfig.FOREVER;
    }
    try {
      int parsed = Integer.parseInt(text);
      if (parsed < 1) {
        throw new NumberFormatException("not positive");
      }
      return parsed;
    } catch (NumberFormatException ex) {
      throw new ProfileException(
          "Invalid 'retry' in profile "
              + profileFile
              + ": expected a number >= 1 or forever (got '"
              + value
              + "')");
    }
  }

  private static void applyTransport(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (has(properties, "startTls")) {
      builder.startTls(enumValue(StartTlsProtocol.class, properties, "startTls", profileFile));
    }
    if (has(properties, "unixSocket")) {
      builder.unixSocket(bool(properties, "unixSocket", profileFile));
    }
    if (has(properties, "pty")) {
      builder.pty(bool(properties, "pty", profileFile));
    }
  }

  private static void applyDns(Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (!has(properties, "dns") && !has(properties, "dnsServer")) {
      return;
    }
    List<DnsRecordType> types = List.of();
    if (has(properties, "dns")) {
      try {
        String value = text(properties, "dns", profileFile);
        types = value.trim().equalsIgnoreCase("auto") ? List.of() : DnsRecordType.parseList(value);
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'dns' in profile " + profileFile + ": " + ex.getMessage());
      }
      if (!has(properties, "mode")) {
        builder.mode(Mode.DNS);
      }
    }
    String serverHost = null;
    Integer serverPort = null;
    if (has(properties, "dnsServer")) {
      try {
        DnsOptions.Server server =
            DnsOptions.parseServer(text(properties, "dnsServer", profileFile));
        serverHost = server.host();
        serverPort = server.port();
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'dnsServer' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    List<String> names = new ArrayList<>();
    if (has(properties, "targets")) {
      names.addAll(list(properties, "targets", profileFile));
    }
    if (has(properties, "host")) {
      names.add(text(properties, "host", profileFile));
    }
    builder.dns(new DnsOptions(types, serverHost, serverPort, names));
  }

  private static void applyFilter(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (has(properties, "hash")) {
      try {
        builder.hashAlgorithm(HashAlgorithm.parse(text(properties, "hash", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'hash' in profile " + profileFile + ": " + ex.getMessage());
      }
      if (!has(properties, "mode")) {
        builder.mode(Mode.FILTER);
      }
    }
    if (has(properties, "hashCheck")) {
      builder.hashCheck(text(properties, "hashCheck", profileFile));
    }
    if (has(properties, "encode")) {
      try {
        builder.encodeFormat(CodecFormat.parse(text(properties, "encode", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'encode' in profile " + profileFile + ": " + ex.getMessage());
      }
      if (!has(properties, "mode")) {
        builder.mode(Mode.FILTER);
      }
    }
    if (has(properties, "decode")) {
      try {
        builder.decodeFormat(CodecFormat.parse(text(properties, "decode", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'decode' in profile " + profileFile + ": " + ex.getMessage());
      }
      if (!has(properties, "mode")) {
        builder.mode(Mode.FILTER);
      }
    }
    if (has(properties, "hexdump")) {
      boolean enabled = bool(properties, "hexdump", profileFile);
      builder.hexdump(enabled);
      if (enabled && !has(properties, "mode")) {
        builder.mode(Mode.FILTER);
      }
    }
  }

  private static void applyPing(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (has(properties, "pingCount")) {
      builder.pingCount(integer(properties, "pingCount", profileFile));
    }
    if (has(properties, "pingInterval")) {
      builder.pingInterval(duration(properties, "pingInterval", profileFile));
    }
    if (has(properties, "pingTop")) {
      builder.pingTop(integer(properties, "pingTop", profileFile));
    }
    if (has(properties, "pingLoop")) {
      builder.pingLoop(bool(properties, "pingLoop", profileFile));
    }
    if (has(properties, "pingStopOnUp")) {
      builder.pingStopOnUp(bool(properties, "pingStopOnUp", profileFile));
    }
    if (has(properties, "pingFailStop")) {
      builder.pingFailStop(integer(properties, "pingFailStop", profileFile));
    }
    if (has(properties, "pingIcmp")) {
      builder.pingIcmp(bool(properties, "pingIcmp", profileFile));
    }
    if (has(properties, "pingIcmpBin")) {
      builder.pingIcmpBinary(text(properties, "pingIcmpBin", profileFile));
    }
    boolean hasTemplate = has(properties, "pingTemplate");
    boolean hasRange = has(properties, "pingRange");
    if (hasTemplate != hasRange) {
      throw new ProfileException(
          "Profile " + profileFile + " must define both 'pingTemplate' and 'pingRange'");
    }
    if (hasTemplate) {
      try {
        builder.pingTemplate(
            HostTemplate.parse(
                text(properties, "pingTemplate", profileFile),
                text(properties, "pingRange", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid ping template in profile " + profileFile + ": " + ex.getMessage());
      }
    }
  }

  private static void applyPivot(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (has(properties, "forward")) {
      List<ForwardSpec> specs = new ArrayList<>();
      for (String item : list(properties, "forward", profileFile)) {
        try {
          specs.add(ForwardSpec.parse(item));
        } catch (IllegalArgumentException ex) {
          throw new ProfileException(
              "Invalid 'forward' in profile " + profileFile + ": " + ex.getMessage());
        }
      }
      if (!has(properties, "mode")) {
        builder.mode(Mode.FORWARD);
      }
      builder.forwards(specs);
    }
    if (has(properties, "proxy")) {
      HostPort.Endpoint endpoint;
      try {
        endpoint = HostPort.parse(text(properties, "proxy", profileFile), "proxy");
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'proxy' in profile " + profileFile + ": " + ex.getMessage());
      }
      builder.proxyHost(endpoint.host()).proxyPort(endpoint.port());
    }
    if (has(properties, "proxyType")) {
      String value = text(properties, "proxyType", profileFile);
      builder.proxyType(proxyType(value, profileFile));
    }
    if (has(properties, "proxyAuth")) {
      String[] credentials = proxyAuth(text(properties, "proxyAuth", profileFile), profileFile);
      builder.proxyUsername(credentials[0]).proxyPassword(credentials[1]);
    }
  }

  private static ProxyType proxyType(String value, Path profileFile) {
    try {
      return ProxyType.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid 'proxyType' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  static String[] proxyAuth(String value, Path profileFile) {
    try {
      return ProxyConfig.parseAuth(value);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid 'proxyAuth' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static void applyScan(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    if (has(properties, "nmap")) {
      builder.scanNmap(bool(properties, "nmap", profileFile));
    }
    if (has(properties, "service")) {
      builder.scanService(bool(properties, "service", profileFile));
    }
    if (has(properties, "scanProfile")) {
      try {
        builder.scanProfile(ScanProfile.parse(text(properties, "scanProfile", profileFile)));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'scanProfile' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    if (has(properties, "reverseDns")) {
      builder.scanReverseDns(bool(properties, "reverseDns", profileFile));
    }
    if (has(properties, "topPorts")) {
      int count = integer(properties, "topPorts", profileFile);
      try {
        builder.ports(PortServices.top(count).stream().map(PortRange::of).toList());
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'topPorts' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    List<String> targets = new ArrayList<>();
    if (has(properties, "targets")) {
      targets.addAll(list(properties, "targets", profileFile));
    }
    if (has(properties, "targetFile")) {
      Path file = Path.of(text(properties, "targetFile", profileFile));
      try {
        targets.addAll(ListFiles.readLines(file));
      } catch (IOException ex) {
        throw new ProfileException(
            "Cannot read 'targetFile' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    if (!targets.isEmpty()) {
      builder.scanTargets(targets);
      if (!has(properties, "host")) {
        builder.host(targets.get(0));
      }
    }
    if (has(properties, "exclude")) {
      builder.scanExclude(list(properties, "exclude", profileFile));
    }
    if (has(properties, "reportFile")) {
      builder.scanReportFile(Path.of(text(properties, "reportFile", profileFile)));
    }
    if (has(properties, "reportFormat")) {
      String value = text(properties, "reportFormat", profileFile);
      try {
        builder.scanReportFormat(ReportFormat.parse(value));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid 'reportFormat' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
  }

  private static void applyAccess(
      Properties properties, RunConfig.Builder builder, Path profileFile) {
    List<String> allow = mergeAccess(properties, "allow", "allowFile", profileFile);
    List<String> deny = mergeAccess(properties, "deny", "denyFile", profileFile);
    if (!allow.isEmpty() || !deny.isEmpty()) {
      try {
        builder.accessPolicy(new AccessPolicy(allow, deny));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException(
            "Invalid access policy in profile " + profileFile + ": " + ex.getMessage());
      }
    }
  }

  private static List<String> mergeAccess(
      Properties properties, String inlineKey, String fileKey, Path profileFile) {
    List<String> result = new ArrayList<>();
    if (has(properties, inlineKey)) {
      result.addAll(list(properties, inlineKey, profileFile));
    }
    if (has(properties, fileKey)) {
      Path file = Path.of(text(properties, fileKey, profileFile));
      try {
        result.addAll(ListFiles.readLines(file));
      } catch (IOException ex) {
        throw new ProfileException(
            "Cannot read '" + fileKey + "' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    return result;
  }

  private static Properties read(Path profileFile) {
    Properties properties = new Properties();
    try (Reader reader = Files.newBufferedReader(profileFile, StandardCharsets.UTF_8)) {
      properties.load(reader);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException("Invalid profile " + profileFile + ": " + ex.getMessage());
    } catch (IOException ex) {
      throw new ProfileException("Cannot read profile " + profileFile + ": " + ex.getMessage());
    }
    return properties;
  }

  private static boolean has(Properties properties, String key) {
    return properties.containsKey(key);
  }

  private static String text(Properties properties, String key, Path profileFile) {
    String value = properties.getProperty(key);
    if (value == null || value.isBlank()) {
      throw new ProfileException(
          "Field '" + key + "' in profile " + profileFile + " must not be blank");
    }
    return value.trim();
  }

  private static boolean bool(Properties properties, String key, Path profileFile) {
    String value = text(properties, key, profileFile).toLowerCase(Locale.ROOT);
    return switch (value) {
      case "true" -> true;
      case "false" -> false;
      default ->
          throw new ProfileException(
              "Invalid boolean for '"
                  + key
                  + "' in profile "
                  + profileFile
                  + ": '"
                  + value
                  + "' (expected true or false)");
    };
  }

  private static int integer(Properties properties, String key, Path profileFile) {
    String value = text(properties, key, profileFile);
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException ex) {
      throw new ProfileException(
          "Invalid integer for '" + key + "' in profile " + profileFile + ": '" + value + "'");
    }
  }

  private static Duration duration(Properties properties, String key, Path profileFile) {
    try {
      return DurationParser.parse(text(properties, key, profileFile), key);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid '" + key + "' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static List<String> list(Properties properties, String key, Path profileFile) {
    String value = text(properties, key, profileFile);
    List<String> result = new ArrayList<>();
    for (String item : value.split(",", -1)) {
      String trimmed = item.trim();
      if (trimmed.isEmpty()) {
        throw new ProfileException(
            "Field '" + key + "' in profile " + profileFile + " contains an empty entry");
      }
      result.add(trimmed);
    }
    return result;
  }

  private static List<PortRange> ports(Properties properties, Path profileFile) {
    try {
      return PortRanges.parseAll(list(properties, "ports", profileFile));
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid 'ports' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static <E extends Enum<E>> E enumValue(
      Class<E> type, Properties properties, String key, Path profileFile) {
    String value = text(properties, key, profileFile);
    try {
      return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid '" + key + "' in profile " + profileFile + ": '" + value + "'");
    }
  }

  private static ServerKind handler(String value, Path profileFile) {
    try {
      return ServerKind.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid 'handler' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static OutputFormat format(String value, Path profileFile) {
    try {
      return OutputFormat.parse(value);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException(
          "Invalid 'format' in profile " + profileFile + ": " + ex.getMessage());
    }
  }
}
