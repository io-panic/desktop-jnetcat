package com.ioleak.jnetcat.config;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Settings of the HTTP request mode ({@code --jn-curl}): one request issued through the JDK {@code
 * java.net.http.HttpClient}. Timeouts, TLS and proxy settings stay in the main {@link RunConfig}
 * records so the existing options keep their meaning.
 */
public record HttpClientOptions(
    URI url,
    String method,
    Body body,
    List<Header> headers,
    boolean includeHeaders,
    boolean silent,
    boolean followRedirects,
    int maxRedirects,
    Duration timeout) {

  public static final int DEFAULT_MAX_REDIRECTS = 10;

  private static final String TOKEN = "[!#$%&'*+.^_`|~0-9A-Za-z-]+";
  private static final List<String> MANAGED_HEADERS =
      List.of("connection", "content-length", "expect", "host", "transfer-encoding", "upgrade");

  /** Where the request body comes from. */
  public enum BodyKind {
    NONE,
    TEXT,
    FILE,
    STDIN
  }

  /** Request body: nothing, a literal string, a streamed file or stdin (chunked). */
  public record Body(BodyKind kind, String text, Path file) {

    public Body {
      kind = kind == null ? BodyKind.NONE : kind;
      if (kind == BodyKind.FILE && file == null) {
        throw new IllegalArgumentException("request body file is required");
      }
      if (kind != BodyKind.FILE) {
        file = null;
      }
      if (kind != BodyKind.TEXT) {
        text = null;
      }
    }

    public static Body none() {
      return new Body(BodyKind.NONE, null, null);
    }

    public static Body text(String value) {
      return new Body(BodyKind.TEXT, value == null ? "" : value, null);
    }

    public static Body file(Path path) {
      return new Body(BodyKind.FILE, null, path);
    }

    public static Body stdin() {
      return new Body(BodyKind.STDIN, null, null);
    }

    public boolean present() {
      return kind != BodyKind.NONE;
    }
  }

  /** One request/response header ({@code Name: value}). */
  public record Header(String name, String value) {

    public Header {
      name = name == null ? "" : name.trim();
      value = value == null ? "" : value.trim();
      if (!name.matches(TOKEN)) {
        throw new IllegalArgumentException("Invalid HTTP header name '" + name + "'");
      }
      if (value.isEmpty()) {
        throw new IllegalArgumentException(
            "Header '" + name + "' requires a value (expected 'Name: value')");
      }
      if (containsControl(value)) {
        throw new IllegalArgumentException(
            "Header '" + name + "' contains a control character (CR, LF or NUL)");
      }
      if (MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
        throw new IllegalArgumentException(
            "Header '" + name + "' is managed by the HTTP client and cannot be set with --header");
      }
    }

    private static boolean containsControl(String text) {
      for (int index = 0; index < text.length(); index++) {
        char value = text.charAt(index);
        if (value < 0x20 || value == 0x7f) {
          return true;
        }
      }
      return false;
    }
  }

  public HttpClientOptions {
    if (url != null) {
      String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
      if (!scheme.equals("http") && !scheme.equals("https")) {
        throw new IllegalArgumentException(
            "URL must start with http:// or https:// (got: " + url + ")");
      }
      if (url.getHost() == null || url.getHost().isBlank()) {
        throw new IllegalArgumentException("URL has no host: " + url);
      }
    }
    method = method == null ? "GET" : method.trim().toUpperCase(Locale.ROOT);
    if (!method.matches("[A-Z][A-Z0-9-]*")) {
      throw new IllegalArgumentException("Invalid HTTP method '" + method + "'");
    }
    body = body == null ? Body.none() : body;
    headers = headers == null ? List.of() : List.copyOf(headers);
    if (maxRedirects < 0) {
      throw new IllegalArgumentException("max redirects must be >= 0 (got " + maxRedirects + ")");
    }
    if (timeout != null) {
      if (timeout.isNegative()) {
        throw new IllegalArgumentException("timeout must be >= 0");
      }
      if (timeout.isZero()) {
        timeout = null;
      }
    }
  }

  /** True when a URL was configured (the mode is enabled). */
  public boolean enabled() {
    return url != null;
  }

  public static HttpClientOptions disabled() {
    return new HttpClientOptions(
        null, "GET", Body.none(), List.of(), false, false, false, DEFAULT_MAX_REDIRECTS, null);
  }
}
