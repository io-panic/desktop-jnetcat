package com.ioleak.jnetcat.core.http;

import com.ioleak.jnetcat.JNetcat;
import com.ioleak.jnetcat.config.HttpClientOptions;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;

/**
 * One-shot HTTP request ({@code --jn-curl <url>}): methods GET, HEAD, POST, PUT and any other
 * token, literal or file/stdin body, {@code -F/--form} multipart bodies, streamed response body to
 * stdout or {@code -o}, optional header output ({@code --include}, {@code --head}), redirects with
 * a limit ({@code -L}), Basic authentication ({@code --user}), cookies ({@code --cookie} sent,
 * {@code --cookie-jar} written with the received {@code Set-Cookie} pairs) and a status line on
 * stderr (or in the output with {@code --include}). Built on the JDK {@code
 * java.net.http.HttpClient}; the exit code is 0 when the last status is below 400 and 1 otherwise.
 */
public final class HttpFetchTool {

  private static final Log LOG = Log.of(HttpFetchTool.class);
  private static final int BUFFER_SIZE = 8192;
  private static final String CRLF = "\r\n";
  private static final String BOUNDARY_PREFIX = "----jnetcat";

  private final RunConfig config;
  private final InputStream stdin;
  private final Map<String, String> cookies = new LinkedHashMap<>();

  public HttpFetchTool(RunConfig config, InputStream stdin) {
    if (!config.isHttpClient()) {
      throw new IllegalArgumentException("HttpFetchTool requires an HTTP request configuration");
    }
    this.config = config;
    this.stdin = stdin;
  }

  /**
   * Issues the request and writes the response.
   *
   * @return 0 when the final status is below 400, 1 when it is a 4xx/5xx error status
   */
  public int execute(PrintStream out, PrintStream err) throws IOException {
    HttpClientOptions options = config.http();
    if (!options.enabled()) {
      throw new IOException("HTTP request mode requires a URL");
    }
    HttpClientOptions.Body body = options.body();
    if (body.kind() == HttpClientOptions.BodyKind.FILE && !Files.isRegularFile(body.file())) {
      throw new IOException("Data file not found: " + body.file());
    }
    for (HttpClientOptions.Cookie cookie : options.cookies()) {
      cookies.put(cookie.name(), cookie.value());
    }

    HttpClient http = buildClient();
    try {
      int status = execute(http, options, out, err);
      return status >= 400 ? 1 : 0;
    } finally {
      Io.closeQuietly(http::shutdownNow);
    }
  }

  private HttpClient buildClient() throws IOException {
    HttpClient.Builder builder =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2)
            .followRedirects(HttpClient.Redirect.NEVER);

    int connectTimeoutMs = config.timing().connectTimeoutMs();
    if (connectTimeoutMs > 0) {
      builder.connectTimeout(Duration.ofMillis(connectTimeoutMs));
    }

    ProxyConfig proxy = config.proxy();
    if (proxy.enabled()) {
      builder.proxy(
          ProxySelector.of(InetSocketAddress.createUnresolved(proxy.host(), proxy.port())));
      if (proxy.hasAuth()) {
        String username = proxy.username();
        char[] password = proxy.password() == null ? new char[0] : proxy.password().toCharArray();
        builder.authenticator(
            new Authenticator() {
              @Override
              protected PasswordAuthentication getPasswordAuthentication() {
                if (getRequestorType() != RequestorType.PROXY) {
                  return null;
                }
                return new PasswordAuthentication(username, password);
              }
            });
      }
    }

    TlsConfig tls = config.tls();
    if (!tls.verify()
        || tls.trustFile() != null
        || tls.certFile() != null
        || tls.keyFile() != null) {
      builder.sslContext(TlsContexts.clientContext(tls));
    }
    if (!tls.ciphers().isEmpty()) {
      SSLParameters parameters = new SSLParameters();
      parameters.setCipherSuites(tls.ciphers().toArray(String[]::new));
      builder.sslParameters(parameters);
    }

    return builder.build();
  }

  private HttpRequest.BodyPublisher publisher(HttpClientOptions.Body body) throws IOException {
    return switch (body.kind()) {
      case NONE -> HttpRequest.BodyPublishers.noBody();
      case TEXT -> HttpRequest.BodyPublishers.ofString(body.text(), StandardCharsets.UTF_8);
      case FILE -> HttpRequest.BodyPublishers.ofFile(body.file());
      case STDIN -> HttpRequest.BodyPublishers.ofInputStream(() -> stdin);
    };
  }

  private static String newBoundary() {
    return BOUNDARY_PREFIX + UUID.randomUUID().toString().replace("-", "");
  }

  /** Builds the streamed {@code multipart/form-data} body from the {@code -F/--form} fields. */
  private static HttpRequest.BodyPublisher multipartPublisher(
      List<HttpClientOptions.FormPart> parts, String boundary) throws IOException {
    List<HttpRequest.BodyPublisher> publishers = new ArrayList<>();
    for (HttpClientOptions.FormPart part : parts) {
      StringBuilder head = new StringBuilder();
      head.append("--").append(boundary).append(CRLF);
      head.append("Content-Disposition: form-data; name=\"")
          .append(escapeQuoted(part.name()))
          .append('"');
      if (part.isFile()) {
        Path fileNamePath = part.file().getFileName();
        String fileName = fileNamePath == null ? "file" : fileNamePath.toString();
        head.append("; filename=\"")
            .append(escapeQuoted(sanitizeFileName(fileName)))
            .append('"')
            .append(CRLF);
        head.append("Content-Type: ").append(MimeTypes.forFileName(fileName)).append(CRLF);
        head.append(CRLF);
        publishers.add(
            HttpRequest.BodyPublishers.ofByteArray(
                head.toString().getBytes(StandardCharsets.UTF_8)));
        publishers.add(HttpRequest.BodyPublishers.ofFile(part.file()));
        publishers.add(
            HttpRequest.BodyPublishers.ofByteArray(CRLF.getBytes(StandardCharsets.US_ASCII)));
      } else {
        head.append(CRLF).append(CRLF);
        publishers.add(
            HttpRequest.BodyPublishers.ofByteArray(
                head.toString().getBytes(StandardCharsets.UTF_8)));
        publishers.add(HttpRequest.BodyPublishers.ofString(part.value(), StandardCharsets.UTF_8));
        publishers.add(
            HttpRequest.BodyPublishers.ofByteArray(CRLF.getBytes(StandardCharsets.US_ASCII)));
      }
    }
    publishers.add(
        HttpRequest.BodyPublishers.ofString(
            "--" + boundary + "--" + CRLF, StandardCharsets.US_ASCII));
    return HttpRequest.BodyPublishers.concat(publishers.toArray(HttpRequest.BodyPublisher[]::new));
  }

  private static String escapeQuoted(String text) {
    return text.replace("\\", "\\\\").replace("\"", "\\\"");
  }

  private static String sanitizeFileName(String name) {
    StringBuilder result = new StringBuilder(name.length());
    for (int index = 0; index < name.length(); index++) {
      char value = name.charAt(index);
      result.append(value < 0x20 || value == 0x7f ? '_' : value);
    }
    return result.toString();
  }

  private int execute(HttpClient http, HttpClientOptions options, PrintStream out, PrintStream err)
      throws IOException {
    URI uri = options.url();
    String method = options.method();
    boolean multipart = !options.formParts().isEmpty();
    String boundary = multipart ? newBoundary() : null;
    HttpRequest.BodyPublisher publisher =
        multipart ? multipartPublisher(options.formParts(), boundary) : publisher(options.body());
    boolean bodyPresent = multipart || options.body().present();
    boolean sendAuthorization = options.user() != null;
    List<HttpClientOptions.Header> headers = new ArrayList<>(options.headers());
    int redirects = 0;

    while (true) {
      HttpRequest request =
          buildRequest(
              uri, method, headers, options, publisher, bodyPresent, boundary, sendAuthorization);
      HttpResponse<InputStream> response;
      try {
        response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
      } catch (HttpConnectTimeoutException ex) {
        throw new IOException("Connection to " + authority(uri) + " timed out", ex);
      } catch (HttpTimeoutException ex) {
        throw new IOException(
            "HTTP request to " + uri + " timed out after " + formatDuration(options.timeout()), ex);
      } catch (UnresolvedAddressException ex) {
        throw new IOException("Cannot resolve host " + uri.getHost(), ex);
      } catch (SSLHandshakeException ex) {
        throw new IOException(
            "TLS handshake with "
                + authority(uri)
                + " failed ("
                + ex.getMessage()
                + "; use --insecure or --cacert <pem> for a lab certificate)",
            ex);
      } catch (SSLException ex) {
        throw new IOException(
            "TLS error with " + authority(uri) + " (" + ex.getMessage() + ")", ex);
      } catch (IOException ex) {
        throw new IOException("HTTP request to " + uri + " failed (" + describe(ex) + ")", ex);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        throw new IOException("HTTP request to " + uri + " interrupted", ex);
      }

      recordCookies(response);
      writeCookieJar(options);

      int status = response.statusCode();
      String statusLine = statusLine(response);
      LOG.debug("{} {} -> {}", method, uri, statusLine);

      String location = response.headers().firstValue("Location").orElse(null);
      if (options.followRedirects() && isRedirect(status) && location != null) {
        Io.closeQuietly(response.body());
        if (redirects >= options.maxRedirects()) {
          throw new IOException("Too many redirects (limit " + options.maxRedirects() + ")");
        }
        URI next = resolveRedirect(uri, location);
        if (!sameOrigin(uri, next)) {
          headers.removeIf(header -> header.name().equalsIgnoreCase("Authorization"));
          sendAuthorization = false;
        }
        if (dropsBody(status, method)) {
          if (!"HEAD".equals(method)) {
            method = "GET";
          }
          publisher = HttpRequest.BodyPublishers.noBody();
          bodyPresent = false;
          multipart = false;
          boundary = null;
          headers.removeIf(header -> header.name().equalsIgnoreCase("Content-Type"));
        }
        LOG.debug("Redirect {} {} -> {}", status, uri, next);
        uri = next;
        redirects++;
        continue;
      }

      writeResponse(out, err, options, response, statusLine);
      return status;
    }
  }

  private HttpRequest buildRequest(
      URI uri,
      String method,
      List<HttpClientOptions.Header> headers,
      HttpClientOptions options,
      HttpRequest.BodyPublisher publisher,
      boolean bodyPresent,
      String boundary,
      boolean sendAuthorization) {
    HttpRequest.Builder builder = HttpRequest.newBuilder(uri);
    if (options.timeout() != null) {
      builder.timeout(options.timeout());
    }
    for (HttpClientOptions.Header header :
        effectiveHeaders(headers, options, bodyPresent, boundary, sendAuthorization)) {
      builder.header(header.name(), header.value());
    }
    return builder.method(method, publisher).build();
  }

  private List<HttpClientOptions.Header> effectiveHeaders(
      List<HttpClientOptions.Header> custom,
      HttpClientOptions options,
      boolean bodyPresent,
      String boundary,
      boolean sendAuthorization) {
    Map<String, HttpClientOptions.Header> defaults = new LinkedHashMap<>();
    defaults.put(
        "user-agent", new HttpClientOptions.Header("User-Agent", "jnetcat/" + JNetcat.version()));
    defaults.put("accept", new HttpClientOptions.Header("Accept", "*/*"));
    defaults.put("accept-encoding", new HttpClientOptions.Header("Accept-Encoding", "identity"));
    if (bodyPresent) {
      String contentType =
          boundary != null
              ? "multipart/form-data; boundary=" + boundary
              : "application/x-www-form-urlencoded";
      defaults.put("content-type", new HttpClientOptions.Header("Content-Type", contentType));
    }
    if (sendAuthorization && options.user() != null) {
      String encoded =
          Base64.getEncoder().encodeToString(options.user().getBytes(StandardCharsets.UTF_8));
      defaults.put(
          "authorization", new HttpClientOptions.Header("Authorization", "Basic " + encoded));
    }
    if (!cookies.isEmpty()) {
      defaults.put("cookie", new HttpClientOptions.Header("Cookie", cookieHeaderValue()));
    }
    for (HttpClientOptions.Header header : custom) {
      defaults.remove(header.name().toLowerCase(Locale.ROOT));
    }
    List<HttpClientOptions.Header> result = new ArrayList<>(defaults.values());
    result.addAll(custom);
    return result;
  }

  private String cookieHeaderValue() {
    StringBuilder value = new StringBuilder();
    for (Map.Entry<String, String> entry : cookies.entrySet()) {
      if (value.length() > 0) {
        value.append("; ");
      }
      value.append(entry.getKey()).append('=').append(entry.getValue());
    }
    return value.toString();
  }

  /**
   * Merges the response {@code Set-Cookie} headers into the cookie store: one flat {@code
   * name=value} pair per header (no domain/path scoping); {@code Max-Age=0} or a negative value
   * removes the cookie.
   */
  private void recordCookies(HttpResponse<?> response) {
    for (String setCookie : response.headers().allValues("Set-Cookie")) {
      String pair = setCookie;
      String attributes = "";
      int semicolon = pair.indexOf(';');
      if (semicolon >= 0) {
        attributes = pair.substring(semicolon + 1);
        pair = pair.substring(0, semicolon);
      }
      int equals = pair.indexOf('=');
      if (equals <= 0) {
        continue;
      }
      String name = pair.substring(0, equals).trim();
      String value = pair.substring(equals + 1).trim();
      if (name.isEmpty()) {
        continue;
      }
      if (isCookieDeletion(attributes)) {
        cookies.remove(name);
      } else {
        cookies.put(name, value);
      }
    }
  }

  private static boolean isCookieDeletion(String attributes) {
    for (String attribute : attributes.split(";")) {
      String trimmed = attribute.trim();
      if (trimmed.regionMatches(true, 0, "max-age=", 0, 8)) {
        try {
          return Long.parseLong(trimmed.substring(8).trim()) <= 0;
        } catch (NumberFormatException ex) {
          return false;
        }
      }
    }
    return false;
  }

  private void writeCookieJar(HttpClientOptions options) throws IOException {
    if (options.cookieJar() == null) {
      return;
    }
    StringBuilder text = new StringBuilder();
    for (Map.Entry<String, String> entry : cookies.entrySet()) {
      text.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
    }
    try (OutputStream file = Io.openOutput(options.cookieJar(), false)) {
      file.write(text.toString().getBytes(StandardCharsets.UTF_8));
      file.flush();
    }
    LOG.debug("Wrote {} cookie(s) to {}", cookies.size(), options.cookieJar());
  }

  private void writeResponse(
      PrintStream out,
      PrintStream err,
      HttpClientOptions options,
      HttpResponse<InputStream> response,
      String statusLine)
      throws IOException {
    boolean includeHeaders = options.includeHeaders();
    String head = includeHeaders ? renderHead(statusLine, response) : null;
    if (!includeHeaders && !options.silent()) {
      err.println(statusLine);
      err.flush();
    }

    Path outputFile = config.output().outputFile();
    try (InputStream body = response.body()) {
      if (outputFile == null) {
        if (head != null) {
          out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        }
        long bytes = copy(body, out);
        out.flush();
        if (out.checkError()) {
          throw new IOException("Cannot write HTTP response to stdout");
        }
        LOG.debug("Wrote {} body bytes to stdout", bytes);
        return;
      }

      long bytes;
      try (OutputStream file = Io.openOutput(outputFile, config.output().append())) {
        if (head != null) {
          file.write(head.getBytes(StandardCharsets.ISO_8859_1));
        }
        bytes = copy(body, file);
        file.flush();
      }
      LOG.debug("Wrote {} body bytes to {}", bytes, outputFile);
    }
  }

  private static String renderHead(String statusLine, HttpResponse<?> response) {
    StringBuilder head = new StringBuilder(256);
    head.append(statusLine).append(CRLF);
    for (Map.Entry<String, List<String>> header : response.headers().map().entrySet()) {
      String name = canonicalHeaderName(header.getKey());
      for (String value : header.getValue()) {
        head.append(name).append(": ").append(value).append(CRLF);
      }
    }
    head.append(CRLF);
    return head.toString();
  }

  private static String canonicalHeaderName(String name) {
    StringBuilder result = new StringBuilder(name.length());
    boolean upper = true;
    for (int index = 0; index < name.length(); index++) {
      char value = name.charAt(index);
      result.append(upper ? Character.toUpperCase(value) : value);
      upper = value == '-';
    }
    return result.toString();
  }

  private static String statusLine(HttpResponse<?> response) {
    int status = response.statusCode();
    if (response.version() == HttpClient.Version.HTTP_2) {
      return "HTTP/2 " + status;
    }
    String reason = reasonPhrase(status);
    return reason.isEmpty() ? "HTTP/1.1 " + status : "HTTP/1.1 " + status + " " + reason;
  }

  private static boolean isRedirect(int status) {
    return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
  }

  private static boolean dropsBody(int status, String method) {
    if (status == 303) {
      return true;
    }
    return (status == 301 || status == 302) && "POST".equals(method);
  }

  private static URI resolveRedirect(URI current, String location) throws IOException {
    URI next;
    try {
      next = current.resolve(location.trim());
    } catch (IllegalArgumentException ex) {
      throw new IOException("Invalid redirect location '" + location + "' from " + current, ex);
    }
    String scheme = next.getScheme() == null ? "" : next.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw new IOException(
          "Unsupported redirect location '"
              + location
              + "' (only http:// and https:// are followed)");
    }
    if (next.getRawFragment() != null) {
      String text = next.toString();
      int hash = text.indexOf('#');
      next = URI.create(hash < 0 ? text : text.substring(0, hash));
    }
    return next;
  }

  private static boolean sameOrigin(URI left, URI right) {
    return left.getScheme().equalsIgnoreCase(right.getScheme())
        && left.getHost().equalsIgnoreCase(right.getHost())
        && effectivePort(left) == effectivePort(right);
  }

  private static int effectivePort(URI uri) {
    if (uri.getPort() != -1) {
      return uri.getPort();
    }
    return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
  }

  private static String authority(URI uri) {
    return uri.getHost() + ":" + effectivePort(uri);
  }

  private static long copy(InputStream in, OutputStream destination) throws IOException {
    byte[] buffer = new byte[BUFFER_SIZE];
    long total = 0;
    int read;
    while ((read = in.read(buffer)) != -1) {
      destination.write(buffer, 0, read);
      total += read;
    }
    return total;
  }

  private static String describe(Throwable error) {
    Throwable current = error;
    while (current != null) {
      if (current.getMessage() != null && !current.getMessage().isBlank()) {
        return current.getMessage();
      }
      current = current.getCause();
    }
    return error.getClass().getSimpleName();
  }

  private static String formatDuration(Duration duration) {
    if (duration == null || duration.isZero()) {
      return "no timeout";
    }
    long millis = duration.toMillis();
    if (millis > 0 && millis % 1000 == 0) {
      return (millis / 1000) + "s";
    }
    return millis + "ms";
  }

  private static String reasonPhrase(int status) {
    return switch (status) {
      case 100 -> "Continue";
      case 101 -> "Switching Protocols";
      case 200 -> "OK";
      case 201 -> "Created";
      case 202 -> "Accepted";
      case 203 -> "Non-Authoritative Information";
      case 204 -> "No Content";
      case 205 -> "Reset Content";
      case 206 -> "Partial Content";
      case 300 -> "Multiple Choices";
      case 301 -> "Moved Permanently";
      case 302 -> "Found";
      case 303 -> "See Other";
      case 304 -> "Not Modified";
      case 307 -> "Temporary Redirect";
      case 308 -> "Permanent Redirect";
      case 400 -> "Bad Request";
      case 401 -> "Unauthorized";
      case 402 -> "Payment Required";
      case 403 -> "Forbidden";
      case 404 -> "Not Found";
      case 405 -> "Method Not Allowed";
      case 406 -> "Not Acceptable";
      case 407 -> "Proxy Authentication Required";
      case 408 -> "Request Timeout";
      case 409 -> "Conflict";
      case 410 -> "Gone";
      case 411 -> "Length Required";
      case 412 -> "Precondition Failed";
      case 413 -> "Content Too Large";
      case 414 -> "URI Too Long";
      case 415 -> "Unsupported Media Type";
      case 416 -> "Range Not Satisfiable";
      case 417 -> "Expectation Failed";
      case 418 -> "I'm a teapot";
      case 422 -> "Unprocessable Content";
      case 426 -> "Upgrade Required";
      case 428 -> "Precondition Required";
      case 429 -> "Too Many Requests";
      case 431 -> "Request Header Fields Too Large";
      case 451 -> "Unavailable For Legal Reasons";
      case 500 -> "Internal Server Error";
      case 501 -> "Not Implemented";
      case 502 -> "Bad Gateway";
      case 503 -> "Service Unavailable";
      case 504 -> "Gateway Timeout";
      case 505 -> "HTTP Version Not Supported";
      default -> "";
    };
  }
}
