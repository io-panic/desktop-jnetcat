package com.ioleak.jnetcat.testsupport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Minimal scripted HTTP/1.1 test server: one request per connection, raw responses. Captures each
 * request (method, target, headers, body decoded from Content-Length or chunked) and answers with
 * the bytes returned by the handler.
 */
public final class ScriptedHttpServer implements AutoCloseable {

  public record Request(
      String method, String target, Map<String, List<String>> headers, byte[] body) {

    public String header(String name) {
      List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
      return values == null || values.isEmpty() ? null : values.get(0);
    }

    public String bodyText() {
      return new String(body, StandardCharsets.UTF_8);
    }
  }

  public record Response(byte[] bytes, long delayMillis) {

    public static Response of(String raw) {
      return new Response(raw.getBytes(StandardCharsets.ISO_8859_1), 0);
    }

    public static Response status(int status, String reason, String body) {
      return status(status, reason, body, Map.of());
    }

    public static Response status(
        int status, String reason, String body, Map<String, String> headers) {
      byte[] payload = body.getBytes(StandardCharsets.UTF_8);
      StringBuilder text = new StringBuilder();
      text.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
      for (Map.Entry<String, String> header : headers.entrySet()) {
        text.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
      }
      text.append("Content-Length: ").append(payload.length).append("\r\n");
      text.append("Connection: close\r\n\r\n");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      out.writeBytes(text.toString().getBytes(StandardCharsets.ISO_8859_1));
      out.writeBytes(payload);
      return new Response(out.toByteArray(), 0);
    }

    public Response delayed(long millis) {
      return new Response(bytes, millis);
    }
  }

  private final ServerSocket serverSocket;
  private final Function<Request, Response> handler;
  private final List<Request> requests = new CopyOnWriteArrayList<>();
  private final Thread acceptor;
  private volatile boolean closed;

  public ScriptedHttpServer(Function<Request, Response> handler) throws IOException {
    this.handler = handler;
    this.serverSocket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    this.acceptor = new Thread(this::acceptLoop, "scripted-http-server");
    this.acceptor.setDaemon(true);
    this.acceptor.start();
  }

  public int port() {
    return serverSocket.getLocalPort();
  }

  public String url(String path) {
    return "http://127.0.0.1:" + port() + path;
  }

  public List<Request> requests() {
    return List.copyOf(requests);
  }

  private void acceptLoop() {
    while (!closed) {
      try {
        Socket client = serverSocket.accept();
        Thread.ofVirtual().start(() -> handle(client));
      } catch (SocketException ex) {
        return;
      } catch (IOException ex) {
        if (closed) {
          return;
        }
      }
    }
  }

  private void handle(Socket client) {
    try (Socket socket = client) {
      socket.setSoTimeout(10_000);
      Request request = readRequest(socket.getInputStream());
      if (request == null) {
        return;
      }
      requests.add(request);
      Response response = handler.apply(request);
      if (response.delayMillis() > 0) {
        try {
          Thread.sleep(response.delayMillis());
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          return;
        }
      }
      OutputStream out = socket.getOutputStream();
      out.write(response.bytes());
      out.flush();
    } catch (IOException ex) {
      // The client timing out or cancelling is expected in some tests
    }
  }

  private static Request readRequest(InputStream in) throws IOException {
    ByteArrayOutputStream head = new ByteArrayOutputStream();
    int state = 0;
    int value;
    while (state < 4 && (value = in.read()) != -1) {
      head.write(value);
      state =
          switch (state) {
            case 0 -> value == '\r' ? 1 : 0;
            case 1 -> value == '\n' ? 2 : 0;
            case 2 -> value == '\r' ? 3 : 0;
            default -> value == '\n' ? 4 : 0;
          };
    }
    if (state < 4) {
      return null;
    }
    String[] lines = head.toString(StandardCharsets.ISO_8859_1).split("\r\n");
    String[] requestLine = lines[0].split(" ", 3);
    if (requestLine.length < 3) {
      throw new IOException("Bad request line: " + lines[0]);
    }
    Map<String, List<String>> headers = new LinkedHashMap<>();
    for (int index = 1; index < lines.length; index++) {
      int colon = lines[index].indexOf(':');
      if (colon <= 0) {
        continue;
      }
      String name = lines[index].substring(0, colon).trim().toLowerCase(Locale.ROOT);
      headers
          .computeIfAbsent(name, key -> new ArrayList<>())
          .add(lines[index].substring(colon + 1).trim());
    }
    byte[] body = readBody(in, headers);
    return new Request(requestLine[0], requestLine[1], headers, body);
  }

  private static byte[] readBody(InputStream in, Map<String, List<String>> headers)
      throws IOException {
    List<String> transferEncoding = headers.get("transfer-encoding");
    if (transferEncoding != null
        && transferEncoding.stream()
            .anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("chunked"))) {
      return readChunked(in);
    }
    List<String> contentLength = headers.get("content-length");
    if (contentLength != null && !contentLength.isEmpty()) {
      int bytes = Integer.parseInt(contentLength.get(0).trim());
      byte[] body = new byte[bytes];
      readFully(in, body);
      return body;
    }
    return new byte[0];
  }

  private static byte[] readChunked(InputStream in) throws IOException {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    while (true) {
      String line = readLine(in);
      if (line == null) {
        break;
      }
      int semicolon = line.indexOf(';');
      String sizeText = (semicolon < 0 ? line : line.substring(0, semicolon)).trim();
      int size = Integer.parseInt(sizeText, 16);
      if (size == 0) {
        while (true) {
          String trailer = readLine(in);
          if (trailer == null || trailer.isEmpty()) {
            break;
          }
        }
        break;
      }
      byte[] chunk = new byte[size];
      readFully(in, chunk);
      body.write(chunk);
      readLine(in);
    }
    return body.toByteArray();
  }

  private static String readLine(InputStream in) throws IOException {
    ByteArrayOutputStream line = new ByteArrayOutputStream();
    int value;
    while ((value = in.read()) != -1) {
      if (value == '\n') {
        break;
      }
      if (value != '\r') {
        line.write(value);
      }
    }
    if (value == -1 && line.size() == 0) {
      return null;
    }
    return line.toString(StandardCharsets.ISO_8859_1);
  }

  private static void readFully(InputStream in, byte[] buffer) throws IOException {
    int offset = 0;
    while (offset < buffer.length) {
      int read = in.read(buffer, offset, buffer.length - offset);
      if (read == -1) {
        throw new IOException("Unexpected end of request body");
      }
      offset += read;
    }
  }

  @Override
  public void close() {
    closed = true;
    try {
      serverSocket.close();
    } catch (IOException ignored) {
      // Closing the test server
    }
  }
}
