package com.ioleak.jnetcat.core.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.archive.TarWriter;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectoryTransferTest {

  private static final int TIMEOUT_SECONDS = 5;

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

  private static byte[] binary(int size) {
    byte[] data = new byte[size];
    for (int index = 0; index < size; index++) {
      data[index] = (byte) (index * 31);
    }
    return data;
  }

  /** A {@code reports/} tree: a.txt, sub/b.bin (1 KiB) and the empty directory {@code empty/}. */
  private Path sampleTree() throws IOException {
    Path root = Files.createDirectories(tempDir.resolve("reports"));
    Files.writeString(root.resolve("a.txt"), "hello folder\n", StandardCharsets.UTF_8);
    Path sub = Files.createDirectories(root.resolve("sub"));
    Files.write(sub.resolve("b.bin"), binary(1024));
    Files.createDirectories(root.resolve("empty"));
    return root;
  }

  private record Running(TcpServer server, Future<?> future) {}

  private Running startReceiveServer(Path destination, Compression compression, boolean keepOpen)
      throws IOException {
    RunConfig serverConfig =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("127.0.0.1")
            .port(0)
            .keepListening(keepOpen)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .receiveDir(destination)
            .gzip(compression == Compression.GZIP)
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

  private void sendDir(TcpServer server, Path source, Compression compression) throws IOException {
    RunConfig clientConfig =
        RunConfig.builder()
            .mode(Mode.CLIENT)
            .host("127.0.0.1")
            .port(server.localPort())
            .outputFormat(OutputFormat.SILENT)
            .sendDir(source)
            .gzip(compression == Compression.GZIP)
            .build();
    new TcpClient(clientConfig, new RecordingSink(), InputStream.nullInputStream()).start();
  }

  @Test
  void sendAndReceive_tarRoundTrip() throws Exception {
    Path source = sampleTree();
    ByteArrayOutputStream wire = new ByteArrayOutputStream();

    DirectoryTransfer.Result sent = DirectoryTransfer.send(wire, List.of(source), Compression.NONE);
    Path destination = tempDir.resolve("dest");
    DirectoryTransfer.Result received =
        DirectoryTransfer.receive(
            new ByteArrayInputStream(wire.toByteArray()), destination, Compression.NONE);

    assertEquals(sent.bytes(), received.bytes());
    assertEquals(sent.sha256(), received.sha256());
    assertEquals(2, received.files());
    assertEquals(3, received.dirs());
    assertFalse(sent.gzip());
    assertFalse(received.gzip());
    assertEquals("hello folder\n", Files.readString(destination.resolve("reports/a.txt")));
    assertArrayEquals(binary(1024), Files.readAllBytes(destination.resolve("reports/sub/b.bin")));
    assertTrue(Files.isDirectory(destination.resolve("reports/empty")));
  }

  @Test
  void sendAndReceive_tarGzRoundTrip_receiverDetectsGzip() throws Exception {
    Path source = sampleTree();
    ByteArrayOutputStream plain = new ByteArrayOutputStream();
    ByteArrayOutputStream compressed = new ByteArrayOutputStream();

    DirectoryTransfer.Result tar = DirectoryTransfer.send(plain, List.of(source), Compression.NONE);
    DirectoryTransfer.Result tarGz =
        DirectoryTransfer.send(compressed, List.of(source), Compression.GZIP);

    assertTrue(tarGz.gzip());
    assertTrue(compressed.size() < plain.size(), compressed.size() + " vs " + plain.size());

    // No --jn-gzip on the receiving side: tar.gz is detected from the gzip magic header.
    Path destination = tempDir.resolve("dest");
    DirectoryTransfer.Result received =
        DirectoryTransfer.receive(
            new ByteArrayInputStream(compressed.toByteArray()), destination, Compression.NONE);

    assertTrue(received.gzip());
    assertEquals(tarGz.sha256(), received.sha256());
    assertEquals(tar.files(), received.files());
    assertEquals("hello folder\n", Files.readString(destination.resolve("reports/a.txt")));
    assertArrayEquals(binary(1024), Files.readAllBytes(destination.resolve("reports/sub/b.bin")));
  }

  @Test
  void send_isDeterministic_entriesAreSorted() throws Exception {
    Path source = sampleTree();
    ByteArrayOutputStream first = new ByteArrayOutputStream();
    ByteArrayOutputStream second = new ByteArrayOutputStream();

    DirectoryTransfer.Result firstResult =
        DirectoryTransfer.send(first, List.of(source), Compression.GZIP);
    DirectoryTransfer.Result secondResult =
        DirectoryTransfer.send(second, List.of(source), Compression.GZIP);

    assertEquals(firstResult.sha256(), secondResult.sha256());
    assertArrayEquals(first.toByteArray(), second.toByteArray());
  }

  @Test
  void receive_withGzipRequired_rejectsPlainTar() throws Exception {
    Path source = sampleTree();
    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    DirectoryTransfer.send(wire, List.of(source), Compression.NONE);

    Path destination = tempDir.resolve("dest");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                DirectoryTransfer.receive(
                    new ByteArrayInputStream(wire.toByteArray()), destination, Compression.GZIP));
    assertTrue(ex.getMessage().contains("did not compress"), ex.getMessage());
  }

  @Test
  void receive_refusesPathTraversalEntry() throws Exception {
    ByteArrayOutputStream archive = new ByteArrayOutputStream();
    TarWriter writer = new TarWriter(archive);
    writer.writeFile(
        "reports/../evil.txt",
        4,
        1000,
        0644,
        new ByteArrayInputStream("evil".getBytes(StandardCharsets.US_ASCII)));
    writer.finish();

    Path destination = tempDir.resolve("safe");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                DirectoryTransfer.receive(
                    new ByteArrayInputStream(archive.toByteArray()),
                    destination,
                    Compression.NONE));
    assertTrue(ex.getMessage().contains(".."), ex.getMessage());
    assertFalse(Files.exists(tempDir.resolve("evil.txt")));
  }

  @Test
  void receive_refusesAbsoluteEntry() throws Exception {
    ByteArrayOutputStream archive = new ByteArrayOutputStream();
    TarWriter writer = new TarWriter(archive);
    writer.writeFile(
        "/tmp/evil.txt",
        4,
        1000,
        0644,
        new ByteArrayInputStream("evil".getBytes(StandardCharsets.US_ASCII)));
    writer.finish();

    Path destination = tempDir.resolve("safe");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                DirectoryTransfer.receive(
                    new ByteArrayInputStream(archive.toByteArray()),
                    destination,
                    Compression.NONE));
    assertTrue(ex.getMessage().contains("absolute"), ex.getMessage());
  }

  @Test
  void send_missingDirectory_throws() {
    Path missing = tempDir.resolve("missing");
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                DirectoryTransfer.send(
                    new ByteArrayOutputStream(), List.of(missing), Compression.NONE));
    assertTrue(ex.getMessage().contains("Send directory not found"), ex.getMessage());
  }

  @Test
  void send_skipsSymbolicLinks() throws Exception {
    Path root = sampleTree();
    try {
      Files.createSymbolicLink(root.resolve("link.txt"), root.resolve("a.txt"));
    } catch (UnsupportedOperationException | IOException | SecurityException ex) {
      Assumptions.assumeTrue(false, "cannot create symbolic links: " + ex.getMessage());
    }

    ByteArrayOutputStream wire = new ByteArrayOutputStream();
    DirectoryTransfer.Result result = DirectoryTransfer.send(wire, List.of(root), Compression.NONE);

    assertEquals(2, result.files());
    assertEquals(1, result.skipped());
    assertTrue(log().contains("Skipping"), log());
    Path destination = tempDir.resolve("dest");
    DirectoryTransfer.receive(
        new ByteArrayInputStream(wire.toByteArray()), destination, Compression.NONE);
    assertFalse(Files.exists(destination.resolve("reports/link.txt")));
  }

  @Test
  void clientAndServer_transferDirectory_endToEnd() throws Exception {
    Path source = sampleTree();
    Path destination = tempDir.resolve("incoming");

    Running running = startReceiveServer(destination, Compression.NONE, false);
    sendDir(running.server(), source, Compression.NONE);
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("hello folder\n", Files.readString(destination.resolve("reports/a.txt")));
    assertArrayEquals(binary(1024), Files.readAllBytes(destination.resolve("reports/sub/b.bin")));
    assertTrue(log().contains("(tar, 2 files, 3 dirs, 0 skipped, sha256 "), log());
    assertTrue(log().contains("(tar, 2 files, 3 dirs, sha256 "), log());
  }

  @Test
  void clientAndServer_transferDirectoryGzip_endToEnd() throws Exception {
    Path source = sampleTree();
    Path destination = tempDir.resolve("incoming");

    // The sender compresses; the receiver does not pass --jn-gzip and detects tar.gz on its own.
    Running running = startReceiveServer(destination, Compression.NONE, false);
    sendDir(running.server(), source, Compression.GZIP);
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("hello folder\n", Files.readString(destination.resolve("reports/a.txt")));
    assertArrayEquals(binary(1024), Files.readAllBytes(destination.resolve("reports/sub/b.bin")));
    assertTrue(log().contains("Sent "), log());
    assertTrue(log().contains("(tar.gz, 2 files, 3 dirs, 0 skipped, sha256 "), log());
    assertTrue(log().contains("(tar.gz, 2 files, 3 dirs, sha256 "), log());
  }

  @Test
  void serverKeepOpen_secondTransferOverwritesAndKeepsUnrelatedFiles() throws Exception {
    Path first = Files.createDirectories(tempDir.resolve("first/folder"));
    Files.writeString(first.resolve("a.txt"), "first", StandardCharsets.US_ASCII);
    Path second = Files.createDirectories(tempDir.resolve("second/folder"));
    Files.writeString(second.resolve("a.txt"), "second", StandardCharsets.US_ASCII);
    Path destination = Files.createDirectories(tempDir.resolve("dest"));
    Files.writeString(destination.resolve("keep.txt"), "keep", StandardCharsets.US_ASCII);

    Running running = startReceiveServer(destination, Compression.NONE, true);
    sendDir(running.server(), first, Compression.NONE);
    sendDir(running.server(), second, Compression.NONE);
    running.server().close();
    running.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("second", Files.readString(destination.resolve("folder/a.txt")));
    assertEquals("keep", Files.readString(destination.resolve("keep.txt")));
  }
}
