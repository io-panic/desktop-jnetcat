package com.ioleak.jnetcat.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.HttpClientOptions;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class HttpCurlCliTest {

  private final CliParser parser = new CliParser();

  private RunConfig config(String... args) {
    CliOptions options = parser.parse(args);
    RunConfig.Builder builder = RunConfig.builder();
    options.applyTo(builder);
    return builder.build();
  }

  private CliException applyError(String... args) {
    CliOptions options = parser.parse(args);
    return assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
  }

  @Test
  void defaults_areGetToHttpUrl() {
    RunConfig config = config("--jn-curl", "http://example.com");

    assertEquals(Mode.HTTP_CLIENT, config.mode());
    assertTrue(config.isHttpClient());
    HttpClientOptions http = config.http();
    assertEquals(URI.create("http://example.com/"), http.url());
    assertEquals("GET", http.method());
    assertEquals(HttpClientOptions.BodyKind.NONE, http.body().kind());
    assertTrue(http.headers().isEmpty());
    assertFalse(http.includeHeaders());
    assertFalse(http.silent());
    assertFalse(http.followRedirects());
    assertEquals(HttpClientOptions.DEFAULT_MAX_REDIRECTS, http.maxRedirects());
    assertNull(http.timeout());
  }

  @Test
  void urlWithoutScheme_defaultsToHttpAndKeepsPathQuery() {
    assertEquals(
        URI.create("http://example.com/path?x=1"),
        config("--jn-curl", "example.com/path?x=1#fragment").http().url());
    assertEquals(
        URI.create("http://example.com/?x=1"), config("--jn-curl", "example.com?x=1").http().url());
    assertEquals(
        URI.create("https://example.com/a/b"),
        config("--jn-curl", "https://example.com/a/b").http().url());
  }

  @Test
  void dataDefaultsMethodToPost() {
    HttpClientOptions http = config("--jn-curl", "--data", "a=1&b=2", "http://h/api").http();

    assertEquals("POST", http.method());
    assertEquals(HttpClientOptions.BodyKind.TEXT, http.body().kind());
    assertEquals("a=1&b=2", http.body().text());
  }

  @Test
  void explicitMethodOverridesBodyDefault() {
    HttpClientOptions put =
        config("--jn-curl", "-X", "put", "--data-binary", "{\"a\":1}", "http://h/api").http();
    assertEquals("PUT", put.method());
    assertEquals("{\"a\":1}", put.body().text());

    HttpClientOptions attached = config("--jn-curl", "-XDELETE", "http://h/api").http();
    assertEquals("DELETE", attached.method());
    assertEquals(HttpClientOptions.BodyKind.NONE, attached.body().kind());

    HttpClientOptions longForm = config("--jn-curl", "--request=PATCH", "http://h/api").http();
    assertEquals("PATCH", longForm.method());

    assertEquals("POST", config("--jn-curl", "-X", "POST", "http://h/").http().method());
  }

  @Test
  void repeatedDataValues_areJoinedWithAmpersand() {
    HttpClientOptions http =
        config("--jn-curl", "--data", "a=1", "--data-binary", "b=2", "http://h/").http();

    assertEquals(HttpClientOptions.BodyKind.TEXT, http.body().kind());
    assertEquals("a=1&b=2", http.body().text());
  }

  @Test
  void dataFileAndStdin_areDetected() {
    HttpClientOptions file =
        config("--jn-curl", "--data-binary", "@payload.bin", "http://h/").http();
    assertEquals(HttpClientOptions.BodyKind.FILE, file.body().kind());
    assertEquals(Path.of("payload.bin"), file.body().file());

    HttpClientOptions atFile = config("--jn-curl", "--data", "@input.txt", "http://h/").http();
    assertEquals(HttpClientOptions.BodyKind.FILE, atFile.body().kind());
    assertEquals(Path.of("input.txt"), atFile.body().file());

    HttpClientOptions stdin = config("--jn-curl", "--data-binary", "@-", "http://h/").http();
    assertEquals(HttpClientOptions.BodyKind.STDIN, stdin.body().kind());

    assertEquals(
        HttpClientOptions.BodyKind.NONE, config("--jn-curl", "http://h/").http().body().kind());
  }

  @Test
  void fileOrStdinData_cannotBeCombinedWithOtherDataOptions() {
    CliException fileError =
        applyError("--jn-curl", "--data-binary", "@a.bin", "--data", "b=2", "http://h/");
    assertTrue(fileError.getMessage().contains("cannot be combined"), fileError.getMessage());

    CliException stdinError = applyError("--jn-curl", "--data", "@-", "--data", "b=2", "http://h/");
    assertTrue(stdinError.getMessage().contains("cannot be combined"), stdinError.getMessage());
  }

  @Test
  void headers_areParsedInOrderAndMayRepeat() {
    HttpClientOptions http =
        config(
                "--jn-curl",
                "-H",
                "X-One: 1",
                "--header",
                "Content-Type: application/json",
                "-H",
                "X-One: 2",
                "-HAuthorization: Bearer t",
                "http://h/")
            .http();

    assertEquals(
        List.of(
            new HttpClientOptions.Header("X-One", "1"),
            new HttpClientOptions.Header("Content-Type", "application/json"),
            new HttpClientOptions.Header("X-One", "2"),
            new HttpClientOptions.Header("Authorization", "Bearer t")),
        http.headers());
  }

  @Test
  void invalidHeaders_areRejected() {
    assertTrue(
        applyError("--jn-curl", "-H", "nocolon", "http://h/")
            .getMessage()
            .contains("Invalid header"));
    assertTrue(
        applyError("--jn-curl", "-H", "Host: example.com", "http://h/")
            .getMessage()
            .contains("managed by the HTTP client"));
    assertTrue(
        applyError("--jn-curl", "-H", "Content-Length: 5", "http://h/")
            .getMessage()
            .contains("managed by the HTTP client"));
    assertTrue(
        applyError("--jn-curl", "-H", "X-Test: a\r\nInjected: b", "http://h/")
            .getMessage()
            .contains("control character"));
    assertTrue(
        applyError("--jn-curl", "-H", "X-Empty:", "http://h/")
            .getMessage()
            .contains("requires a value"));
  }

  @Test
  void includeHeadSilentFollowAndTimeout_mapToOptions() {
    HttpClientOptions include =
        config(
                "--jn-curl",
                "-L",
                "--include",
                "--silent",
                "--max-redirs",
                "3",
                "--timeout",
                "250ms",
                "http://h/")
            .http();
    assertTrue(include.includeHeaders());
    assertTrue(include.silent());
    assertTrue(include.followRedirects());
    assertEquals(3, include.maxRedirects());
    assertEquals(Duration.ofMillis(250), include.timeout());

    HttpClientOptions head = config("--jn-curl", "--head", "http://h/").http();
    assertEquals("HEAD", head.method());
    assertTrue(head.includeHeaders());

    HttpClientOptions grouped = config("--jn-curl", "-Lv", "http://h/").http();
    assertTrue(grouped.followRedirects());

    HttpClientOptions noTimeout = config("--jn-curl", "--timeout", "0", "http://h/").http();
    assertNull(noTimeout.timeout());
  }

  @Test
  void headConflictsWithNonHeadRequest() {
    CliException ex = applyError("--jn-curl", "--head", "-X", "POST", "http://h/");
    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void outputAndAppend_mapToOutputOptions() {
    RunConfig config = config("--jn-curl", "-o", "out-body.bin", "--append-output", "http://h/");

    assertEquals(Path.of("out-body.bin"), config.output().outputFile());
    assertTrue(config.output().append());
  }

  @Test
  void waitMapsConnectTimeout() {
    RunConfig config = config("--jn-curl", "-w", "2", "http://h/");

    assertEquals(Duration.ofSeconds(2), config.timing().connectTimeout());
  }

  @Test
  void tlsAliases_mapToTlsConfigWithoutEnablingSsl() {
    RunConfig insecure = config("--jn-curl", "--insecure", "https://h/");
    assertFalse(insecure.tls().enabled());
    assertFalse(insecure.tls().verify());

    RunConfig noverify = config("--jn-curl", "--ssl-noverify", "https://h/");
    assertFalse(noverify.tls().verify());

    RunConfig cacert = config("--jn-curl", "--cacert", "lab.pem", "https://h/");
    assertFalse(cacert.tls().enabled());
    assertTrue(cacert.tls().verify());
    assertEquals(Path.of("lab.pem"), cacert.tls().trustFile());

    RunConfig clientCert =
        config("--jn-curl", "--ssl-cert", "c.pem", "--ssl-key", "k.pem", "https://h/");
    assertEquals(Path.of("c.pem"), clientCert.tls().certFile());
    assertEquals(Path.of("k.pem"), clientCert.tls().keyFile());
  }

  @Test
  void proxyOptions_httpAllowedSocksRejected() {
    RunConfig config =
        config("--jn-curl", "--proxy", "corp:8080", "--proxy-auth", "u:p", "http://h/");
    assertTrue(config.proxy().enabled());
    assertEquals("corp", config.proxy().host());
    assertEquals(8080, config.proxy().port());
    assertEquals("u", config.proxy().username());

    CliException socks =
        applyError("--jn-curl", "--proxy", "corp:1080", "--proxy-type", "socks5", "http://h/");
    assertTrue(socks.getMessage().contains("HTTP proxy only"), socks.getMessage());

    CliException auth = applyError("--jn-curl", "--proxy-auth", "u:p", "http://h/");
    assertTrue(auth.getMessage().contains("requires --proxy"), auth.getMessage());
  }

  @Test
  void urlErrors_areReported() {
    assertTrue(applyError("--jn-curl").getMessage().contains("requires a URL"));
    assertTrue(
        applyError("--jn-curl", "http://a/", "http://b/")
            .getMessage()
            .contains("single URL argument"));
    assertTrue(
        applyError("--jn-curl", "ftp://example.com/")
            .getMessage()
            .contains("Unsupported URL scheme"));
    assertTrue(
        applyError("--jn-curl", "http://u:p@example.com/")
            .getMessage()
            .contains("credentials in the URL"));
    assertTrue(applyError("--jn-curl", "exa mple.com").getMessage().contains("Invalid URL"));
    assertTrue(applyError("--jn-curl", "http://").getMessage().contains("Invalid URL"));
  }

  @Test
  void invalidMethodAndLimits_areRejected() {
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"--jn-curl", "-X", "GE T", "http://h/"}))
            .getMessage()
            .contains("Invalid method"));
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"--jn-curl", "--max-redirs", "200", "http://h/"}))
            .getMessage()
            .contains("--max-redirs"));
  }

  @Test
  void unsupportedNcatOptions_areRejectedWithClearMessage() {
    assertTrue(applyError("--jn-curl", "-u", "http://h/").getMessage().contains("-u/--udp"));
    assertTrue(applyError("--jn-curl", "-4", "http://h/").getMessage().contains("-4/-6"));
    assertTrue(applyError("--jn-curl", "-n", "http://h/").getMessage().contains("-n/--nodns"));
    assertTrue(applyError("--jn-curl", "-k", "http://h/").getMessage().contains("-k/--keep-open"));
    assertTrue(
        applyError("--jn-curl", "-m", "2", "http://h/").getMessage().contains("-m/--max-conns"));
    assertTrue(
        applyError("--jn-curl", "-I", "4096", "http://h/")
            .getMessage()
            .contains("-I/--receive-buffer"));
    assertTrue(
        applyError("--jn-curl", "-O", "4096", "http://h/")
            .getMessage()
            .contains("-O/--send-buffer"));
    assertTrue(
        applyError("--jn-curl", "-s", "127.0.0.1", "http://h/")
            .getMessage()
            .contains("-s/--source"));
    assertTrue(
        applyError("--jn-curl", "-p", "1234", "http://h/")
            .getMessage()
            .contains("-p/--source-port"));
    assertTrue(
        applyError("--jn-curl", "-i", "1s", "http://h/")
            .getMessage()
            .contains("-i/--idle-timeout"));
    assertTrue(
        applyError("--jn-curl", "-d", "1s", "http://h/").getMessage().contains("-d/--delay"));
    assertTrue(applyError("--jn-curl", "-q", "1s", "http://h/").getMessage().contains("-q"));
    assertTrue(applyError("--jn-curl", "-C", "http://h/").getMessage().contains("-C/--crlf"));
    assertTrue(
        applyError("--jn-curl", "--recv-only", "http://h/").getMessage().contains("--recv-only"));
    assertTrue(
        applyError("--jn-curl", "-x", "dump.hex", "http://h/")
            .getMessage()
            .contains("-x/--hex-dump"));
    assertTrue(
        applyError("--jn-curl", "--jn-format", "hex", "http://h/")
            .getMessage()
            .contains("--jn-format"));
    assertTrue(
        applyError("--jn-curl", "-W", "10", "http://h/").getMessage().contains("-W/--recv-limit"));
    assertTrue(
        applyError("--jn-curl", "--ssl", "--ssl-noverify", "http://h/")
            .getMessage()
            .contains("--ssl"));
    assertTrue(
        applyError("--jn-curl", "--ssl-servername", "x", "http://h/")
            .getMessage()
            .contains("--ssl-servername"));
    assertTrue(
        applyError("--jn-curl", "--ssl-alpn", "h2", "http://h/")
            .getMessage()
            .contains("--ssl-alpn"));
    assertTrue(
        applyError("--jn-curl", "--jn-tls-info", "http://h/")
            .getMessage()
            .contains("--jn-tls-info"));
  }

  @Test
  void jnCurlIsMutuallyExclusiveWithOtherModes() {
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"--jn-http", "--jn-curl", "http://h/"}))
            .getMessage()
            .contains("mutually exclusive"));
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"-l", "--jn-curl", "http://h/"}))
            .getMessage()
            .contains("mutually exclusive"));
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"-z", "--jn-curl", "http://h/"}))
            .getMessage()
            .contains("mutually exclusive"));
  }

  @Test
  void emptyInlineData_isAnEmptyBody() {
    HttpClientOptions http = config("--jn-curl", "--data=", "http://h/").http();

    assertEquals("POST", http.method());
    assertEquals(HttpClientOptions.BodyKind.TEXT, http.body().kind());
    assertEquals("", http.body().text());
  }

  @Test
  void profileModeHttpClientWithoutUrl_isRejectedAtBuild() {
    RunConfig.Builder builder = RunConfig.builder().mode(Mode.HTTP_CLIENT);

    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, builder::build);
    assertNotNull(ex.getMessage());
    assertTrue(ex.getMessage().contains("requires a URL"), ex.getMessage());
  }
}
