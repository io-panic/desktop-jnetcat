package com.ioleak.jnetcat.core.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.File;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpFileServerTest {

  private static final int TIMEOUT_SECONDS = 3;
  private static final String LOOPBACK = "127.0.0.1";

  @TempDir Path tempDir;

  private Path root;
  private ExecutorService executor;
  private HttpClient http;

  @BeforeEach
  void setUp() throws IOException {
    root = Files.createDirectories(tempDir.resolve("root"));
    executor = Executors.newCachedThreadPool();
    http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  @AfterEach
  void tearDown() {
    executor.shutdownNow();
  }

  private static RunConfig.Builder httpBuilder(Path root) {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .host(LOOPBACK)
        .port(0)
        .serverKind(ServerKind.HTTP)
        .keepListening(true)
        .httpRoot(root)
        .readStdin(false)
        .outputFormat(OutputFormat.SILENT);
  }

  private Future<?> startAsync(HttpFileServer server) {
    return executor.submit(
        () -> {
          server.start();
          return null;
        });
  }

  private static java.net.http.HttpRequest get(HttpFileServer server, String path) {
    return java.net.http.HttpRequest.newBuilder(
            URI.create("http://" + LOOPBACK + ":" + server.localPort() + path))
        .GET()
        .build();
  }

  private static String rawRequest(int port, String request) throws IOException {
    try (Socket socket = new Socket(LOOPBACK, port)) {
      socket.setSoTimeout(3000);
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void get_file_servesContentTypeLengthAndBody() throws Exception {
    Files.writeString(root.resolve("hello.txt"), "hello world", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      HttpResponse<String> response =
          http.send(get(server, "/hello.txt"), HttpResponse.BodyHandlers.ofString());

      assertEquals(200, response.statusCode());
      assertEquals("hello world", response.body());
      assertEquals(
          "text/plain; charset=utf-8", response.headers().firstValue("Content-Type").orElse(""));
      assertEquals("11", response.headers().firstValue("Content-Length").orElse(""));
      assertEquals(
          "close", response.headers().firstValue("Connection").orElse("").toLowerCase(Locale.ROOT));
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void head_file_returnsHeadersWithoutBody() throws Exception {
    Files.writeString(root.resolve("hello.txt"), "hello world", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      java.net.http.HttpRequest headRequest =
          java.net.http.HttpRequest.newBuilder(
                  URI.create("http://" + LOOPBACK + ":" + server.localPort() + "/hello.txt"))
              .method("HEAD", java.net.http.HttpRequest.BodyPublishers.noBody())
              .build();
      HttpResponse<String> response = http.send(headRequest, HttpResponse.BodyHandlers.ofString());

      assertEquals(200, response.statusCode());
      assertEquals("", response.body());
      assertEquals("11", response.headers().firstValue("Content-Length").orElse(""));
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_missingFile_returns404() throws Exception {
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      HttpResponse<String> response =
          http.send(get(server, "/missing.txt"), HttpResponse.BodyHandlers.ofString());

      assertEquals(404, response.statusCode());
      assertTrue(response.body().contains("Not Found"), response.body());
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_directoryWithoutSlash_redirectsToSlash() throws Exception {
    Files.createDirectories(root.resolve("sub"));
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      HttpResponse<String> response =
          http.send(get(server, "/sub"), HttpResponse.BodyHandlers.ofString());

      assertEquals(301, response.statusCode());
      assertEquals("/sub/", response.headers().firstValue("Location").orElse(""));
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_directoryWithSlash_servesIndexHtml() throws Exception {
    Path sub = Files.createDirectories(root.resolve("sub"));
    Files.writeString(sub.resolve("index.html"), "<h1>hi</h1>", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      HttpResponse<String> response =
          http.send(get(server, "/sub/"), HttpResponse.BodyHandlers.ofString());

      assertEquals(200, response.statusCode());
      assertEquals("<h1>hi</h1>", response.body());
      assertEquals(
          "text/html; charset=utf-8", response.headers().firstValue("Content-Type").orElse(""));
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_directoryWithoutIndex_listsEntriesEscapedAndSorted() throws Exception {
    Path list = Files.createDirectories(root.resolve("list"));
    Files.writeString(list.resolve("b file.txt"), "b", StandardCharsets.UTF_8);
    Files.writeString(list.resolve("a&b.txt"), "a", StandardCharsets.UTF_8);
    Files.createDirectories(list.resolve("child"));
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      HttpResponse<String> response =
          http.send(get(server, "/list/"), HttpResponse.BodyHandlers.ofString());

      assertEquals(200, response.statusCode());
      String body = response.body();
      assertTrue(body.contains("Index of /list/"), body);
      assertTrue(body.contains("href=\"../\""), body);
      assertTrue(body.contains("a&amp;b.txt"), body);
      assertTrue(body.contains("href=\"a%26b.txt\""), body);
      assertTrue(body.contains("href=\"b%20file.txt\""), body);
      assertTrue(body.contains("href=\"child/\""), body);
      assertTrue(
          body.indexOf("a&amp;b.txt") < body.indexOf("b file.txt"),
          "entries should be sorted: " + body);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_traversalAttempts_areRejected() throws Exception {
    Files.writeString(tempDir.resolve("secret.txt"), "top-secret", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      int port = server.localPort();
      String direct = rawRequest(port, "GET /../secret.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertTrue(direct.startsWith("HTTP/1.1 403 "), direct);
      assertFalse(direct.contains("top-secret"), direct);

      String encoded = rawRequest(port, "GET /%2e%2e/secret.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertTrue(encoded.startsWith("HTTP/1.1 403 "), encoded);

      String encodedSlash =
          rawRequest(port, "GET /%2e%2e%2fsecret.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertTrue(encodedSlash.startsWith("HTTP/1.1 403 "), encodedSlash);

      String backslash = rawRequest(port, "GET /..%5csecret.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertFalse(backslash.contains("top-secret"), backslash);
      String expected = File.separatorChar == '\\' ? "HTTP/1.1 400 " : "HTTP/1.1 404 ";
      assertTrue(backslash.startsWith(expected), backslash);

      String nul = rawRequest(port, "GET /he%00llo.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertTrue(nul.startsWith("HTTP/1.1 400 "), nul);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void get_symlinkOutsideRoot_isForbidden() throws Exception {
    Files.writeString(tempDir.resolve("secret.txt"), "top-secret", StandardCharsets.UTF_8);
    try {
      Files.createSymbolicLink(root.resolve("link.txt"), tempDir.resolve("secret.txt"));
    } catch (UnsupportedOperationException | IOException ex) {
      Assumptions.assumeTrue(false, "symbolic links are not available: " + ex.getMessage());
      return;
    }
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      String response = rawRequest(server.localPort(), "GET /link.txt HTTP/1.1\r\nHost: x\r\n\r\n");
      assertTrue(response.startsWith("HTTP/1.1 403 "), response);
      assertFalse(response.contains("top-secret"), response);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void post_isMethodNotAllowed() throws Exception {
    Files.writeString(root.resolve("hello.txt"), "hello", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      java.net.http.HttpRequest post =
          java.net.http.HttpRequest.newBuilder(
                  URI.create("http://" + LOOPBACK + ":" + server.localPort() + "/hello.txt"))
              .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
              .build();
      HttpResponse<String> response = http.send(post, HttpResponse.BodyHandlers.ofString());

      assertEquals(405, response.statusCode());
      assertEquals("GET, HEAD", response.headers().firstValue("Allow").orElse(""));
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void ifModifiedSince_returns304WithoutBody() throws Exception {
    Files.writeString(root.resolve("cached.txt"), "cached-data", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      String since =
          DateTimeFormatter.RFC_1123_DATE_TIME.format(
              ZonedDateTime.now(ZoneOffset.UTC).plusDays(1));
      String response =
          rawRequest(
              server.localPort(),
              "GET /cached.txt HTTP/1.1\r\nHost: x\r\nIf-Modified-Since: " + since + "\r\n\r\n");

      assertTrue(response.startsWith("HTTP/1.1 304 "), response);
      assertFalse(response.contains("cached-data"), response);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void malformedRequest_returns400() throws Exception {
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      String response = rawRequest(server.localPort(), "not a valid request line\r\n\r\n");
      assertTrue(response.startsWith("HTTP/1.1 400 "), response);

      String badVersion = rawRequest(server.localPort(), "GET / HTTP/2.0\r\n\r\n");
      assertTrue(badVersion.startsWith("HTTP/1.1 505 "), badVersion);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void keepOpen_servesConcurrentRequests() throws Exception {
    Files.writeString(root.resolve("hello.txt"), "concurrent", StandardCharsets.UTF_8);
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());
    Future<?> future = startAsync(server);

    try {
      List<Future<HttpResponse<String>>> responses = new ArrayList<>();
      for (int index = 0; index < 4; index++) {
        responses.add(
            executor.submit(
                () -> http.send(get(server, "/hello.txt"), HttpResponse.BodyHandlers.ofString())));
      }
      for (Future<HttpResponse<String>> response : responses) {
        assertEquals(200, response.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).statusCode());
        assertEquals("concurrent", response.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).body());
      }
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void tls_servesFileOverHttps() throws Exception {
    Files.writeString(root.resolve("tls.txt"), "secure", StandardCharsets.UTF_8);
    RunConfig config =
        httpBuilder(root).ssl(true).sslCert(TlsFixtures.cert()).sslKey(TlsFixtures.key()).build();
    HttpFileServer server = HttpFileServer.bind(config);
    Future<?> future = startAsync(server);

    TlsConfig clientTls =
        new TlsConfig(true, null, null, TlsFixtures.cert(), true, List.of(), null, List.of());
    SSLContext context = TlsContexts.context(clientTls, false);
    try (SSLSocket client =
        (SSLSocket) context.getSocketFactory().createSocket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(3000);
      client.setSSLParameters(TlsContexts.parameters(clientTls, false, LOOPBACK));
      client.startHandshake();
      client
          .getOutputStream()
          .write("GET /tls.txt HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
      client.getOutputStream().flush();
      String response = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

      assertTrue(response.startsWith("HTTP/1.1 200 OK"), response);
      assertTrue(response.endsWith("\r\n\r\nsecure"), response);
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void denyLocalhost_refusesConnection() throws Exception {
    RunConfig config =
        httpBuilder(root).accessPolicy(new AccessPolicy(List.of(), List.of("127.0.0.0/8"))).build();
    HttpFileServer server = HttpFileServer.bind(config);
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(1000);
      assertEquals(-1, client.getInputStream().read());
    } finally {
      server.close();
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void close_whileWaiting_stopsServer() throws Exception {
    HttpFileServer server = HttpFileServer.bind(httpBuilder(root).build());

    assertTrue(server.localPort() > 0);
    assertTrue(server.isRunning());
    Future<?> future = startAsync(server);
    server.close();

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
    assertEquals(-1, server.localPort());
  }

  @Test
  void bind_missingRoot_throwsIOException() {
    RunConfig config = httpBuilder(tempDir.resolve("missing")).build();

    IOException ex = assertThrows(IOException.class, () -> HttpFileServer.bind(config));

    assertTrue(ex.getMessage().contains("Web root not found"), ex.getMessage());
  }
}
