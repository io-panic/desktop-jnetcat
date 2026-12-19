package com.ioleak.jnetcat.core.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal HTTP/1.x request parser: request line plus headers, bounded in size. Only origin-form
 * targets ({@code /path}) are expected by the static file server; request bodies are never read
 * (one request per connection).
 */
public final class HttpRequest {

  public static final int MAX_REQUEST_LINE_BYTES = 8192;
  public static final int MAX_HEADER_BYTES = 16384;

  /** A malformed request; {@link #status()} is the HTTP status to send back. */
  public static final class ParseException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String reason;

    public ParseException(int status, String reason) {
      super(reason);
      this.status = status;
      this.reason = reason;
    }

    public int status() {
      return status;
    }

    public String reason() {
      return reason;
    }
  }

  private final String method;
  private final String target;
  private final String version;
  private final Map<String, String> headers;

  private HttpRequest(String method, String target, String version, Map<String, String> headers) {
    this.method = method;
    this.target = target;
    this.version = version;
    this.headers = headers;
  }

  public String method() {
    return method;
  }

  public String target() {
    return target;
  }

  public String version() {
    return version;
  }

  /** Header value for a case-insensitive name, or {@code null}. */
  public String header(String name) {
    return headers.get(name.toLowerCase(Locale.ROOT));
  }

  /**
   * Reads one request from the stream.
   *
   * @return the parsed request, or {@code null} when the stream ended before any request line
   */
  public static HttpRequest parse(InputStream in) throws IOException, ParseException {
    String requestLine = null;
    for (int attempt = 0; attempt < 4 && requestLine == null; attempt++) {
      String line = readLine(in, MAX_REQUEST_LINE_BYTES, 414, "URI Too Long");
      if (line == null) {
        return null;
      }
      if (!line.isEmpty()) {
        requestLine = line;
      }
    }
    if (requestLine == null) {
      throw new ParseException(400, "Bad Request");
    }

    String[] parts = requestLine.split(" ", -1);
    if (parts.length != 3) {
      throw new ParseException(400, "Bad Request");
    }
    String method = parts[0];
    String target = parts[1];
    String version = parts[2];
    if (method.isEmpty() || target.isEmpty()) {
      throw new ParseException(400, "Bad Request");
    }
    if (!version.equals("HTTP/1.1") && !version.equals("HTTP/1.0")) {
      throw new ParseException(505, "HTTP Version Not Supported");
    }

    Map<String, String> headers = new LinkedHashMap<>();
    int totalBytes = 0;
    while (true) {
      String line = readLine(in, MAX_HEADER_BYTES, 431, "Request Header Fields Too Large");
      if (line == null) {
        throw new ParseException(400, "Bad Request");
      }
      if (line.isEmpty()) {
        break;
      }
      totalBytes += line.length() + 2;
      if (totalBytes > MAX_HEADER_BYTES) {
        throw new ParseException(431, "Request Header Fields Too Large");
      }
      int colon = line.indexOf(':');
      if (colon <= 0) {
        throw new ParseException(400, "Bad Request");
      }
      String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
      if (name.isEmpty() || name.indexOf(' ') >= 0 || name.indexOf('\t') >= 0) {
        throw new ParseException(400, "Bad Request");
      }
      headers.put(name, line.substring(colon + 1).trim());
    }

    return new HttpRequest(method, target, version, headers);
  }

  private static String readLine(
      InputStream in, int maxBytes, int overflowStatus, String overflowReason)
      throws IOException, ParseException {
    ByteArrayOutputStream line = new ByteArrayOutputStream(128);
    int value;
    while ((value = in.read()) != -1) {
      if (value == '\n') {
        break;
      }
      if (line.size() >= maxBytes) {
        throw new ParseException(overflowStatus, overflowReason);
      }
      line.write(value);
    }
    if (value == -1 && line.size() == 0) {
      return null;
    }
    String text = line.toString(StandardCharsets.ISO_8859_1);
    if (text.endsWith("\r")) {
      text = text.substring(0, text.length() - 1);
    }
    return text;
  }
}
