package com.ioleak.jnetcat.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.util.DurationParser;
import com.ioleak.jnetcat.util.ListFiles;
import com.ioleak.jnetcat.util.PortRanges;

/**
 * Loads an optional, flat JSON profile. Every field is optional; missing fields keep
 * their default value, and the command line still has the last word.
 */
public final class ProfileLoader {

  private static final ObjectMapper MAPPER = JsonMapper.builder()
          .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
          .build();

  private ProfileLoader() {
  }

  public static final class ProfileException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProfileException(String message) {
      super(message);
    }
  }

  public record Profile(
          Mode mode, Protocol protocol, String host, List<String> ports,
          AddressFamily addressFamily, Boolean nodns, String handler, String exec, String shExec,
          String quotesFile, Boolean keepOpen, Integer maxConnections,
          List<String> allow, List<String> deny, String allowFile, String denyFile,
          String sourceAddress, Integer sourcePort,
          Boolean readStdin, Boolean readSocket, Boolean shutdownOnEof, Boolean crlf,
          String quitAfterEof, String connectTimeout, String idleTimeout, String delay,
          Integer receiveBufferSize, Integer sendBufferSize, Boolean broadcast,
          Boolean ssl, String sslCert, String sslKey, String sslTrustfile, Boolean sslVerify,
          List<String> sslCiphers, String sslServername, List<String> sslAlpn,
          String format, String outputFile, String hexDumpFile, Boolean appendOutput,
          Integer verbosity) {
  }

  public static void apply(Path profileFile, RunConfig.Builder builder) {
    if (profileFile == null) {
      return;
    }
    if (!Files.isRegularFile(profileFile)) {
      throw new ProfileException("Profile file not found: " + profileFile);
    }

    Profile profile = read(profileFile);

    if (profile.mode() != null) { builder.mode(profile.mode()); }
    if (profile.protocol() != null) { builder.protocol(profile.protocol()); }
    if (profile.host() != null) { builder.host(profile.host()); }
    if (profile.ports() != null) { builder.ports(ports(profile.ports(), profileFile)); }
    if (profile.addressFamily() != null) { builder.family(profile.addressFamily()); }
    if (profile.nodns() != null) { builder.resolveDns(!profile.nodns()); }
    if (profile.handler() != null) { builder.serverKind(handler(profile.handler(), profileFile)); }
    applyExec(profile, builder, profileFile);
    if (profile.quotesFile() != null) { builder.quotesFile(Path.of(profile.quotesFile())); }
    if (profile.keepOpen() != null) { builder.keepListening(profile.keepOpen()); }
    if (profile.maxConnections() != null) { builder.maxConnections(profile.maxConnections()); }
    applyAccess(profile, builder, profileFile);
    if (profile.sourceAddress() != null) { builder.sourceAddress(profile.sourceAddress()); }
    if (profile.sourcePort() != null) { builder.sourcePort(profile.sourcePort()); }
    if (profile.readStdin() != null) { builder.readStdin(profile.readStdin()); }
    if (profile.readSocket() != null) { builder.readSocket(profile.readSocket()); }
    if (profile.shutdownOnEof() != null) { builder.shutdownOnEof(profile.shutdownOnEof()); }
    if (profile.crlf() != null) { builder.crlf(profile.crlf()); }
    if (profile.quitAfterEof() != null) {
      builder.quitAfterEof(duration(profile.quitAfterEof(), "quitAfterEof", profileFile));
    }
    if (profile.connectTimeout() != null) {
      builder.connectTimeout(duration(profile.connectTimeout(), "connectTimeout", profileFile));
    }
    if (profile.idleTimeout() != null) {
      builder.idleTimeout(duration(profile.idleTimeout(), "idleTimeout", profileFile));
    }
    if (profile.delay() != null) { builder.delay(duration(profile.delay(), "delay", profileFile)); }
    if (profile.receiveBufferSize() != null) { builder.receiveBufferSize(profile.receiveBufferSize()); }
    if (profile.sendBufferSize() != null) { builder.sendBufferSize(profile.sendBufferSize()); }
    if (profile.broadcast() != null) { builder.broadcast(profile.broadcast()); }
    if (profile.ssl() != null) { builder.ssl(profile.ssl()); }
    if (profile.sslCert() != null) { builder.sslCert(Path.of(profile.sslCert())); }
    if (profile.sslKey() != null) { builder.sslKey(Path.of(profile.sslKey())); }
    if (profile.sslTrustfile() != null) { builder.sslTrustfile(Path.of(profile.sslTrustfile())); }
    if (profile.sslVerify() != null) { builder.sslVerify(profile.sslVerify()); }
    if (profile.sslCiphers() != null) { builder.sslCiphers(profile.sslCiphers()); }
    if (profile.sslServername() != null) { builder.sslServername(profile.sslServername()); }
    if (profile.sslAlpn() != null) { builder.sslAlpn(profile.sslAlpn()); }
    if (profile.format() != null) { builder.outputFormat(format(profile.format(), profileFile)); }
    if (profile.outputFile() != null) { builder.outputFile(Path.of(profile.outputFile())); }
    if (profile.hexDumpFile() != null) { builder.hexDumpFile(Path.of(profile.hexDumpFile())); }
    if (profile.appendOutput() != null) { builder.appendOutput(profile.appendOutput()); }
    if (profile.verbosity() != null) { builder.verbosity(profile.verbosity()); }
  }

  private static void applyAccess(Profile profile, RunConfig.Builder builder, Path profileFile) {
    List<String> allow = mergeAccess(profile.allow(), profile.allowFile(), "allowFile", profileFile);
    List<String> deny = mergeAccess(profile.deny(), profile.denyFile(), "denyFile", profileFile);
    if (!allow.isEmpty() || !deny.isEmpty()) {
      try {
        builder.accessPolicy(new AccessPolicy(allow, deny));
      } catch (IllegalArgumentException ex) {
        throw new ProfileException("Invalid access policy in profile " + profileFile + ": " + ex.getMessage());
      }
    }
  }

  private static List<String> mergeAccess(List<String> inline, String file, String field, Path profileFile) {
    List<String> result = new ArrayList<>();
    if (inline != null) {
      result.addAll(inline);
    }
    if (file != null) {
      try {
        result.addAll(ListFiles.readLines(Path.of(file)));
      } catch (IOException ex) {
        throw new ProfileException("Cannot read '" + field + "' in profile " + profileFile + ": " + ex.getMessage());
      }
    }
    return result;
  }

  private static void applyExec(Profile profile, RunConfig.Builder builder, Path profileFile) {
    if (profile.exec() != null && profile.shExec() != null) {
      throw new ProfileException("Profile " + profileFile + " cannot define both 'exec' and 'shExec'");
    }
    if (profile.exec() != null) {
      builder.execMode(ExecMode.EXEC).execCommand(profile.exec());
    } else if (profile.shExec() != null) {
      builder.execMode(ExecMode.SH_EXEC).execCommand(profile.shExec());
    }
  }

  private static List<PortRange> ports(List<String> tokens, Path profileFile) {
    try {
      return PortRanges.parseAll(tokens);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException("Invalid 'ports' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static Duration duration(String value, String field, Path profileFile) {
    try {
      return DurationParser.parse(value, field);
    } catch (IllegalArgumentException ex) {
      throw new ProfileException("Invalid '" + field + "' in profile " + profileFile + ": " + ex.getMessage());
    }
  }

  private static ServerKind handler(String value, Path profileFile) {
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "basic" -> ServerKind.BASIC;
      case "echo" -> ServerKind.ECHO;
      case "quote" -> ServerKind.QUOTE;
      case "shell", "exec" -> ServerKind.SHELL;
      default -> throw new ProfileException("Invalid 'handler' in profile " + profileFile
              + ": '" + value + "' (expected basic, echo, quote or shell)");
    };
  }

  private static OutputFormat format(String value, Path profileFile) {
    try {
      return OutputFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new ProfileException("Invalid 'format' in profile " + profileFile
              + ": '" + value + "' (expected raw, hex or silent)");
    }
  }

  private static Profile read(Path profileFile) {
    String content;
    try {
      content = Files.readString(profileFile, StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new ProfileException("Cannot read profile " + profileFile + ": " + ex.getMessage());
    }

    try {
      return MAPPER.readValue(content, Profile.class);
    } catch (UnrecognizedPropertyException ex) {
      throw new ProfileException("Unknown profile field '" + ex.getPropertyName() + "' in " + profileFile);
    } catch (IOException ex) {
      throw new ProfileException("Invalid profile " + profileFile + ": " + ex.getMessage());
    }
  }
}
