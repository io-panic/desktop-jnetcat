package com.ioleak.jnetcat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.http.HttpFileServer;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.ScriptedHttpServer;
import com.ioleak.jnetcat.testsupport.ScriptedHttpServer.Request;
import com.ioleak.jnetcat.testsupport.ScriptedHttpServer.Response;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpCurlTest {

  @TempDir Path tempDir;

  private record Result(int code, String out, String err) {}

  private static Result run(InputStream stdin, String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();

    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, stdin);
      return new Result(
          code,
          out.toString(StandardCharsets.UTF_8),
          err.size() == 0 ? "" : err.toString(StandardCharsets.UTF_8));
    }
  }

  private static Result run(String... args) {
    return run(InputStream.nullInputStream(), args);
  }

  @Test
  void get_printsBodyOnStdoutAndStatusLineOnStderr() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "hello world"))) {
      Result result = run("--jn-curl", server.url("/hi"));

      assertEquals(0, result.code(), result.err());
      assertEquals("hello world", result.out());
      assertTrue(result.err().contains("HTTP/1.1 200 OK"), result.err());

      assertEquals(1, server.requests().size());
      Request request = server.requests().get(0);
      assertEquals("GET", request.method());
      assertEquals("/hi", request.target());
      assertTrue(request.header("user-agent").startsWith("jnetcat/"), request.header("user-agent"));
      assertEquals("*/*", request.header("accept"));
      assertEquals("identity", request.header("accept-encoding"));
    }
  }

  @Test
  void notFound_returnsExitCodeOneAndStatusOnStderr() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(404, "Not Found", "missing"))) {
      Result result = run("--jn-curl", server.url("/missing"));

      assertEquals(1, result.code());
      assertEquals("missing", result.out());
      assertTrue(result.err().contains("HTTP/1.1 404 Not Found"), result.err());
    }
  }

  @Test
  void silent_hidesStatusLineButStillFailsWithExitCodeOne() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(500, "Internal Server Error", "boom"))) {
      Result result = run("--jn-curl", "--silent", server.url("/boom"));

      assertEquals(1, result.code());
      assertEquals("boom", result.out());
      assertEquals("", result.err());
    }
  }

  @Test
  void include_printsStatusLineAndHeadersBeforeBody() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200,
                    "OK",
                    "hello world",
                    Map.of("Content-Type", "text/plain", "X-Test", "yes")))) {
      Result result = run("--jn-curl", "--include", server.url("/hi"));

      assertEquals(0, result.code(), result.err());
      assertEquals("", result.err());
      assertTrue(result.out().startsWith("HTTP/1.1 200 OK\r\n"), result.out());
      assertTrue(result.out().contains("Content-Type: text/plain\r\n"), result.out());
      assertTrue(result.out().contains("X-Test: yes\r\n"), result.out());
      assertTrue(result.out().endsWith("\r\n\r\nhello world"), result.out());
    }
  }

  @Test
  void head_printsHeadersOnlyAndSendsHeadMethod() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.of(
                    "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 11\r\n"
                        + "Connection: close\r\n\r\n"))) {
      Result result = run("--jn-curl", "--head", server.url("/hi"));

      assertEquals(0, result.code(), result.err());
      assertTrue(result.out().startsWith("HTTP/1.1 200 OK\r\n"), result.out());
      assertTrue(result.out().contains("Content-Length: 11\r\n"), result.out());
      assertTrue(result.out().endsWith("\r\n\r\n"), result.out());
      assertFalse(result.out().contains("hello"), result.out());
      assertEquals("HEAD", server.requests().get(0).method());
    }
  }

  @Test
  void postData_sendsFormBodyAndMethod() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200,
                    "OK",
                    request.method()
                        + "|"
                        + request.bodyText()
                        + "|"
                        + request.header("content-type")))) {
      Result result = run("--jn-curl", "--data", "a=1&b=2", server.url("/form"));

      assertEquals(0, result.code(), result.err());
      assertEquals("POST|a=1&b=2|application/x-www-form-urlencoded", result.out());
      assertEquals("POST", server.requests().get(0).method());
    }
  }

  @Test
  void multipleDataValues_areJoinedWithAmpersand() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", request.bodyText()))) {
      Result result = run("--jn-curl", "--data", "a=1", "--data", "b=2", server.url("/form"));

      assertEquals(0, result.code(), result.err());
      assertEquals("a=1&b=2", result.out());
    }
  }

  @Test
  void putDataBinaryFromFile_streamsExactBytesWithContentLength() throws Exception {
    byte[] payload = new byte[] {0x00, 0x01, 0x02, 0x41, 0x42, (byte) 0xFF};
    Path file = Files.write(tempDir.resolve("payload.bin"), payload);
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200,
                    "OK",
                    request.method()
                        + "|"
                        + request.body().length
                        + "|"
                        + request.header("content-length")))) {
      Result result =
          run("--jn-curl", "-X", "PUT", "--data-binary", "@" + file, server.url("/upload"));

      assertEquals(0, result.code(), result.err());
      assertEquals("PUT|6|6", result.out());
      Request request = server.requests().get(0);
      assertEquals("PUT", request.method());
      assertArrayEquals(payload, request.body());
    }
  }

  @Test
  void dataBinaryFromStdin_isStreamedChunked() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200, "OK", request.bodyText() + "|" + request.header("transfer-encoding")))) {
      Result result =
          run(
              new ByteArrayInputStream("hello stdin".getBytes(StandardCharsets.UTF_8)),
              "--jn-curl",
              "--data-binary",
              "@-",
              server.url("/stdin"));

      assertEquals(0, result.code(), result.err());
      String[] parts = result.out().split("\\|", -1);
      assertEquals("hello stdin", parts[0]);
      assertTrue(
          parts.length > 1 && parts[1] != null && parts[1].toLowerCase().contains("chunked"),
          result.out());
    }
  }

  @Test
  void customHeaders_overrideDefaults() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200, "OK", request.header("user-agent") + "|" + request.header("x-test")))) {
      Result result =
          run(
              "--jn-curl",
              "-H",
              "User-Agent: custom/1",
              "--header",
              "X-Test: abc",
              server.url("/headers"));

      assertEquals(0, result.code(), result.err());
      assertEquals("custom/1|abc", result.out());
      Request request = server.requests().get(0);
      assertEquals("identity", request.header("accept-encoding"));
      assertEquals("*/*", request.header("accept"));
    }
  }

  @Test
  void redirects_areNotFollowedByDefault() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                request.target().equals("/start")
                    ? Response.status(302, "Found", "redirecting", Map.of("Location", "/final"))
                    : Response.status(200, "OK", "final-body"))) {
      Result result = run("--jn-curl", server.url("/start"));

      assertEquals(0, result.code(), result.err());
      assertEquals("redirecting", result.out());
      assertTrue(result.err().contains("302"), result.err());
      assertEquals(1, server.requests().size());
    }
  }

  @Test
  void followLocation_followsRelativeRedirect() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                request.target().equals("/start")
                    ? Response.status(302, "Found", "", Map.of("Location", "/final"))
                    : Response.status(200, "OK", "final-body"))) {
      Result result = run("--jn-curl", "-L", server.url("/start"));

      assertEquals(0, result.code(), result.err());
      assertEquals("final-body", result.out());
      assertTrue(result.err().contains("HTTP/1.1 200 OK"), result.err());
      assertEquals(2, server.requests().size());
      assertEquals("/start", server.requests().get(0).target());
      assertEquals("/final", server.requests().get(1).target());
      assertEquals("GET", server.requests().get(1).method());
    }
  }

  private Result followRedirectWithMethod(int status, String reason) throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                switch (request.target()) {
                  case "/start" ->
                      Response.status(status, reason, "", Map.of("Location", "/final"));
                  case "/final" ->
                      Response.status(200, "OK", request.method() + "|" + request.bodyText());
                  default -> Response.status(404, "Not Found", "");
                })) {
      return run("--jn-curl", "-L", "--data", "x=1", server.url("/start"));
    }
  }

  @Test
  void redirect302_turnsPostIntoGetWithoutBody() throws Exception {
    Result result = followRedirectWithMethod(302, "Found");

    assertEquals(0, result.code(), result.err());
    assertEquals("GET|", result.out());
  }

  @Test
  void redirect303_turnsPostIntoGetWithoutBody() throws Exception {
    Result result = followRedirectWithMethod(303, "See Other");

    assertEquals(0, result.code(), result.err());
    assertEquals("GET|", result.out());
  }

  @Test
  void redirect307_keepsMethodAndBody() throws Exception {
    Result result = followRedirectWithMethod(307, "Temporary Redirect");

    assertEquals(0, result.code(), result.err());
    assertEquals("POST|x=1", result.out());
  }

  @Test
  void redirect308_keepsMethodAndBody() throws Exception {
    Result result = followRedirectWithMethod(308, "Permanent Redirect");

    assertEquals(0, result.code(), result.err());
    assertEquals("POST|x=1", result.out());
  }

  @Test
  void tooManyRedirects_failsWithExitCodeOne() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request -> Response.status(302, "Found", "", Map.of("Location", request.target())))) {
      Result result = run("--jn-curl", "-L", "--max-redirs", "2", server.url("/loop"));

      assertEquals(1, result.code());
      assertTrue(result.err().contains("Too many redirects"), result.err());
    }
  }

  @Test
  void chunkedResponse_isDecoded() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.of(
                    "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                        + "5\r\nhello\r\n6\r\n world\r\n0\r\n\r\n"))) {
      Result result = run("--jn-curl", server.url("/chunked"));

      assertEquals(0, result.code(), result.err());
      assertEquals("hello world", result.out());
    }
  }

  @Test
  void timeout_returnsExitCodeOne() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "late").delayed(1500))) {
      Result result = run("--jn-curl", "--timeout", "200ms", server.url("/slow"));

      assertEquals(1, result.code());
      assertTrue(result.err().contains("timed out"), result.err());
    }
  }

  @Test
  void connectionRefused_returnsExitCodeOne() throws Exception {
    int unusedPort;
    try (ServerSocket probe = new ServerSocket(0)) {
      unusedPort = probe.getLocalPort();
    }

    Result result = run("--jn-curl", "http://127.0.0.1:" + unusedPort + "/");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("error:"), result.err());
  }

  @Test
  void outputFile_streamsBodyAndSupportsAppend() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request ->
                Response.status(
                    200, "OK", request.target().equals("/one") ? "chunk-one" : "chunk-two"))) {
      Path output = tempDir.resolve("nested").resolve("body.bin");

      Result first = run("--jn-curl", "-o", output.toString(), server.url("/one"));
      assertEquals(0, first.code(), first.err());
      assertEquals("", first.out());
      assertTrue(first.err().contains("HTTP/1.1 200 OK"), first.err());
      assertEquals("chunk-one", Files.readString(output, StandardCharsets.UTF_8));

      Result second =
          run("--jn-curl", "--append-output", "-o", output.toString(), server.url("/two"));
      assertEquals(0, second.code(), second.err());
      assertEquals("", second.out());
      assertEquals("chunk-onechunk-two", Files.readString(output, StandardCharsets.UTF_8));
    }
  }

  @Test
  void missingDataFile_returnsConfigError() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "x"))) {
      Result result =
          run("--jn-curl", "--data-binary", "@does-not-exist.bin", server.url("/upload"));

      assertEquals(1, result.code());
      assertTrue(result.err().contains("Data file not found"), result.err());
    }
  }

  @Test
  void missingUrl_returnsError() {
    Result result = run("--jn-curl");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("requires a URL"), result.err());
  }

  @Test
  void help_listsJnCurl() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("--jn-curl"), result.out());
    assertTrue(result.out().contains("--data-binary"), result.out());
  }

  private static HttpFileServer startTlsFileServer(Path root) throws IOException {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("127.0.0.1")
            .port(0)
            .serverKind(ServerKind.HTTP)
            .keepListening(true)
            .httpRoot(root)
            .ssl(true)
            .sslCert(TlsFixtures.cert())
            .sslKey(TlsFixtures.key())
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .build();
    HttpFileServer server = HttpFileServer.bind(config);
    Thread thread =
        new Thread(
            () -> {
              try {
                server.start();
              } catch (IOException ignored) {
                // Test server stops when closed
              }
            },
            "tls-http-server");
    thread.setDaemon(true);
    thread.start();
    return server;
  }

  @Test
  void httpsWithInsecure_fetchesBody() throws Exception {
    Path root = Files.createDirectories(tempDir.resolve("tls-root"));
    Files.writeString(root.resolve("hello.txt"), "hello world", StandardCharsets.UTF_8);
    HttpFileServer server = startTlsFileServer(root);
    try {
      Result result =
          run("--jn-curl", "--insecure", "https://127.0.0.1:" + server.localPort() + "/hello.txt");

      assertEquals(0, result.code(), result.err());
      assertEquals("hello world", result.out());
    } finally {
      server.close();
    }
  }

  @Test
  void httpsWithCacert_verifiesAgainstTrustFile() throws Exception {
    Path root = Files.createDirectories(tempDir.resolve("tls-root"));
    Files.writeString(root.resolve("hello.txt"), "hello world", StandardCharsets.UTF_8);
    HttpFileServer server = startTlsFileServer(root);
    try {
      Result result =
          run(
              "--jn-curl",
              "--cacert",
              TlsFixtures.cert().toString(),
              "https://127.0.0.1:" + server.localPort() + "/hello.txt");

      assertEquals(0, result.code(), result.err());
      assertEquals("hello world", result.out());
    } finally {
      server.close();
    }
  }

  @Test
  void httpsWithoutTrust_failsWithTlsError() throws Exception {
    Path root = Files.createDirectories(tempDir.resolve("tls-root"));
    Files.writeString(root.resolve("hello.txt"), "hello world", StandardCharsets.UTF_8);
    HttpFileServer server = startTlsFileServer(root);
    try {
      Result result = run("--jn-curl", "https://127.0.0.1:" + server.localPort() + "/hello.txt");

      assertEquals(1, result.code());
      assertTrue(result.err().contains("TLS"), result.err());
    } finally {
      server.close();
    }
  }
}
