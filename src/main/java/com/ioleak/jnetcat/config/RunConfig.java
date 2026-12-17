package com.ioleak.jnetcat.config;

import java.nio.file.Path;

import com.ioleak.jnetcat.format.OutputFormat;

/**
 * Immutable, validated configuration of one JNetcat run.
 * Built from built-in defaults, then an optional profile file, then the command line.
 */
public record RunConfig(
        Mode mode,
        Protocol protocol,
        String host,
        int port,
        ServerKind serverKind,
        OutputFormat output,
        int soTimeoutMs,
        boolean keepListening,
        boolean interactive,
        Path quotesFile) {

  public static final String DEFAULT_CLIENT_HOST = "127.0.0.1";
  public static final String DEFAULT_SERVER_HOST = "0.0.0.0";
  public static final int DEFAULT_SO_TIMEOUT_MS = 0;
  public static final Path DEFAULT_QUOTES_FILE = Path.of("conf", "quotes.txt");

  public RunConfig {
    if (mode == null) {
      throw new IllegalArgumentException("mode is required (client or server)");
    }
    if (protocol == null) {
      throw new IllegalArgumentException("protocol is required (tcp or udp)");
    }
    if (serverKind == null) {
      throw new IllegalArgumentException("server kind is required (basic, echo, quote or exec)");
    }
    if (output == null) {
      throw new IllegalArgumentException("output format is required (raw, hex or silent)");
    }
    if (host == null || host.isBlank()) {
      throw new IllegalArgumentException("host is required");
    }
    if (port < 0 || port > 65535) {
      throw new IllegalArgumentException("port must be between 0 and 65535 (got " + port + ")");
    }
    if (mode == Mode.CLIENT && port == 0) {
      throw new IllegalArgumentException("port is required in client mode (1-65535)");
    }
    if (soTimeoutMs < 0) {
      throw new IllegalArgumentException("timeout must be >= 0 (got " + soTimeoutMs + ")");
    }
    if (mode == Mode.SERVER && protocol == Protocol.TCP && serverKind == ServerKind.QUOTE) {
      throw new IllegalArgumentException("the quote server is only available over UDP");
    }
    host = host.trim();
  }

  public boolean isServer() {
    return mode == Mode.SERVER;
  }

  public Path effectiveQuotesFile() {
    return quotesFile != null ? quotesFile : DEFAULT_QUOTES_FILE;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {

    private Mode mode = Mode.CLIENT;
    private Protocol protocol = Protocol.TCP;
    private String host;
    private Integer port;
    private ServerKind serverKind = ServerKind.BASIC;
    private OutputFormat output = OutputFormat.RAW;
    private int soTimeoutMs = DEFAULT_SO_TIMEOUT_MS;
    private boolean keepListening;
    private boolean interactive;
    private Path quotesFile;

    private Builder() {
    }

    public Builder mode(Mode mode) {
      this.mode = mode;
      return this;
    }

    public Builder protocol(Protocol protocol) {
      this.protocol = protocol;
      return this;
    }

    public Builder host(String host) {
      this.host = host;
      return this;
    }

    public Builder port(Integer port) {
      this.port = port;
      return this;
    }

    public Builder serverKind(ServerKind serverKind) {
      this.serverKind = serverKind;
      return this;
    }

    public Builder output(OutputFormat output) {
      this.output = output;
      return this;
    }

    public Builder soTimeoutMs(int soTimeoutMs) {
      this.soTimeoutMs = soTimeoutMs;
      return this;
    }

    public Builder keepListening(boolean keepListening) {
      this.keepListening = keepListening;
      return this;
    }

    public Builder interactive(boolean interactive) {
      this.interactive = interactive;
      return this;
    }

    public Builder quotesFile(Path quotesFile) {
      this.quotesFile = quotesFile;
      return this;
    }

    public RunConfig build() {
      if (port == null) {
        throw new IllegalArgumentException("port is required");
      }

      String defaultHost = mode == Mode.SERVER ? DEFAULT_SERVER_HOST : DEFAULT_CLIENT_HOST;
      String effectiveHost = host != null && !host.isBlank() ? host : defaultHost;

      return new RunConfig(mode, protocol, effectiveHost, port, serverKind, output,
                           soTimeoutMs, keepListening, interactive, quotesFile);
    }
  }
}
