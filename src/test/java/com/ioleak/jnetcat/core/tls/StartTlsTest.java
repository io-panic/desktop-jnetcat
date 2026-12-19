package com.ioleak.jnetcat.core.tls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.JNetcat;
import com.ioleak.jnetcat.config.StartTlsProtocol;
import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.Test;

class StartTlsTest {

  private static final String LOOPBACK = "127.0.0.1";

  private interface ServerScript {
    void run(Socket socket) throws Exception;
  }

  private record ServerResult(int port, Thread thread, AtomicReference<Throwable> failure) {
    void await() throws Exception {
      thread.join(5000);
      if (failure.get() != null) {
        throw new AssertionError("server script failed", failure.get());
      }
    }
  }

  private static ServerResult start(ServerScript script) throws IOException {
    ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK));
    int port = server.getLocalPort();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread thread =
        Thread.ofVirtual()
            .start(
                () -> {
                  try (server;
                      Socket socket = server.accept()) {
                    script.run(socket);
                  } catch (Throwable thrown) {
                    failure.set(thrown);
                  }
                });
    return new ServerResult(port, thread, failure);
  }

  private static String readLine(InputStream input) throws IOException {
    StringBuilder line = new StringBuilder();
    int value;
    while ((value = input.read()) >= 0) {
      if (value == '\n') {
        break;
      }
      if (value != '\r') {
        line.append((char) value);
      }
    }
    return line.toString();
  }

  private static void write(OutputStream output, String text) throws IOException {
    output.write(text.getBytes(StandardCharsets.US_ASCII));
    output.flush();
  }

  private static TlsConfig serverTls() {
    return new TlsConfig(
        true, TlsFixtures.cert(), TlsFixtures.key(), null, true, List.of(), null, List.of());
  }

  private static TlsConfig clientTls() {
    return new TlsConfig(true, null, null, TlsFixtures.cert(), true, List.of(), null, List.of());
  }

  private static SSLSocket acceptTls(SSLContext context, Socket socket) throws IOException {
    SSLSocket ssl =
        (SSLSocket) context.getSocketFactory().createSocket(socket, null, socket.getPort(), true);
    ssl.setUseClientMode(false);
    ssl.startHandshake();
    return ssl;
  }

  @Test
  void negotiate_smtp_readsMultilineReplyAndUpgradesToTls() throws Exception {
    List<String> commands = new ArrayList<>();
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "220 mail.example.com ESMTP ready\r\n");
              commands.add(readLine(in));
              write(out, "250-mail.example.com greets you\r\n250-STARTTLS\r\n250 SIZE 1024\r\n");
              commands.add(readLine(in));
              write(out, "220 2.0.0 Ready to start TLS\r\n");
              SSLContext context = TlsContexts.context(serverTls(), true);
              try (SSLSocket ssl = acceptTls(context, socket)) {
                String line = readLine(ssl.getInputStream());
                commands.add("TLS:" + line);
                write(ssl.getOutputStream(), "hello " + line + "\n");
              }
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      StartTls.negotiate(StartTlsProtocol.SMTP, socket, "mail.example.com");
      SSLContext context = TlsContexts.context(clientTls(), false);
      try (SSLSocket ssl =
          (SSLSocket)
              context.getSocketFactory().createSocket(socket, "localhost", server.port(), true)) {
        ssl.setSSLParameters(TlsContexts.parameters(clientTls(), false, "localhost"));
        ssl.startHandshake();
        write(ssl.getOutputStream(), "ping\n");
        assertEquals("hello ping", readLine(ssl.getInputStream()));
      }
    }
    server.await();
    assertEquals(List.of("EHLO mail.example.com", "STARTTLS", "TLS:ping"), commands);
  }

  @Test
  void negotiate_smtpWithIpLiteral_usesNeutralEhloName() throws Exception {
    List<String> commands = new ArrayList<>();
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "220 ready\r\n");
              commands.add(readLine(in));
              write(out, "250 okay\r\n");
              commands.add(readLine(in));
              write(out, "454 4.7.0 TLS not available\r\n");
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      assertThrows(
          IOException.class, () -> StartTls.negotiate(StartTlsProtocol.SMTP, socket, LOOPBACK));
    }
    server.await();
    assertEquals(List.of("EHLO jnetcat", "STARTTLS"), commands);
  }

  @Test
  void negotiate_smtpRefused_reportsServerReply() throws Exception {
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "220 ready\r\n");
              readLine(in);
              write(out, "250 okay\r\n");
              assertEquals("STARTTLS", readLine(in));
              write(out, "454 4.7.0 TLS not available\r\n");
            });
    IOException error;
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      error =
          assertThrows(
              IOException.class,
              () -> StartTls.negotiate(StartTlsProtocol.SMTP, socket, "mail.example.com"));
    }
    server.await();
    assertTrue(error.getMessage().contains("454 4.7.0 TLS not available"), error.getMessage());
  }

  @Test
  void negotiate_pop3_sendsStls() throws Exception {
    List<String> commands = new ArrayList<>();
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "+OK POP3 server ready\r\n");
              commands.add(readLine(in));
              write(out, "+OK Begin TLS negotiation\r\n");
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      StartTls.negotiate(StartTlsProtocol.POP3, socket, "pop.example.com");
    }
    server.await();
    assertEquals(List.of("STLS"), commands);
  }

  @Test
  void negotiate_pop3Error_throws() throws Exception {
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "+OK ready\r\n");
              readLine(in);
              write(out, "-ERR not supported\r\n");
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      IOException error =
          assertThrows(
              IOException.class, () -> StartTls.negotiate(StartTlsProtocol.POP3, socket, "pop"));
      assertTrue(error.getMessage().contains("-ERR not supported"), error.getMessage());
    }
    server.await();
  }

  @Test
  void negotiate_imap_skipsUntaggedLinesUntilTaggedOk() throws Exception {
    List<String> commands = new ArrayList<>();
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "* OK [CAPABILITY IMAP4rev1 STARTTLS] ready\r\n");
              commands.add(readLine(in));
              write(out, "* untagged notification\r\n");
              write(out, "a001 OK Begin TLS negotiation now\r\n");
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      StartTls.negotiate(StartTlsProtocol.IMAP, socket, "imap.example.com");
    }
    server.await();
    assertEquals(List.of("a001 STARTTLS"), commands);
  }

  @Test
  void negotiate_ldap_sendsExtendedRequestAndAcceptsResultCodeZero() throws Exception {
    AtomicReference<byte[]> captured = new AtomicReference<>();
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              assertEquals(0x30, in.read());
              int length = in.read();
              captured.set(in.readNBytes(length));
              OutputStream out = socket.getOutputStream();
              out.write(
                  new byte[] {
                    0x30, 0x0c, 0x02, 0x01, 0x01, 0x78, 0x07, 0x0a, 0x01, 0x00, 0x04, 0x00, 0x04,
                    0x00
                  });
              out.flush();
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      StartTls.negotiate(StartTlsProtocol.LDAP, socket, "ldap.example.com");
    }
    server.await();
    String body = new String(captured.get(), StandardCharsets.ISO_8859_1);
    assertTrue(body.contains("1.3.6.1.4.1.1466.20037"), body);
  }

  @Test
  void negotiate_ldapRefused_reportsResultCodeAndDiagnostic() throws Exception {
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              in.read();
              int length = in.read();
              in.readNBytes(length);
              byte[] diagnostic = "no TLS here".getBytes(StandardCharsets.UTF_8);
              ByteArrayOutputStream op = new ByteArrayOutputStream();
              op.write(0x0a);
              op.write(0x01);
              op.write(0x35);
              op.write(0x04);
              op.write(0x00);
              op.write(0x04);
              op.write(diagnostic.length);
              op.writeBytes(diagnostic);
              ByteArrayOutputStream message = new ByteArrayOutputStream();
              message.write(0x02);
              message.write(0x01);
              message.write(0x01);
              message.write(0x78);
              message.write(op.size());
              message.writeBytes(op.toByteArray());
              OutputStream out = socket.getOutputStream();
              out.write(0x30);
              out.write(message.size());
              out.write(message.toByteArray());
              out.flush();
            });
    try (Socket socket = new Socket(LOOPBACK, server.port())) {
      IOException error =
          assertThrows(
              IOException.class, () -> StartTls.negotiate(StartTlsProtocol.LDAP, socket, "ldap"));
      assertTrue(error.getMessage().contains("53"), error.getMessage());
      assertTrue(error.getMessage().contains("no TLS here"), error.getMessage());
    }
    server.await();
  }

  @Test
  void jnetcat_startTlsOption_upgradesBeforeReadingData() throws Exception {
    ServerResult server =
        start(
            socket -> {
              InputStream in = socket.getInputStream();
              OutputStream out = socket.getOutputStream();
              write(out, "+OK ready\r\n");
              assertEquals("STLS", readLine(in));
              write(out, "+OK begin TLS\r\n");
              SSLContext context = TlsContexts.context(serverTls(), true);
              try (SSLSocket ssl = acceptTls(context, socket)) {
                write(ssl.getOutputStream(), "welcome\n");
              }
            });
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int code;
    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      code =
          JNetcat.run(
              new String[] {
                "--jn-starttls",
                "pop3",
                "--ssl-noverify",
                "-W",
                "8",
                LOOPBACK,
                String.valueOf(server.port())
              },
              outStream,
              errStream,
              new ByteArrayInputStream(new byte[0]));
    }
    server.await();
    assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
    assertEquals("welcome\n", out.toString(StandardCharsets.UTF_8));
  }
}
