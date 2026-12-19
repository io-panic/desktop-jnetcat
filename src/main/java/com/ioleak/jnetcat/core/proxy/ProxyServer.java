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
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * SOCKS5 ({@code CONNECT} and {@code UDP ASSOCIATE}) and HTTP {@code CONNECT} proxy server ({@code
 * --jn-proxy-server <port>}). Both protocols share one listener: a first byte of {@code 0x05}
 * selects SOCKS5, anything else is parsed as an HTTP request. Optional authentication ({@code
 * --proxy-auth}), {@code --allow/--deny}, {@code -m}, {@code -w}, {@code -i}, {@code -s} and a TLS
 * listener ({@code --ssl}) reuse the other tools. SOCKS5 {@code UDP ASSOCIATE} relays datagrams
 * over one ephemeral UDP port per association until the control connection closes or the {@code -i}
 * idle timeout expires.
 */
public final class ProxyServer implements NetworkTool {

  private static final Log LOG = Log.of(ProxyServer.class);
  private static final long PERMIT_POLL_MS = 200;
  private static final int MAX_LINE = 8192;
  private static final int MAX_HEADER_BYTES = 16384;
  private static final int MAX_UDP_PACKET = 65535;

  private record Tunnel(Socket target, String description) {}

  private static final class UdpUpstream {

    private final DatagramSocket socket;

    private UdpUpstream(DatagramSocket socket) {
      this.socket = socket;
    }
  }

  private final RunConfig config;
  private final ServerSocket serverSocket;
  private final AccessPolicyMatcher access;
  private final InetAddress sourceAddress;
  private final Semaphore permits;
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
  private final Set<DatagramSocket> activeDatagrams = ConcurrentHashMap.newKeySet();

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
    for (DatagramSocket socket : activeDatagrams) {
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
    if (command == 0x03) {
      handleUdpAssociate(client, input, output, host, port, clientAddress);
      return null;
    }
    if (command != 0x01) {
      socks5Reply(output, 0x07);
      LOG.warn("SOCKS5 client {} requested unsupported command {}", clientAddress, command);
      return null;
    }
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

  /**
   * SOCKS5 {@code UDP ASSOCIATE}: opens an ephemeral UDP relay port, answers with {@code
   * BND.ADDR:BND.PORT} and relays datagrams between the client and any destination until the TCP
   * control connection closes, the {@code -i} idle timeout expires or the proxy stops.
   */
  private void handleUdpAssociate(
      Socket client,
      InputStream controlInput,
      OutputStream output,
      String requestedHost,
      int requestedPort,
      String clientAddress)
      throws IOException {
    InetAddress clientIp = client.getInetAddress();
    InetAddress requested;
    try {
      requested = InetAddress.getByName(requestedHost);
    } catch (UnknownHostException ex) {
      socks5Reply(output, 0x04);
      LOG.warn(
          "SOCKS5 UDP ASSOCIATE from {} names an unknown address {}", clientAddress, requestedHost);
      return;
    }
    if (!requested.isAnyLocalAddress() && !requested.equals(clientIp)) {
      socks5Reply(output, 0x02);
      LOG.warn(
          "SOCKS5 UDP ASSOCIATE from {} names another client address {}", clientAddress, requested);
      return;
    }

    DatagramSocket relay = new DatagramSocket(null);
    try {
      SocketTunings.apply(relay, config.tuning());
      if (sourceAddress != null) {
        relay.bind(new InetSocketAddress(sourceAddress, 0));
      } else {
        relay.bind(new InetSocketAddress(client.getLocalAddress(), 0));
      }
    } catch (IOException ex) {
      Io.closeQuietly(relay);
      socks5Reply(output, 0x01);
      LOG.warn("SOCKS5 UDP ASSOCIATE from {} failed: {}", clientAddress, ex.getMessage());
      return;
    }
    activeDatagrams.add(relay);
    int idleMs = config.timing().idleTimeoutMs();
    if (idleMs > 0) {
      relay.setSoTimeout(idleMs);
    }

    InetAddress boundAddress = relay.getLocalAddress();
    if (boundAddress.isAnyLocalAddress()) {
      boundAddress = client.getLocalAddress();
    }
    output.write(socks5UdpReply(boundAddress, relay.getLocalPort()));
    output.flush();
    LOG.info(
        "Proxy SOCKS5 UDP ASSOCIATE from {} (relay {}:{})",
        clientAddress,
        boundAddress.getHostAddress(),
        relay.getLocalPort());

    Thread controlMonitor =
        Thread.ofVirtual()
            .name("socks5-udp-control")
            .start(
                () -> {
                  try {
                    while (controlInput.read() != -1) {
                      // The control connection carries no data: wait for EOF
                    }
                  } catch (IOException ignored) {
                    // Connection closed: tear the association down below
                  }
                  Io.closeQuietly(relay);
                });

    Map<String, UdpUpstream> upstreams = new ConcurrentHashMap<>();
    byte[] buffer = new byte[MAX_UDP_PACKET];
    try {
      while (!closed && !relay.isClosed()) {
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
          relay.receive(packet);
        } catch (SocketTimeoutException ex) {
          LOG.info("SOCKS5 UDP ASSOCIATE from {} idle timeout", clientAddress);
          break;
        } catch (SocketException ex) {
          break;
        }
        if (!packet.getAddress().equals(clientIp)) {
          LOG.debug("SOCKS5 UDP datagram from unexpected source {} dropped", packet.getAddress());
          continue;
        }
        if (requestedPort != 0 && packet.getPort() != requestedPort) {
          LOG.debug("SOCKS5 UDP datagram from unexpected port {} dropped", packet.getPort());
          continue;
        }
        InetSocketAddress clientEndpoint =
            new InetSocketAddress(packet.getAddress(), packet.getPort());
        try {
          relaySocks5Datagram(relay, clientEndpoint, packet, upstreams);
        } catch (IOException ex) {
          LOG.debug("SOCKS5 UDP datagram dropped: {}", ex.getMessage());
        }
      }
    } finally {
      for (UdpUpstream upstream : upstreams.values()) {
        Io.closeQuietly(upstream.socket);
      }
      upstreams.clear();
      activeDatagrams.remove(relay);
      Io.closeQuietly(relay);
      controlMonitor.interrupt();
      LOG.info("Proxy SOCKS5 UDP ASSOCIATE closed for {}", clientAddress);
    }
  }

  private static final int SOCKS5_UDP_HEADER = 3;

  private void relaySocks5Datagram(
      DatagramSocket relay,
      InetSocketAddress clientEndpoint,
      DatagramPacket packet,
      Map<String, UdpUpstream> upstreams)
      throws IOException {
    byte[] data = packet.getData();
    int offset = packet.getOffset();
    int end = offset + packet.getLength();
    if (packet.getLength() < SOCKS5_UDP_HEADER + 4 + 2) {
      return;
    }
    if (data[offset] != 0 || data[offset + 1] != 0) {
      return;
    }
    if (data[offset + 2] != 0) {
      // FRAG != 0: fragmented datagrams are not supported and are dropped
      return;
    }
    int position = offset + SOCKS5_UDP_HEADER;
    int addressType = data[position++] & 0xff;
    String host;
    switch (addressType) {
      case 1 -> {
        if (position + 4 > end) {
          return;
        }
        host =
            InetAddress.getByAddress(Arrays.copyOfRange(data, position, position + 4))
                .getHostAddress();
        position += 4;
      }
      case 4 -> {
        if (position + 16 > end) {
          return;
        }
        host =
            InetAddress.getByAddress(Arrays.copyOfRange(data, position, position + 16))
                .getHostAddress();
        position += 16;
      }
      case 3 -> {
        int length = data[position++] & 0xff;
        if (length == 0 || position + length > end) {
          return;
        }
        host = new String(data, position, length, StandardCharsets.ISO_8859_1);
        position += length;
      }
      default -> {
        return;
      }
    }
    if (position + 2 > end) {
      return;
    }
    int port = ((data[position] & 0xff) << 8) | (data[position + 1] & 0xff);
    position += 2;
    if (port == 0 || position > end) {
      return;
    }
    byte[] payload = Arrays.copyOfRange(data, position, end);

    InetAddress targetAddress;
    try {
      targetAddress =
          AddressResolver.resolveDestination(
              host, config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      LOG.debug("SOCKS5 UDP destination {} cannot be resolved: {}", host, ex.getMessage());
      return;
    }

    String key = targetAddress.getHostAddress() + ":" + port;
    UdpUpstream upstream = upstreams.get(key);
    if (upstream == null) {
      DatagramSocket socket = new DatagramSocket(null);
      try {
        SocketTunings.apply(socket, config.tuning());
        if (sourceAddress != null) {
          socket.bind(new InetSocketAddress(sourceAddress, 0));
        }
      } catch (IOException ex) {
        Io.closeQuietly(socket);
        throw ex;
      }
      UdpUpstream created = new UdpUpstream(socket);
      UdpUpstream existing = upstreams.putIfAbsent(key, created);
      if (existing != null) {
        Io.closeQuietly(socket);
        upstream = existing;
      } else {
        upstream = created;
        UdpUpstream running = created;
        Thread.ofVirtual()
            .name("socks5-udp-upstream")
            .start(() -> pumpSocks5Replies(relay, clientEndpoint, running));
        LOG.info("Proxy SOCKS5 UDP -> {} from {}", key, clientEndpoint);
      }
    }
    upstream.socket.send(new DatagramPacket(payload, payload.length, targetAddress, port));
  }

  private void pumpSocks5Replies(
      DatagramSocket relay, InetSocketAddress clientEndpoint, UdpUpstream upstream) {
    byte[] buffer = new byte[MAX_UDP_PACKET];
    try {
      while (!closed && !upstream.socket.isClosed()) {
        DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
        upstream.socket.receive(reply);
        byte[] encoded =
            encodeSocks5UdpReply(
                reply.getAddress(),
                reply.getPort(),
                reply.getData(),
                reply.getOffset(),
                reply.getLength());
        relay.send(new DatagramPacket(encoded, encoded.length, clientEndpoint));
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("SOCKS5 UDP reply pump stopped: {}", ex.getMessage());
      }
    }
  }

  private static byte[] encodeSocks5UdpReply(
      InetAddress address, int port, byte[] data, int offset, int length) {
    byte[] raw = address.getAddress();
    byte[] result = new byte[SOCKS5_UDP_HEADER + 1 + raw.length + 2 + length];
    result[0] = 0;
    result[1] = 0;
    result[2] = 0;
    result[3] = (byte) (raw.length == 4 ? 1 : 4);
    System.arraycopy(raw, 0, result, 4, raw.length);
    result[4 + raw.length] = (byte) ((port >> 8) & 0xff);
    result[5 + raw.length] = (byte) (port & 0xff);
    System.arraycopy(data, offset, result, 6 + raw.length, length);
    return result;
  }

  private static byte[] socks5UdpReply(InetAddress address, int port) {
    byte[] raw = address.getAddress();
    byte[] result = new byte[4 + raw.length + 2];
    result[0] = 5;
    result[1] = 0;
    result[2] = 0;
    result[3] = (byte) (raw.length == 4 ? 1 : 4);
    System.arraycopy(raw, 0, result, 4, raw.length);
    result[4 + raw.length] = (byte) ((port >> 8) & 0xff);
    result[5 + raw.length] = (byte) (port & 0xff);
    return result;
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
