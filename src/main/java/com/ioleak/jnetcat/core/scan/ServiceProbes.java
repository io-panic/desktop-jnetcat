package com.ioleak.jnetcat.core.scan;

import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.PortServices;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/**
 * Lightweight, read-only service detection for {@code --jn-service}: a passive banner read, an
 * HTTP/1.0 {@code GET /} on web ports and a TLS handshake on TLS ports. No mutating probe is ever
 * sent, every read is capped and bounded by the profile read timeout.
 */
public final class ServiceProbes {

  private static final int MAX_BANNER_BYTES = 512;
  private static final int MAX_HTTP_BYTES = 2048;
  private static final int MAX_BANNER_CHARS = 120;
  private static final String HEADER_END = "\r\n\r\n";

  private static final Set<Integer> TLS_PORTS = Set.of(443, 465, 636, 989, 990, 993, 995, 8443);
  private static final Set<String> TLS_NAMES =
      Set.of(
          "https",
          "https-alt",
          "imaps",
          "pop3s",
          "smtps",
          "ldaps",
          "ftps",
          "ftps-data",
          "docker-tls",
          "wsmans");
  private static final Set<Integer> WEB_PORTS =
      Set.of(
          80, 81, 3000, 5000, 7001, 8000, 8008, 8080, 8081, 8088, 8888, 9000, 9090, 10000, 15672);
  private static final Set<String> WEB_NAMES =
      Set.of("http", "http-proxy", "http-alt", "amqp-mgmt");

  private record HttpResult(String product, String version, String banner) {}

  private ServiceProbes() {}

  /**
   * Probes an already connected socket. Returns {@code null} when nothing is known about the
   * service (no banner, no port-table name).
   */
  public static ServiceInfo detect(Socket socket, String host, int port, int readTimeoutMs) {
    if (readTimeoutMs > 0) {
      try {
        socket.setSoTimeout(readTimeoutMs);
      } catch (IOException ex) {
        return null;
      }
    }

    String named = PortServices.name(port);
    if (TLS_PORTS.contains(port) || (named != null && TLS_NAMES.contains(named))) {
      return detectTls(socket, host, port, named);
    }
    if (WEB_PORTS.contains(port) || (named != null && WEB_NAMES.contains(named))) {
      return detectHttp(socket, host, named);
    }

    ServiceInfo banner = detectBanner(socket, named);
    if (banner == null) {
      // Unknown port that sent nothing: a single HTTP/1.0 GET is the only probe sent
      HttpResult http = probeHttp(socket, host);
      if (http != null) {
        return new ServiceInfo("http", http.product(), http.version(), http.banner(), null);
      }
    }
    return banner;
  }

  static ServiceInfo detectTls(Socket socket, String host, int port, String named) {
    try {
      SSLContext context = TlsContexts.insecureContext();
      SSLSocket ssl = (SSLSocket) context.getSocketFactory().createSocket(socket, host, port, true);
      ssl.setSSLParameters(TlsContexts.inspectionParameters(host));
      ssl.startHandshake();
      String tls = describe(ssl);

      boolean webTls =
          port == 443 || port == 8443 || "https".equals(named) || "https-alt".equals(named);
      HttpResult http = webTls ? probeHttp(ssl, host) : null;
      if (http != null) {
        return new ServiceInfo("ssl/http", http.product(), http.version(), http.banner(), tls);
      }
      return new ServiceInfo("ssl/" + (named == null ? "unknown" : named), null, null, null, tls);
    } catch (IOException ex) {
      return named == null ? null : new ServiceInfo(named, null, null, null, null);
    }
  }

  static ServiceInfo detectHttp(Socket socket, String host, String named) {
    HttpResult http = probeHttp(socket, host);
    if (http != null) {
      return new ServiceInfo("http", http.product(), http.version(), http.banner(), null);
    }
    return named == null ? null : new ServiceInfo(named, null, null, null, null);
  }

  static ServiceInfo detectBanner(Socket socket, String named) {
    byte[] data;
    try {
      data = readPassive(socket);
    } catch (IOException ex) {
      return named == null ? null : new ServiceInfo(named, null, null, null, null);
    }
    if (data.length == 0) {
      return named == null ? null : new ServiceInfo(named, null, null, null, null);
    }

    String banner = sanitize(firstLine(data));
    if (banner.isEmpty()) {
      banner = null;
    }

    String name = null;
    String product = null;
    String version = null;

    if (banner != null) {
      if (banner.startsWith("SSH-")) {
        name = "ssh";
        int openSsh = banner.indexOf("OpenSSH_");
        if (openSsh >= 0) {
          product = "OpenSSH";
          version = tokenVersion(banner.substring(openSsh + "OpenSSH_".length()));
        }
      } else if (banner.startsWith("HTTP/")) {
        HttpResult http = parseHttp(data);
        name = "http";
        if (http != null) {
          product = http.product();
          version = http.version();
        }
      } else if (banner.startsWith("220 ")) {
        String lower = banner.toLowerCase(Locale.ROOT);
        if (lower.contains("ftp")) {
          name = "ftp";
        } else if (lower.contains("smtp")) {
          name = "smtp";
        } else {
          name = named != null ? named : "ftp";
        }
      } else if (banner.startsWith("+OK")) {
        name = "pop3";
      } else if (banner.startsWith("* OK")) {
        name = "imap";
      } else if (banner.startsWith("RFB ")) {
        name = "vnc";
      } else {
        String mysql = mysqlVersion(data);
        if (mysql != null) {
          name = "mysql";
          product = "MySQL";
          version = mysql;
          banner = null;
        } else {
          name = named != null ? named : "unknown";
        }
      }
    }

    if (name == null) {
      name = named;
    }
    if (name == null && banner == null) {
      return null;
    }
    return new ServiceInfo(name, product, version, banner, null);
  }

  private static HttpResult probeHttp(Socket socket, String host) {
    try {
      OutputStream output = socket.getOutputStream();
      String request =
          "GET / HTTP/1.0\r\nHost: "
              + headerHost(host)
              + "\r\nUser-Agent: jnetcat\r\nConnection: close\r\n\r\n";
      output.write(request.getBytes(StandardCharsets.US_ASCII));
      output.flush();
      return parseHttp(readHttp(socket));
    } catch (IOException ex) {
      return null;
    }
  }

  private static HttpResult parseHttp(byte[] response) {
    if (response.length == 0) {
      return null;
    }
    String text = new String(response, StandardCharsets.ISO_8859_1);
    int headerEnd = text.indexOf(HEADER_END);
    String head = headerEnd >= 0 ? text.substring(0, headerEnd) : text;
    String[] lines = head.split("\r?\n");
    if (lines.length == 0) {
      return null;
    }
    String statusLine = lines[0].trim();
    if (!statusLine.startsWith("HTTP/")) {
      return null;
    }

    String server = null;
    for (int index = 1; index < lines.length; index++) {
      int colon = lines[index].indexOf(':');
      if (colon <= 0) {
        continue;
      }
      if (lines[index].substring(0, colon).trim().equalsIgnoreCase("Server")) {
        server = lines[index].substring(colon + 1).trim();
        break;
      }
    }

    String product = null;
    String version = null;
    if (server != null && !server.isBlank()) {
      String token = server.split("\\s+")[0];
      int slash = token.indexOf('/');
      if (slash > 0) {
        product = token.substring(0, slash);
        String candidate = token.substring(slash + 1).trim();
        version = candidate.isEmpty() ? null : candidate;
      } else {
        product = token;
      }
    }
    return new HttpResult(product, version, sanitize(statusLine));
  }

  private static byte[] readPassive(Socket socket) throws IOException {
    byte[] buffer = new byte[MAX_BANNER_BYTES];
    try {
      int read = socket.getInputStream().read(buffer);
      if (read <= 0) {
        return new byte[0];
      }
      return Arrays.copyOf(buffer, read);
    } catch (SocketTimeoutException ex) {
      return new byte[0];
    }
  }

  private static byte[] readHttp(Socket socket) throws IOException {
    InputStream input = socket.getInputStream();
    ByteArrayOutputStream collected = new ByteArrayOutputStream();
    byte[] buffer = new byte[1024];
    while (collected.size() < MAX_HTTP_BYTES) {
      int read;
      try {
        read = input.read(buffer, 0, Math.min(buffer.length, MAX_HTTP_BYTES - collected.size()));
      } catch (SocketTimeoutException ex) {
        break;
      }
      if (read < 0) {
        break;
      }
      collected.write(buffer, 0, read);
      if (new String(collected.toByteArray(), StandardCharsets.ISO_8859_1).contains(HEADER_END)) {
        break;
      }
    }
    return collected.toByteArray();
  }

  private static String firstLine(byte[] data) {
    int end = 0;
    while (end < data.length && data[end] != '\r' && data[end] != '\n') {
      end++;
    }
    return new String(data, 0, end, StandardCharsets.ISO_8859_1);
  }

  private static String sanitize(String text) {
    StringBuilder result = new StringBuilder();
    for (int index = 0; index < text.length() && result.length() < MAX_BANNER_CHARS; index++) {
      char character = text.charAt(index);
      result.append(character < 0x20 || character > 0x7E ? '.' : character);
    }
    return result.toString().trim();
  }

  private static String tokenVersion(String text) {
    String trimmed = text.trim();
    int space = trimmed.indexOf(' ');
    String token = (space > 0 ? trimmed.substring(0, space) : trimmed).trim();
    return token.isEmpty() ? null : token;
  }

  /** MySQL greeting: 3-byte payload length, sequence, protocol 10, then the version string. */
  private static String mysqlVersion(byte[] data) {
    if (data.length < 8 || (data[4] & 0xFF) != 0x0A) {
      return null;
    }
    int end = 5;
    while (end < data.length && data[end] != 0 && end - 5 < 64) {
      end++;
    }
    if (end - 5 < 3 || end >= data.length) {
      return null;
    }
    for (int index = 5; index < end; index++) {
      int value = data[index] & 0xFF;
      if (value < 0x20 || value > 0x7E) {
        return null;
      }
    }
    String version = new String(data, 5, end - 5, StandardCharsets.US_ASCII);
    if (!version.matches("\\d+\\.\\d+.*")) {
      return null;
    }
    return version;
  }

  private static String describe(SSLSocket socket) {
    SSLSession session = socket.getSession();
    StringBuilder text =
        new StringBuilder()
            .append(session.getProtocol())
            .append(", ")
            .append(session.getCipherSuite());
    String alpn = socket.getApplicationProtocol();
    if (alpn != null && !alpn.isEmpty()) {
      text.append(", alpn ").append(alpn);
    }
    try {
      Certificate[] chain = session.getPeerCertificates();
      if (chain.length > 0 && chain[0] instanceof X509Certificate certificate) {
        text.append(", subject ").append(certificate.getSubjectX500Principal().getName());
      }
    } catch (SSLPeerUnverifiedException ignored) {
      // Inspection context: the session is usable even when the peer is not verified
    }
    return text.toString();
  }

  private static String headerHost(String host) {
    String value = host == null ? "" : host.trim();
    if (value.contains(":") && !value.startsWith("[")) {
      return "[" + value + "]";
    }
    return value;
  }
}
