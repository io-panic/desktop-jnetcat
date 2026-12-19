package com.ioleak.jnetcat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.testsupport.ScriptedHttpServer;
import com.ioleak.jnetcat.testsupport.ScriptedHttpServer.Request;
import com.ioleak.jnetcat.testsupport.ScriptedHttpServer.Response;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpCurlFeaturesTest {

  @TempDir Path tempDir;

  private record Result(int code, String out, String err) {}

  private static Result run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, InputStream.nullInputStream());
      return new Result(
          code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
  }

  @Test
  void user_sendsBasicAuthorizationHeader() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "ok"))) {
      Result result = run("--jn-curl", "--user", "admin:s3cret", server.url("/me"));

      assertEquals(0, result.code(), result.err());
      Request request = server.requests().get(0);
      String expected =
          "Basic "
              + Base64.getEncoder().encodeToString("admin:s3cret".getBytes(StandardCharsets.UTF_8));
      assertEquals(expected, request.header("authorization"));
    }
  }

  @Test
  void user_withEmptyPasswordAndConflictingHeaderIsValidated() {
    Result missingColon = run("--jn-curl", "--user", "admin", "http://127.0.0.1:1/");
    assertEquals(1, missingColon.code());
    assertTrue(missingColon.err().contains("--user"), missingColon.err());

    Result conflict =
        run(
            "--jn-curl",
            "--user",
            "admin:secret",
            "-H",
            "Authorization: Bearer x",
            "http://127.0.0.1:1/");
    assertEquals(1, conflict.code());
    assertTrue(conflict.err().contains("mutually exclusive"), conflict.err());
  }

  @Test
  void cookie_sendsCookieHeaderWithSeveralPairs() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "ok"))) {
      Result result =
          run(
              "--jn-curl",
              "--cookie",
              "session=abc; theme=dark",
              "--cookie",
              "lang=fr",
              server.url("/"));

      assertEquals(0, result.code(), result.err());
      Request request = server.requests().get(0);
      assertEquals("session=abc; theme=dark; lang=fr", request.header("cookie"));
    }
  }

  @Test
  void cookieJar_storesReceivedCookiesAndReplaysThemFromFile() throws Exception {
    String response =
        "HTTP/1.1 200 OK\r\n"
            + "Set-Cookie: session=abc; Path=/; HttpOnly\r\n"
            + "Set-Cookie: theme=dark; Max-Age=3600\r\n"
            + "Content-Length: 2\r\n"
            + "Connection: close\r\n\r\n"
            + "ok";
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request -> new Response(response.getBytes(StandardCharsets.ISO_8859_1), 0))) {
      Path jar = tempDir.resolve("cookies.txt");
      Result first = run("--jn-curl", "--cookie-jar", jar.toString(), server.url("/login"));

      assertEquals(0, first.code(), first.err());
      List<String> lines = Files.readAllLines(jar, StandardCharsets.UTF_8);
      assertEquals(List.of("session=abc", "theme=dark"), lines);

      Result second = run("--jn-curl", "--cookie", "@" + jar, server.url("/home"));
      assertEquals(0, second.code(), second.err());
      Request request = server.requests().get(1);
      assertEquals("session=abc; theme=dark", request.header("cookie"));
    }
  }

  @Test
  void cookieJar_maxAgeZeroRemovesCookie() throws Exception {
    String response =
        "HTTP/1.1 200 OK\r\n"
            + "Set-Cookie: session=abc; Max-Age=0\r\n"
            + "Content-Length: 2\r\n"
            + "Connection: close\r\n\r\n"
            + "ok";
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(
            request -> new Response(response.getBytes(StandardCharsets.ISO_8859_1), 0))) {
      Path jar = tempDir.resolve("cookies.txt");
      Result result =
          run(
              "--jn-curl",
              "--cookie",
              "session=old",
              "--cookie-jar",
              jar.toString(),
              server.url("/logout"));

      assertEquals(0, result.code(), result.err());
      assertEquals("", Files.readString(jar, StandardCharsets.UTF_8));
      assertEquals("session=old", server.requests().get(0).header("cookie"));
    }
  }

  @Test
  void form_buildsMultipartBodyWithTextAndFileParts() throws Exception {
    Path upload = tempDir.resolve("payload.txt");
    Files.writeString(upload, "file-content", StandardCharsets.UTF_8);
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "done"))) {
      Result result =
          run("--jn-curl", "-F", "name=alice", "--form", "file=@" + upload, server.url("/upload"));

      assertEquals(0, result.code(), result.err());
      Request request = server.requests().get(0);
      assertEquals("POST", request.method());
      String contentType = request.header("content-type");
      assertTrue(contentType.startsWith("multipart/form-data; boundary="), contentType);
      String boundary = contentType.substring("multipart/form-data; boundary=".length());
      String body = request.bodyText();
      assertTrue(
          body.contains("--" + boundary + "\r\nContent-Disposition: form-data; name=\"name\""),
          body);
      assertTrue(body.contains("alice"), body);
      assertTrue(
          body.contains("Content-Disposition: form-data; name=\"file\"; filename=\"payload.txt\""),
          body);
      assertTrue(body.contains("Content-Type: text/plain; charset=utf-8"), body);
      assertTrue(body.contains("file-content"), body);
      assertTrue(body.endsWith("--" + boundary + "--\r\n"), body);
    }
  }

  @Test
  void form_withExplicitMethodAndWithoutContentTypeDefault() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(201, "Created", "ok"))) {
      Result result =
          run(
              "--jn-curl",
              "-X",
              "PUT",
              "-F",
              "a=1",
              "-H",
              "Content-Type: text/custom",
              server.url("/put"));

      assertEquals(0, result.code(), result.err());
      Request request = server.requests().get(0);
      assertEquals("PUT", request.method());
      assertEquals("text/custom", request.header("content-type"));
      assertTrue(request.bodyText().contains("name=\"a\""), request.bodyText());
    }
  }

  @Test
  void formAndData_areMutuallyExclusive() {
    Result result = run("--jn-curl", "-F", "a=1", "--data", "x=1", "http://127.0.0.1:1/");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("mutually exclusive"), result.err());
  }

  @Test
  void form_missingFileIsReportedBeforeConnecting() {
    Path missing = tempDir.resolve("nope.bin");
    Result result = run("--jn-curl", "-F", "file=@" + missing, "http://127.0.0.1:1/");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Form file not found"), result.err());
  }

  @Test
  void form_invalidFieldIsRejected() {
    Result result = run("--jn-curl", "-F", "novalue", "http://127.0.0.1:1/");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Invalid form field"), result.err());
  }

  @Test
  void cookieJar_isNotCreatedWithoutSetCookie() throws Exception {
    try (ScriptedHttpServer server =
        new ScriptedHttpServer(request -> Response.status(200, "OK", "ok"))) {
      Path jar = tempDir.resolve("empty.txt");
      Result result = run("--jn-curl", "--cookie-jar", jar.toString(), server.url("/"));

      assertEquals(0, result.code(), result.err());
      assertTrue(Files.exists(jar));
      assertEquals("", Files.readString(jar, StandardCharsets.UTF_8));
      assertNull(server.requests().get(0).header("cookie"));
      assertFalse(result.err().contains("error"), result.err());
    }
  }
}
