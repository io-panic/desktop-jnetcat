package com.ioleak.jnetcat.core.proxy;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.SocketPump;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.HostPort;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.SocketTunings;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * SOCKS5 ({@code CONNECT} only) and HTTP {@code CONNECT} proxy server ({@code --jn-proxy-server
 * <port>}). Both protocols share one listener: a first byte of {@code 0x05} selects SOCKS5,
 * anything else is parsed as an HTTP request. Optional authentication ({@code --proxy-auth}),
 * {@code --allow/--deny}, {@code -m}, {@code -w}, {@code -i}, {@code -s} and a TLS listener ({@code
 * --ssl}) reuse the other tools.
 */
public final class ProxyServer implements NetworkTool {

  private static final Log LOG = Log.of(ProxyServer.class);
  private static final long PERMIT_POLL_MS = 200;
  private static final int MAX_LINE = 8192;
  private static final int MAX_HEADER_BYTES = 16384;

  private record Tunnel(Socket target, String description) {}

  private final RunConfig config;
  private final ServerSocket serverSocket;
  private final AccessPolicyMatcher access;
  private final InetAddress sourceAddress;
  private final Semaphore permits;
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();

  private volatile boolean closed;

  private ProxyServer(
      RunConfig config,
      ServerSocket serverSocket,
      AccessPolicyMatcher access,
      InetAddress sourceAddress) {
    this.config = config;
    this.serverSocket = serverSocket;
    this.access = access;
    this.sourceAddress = sourceAddress;
    this.permits = new Semaphore(config.maxConnections());
  }

  public static ProxyServer bind(RunConfig config) throws IOException {
    if (!config.isProxy()) {
      throw new IllegalArgumentException("ProxyServer requires a proxy configuration");
    }
    AccessPolicyMatcher access =
        AccessPolicyMatcher.compile(config.io().access(), config.endpoint().resolveDns());

    InetAddress source = null;
    if (config.io().sourceAddress() != null) {
      try {
        source =
            AddressResolver.resolveLocal(
                config.io().sourceAddress(),
                config.endpoint().family(),
                config.endpoint().resolveDns());
      } catch (UnknownHostException ex) {
        throw new IOException(
            "Cannot resolve source address '"
                + config.io().sourceAddress()
                + "' ("
                + ex.getMessage()
                + ")",
            ex);
      }
    }

    InetAddress bindAddress;
    try {
      bindAddress =
          AddressResolver.resolveLocal(
              config.endpoint().host(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve bind address '"
              + config.endpoint().host()
              + "' ("
              + ex.getMessage()
              + ")",
          ex);
    }

    ServerSocket socket = TlsContexts.createServerSocket(config.tls());
    try {
      SocketTunings.apply(socket, config.tuning());
      socket.bind(new InetSocketAddress(bindAddress, config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException(
          "Cannot bind proxy server on "
              + bindAddress.getHostAddress()
              + ":"
              + config.port()
              + " ("
              + ex.getMessage()
              + ")",
          ex);
    }
    if (config.tls().enabled()) {
      LOG.info("TLS enabled");
    }
    return new ProxyServer(config, socket, access, source);
  }

  @Override
  public void start() throws IOException {
    LOG.info(
        "Proxy server listening on {}:{} (SOCKS5 + HTTP CONNECT, max {})",
        serverSocket.getInetAddress().getHostAddress(),
        localPort(),
        config.maxConnections());
    while (!closed) {
      Socket client;
      try {
        client = serverSocket.accept();
      } catch (SocketException ex) {
        break;
      } catch (IOException ex) {
        if (closed) {
          break;
        }
        LOG.warn("Proxy accept failed: {}", ex.getMessage());
        continue;
      }
      if (!access.allows(client.getInetAddress())) {
        LOG.warn("Refused client {}", client.getInetAddress().getHostAddress());
        Io.closeQuietly(client);
        continue;
      }
      if (!acquirePermit()) {
        Io.closeQuietly(client);
        break;
      }
      activeSockets.add(client);
      try {
        connections.submit(() -> handleClient(client));
      } catch (RuntimeException ex) {
        activeSockets.remove(client);
        Io.closeQuietly(client);
        permits.release();
        if (closed) {
          break;
        }
      }
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(serverSocket);
    for (Socket socket : activeSockets) {
      Io.closeQuietly(socket);
    }
    connections.shutdownNow();
  }

  @Override
  public int localPort() {
    return closed ? -1 : serverSocket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed;
  }

  private void handleClient(Socket client) {
    String clientAddress = client.getInetAddress().getHostAddress();
    Tunnel tunnel = null;
    try {
      applyNegotiationTimeout(client);
      InputStream input = new BufferedInputStream(client.getInputStream(), 1024);
      int first = input.read();
      if (first < 0) {
        return;
      }
      InputStream relayInput = input;
      if (first == 0x05) {
        tunnel = handleSocks5(client, input, clientAddress);
      } else {
        PushbackInputStream pushback = new PushbackInputStream(input, 1);
        pushback.unread(first);
        relayInput = pushback;
        tunnel = handleHttpConnect(client, pushback, clientAddress);
      }
      if (tunnel == null) {
        return;
      }
      activeSockets.add(tunnel.target());
      applyIdleTimeout(client);
      applyIdleTimeout(tunnel.target());
      LOG.info("Proxy {} from {}", tunnel.description(), clientAddress);
      SocketPump.Result result =
          SocketPump.relay(client, relayInput, tunnel.target(), connections, "proxy");
      LOG.info(
          "Proxy {} closed for {} ({} bytes in, {} bytes out)",
          tunnel.description(),
          clientAddress,
          result.firstToSecond(),
          result.secondToFirst());
    } catch (SocketTimeoutException ex) {
      if (!closed) {
        LOG.warn("Proxy client {} timed out", clientAddress);
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.warn("Proxy client {} error: {}", clientAddress, ex.getMessage());
      }
    } finally {
      Io.closeQuietly(client);
      if (tunnel != null) {
        activeSockets.remove(tunnel.target());
        Io.closeQuietly(tunnel.target());
      }
      activeSockets.remove(client);
      permits.release();
    }
  }

  private Socket connectTarget(InetAddress address, int port) throws IOException {
    Socket target = new Socket();
    try {
      SocketTunings.apply(target, config.tuning());
      if (sourceAddress != null) {
        target.bind(new InetSocketAddress(sourceAddress, 0));
      }
      InetSocketAddress endpoint = new InetSocketAddress(address, port);
      int timeout = config.timing().connectTimeoutMs();
      if (timeout > 0) {
        target.connect(endpoint, timeout);
      } else {
        target.connect(endpoint);
      }
      return target;
    } catch (IOException ex) {
      Io.closeQuietly(target);
      throw ex;
    }
  }

  private void applyNegotiationTimeout(Socket socket) throws IOException {
    int timeout = config.timing().connectTimeoutMs();
    if (timeout > 0) {
      socket.setSoTimeout(timeout);
    }
  }

  private void applyIdleTimeout(Socket socket) throws IOException {
    int idle = config.timing().idleTimeoutMs();
    socket.setSoTimeout(idle > 0 ? idle : 0);
  }

  private boolean acquirePermit() {
    while (!closed) {
      try {
        if (permits.tryAcquire(PERMIT_POLL_MS, TimeUnit.MILLISECONDS)) {
          return true;
        }
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  private Tunnel handleSocks5(Socket client, InputStream input, String clientAddress)
      throws IOException {
    OutputStream output = client.getOutputStream();
    int methodCount = ProxyIo.readByte(input);
    boolean offersNoAuth = false;
    boolean offersUserPass = false;
    for (int index = 0; index < methodCount; index++) {
      int method = ProxyIo.readByte(input);
      if (method == 0x00) {
        offersNoAuth = true;
      } else if (method == 0x02) {
        offersUserPass = true;
      }
    }

    if (config.proxy().hasAuth()) {
      if (!offersUserPass) {
        output.write(new byte[] {5, (byte) 0xFF});
        output.flush();
        LOG.warn("SOCKS5 client {} did not offer user/password authentication", clientAddress);
        return null;
      }
      output.write(new byte[] {5, 2});
      output.flush();
      if (!socks5Authenticate(input, output, clientAddress)) {
        return null;
      }
    } else {
      if (!offersNoAuth) {
        output.write(new byte[] {5, (byte) 0xFF});
        output.flush();
        LOG.warn("SOCKS5 client {} did not offer no-authentication", clientAddress);
        return null;
      }
      output.write(new byte[] {5, 0});
      output.flush();
    }

    byte[] header = ProxyIo.readFully(input, 4);
    if ((header[0] & 0xFF) != 5) {
      throw new IOException("Invalid SOCKS5 request version");
    }
    int command = header[1] & 0xFF;
    if (command != 0x01) {
      socks5Reply(output, 0x07);
      LOG.warn("SOCKS5 client {} requested unsupported command {}", clientAddress, command);
      return null;
    }

    String host;
    switch (header[3] & 0xFF) {
      case 1 -> host = InetAddress.getByAddress(ProxyIo.readFully(input, 4)).getHostAddress();
      case 3 -> {
        int length = ProxyIo.readByte(input);
        if (length == 0) {
          throw new IOException("Empty SOCKS5 domain name");
        }
        host = new String(ProxyIo.readFully(input, length), StandardCharsets.ISO_8859_1);
      }
      case 4 -> host = InetAddress.getByAddress(ProxyIo.readFully(input, 16)).getHostAddress();
      default -> {
        socks5Reply(output, 0x08);
        LOG.warn("SOCKS5 client {} requested an unsupported address type", clientAddress);
        return null;
      }
    }

    byte[] portBytes = ProxyIo.readFully(input, 2);
    int port = ((portBytes[0] & 0xFF) << 8) | (portBytes[1] & 0xFF);
    if (port == 0) {
      socks5Reply(output, 0x01);
      return null;
    }

    InetAddress targetAddress;
    try {
      targetAddress =
          AddressResolver.resolveDestination(
              host, config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      socks5Reply(output, 0x04);
      LOG.warn("SOCKS5 CONNECT {}:{} failed: {}", host, port, ex.getMessage());
      return null;
    }

    Socket target;
    try {
      target = connectTarget(targetAddress, port);
    } catch (SocketTimeoutException ex) {
      socks5Reply(output, 0x06);
      LOG.warn("SOCKS5 CONNECT {}:{} timed out", host, port);
      return null;
    } catch (IOException ex) {
      socks5Reply(output, socks5FailureCode(ex));
      LOG.warn("SOCKS5 CONNECT {}:{} failed: {}", host, port, ex.getMessage());
      return null;
    }
    socks5Reply(output, 0x00);
    return new Tunnel(target, "SOCKS5 CONNECT " + host + ":" + port);
  }

  private boolean socks5Authenticate(InputStream input, OutputStream output, String clientAddress)
      throws IOException {
    int version = ProxyIo.readByte(input);
    if (version != 1) {
      output.write(new byte[] {1, 1});
      output.flush();
      return false;
    }
    int userLength = ProxyIo.readByte(input);
    String username = new String(ProxyIo.readFully(input, userLength), StandardCharsets.UTF_8);
    int passLength = ProxyIo.readByte(input);
    String password = new String(ProxyIo.readFully(input, passLength), StandardCharsets.UTF_8);
    boolean ok =
        ProxyIo.constantTimeEquals(username, config.proxy().username())
            && ProxyIo.constantTimeEquals(password, config.proxy().password());
    output.write(new byte[] {1, (byte) (ok ? 0 : 1)});
    output.flush();
    if (!ok) {
      LOG.warn("SOCKS5 authentication failed for {}", clientAddress);
    }
    return ok;
  }

  private static void socks5Reply(OutputStream output, int code) throws IOException {
    output.write(new byte[] {5, (byte) code, 0, 1, 0, 0, 0, 0, 0, 0});
    output.flush();
  }

  private static int socks5FailureCode(IOException ex) {
    if (ex instanceof SocketTimeoutException) {
      return 0x06;
    }
    if (ex instanceof ConnectException) {
      return 0x05;
    }
    if (ex instanceof NoRouteToHostException) {
      return 0x04;
    }
    return 0x01;
  }

  private Tunnel handleHttpConnect(Socket client, InputStream input, String clientAddress)
      throws IOException {
    OutputStream output = client.getOutputStream();
    String requestLine = ProxyIo.readLine(input, MAX_LINE);
    if (requestLine == null || requestLine.isBlank()) {
      httpError(output, "400 Bad Request", null);
      return null;
    }
    String[] parts = requestLine.trim().split("\\s+");
    if (parts.length < 3 || !parts[2].startsWith("HTTP/")) {
      httpError(output, "400 Bad Request", null);
      return null;
    }

    String authorization = null;
    int consumed = requestLine.length();
    String line;
    while ((line = ProxyIo.readLine(input, MAX_LINE)) != null) {
      consumed += line.length() + 2;
      if (consumed > MAX_HEADER_BYTES) {
        httpError(output, "431 Request Header Fields Too Large", null);
        return null;
      }
      if (line.isEmpty()) {
        break;
      }
      int colon = line.indexOf(':');
      if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Proxy-Authorization")) {
        authorization = line.substring(colon + 1).trim();
      }
    }

    if (!parts[0].equalsIgnoreCase("CONNECT")) {
      httpError(output, "405 Method Not Allowed", "Allow: CONNECT");
      LOG.warn("HTTP proxy client {} used unsupported method {}", clientAddress, parts[0]);
      return null;
    }

    if (config.proxy().hasAuth()) {
      String expected =
          "Basic " + ProxyIo.basicAuth(config.proxy().username(), config.proxy().password());
      if (authorization == null || !ProxyIo.constantTimeEquals(authorization, expected)) {
        ProxyIo.writeAscii(
            output,
            "HTTP/1.1 407 Proxy Authentication Required\r\n"
                + "Proxy-Authenticate: Basic realm=\"jnetcat\"\r\n"
                + "Content-Length: 0\r\nConnection: close\r\n\r\n");
        LOG.warn("HTTP proxy authentication failed for {}", clientAddress);
        return null;
      }
    }

    HostPort.Endpoint authority;
    try {
      authority = HostPort.parse(parts[1], "--jn-proxy-server");
    } catch (IllegalArgumentException ex) {
      httpError(output, "400 Bad Request", null);
      return null;
    }

    InetAddress targetAddress;
    try {
      targetAddress =
          AddressResolver.resolveDestination(
              authority.host(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      httpError(output, "502 Bad Gateway", null);
      LOG.warn(
          "HTTP CONNECT {}:{} failed: {}", authority.host(), authority.port(), ex.getMessage());
      return null;
    }

    Socket target;
    try {
      target = connectTarget(targetAddress, authority.port());
    } catch (SocketTimeoutException ex) {
      httpError(output, "504 Gateway Timeout", null);
      LOG.warn("HTTP CONNECT {}:{} timed out", authority.host(), authority.port());
      return null;
    } catch (IOException ex) {
      httpError(output, "502 Bad Gateway", null);
      LOG.warn(
          "HTTP CONNECT {}:{} failed: {}", authority.host(), authority.port(), ex.getMessage());
      return null;
    }
    ProxyIo.writeAscii(output, "HTTP/1.1 200 Connection Established\r\n\r\n");
    return new Tunnel(target, "HTTP CONNECT " + authority.host() + ":" + authority.port());
  }

  private static void httpError(OutputStream output, String status, String extraHeader)
      throws IOException {
    StringBuilder response = new StringBuilder();
    response.append("HTTP/1.1 ").append(status).append("\r\n");
    if (extraHeader != null) {
      response.append(extraHeader).append("\r\n");
    }
    response.append("Content-Length: 0\r\nConnection: close\r\n\r\n");
    ProxyIo.writeAscii(output, response.toString());
  }
}
