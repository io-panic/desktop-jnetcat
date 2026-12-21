package com.ioleak.jnetcat.ui.model;

import java.util.List;

/** The user-facing tasks offered by the UI. Each one maps to a fixed set of CLI flags. */
public enum Workflow {
  CLIENT(
      "Connect (client)",
      "Connect to a remote host: TCP/UDP, TLS, proxy, file send, exec command.",
      List.of()),
  LISTEN(
      "Listen (server)",
      "Listen on a port: classic netcat, echo, quotes, shell handler or HTTP server.",
      List.of("-l")),
  HTTP_SERVER(
      "Static HTTP server",
      "Serve a directory over HTTP(S) (equivalent of --jn-http).",
      List.of("--jn-http")),
  SCAN(
      "Port scan",
      "Zero-I/O scan (-z) or nmap-style scan (--jn-nmap) with service detection.",
      List.of("-z")),
  PING(
      "TCP / ICMP ping",
      "TCP connect benchmark (--jn-ping) or ICMP echo through the OS ping binary.",
      List.of("--jn-ping")),
  DNS(
      "DNS query",
      "Query the system resolver or a specific DNS server (--jn-dns).",
      List.of("--jn-dns")),
  HTTP_REQUEST(
      "HTTP request (curl)",
      "One-shot HTTP request, curl-like subset (--jn-curl).",
      List.of("--jn-curl")),
  FORWARD("Port forward", "Relay a local port to a target (TCP, or UDP with -u).", List.of()),
  PROXY("Proxy server", "SOCKS5 + HTTP CONNECT proxy server (--jn-proxy-server).", List.of()),
  HASH("Hash", "Compute or verify the digest of files or stdin (--jn-hash).", List.of()),
  ENCODE("Encode", "Encode a file or stdin as base64, base64url or hex (--jn-encode).", List.of()),
  DECODE(
      "Decode", "Decode a file or stdin from base64, base64url or hex (--jn-decode).", List.of()),
  HEXDUMP(
      "Hexdump", "Dump a file or stdin as hexadecimal (--jn-hexdump).", List.of("--jn-hexdump"));

  private final String label;
  private final String description;
  private final List<String> baseFlags;

  Workflow(String label, String description, List<String> baseFlags) {
    this.label = label;
    this.description = description;
    this.baseFlags = List.copyOf(baseFlags);
  }

  public String label() {
    return label;
  }

  public String description() {
    return description;
  }

  /** Flags always present on the generated command line for this workflow. */
  public List<String> baseFlags() {
    return baseFlags;
  }

  @Override
  public String toString() {
    return label;
  }
}
