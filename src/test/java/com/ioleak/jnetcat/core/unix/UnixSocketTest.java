package com.ioleak.jnetcat.core.unix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnixSocketTest {

  @TempDir Path tempDir;

  private static RunConfig.Builder serverConfig(Path path) {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .unixSocket(true)
        .host(path.toString())
        .outputFormat(OutputFormat.SILENT);
  }

  private static RunConfig.Builder clientConfig(Path path) {
    return RunConfig.builder()
        .mode(Mode.CLIENT)
        .unixSocket(true)
        .host(path.toString())
        .outputFormat(OutputFormat.SILENT);
  }

  private static UnixServer startServer(RunConfig config, InputStream stdin) throws IOException {
    UnixServer server = UnixServer.bind(config, new RecordingSink(), stdin);
    Thread thread =
        new Thread(
            () -> {
              try {
                server.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "unix-server-test");
    thread.setDaemon(true);
    thread.start();
    return server;
  }

  @Test
  void echoServerAndClient_exchangeDataOverUnixSocket() throws Exception {
    Path path = tempDir.resolve("echo.sock");
    UnixServer server =
        startServer(
            serverConfig(path)
                .serverKind(ServerKind.ECHO)
                .keepListening(true)
                .shutdownOnEof(false)
                .build(),
            InputStream.nullInputStream());
    try {
      RecordingSink sink = new RecordingSink();
      UnixClient client =
          UnixClient.open(
              clientConfig(path).build(),
              sink,
              new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.UTF_8)));
      client.start();

      assertEquals("hello\n", sink.receivedText());
      assertFalse(client.isRunning());
      assertEquals(-1, client.localPort());
    } finally {
      server.close();
    }
    assertFalse(Files.exists(path));
  }

  @Test
  void fileTransfer_sendsFileOverUnixSocket() throws Exception {
    Path path = tempDir.resolve("transfer.sock");
    Path source = tempDir.resolve("source.bin");
    byte[] content = "binary payload".getBytes(StandardCharsets.UTF_8);
    Files.write(source, content);
    Path received = tempDir.resolve("received.bin");

    UnixServer server =
        startServer(
            serverConfig(path).receiveFile(received).build(), InputStream.nullInputStream());
    try {
      RecordingSink sink = new RecordingSink();
      UnixClient client =
          UnixClient.open(
              clientConfig(path).sendFile(source).build(), sink, InputStream.nullInputStream());
      client.start();
    } finally {
      server.close();
    }
    assertTrue(Files.exists(received));
    assertEquals("binary payload", Files.readString(received, StandardCharsets.UTF_8));
  }

  @Test
  void directoryTransfer_sendsDirectoryOverUnixSocket() throws Exception {
    Path path = tempDir.resolve("dirtransfer.sock");
    Path sourceDir = Files.createDirectories(tempDir.resolve("payload"));
    Files.writeString(sourceDir.resolve("hello.txt"), "unix folder", StandardCharsets.UTF_8);
    Path destination = tempDir.resolve("received");

    UnixServer server =
        startServer(
            serverConfig(path).receiveDir(destination).build(), InputStream.nullInputStream());
    try {
      UnixClient client =
          UnixClient.open(
              clientConfig(path).sendDir(sourceDir).build(),
              new RecordingSink(),
              InputStream.nullInputStream());
      client.start();
    } finally {
      server.close();
    }
    assertEquals("unix folder", Files.readString(destination.resolve("payload/hello.txt")));
  }

  @Test
  void client_missingSocket_reportsConnectError() {
    Path path = tempDir.resolve("missing.sock");
    UnixClient client =
        UnixClient.open(
            clientConfig(path).build(), new RecordingSink(), InputStream.nullInputStream());

    IOException error = assertThrows(IOException.class, client::start);
    assertTrue(error.getMessage().contains("Cannot connect to Unix socket"), error.getMessage());
  }

  @Test
  void bind_existingSocketPath_fails() throws Exception {
    Path path = tempDir.resolve("busy.sock");
    UnixServer server =
        startServer(
            serverConfig(path).serverKind(ServerKind.ECHO).build(), InputStream.nullInputStream());
    try {
      IOException error =
          assertThrows(
              IOException.class,
              () -> UnixServer.bind(serverConfig(path).build(), new RecordingSink()));
      assertTrue(error.getMessage().contains("Cannot bind Unix socket"), error.getMessage());
    } finally {
      server.close();
    }
  }
}
