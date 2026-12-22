package com.ioleak.jnetcat.core.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class TarArchiveTest {

  private static ByteArrayInputStream stream(String content) {
    return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] singleFileArchive(String name, String content) throws IOException {
    ByteArrayOutputStream archive = new ByteArrayOutputStream();
    TarWriter writer = new TarWriter(archive);
    writer.writeFile(
        name, content.getBytes(StandardCharsets.UTF_8).length, 1000, 0644, stream(content));
    writer.finish();
    return archive.toByteArray();
  }

  private static String readContent(TarReader reader) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    reader.readFile(out);
    return out.toString(StandardCharsets.UTF_8);
  }

  private static void fixChecksum(byte[] header) {
    Arrays.fill(header, 148, 156, (byte) ' ');
    long sum = 0;
    for (int index = 0; index < TarWriter.BLOCK_SIZE; index++) {
      sum += header[index] & 0xFF;
    }
    byte[] text = String.format("%06o", sum).getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(text, 0, header, 148, 6);
    header[154] = 0;
    header[155] = ' ';
  }

  @Test
  void writeAndRead_roundTripWithDirectoriesFilesAndPaxNames() throws Exception {
    String longName = "root/" + "n".repeat(150) + ".txt";
    String utf8Name = "root/résumé-日本語.txt";
    ByteArrayOutputStream archive = new ByteArrayOutputStream();
    TarWriter writer = new TarWriter(archive);
    writer.writeDirectory("root/", 1700000000L, 0755);
    writer.writeDirectory("root/empty", 1700000001L, 0755);
    writer.writeFile("root/a.txt", 5, 1700000002L, 0644, stream("hello"));
    writer.writeFile(longName, 4, 1700000003L, 0644, stream("long"));
    writer.writeFile(utf8Name, 4, 1700000004L, 0755, stream("utf8"));
    writer.finish();

    TarReader reader = new TarReader(new ByteArrayInputStream(archive.toByteArray()));
    TarReader.Entry root = reader.next();
    assertEquals("root/", root.name());
    assertEquals(TarReader.Kind.DIRECTORY, root.kind());
    assertEquals(1700000000L, root.mtimeSeconds());
    assertEquals(0755, root.mode());

    TarReader.Entry empty = reader.next();
    assertEquals("root/empty/", empty.name());
    assertEquals(TarReader.Kind.DIRECTORY, empty.kind());
    assertEquals(1700000001L, empty.mtimeSeconds());

    TarReader.Entry file = reader.next();
    assertEquals("root/a.txt", file.name());
    assertEquals(TarReader.Kind.FILE, file.kind());
    assertEquals(5, file.size());
    assertEquals(1700000002L, file.mtimeSeconds());
    assertEquals(0644, file.mode());
    assertEquals("hello", readContent(reader));

    TarReader.Entry longEntry = reader.next();
    assertEquals(longName, longEntry.name());
    assertEquals("long", readContent(reader));

    TarReader.Entry utf8Entry = reader.next();
    assertEquals(utf8Name, utf8Entry.name());
    assertEquals(0755, utf8Entry.mode());
    assertEquals("utf8", readContent(reader));

    assertNull(reader.next());
    assertNull(reader.next());
  }

  @Test
  void paxRecord_lengthCountsItselfAndUtf8Bytes() {
    assertEquals("9 path=a\n", TarWriter.paxRecord("path", "a"));

    String record = TarWriter.paxRecord("path", "é");
    int space = record.indexOf(' ');
    int length = Integer.parseInt(record.substring(0, space));
    assertEquals(length, record.getBytes(StandardCharsets.UTF_8).length);
    assertTrue(record.endsWith(" path=é\n"), record);
  }

  @Test
  void reader_rejectsCorruptChecksum() throws Exception {
    byte[] archive = singleFileArchive("root/a.txt", "hello");
    archive[0] = (byte) 'X';

    TarReader reader = new TarReader(new ByteArrayInputStream(archive));
    IOException ex = assertThrows(IOException.class, reader::next);
    assertTrue(ex.getMessage().contains("checksum"), ex.getMessage());
  }

  @Test
  void reader_refusesLinkEntries() throws Exception {
    byte[] archive = singleFileArchive("root/link", "hello");
    archive[156] = (byte) '2';
    fixChecksum(archive);

    TarReader reader = new TarReader(new ByteArrayInputStream(archive));
    IOException ex = assertThrows(IOException.class, reader::next);
    assertTrue(ex.getMessage().contains("unsupported"), ex.getMessage());
  }

  @Test
  void reader_reportsTruncatedFileContent() throws Exception {
    byte[] archive = singleFileArchive("root/a.txt", "hello world");
    byte[] truncated = Arrays.copyOf(archive, 512 + 3);

    TarReader reader = new TarReader(new ByteArrayInputStream(truncated));
    assertEquals("root/a.txt", reader.next().name());
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    IOException ex = assertThrows(IOException.class, () -> reader.readFile(out));
    assertTrue(ex.getMessage().contains("Truncated"), ex.getMessage());
  }

  @Test
  void reader_reportsTruncatedHeader() {
    TarReader reader = new TarReader(new ByteArrayInputStream(new byte[100]));
    IOException ex = assertThrows(IOException.class, reader::next);
    assertTrue(ex.getMessage().contains("Truncated"), ex.getMessage());
  }

  @Test
  void writer_reportsFileShorterThanDeclaredSize() {
    ByteArrayOutputStream archive = new ByteArrayOutputStream();
    TarWriter writer = new TarWriter(archive);

    IOException ex =
        assertThrows(
            IOException.class,
            () -> writer.writeFile("root/short.bin", 10, 1000, 0644, stream("abc")));
    assertTrue(ex.getMessage().contains("File changed while sending"), ex.getMessage());
  }
}
