package com.ioleak.jnetcat.core.http;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.core.tls.TlsInfo;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.SocketTunings;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

/**
 * Static HTTP/1.x file server ({@code GET} and {@code HEAD}) serving a directory tree, like
 * Python's {@code http.server}: one request per connection, {@code Connection: close}, and a
 * directory listing when there is no {@code index.html}. The output sink is never written to:
 * requests are logged on stderr and stdout stays clean.
 */
public final class HttpFileServer implements NetworkTool {

  private static final Log LOG = Log.of(HttpFileServer.class);
  private static final int BUFFER_SIZE = 8192;
  private static final long PERMIT_POLL_MS = 200;
  private static final int DEFAULT_REQUEST_TIMEOUT_MS = 30_000;
  private static final DateTimeFormatter HTTP_DATE =
      DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.US);
  private static final String CRLF = "\r\n";

  private final RunConfig config;
  private final ServerSocket serverSocket;
  private final AccessPolicyMatcher access;
  private final StaticFileResolver resolver;
  private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore permits;

  private volatile boolean closed;

  private record Sent(int status, long bytes) {}

  private HttpFileServer(
      RunConfig config,
      ServerSocket serverSocket,
      AccessPolicyMatcher access,
      StaticFileResolver resolver) {
    this.config = config;
    this.serverSocket = serverSocket;
    this.access = access;
    this.resolver = resolver;
    this.permits = new Semaphore(config.maxConnections());
  }

  public static HttpFileServer bind(RunConfig config) throws IOException {
    if (!config.isServer()) {
      throw new IllegalArgumentException("HttpFileServer requires a server configuration");
    }

    AccessPolicyMatcher access =
        AccessPolicyMatcher.compile(config.io().access(), config.endpoint().resolveDns());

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

    Path root = config.effectiveHttpRoot();
    StaticFileResolver resolver;
    try {
      resolver = new StaticFileResolver(root);
    } catch (IOException ex) {
      throw new IOException("Web root not found: " + root + " (" + ex.getMessage() + ")", ex);
    }

    ServerSocket serverSocket = TlsContexts.createServerSocket(config.tls());
    try {
      SocketTunings.apply(serverSocket, config.tuning());
      serverSocket.bind(new InetSocketAddress(bindAddress, config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(serverSocket);
      throw new IOException(
          "Cannot bind HTTP server on "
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

    return new HttpFileServer(config, serverSocket, access, resolver);
  }

  @Override
  public void start() throws IOException {
    try {
      LOG.info(
          "HTTP server serving {} on {}:{} (max {})",
          resolver.root(),
          serverSocket.getInetAddress().getHostAddress(),
          localPort(),
          config.maxConnections());

      while (!closed) {
        Socket client = accept();
        if (client == null) {
          break;
        }

        if (!access.allows(client.getInetAddress())) {
          LOG.info("Connection from {} denied", client.getRemoteSocketAddress());
          Io.closeQuietly(client);
          continue;
        }

        if (!acquirePermit()) {
          Io.closeQuietly(client);
          break;
        }

        try {
          SocketTunings.apply(client, config.tuning());
        } catch (SocketException ex) {
          LOG.warn("Cannot apply socket tuning: {}", ex.getMessage());
        }

        clients.add(client);
        connections.submit(() -> handle(client));
      }
    } finally {
      close();
      LOG.info("HTTP server stopped");
    }
  }

  private Socket accept() throws IOException {
    try {
      return serverSocket.accept();
    } catch (SocketException ex) {
      if (closed) {
        return null;
      }
      throw ex;
    }
  }

  private boolean acquirePermit() {
    try {
      while (!closed) {
        if (permits.tryAcquire(PERMIT_POLL_MS, TimeUnit.MILLISECONDS)) {
          if (closed) {
            permits.release();
            return false;
          }
          return true;
        }
      }
      return false;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void handle(Socket client) {
    String peer = String.valueOf(client.getRemoteSocketAddress());
    try (Socket socket = client) {
      if (closed) {
        return;
      }
      if (socket instanceof SSLSocket sslSocket) {
        try {
          sslSocket.startHandshake();
        } catch (IOException ex) {
          LOG.warn("TLS handshake failed with {}: {}", peer, ex.getMessage());
          return;
        }
        if (config.tls().info()) {
          TlsInfo.log(LOG, sslSocket);
        }
      }

      int idleMs = config.timing().idleTimeoutMs();
      socket.setSoTimeout(idleMs > 0 ? idleMs : DEFAULT_REQUEST_TIMEOUT_MS);
      InputStream in = new BufferedInputStream(socket.getInputStream(), BUFFER_SIZE);
      OutputStream out = new BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE);
      serve(socket, in, out);
    } catch (SocketTimeoutException ex) {
      LOG.info("Idle timeout reached, closing connection {}", peer);
    } catch (IOException ex) {
      if (closed) {
        LOG.debug("Connection closed while stopping: {}", ex.getMessage());
      } else {
        LOG.warn("Connection error with {}: {}", peer, ex.getMessage());
      }
    } finally {
      clients.remove(client);
      permits.release();
      LOG.debug("Connection closed ({})", peer);
    }
  }

  private void serve(Socket client, InputStream in, OutputStream out) throws IOException {
    String peer = String.valueOf(client.getRemoteSocketAddress());
    HttpRequest request;
    try {
      request = HttpRequest.parse(in);
    } catch (HttpRequest.ParseException ex) {
      writeError(out, ex.status(), ex.reason(), false);
      LOG.info("HTTP request from {} rejected: {} {}", peer, ex.status(), ex.reason());
      return;
    }
    if (request == null) {
      return;
    }

    boolean head = "HEAD".equals(request.method());
    if (!head && !"GET".equals(request.method())) {
      writeError(out, 405, "Method Not Allowed", head, "Allow: GET, HEAD" + CRLF);
      LOG.info("{} {} -> 405 ({})", request.method(), request.target(), peer);
      return;
    }

    StaticFileResolver.Resolution resolution = resolver.resolve(request.target());
    Sent sent =
        switch (resolution.kind()) {
          case BAD_REQUEST -> writeError(out, 400, "Bad Request", head);
          case FORBIDDEN -> writeError(out, 403, "Forbidden", head);
          case NOT_FOUND -> writeError(out, 404, "Not Found", head);
          case REDIRECT ->
              writeRedirect(out, UrlPaths.encodePath(resolution.requestPath()) + "/", head);
          case DIRECTORY -> writeDirectory(out, resolution, head, request);
          case FILE -> writeFile(out, resolution.path(), head, request);
        };
    LOG.info(
        "{} {} -> {} ({} bytes, {})",
        request.method(),
        request.target(),
        sent.status(),
        sent.bytes(),
        peer);
  }

  private Sent writeDirectory(
      OutputStream out, StaticFileResolver.Resolution resolution, boolean head, HttpRequest request)
      throws IOException {
    Optional<Path> index = resolver.indexFile(resolution.path());
    if (index.isPresent()) {
      return writeFile(out, index.get(), head, request);
    }
    byte[] body =
        DirectoryListing.html(resolution.requestPath(), resolution.path())
            .getBytes(StandardCharsets.UTF_8);
    writeHeaders(out, 200, "text/html; charset=utf-8", body.length, null, null);
    if (!head) {
      out.write(body);
    }
    out.flush();
    return new Sent(200, head ? 0 : body.length);
  }

  private Sent writeFile(OutputStream out, Path path, boolean head, HttpRequest request)
      throws IOException {
    long size;
    Instant lastModified;
    try {
      size = Files.size(path);
      lastModified = Files.getLastModifiedTime(path).toInstant();
    } catch (NoSuchFileException ex) {
      return writeError(out, 404, "Not Found", head);
    } catch (IOException ex) {
      return writeError(out, 500, "Internal Server Error", head);
    }

    Instant since = parseHttpDate(request.header("If-Modified-Since"));
    if (since != null && !lastModified.truncatedTo(ChronoUnit.SECONDS).isAfter(since)) {
      writeHeaders(out, 304, null, -1, lastModified, null);
      out.flush();
      return new Sent(304, 0);
    }

    InputStream fileIn;
    try {
      fileIn = Files.newInputStream(path);
    } catch (IOException ex) {
      return writeError(out, 500, "Internal Server Error", head);
    }

    Path fileName = path.getFileName();
    String mimeType = MimeTypes.forFileName(fileName == null ? "" : fileName.toString());
    try (fileIn) {
      writeHeaders(out, 200, mimeType, size, lastModified, null);
      if (!head) {
        copy(fileIn, out);
      }
      out.flush();
    }
    return new Sent(200, head ? 0 : size);
  }

  private static Sent writeRedirect(OutputStream out, String location, boolean head)
      throws IOException {
    byte[] body = ("Moved to " + location + "\n").getBytes(StandardCharsets.UTF_8);
    writeHeaders(
        out, 301, "text/plain; charset=utf-8", body.length, null, "Location: " + location + CRLF);
    if (!head) {
      out.write(body);
    }
    out.flush();
    return new Sent(301, head ? 0 : body.length);
  }

  private static Sent writeError(OutputStream out, int status, String reason, boolean head)
      throws IOException {
    return writeError(out, status, reason, head, null);
  }

  private static Sent writeError(
      OutputStream out, int status, String reason, boolean head, String extraHeaders)
      throws IOException {
    byte[] body = (status + " " + reason + "\n").getBytes(StandardCharsets.UTF_8);
    writeHeaders(out, status, "text/plain; charset=utf-8", body.length, null, extraHeaders);
    if (!head) {
      out.write(body);
    }
    out.flush();
    return new Sent(status, head ? 0 : body.length);
  }

  private static void writeHeaders(
      OutputStream out,
      int status,
      String contentType,
      long contentLength,
      Instant lastModified,
      String extraHeaders)
      throws IOException {
    StringBuilder headers = new StringBuilder(256);
    headers.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append(CRLF);
    headers
        .append("Date: ")
        .append(HTTP_DATE.format(ZonedDateTime.now(ZoneOffset.UTC)))
        .append(CRLF);
    headers.append("Server: jnetcat").append(CRLF);
    if (contentType != null) {
      headers.append("Content-Type: ").append(contentType).append(CRLF);
    }
    if (contentLength >= 0) {
      headers.append("Content-Length: ").append(contentLength).append(CRLF);
    }
    if (lastModified != null) {
      headers
          .append("Last-Modified: ")
          .append(HTTP_DATE.format(lastModified.atZone(ZoneOffset.UTC)))
          .append(CRLF);
    }
    if (extraHeaders != null) {
      headers.append(extraHeaders);
    }
    headers.append("Connection: close").append(CRLF).append(CRLF);
    out.write(headers.toString().getBytes(StandardCharsets.ISO_8859_1));
  }

  private static String reason(int status) {
    return switch (status) {
      case 200 -> "OK";
      case 301 -> "Moved Permanently";
      case 304 -> "Not Modified";
      case 400 -> "Bad Request";
      case 403 -> "Forbidden";
      case 404 -> "Not Found";
      case 405 -> "Method Not Allowed";
      case 414 -> "URI Too Long";
      case 431 -> "Request Header Fields Too Large";
      case 500 -> "Internal Server Error";
      case 505 -> "HTTP Version Not Supported";
      default -> "Error";
    };
  }

  private static Instant parseHttpDate(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return ZonedDateTime.parse(value.trim(), HTTP_DATE).toInstant();
    } catch (DateTimeParseException ex) {
      return null;
    }
  }

  private static void copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    while ((read = in.read(buffer)) != -1) {
      out.write(buffer, 0, read);
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(serverSocket);
    for (Socket client : new ArrayList<>(clients)) {
      Io.closeQuietly(client);
    }
    clients.clear();
    connections.shutdownNow();
  }

  @Override
  public int localPort() {
    return closed ? -1 : serverSocket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !serverSocket.isClosed();
  }
}
