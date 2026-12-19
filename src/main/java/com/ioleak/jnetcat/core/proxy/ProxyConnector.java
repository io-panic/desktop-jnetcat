package com.ioleak.jnetcat.core.proxy;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.util.AddressResolver;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * Outbound proxy handshake used by client and scan modes: opens the tunnel to the target through an
 * HTTP {@code CONNECT} or SOCKS5 proxy. On return the socket is tunnelled to the target; {@link
 * SocketTimeoutException} is propagated unchanged so scan results stay typed.
 */
public final class ProxyConnector {

  private ProxyConnector() {}

  public static InetAddress resolveProxy(
      ProxyConfig proxy, AddressFamily family, boolean resolveDns) throws IOException {
    try {
      return AddressResolver.resolveDestination(proxy.host(), family, resolveDns);
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve proxy host " + proxy.host() + " (" + ex.getMessage() + ")", ex);
    }
  }

  /**
   * Connects the socket to the proxy and performs the CONNECT handshake for {@code
   * target:targetPort}. The socket timeout is left at {@code timeoutMs} during the handshake;
   * callers restore their idle timeout afterwards.
   */
  public static void connect(
      Socket socket,
      ProxyConfig proxy,
      InetAddress proxyAddress,
      InetAddress target,
      int targetPort,
      int timeoutMs)
      throws IOException {
    InetSocketAddress proxyEndpoint = new InetSocketAddress(proxyAddress, proxy.port());
    if (timeoutMs > 0) {
      socket.connect(proxyEndpoint, timeoutMs);
      socket.setSoTimeout(timeoutMs);
    } else {
      socket.connect(proxyEndpoint);
    }

    if (proxy.type() == ProxyType.SOCKS5) {
      socks5(socket, proxy, target, targetPort);
    } else {
      httpConnect(socket, proxy, target, targetPort);
    }
  }

  private static void socks5(Socket socket, ProxyConfig proxy, InetAddress target, int targetPort)
      throws IOException {
    InputStream input = socket.getInputStream();
    OutputStream output = socket.getOutputStream();
    boolean auth = proxy.hasAuth();

    output.write(auth ? new byte[] {5, 2, 0, 2} : new byte[] {5, 1, 0});
    output.flush();
    byte[] greeting = ProxyIo.readFully(input, 2);
    if ((greeting[0] & 0xFF) != 5) {
      throw new IOException("Proxy is not a SOCKS5 server");
    }
    int method = greeting[1] & 0xFF;
    if (method == 0xFF) {
      throw new IOException("SOCKS5 proxy rejected all authentication methods");
    }
    if (method == 2) {
      byte[] username =
          proxy.username() == null
              ? new byte[0]
              : proxy.username().getBytes(StandardCharsets.UTF_8);
      byte[] password =
          proxy.password() == null
              ? new byte[0]
              : proxy.password().getBytes(StandardCharsets.UTF_8);
      if (username.length > 255 || password.length > 255) {
        throw new IOException("SOCKS5 credentials are too long");
      }
      ByteArrayOutputStream packet = new ByteArrayOutputStream();
      packet.write(1);
      packet.write(username.length);
      packet.write(username);
      packet.write(password.length);
      packet.write(password);
      output.write(packet.toByteArray());
      output.flush();
      byte[] authReply = ProxyIo.readFully(input, 2);
      if (authReply[1] != 0) {
        throw new IOException("SOCKS5 proxy authentication failed");
      }
    } else if (method != 0) {
      throw new IOException("SOCKS5 proxy selected unsupported authentication method " + method);
    }

    byte[] address = target.getAddress();
    ByteArrayOutputStream request = new ByteArrayOutputStream();
    request.write(5);
    request.write(1);
    request.write(0);
    if (address.length == 4) {
      request.write(1);
    } else {
      request.write(4);
    }
    request.write(address);
    request.write((targetPort >> 8) & 0xFF);
    request.write(targetPort & 0xFF);
    output.write(request.toByteArray());
    output.flush();

    byte[] reply = ProxyIo.readFully(input, 4);
    if ((reply[0] & 0xFF) != 5) {
      throw new IOException("Invalid SOCKS5 reply from proxy");
    }
    String error = socks5Error(reply[1] & 0xFF);
    if (error != null) {
      throw new IOException("Proxy CONNECT failed: " + error);
    }
    int addressType = reply[3] & 0xFF;
    int skip;
    switch (addressType) {
      case 1 -> skip = 4;
      case 4 -> skip = 16;
      case 3 -> skip = ProxyIo.readByte(input);
      default -> throw new IOException("Invalid SOCKS5 address type " + addressType);
    }
    ProxyIo.readFully(input, skip + 2);
  }

  private static void httpConnect(
      Socket socket, ProxyConfig proxy, InetAddress target, int targetPort) throws IOException {
    String authority = ProxyIo.hostForUrl(target.getHostAddress()) + ":" + targetPort;
    StringBuilder request = new StringBuilder();
    request.append("CONNECT ").append(authority).append(" HTTP/1.1\r\n");
    request.append("Host: ").append(authority).append("\r\n");
    request.append("User-Agent: jnetcat\r\n");
    if (proxy.hasAuth()) {
      request
          .append("Proxy-Authorization: Basic ")
          .append(ProxyIo.basicAuth(proxy.username(), proxy.password()))
          .append("\r\n");
    }
    request.append("\r\n");
    ProxyIo.writeAscii(socket.getOutputStream(), request.toString());

    InputStream input = socket.getInputStream();
    String statusLine = ProxyIo.readLine(input, 8192);
    if (statusLine == null || !statusLine.startsWith("HTTP/")) {
      throw new IOException("Proxy CONNECT failed: unexpected response from HTTP proxy");
    }
    int code = statusCode(statusLine);
    int consumed = statusLine.length();
    String line;
    while ((line = ProxyIo.readLine(input, 8192)) != null) {
      consumed += line.length();
      if (consumed > 16384) {
        throw new IOException("Proxy CONNECT failed: response headers too large");
      }
      if (line.isEmpty()) {
        break;
      }
    }
    if (code < 200 || code >= 300) {
      throw new IOException("Proxy CONNECT failed: " + statusLine);
    }
  }

  private static int statusCode(String statusLine) throws IOException {
    String[] parts = statusLine.trim().split("\\s+", 3);
    if (parts.length < 2 || !parts[1].matches("\\d{3}")) {
      throw new IOException("Proxy CONNECT failed: invalid status line '" + statusLine + "'");
    }
    return Integer.parseInt(parts[1]);
  }

  static String socks5Error(int code) {
    return switch (code) {
      case 0 -> null;
      case 1 -> "general SOCKS server failure";
      case 2 -> "connection not allowed by ruleset";
      case 3 -> "network unreachable";
      case 4 -> "host unreachable";
      case 5 -> "connection refused";
      case 6 -> "TTL expired";
      case 7 -> "command not supported";
      case 8 -> "address type not supported";
      default -> "error code " + code;
    };
  }
}
