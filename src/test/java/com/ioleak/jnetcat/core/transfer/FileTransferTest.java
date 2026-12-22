package com.ioleak.jnetcat.core.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import com.ioleak.jnetcat.util.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileTransferTest {

  private static final int TIMEOUT_SECONDS = 5;
  private static final String EMPTY_SHA256 =
      "E3:B0:C4:42:98:FC:1C:14:9A:FB:F4:C8:99:6F:B9:24:27:AE:41:E4:64:9B:93:4C:A4:95:99:1B:78:52:B8:55";

  @TempDir Path tempDir;

  private ExecutorService executor;
  private ByteArrayOutputStream logOut;

  @BeforeEach
  void setUp() {
    executor = Executors.newCachedThreadPool();
    Log.reset();
    logOut = new ByteArrayOutputStream();
    Log.setTarget(new PrintStream(logOut, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void tearDown() {
    Log.reset();
    executor.shutdownNow();
  }

  private String log() {
    return logOut.toString(StandardCharsets.UTF_8);
  }

  private Path writeFile(String name, byte[] payload) throws IOException {
    Path file = tempDir.resolve(name);
    Files.write(file, payload);
    return file;
  }

  private static String sha256(byte[] data) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
    StringBuilder hex = new StringBuilder();
    for (int index = 0; index < digest.length; index++) {
      if (index > 0) {
        hex.append(':');
      }
      hex.append(String.format("%02X", digest[index]));
    }
    return hex.toString();
  }

  private record Running(TcpServer server, Future<?> future) {}

  private Running startReceiveServer(Path target, boolean keepOpen) throws IOException {
    RunConfig serverConfig =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("127.0.0.1")
            .port(0)
            .keepListening(keepOpen)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .receiveFile(target)
            .build();
    TcpServer server = TcpServer.bind(serverConfig, new RecordingSink());
    Future<?> future =
        executor.submit(
            () -> {
              server.start();
              return null;
            });
    return new Running(server, future);
  }

  private void sendFile(TcpServer server, Path source) throws IOException {
    RunConfig clientConfig =
        RunConfig.builder()
            .mode(Mode.CLIENT)
            .host("127.0.0.1")
            .port(server.localPort())
            .outputFormat(OutputFormat.SILENT)
            .sendFile(source)
            .build();
    new TcpClient(clientConfig, new RecordingSink(), InputStream.nullInputStream()).start();
  }

  @Test
  void sendAndReceive_streamsBytesAndComputesSha256() throws Exception {
    byte[] payload = "hello-transfer".getBytes(StandardCharsets.UTF_8);
    ByteArrayOutputStream transmitted = new ByteArrayOutputStream();

    FileTransfer.Result sent = FileTransfer.send(transmitted, writeFile("in.bin", payload));
    FileTransfer.Result received =
        FileTransfer.receive(
            new ByteArrayInputStream(transmitted.toByteArray()), tempDir.resolve("nested/out.bin"));

    assertArrayEquals(payload, transmitted.toByteArray());
    assertArrayEquals(payload, Files.readAllBytes(tempDir.resolve("nested/out.bin")));
    assertEquals(payload.length, sent.bytes());
    assertEquals(sent.sha256(), received.sha256());
    assertEquals(sha256(payload), sent.sha256());
  }

  @Test
  void send_missingFile_throwsIOException() {
    IOException ex =
        assertThrows(
            IOException.class,
            () -> FileTransfer.send(new ByteArrayOutputStream(), tempDir.resolve("missing.bin")));

    assertTrue(ex.getMessage().contains("Send file not found"), ex.getMessage());
  }

  @Test
  void clientAndServer_transferBinaryFile_endToEnd() throws Exception {
    byte[] payload = new byte[256 * 1024];
    new Random(42).nextBytes(payload);
    Path source = writeFile("source.bin", payload);
    Path target = tempDir.resolve("received.bin");
    String expectedSha = sha256(payload);

    Running running = startReceiveServer(target, false);
    sendFile(running.server(), source);
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertArrayEquals(payload, Files.readAllBytes(target));
    assertTrue(log().contains("Sent " + payload.length + " bytes from " + source), log());
    assertTrue(log().contains("Received " + payload.length + " bytes into " + target), log());
    assertTrue(log().contains("sha256 " + expectedSha), log());
  }

  @Test
  void clientAndServer_transferEmptyFile() throws Exception {
    Path source = writeFile("empty.bin", new byte[0]);
    Path target = tempDir.resolve("empty-out.bin");

    Running running = startReceiveServer(target, false);
    sendFile(running.server(), source);
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals(0, Files.size(target));
    assertTrue(log().contains("Sent 0 bytes"), log());
    assertTrue(log().contains("sha256 " + EMPTY_SHA256), log());
  }

  @Test
  void serverKeepOpen_secondTransferOverwritesFile() throws Exception {
    Path target = tempDir.resolve("rewritten.bin");
    Path first = writeFile("first.bin", "first".getBytes(StandardCharsets.US_ASCII));
    Path second = writeFile("second.bin", "second".getBytes(StandardCharsets.US_ASCII));

    Running running = startReceiveServer(target, true);
    sendFile(running.server(), first);
    sendFile(running.server(), second);

    running.server().close();
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertEquals("second", Files.readString(target, StandardCharsets.US_ASCII));
  }

  @Test
  void gzip_roundTrip_compressesWireAndKeepsSha() throws Exception {
    byte[] payload = "compressible-payload ".repeat(512).getBytes(StandardCharsets.UTF_8);
    Path source = writeFile("gzip-in.bin", payload);
    ByteArrayOutputStream wire = new ByteArrayOutputStream();

    FileTransfer.Result sent = FileTransfer.send(wire, source, Compression.GZIP);

    assertTrue(wire.size() < payload.length, wire.size() + " vs " + payload.length);
    assertEquals(wire.size(), sent.bytes());
    Path target = tempDir.resolve("gzip-out.bin");
    FileTransfer.Result received =
        FileTransfer.receive(
            new ByteArrayInputStream(wire.toByteArray()), target, Compression.GZIP);
    assertArrayEquals(payload, Files.readAllBytes(target));
    assertEquals(sent.sha256(), received.sha256());
    assertEquals(wire.size(), received.bytes());
  }

  @Test
  void gzip_receiveOnPlainStream_throwsClearError() throws Exception {
    Path source = writeFile("plain.bin", "plain".getBytes(StandardCharsets.UTF_8));
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    FileTransfer.send(wire, source);

    Path target = tempDir.resolve("out.bin");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                FileTransfer.receive(
                    new ByteArrayInputStream(wire.toByteArray()), target, Compression.GZIP));
    assertTrue(ex.getMessage().contains("missing 1F 8B"), ex.getMessage());
  }

  @Test
  void receiveWithoutGzipOnCompressedStream_writesRawBytesAndWarns() throws Exception {
    byte[] payload = "warn-me ".repeat(64).getBytes(StandardCharsets.UTF_8);
    Path source = writeFile("warn.bin", payload);
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    FileTransfer.send(wire, source, Compression.GZIP);

    Path target = tempDir.resolve("warn-out.bin");
    FileTransfer.receive(new ByteArrayInputStream(wire.toByteArray()), target);

    byte[] written = Files.readAllBytes(target);
    assertEquals(wire.size(), written.length);
    assertEquals(0x1F, written[0] & 0xFF);
    assertEquals(0x8B, written[1] & 0xFF);
    assertTrue(log().contains("looks gzip-compressed"), log());
  }

  @Test
  void gzip_receiveTruncatedStream_throws() throws Exception {
    Path source =
        writeFile("trunc.bin", "truncate-me ".repeat(128).getBytes(StandardCharsets.UTF_8));
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    FileTransfer.send(wire, source, Compression.GZIP);
    byte[] truncated = Arrays.copyOf(wire.toByteArray(), wire.size() - 10);

    Path target = tempDir.resolve("trunc-out.bin");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                FileTransfer.receive(
                    new ByteArrayInputStream(truncated), target, Compression.GZIP));
    assertTrue(
        ex.getMessage().contains("truncated") || ex.getMessage().contains("corrupt"),
        ex.getMessage());
  }

  @Test
  void clientAndServer_gzipFile_endToEnd() throws Exception {
    byte[] payload = "end-to-end-gzip ".repeat(256).getBytes(StandardCharsets.UTF_8);
    Path source = writeFile("zipped.bin", payload);
    Path target = tempDir.resolve("zipped-out.bin");

    RunConfig serverConfig =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("127.0.0.1")
            .port(0)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .receiveFile(target)
            .gzip(true)
            .build();
    TcpServer server = TcpServer.bind(serverConfig, new RecordingSink());
    Future<?> future =
        executor.submit(
            () -> {
              server.start();
              return null;
            });
    RunConfig clientConfig =
        RunConfig.builder()
            .mode(Mode.CLIENT)
            .host("127.0.0.1")
            .port(server.localPort())
            .outputFormat(OutputFormat.SILENT)
            .sendFile(source)
            .gzip(true)
            .build();
    new TcpClient(clientConfig, new RecordingSink(), InputStream.nullInputStream()).start();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertArrayEquals(payload, Files.readAllBytes(target));
    assertTrue(log().contains("(gzip, sha256 "), log());
    assertTrue(log().contains("Received "), log());
  }
}
