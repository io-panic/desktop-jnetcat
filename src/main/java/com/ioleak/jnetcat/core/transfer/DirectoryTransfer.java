package com.ioleak.jnetcat.core.transfer;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.core.archive.TarReader;
import com.ioleak.jnetcat.core.archive.TarWriter;
import com.ioleak.jnetcat.util.Log;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;

/**
 * Streams directories over a TCP connection as a tar archive ({@code --jn-send-dir} / {@code
 * --jn-receive-dir}) while computing the SHA-256 of the wire bytes. {@link Compression#GZIP}
 * ({@code --jn-gzip}) wraps the tar stream in gzip; the receiver detects tar and tar.gz on its own.
 * Symlinks and special files are skipped on the sending side; extraction refuses anything that
 * would escape the destination directory.
 */
public final class DirectoryTransfer {

  private static final Log LOG = Log.of(DirectoryTransfer.class);
  private static final int BUFFER_SIZE = 8192;
  private static final int DIR_MODE = 0755;

  /**
   * Outcome of a directory transfer: {@code bytes} and {@code sha256} describe the wire stream
   * (compressed when {@code gzip} is true), {@code skipped} counts the entries the sender could not
   * include.
   */
  public record Result(long bytes, String sha256, int files, int dirs, int skipped, boolean gzip) {}

  /** Archive format label used in the transfer log lines. */
  public static String archiveLabel(boolean gzip) {
    return gzip ? "tar.gz" : "tar";
  }

  private DirectoryTransfer() {}

  /**
   * Streams the given directories as one tar (or tar.gz) archive. Each directory is stored under
   * its own name ({@code reports/...}); symlinks, special files and unreadable files are skipped.
   */
  public static Result send(OutputStream out, List<Path> roots, Compression compression)
      throws IOException {
    if (roots == null || roots.isEmpty()) {
      throw new IOException("No directory to send");
    }
    for (Path root : roots) {
      if (!Files.exists(root)) {
        throw new IOException("Send directory not found: " + root);
      }
      if (!Files.isDirectory(root)) {
        throw new IOException("Send directory is not a directory: " + root);
      }
    }

    WireDigest.Output wire = new WireDigest.Output(out);
    Counter counter = new Counter();
    if (compression == Compression.GZIP) {
      try (GZIPOutputStream gzip =
          new GZIPOutputStream(new WireDigest.NonClosingOutput(wire), BUFFER_SIZE)) {
        writeArchive(gzip, roots, counter);
      }
    } else {
      writeArchive(wire, roots, counter);
    }
    wire.flush();
    return new Result(
        wire.bytes(),
        wire.hexDigest(),
        counter.files,
        counter.dirs,
        counter.skipped,
        compression == Compression.GZIP);
  }

  private static void writeArchive(OutputStream target, List<Path> roots, Counter counter)
      throws IOException {
    TarWriter tar = new TarWriter(target);
    for (Path root : roots) {
      addRoot(tar, root, counter);
    }
    tar.finish();
  }

  private static void addRoot(TarWriter tar, Path root, Counter counter) throws IOException {
    Path absolute = root.toAbsolutePath().normalize();
    String baseName = baseName(absolute);
    BasicFileAttributes rootAttributes =
        Files.readAttributes(absolute, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    tar.writeDirectory(baseName + "/", mtimeSeconds(rootAttributes), DIR_MODE);
    counter.dirs++;
    addChildren(tar, absolute, baseName, absolute, counter);
  }

  /**
   * Adds the entries of {@code directory} in name order (deterministic archive, no link follow).
   */
  private static void addChildren(
      TarWriter tar, Path root, String baseName, Path directory, Counter counter)
      throws IOException {
    List<Path> entries = new ArrayList<>();
    try (Stream<Path> stream = Files.list(directory)) {
      stream.forEach(entries::add);
    } catch (UncheckedIOException ex) {
      counter.skipped++;
      LOG.warn("Cannot list {} ({})", directory, ex.getMessage());
      return;
    } catch (IOException ex) {
      counter.skipped++;
      LOG.warn("Cannot list {} ({})", directory, ex.getMessage());
      return;
    }
    entries.sort(Comparator.comparing(path -> path.getFileName().toString()));

    for (Path entry : entries) {
      BasicFileAttributes attrs;
      try {
        attrs = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      } catch (IOException ex) {
        counter.skipped++;
        LOG.warn("Skipping {} ({})", entry, ex.getMessage());
        continue;
      }
      if (attrs.isSymbolicLink() || (!attrs.isRegularFile() && !attrs.isDirectory())) {
        counter.skipped++;
        LOG.warn("Skipping {} (not a regular file)", entry);
        continue;
      }
      if (attrs.isDirectory()) {
        tar.writeDirectory(entryPath(baseName, root, entry), mtimeSeconds(attrs), DIR_MODE);
        counter.dirs++;
        addChildren(tar, root, baseName, entry, counter);
        continue;
      }
      InputStream content;
      try {
        content = Files.newInputStream(entry);
      } catch (IOException ex) {
        counter.skipped++;
        LOG.warn("Skipping {} ({})", entry, ex.getMessage());
        continue;
      }
      try (content) {
        long size = Files.size(entry);
        tar.writeFile(
            entryPath(baseName, root, entry), size, mtimeSeconds(attrs), fileMode(entry), content);
        counter.files++;
      }
    }
  }

  /**
   * Extracts a tar (or tar.gz, auto-detected) stream into {@code destination}, created when
   * missing. Existing files are overwritten through a {@code .part} file; nothing is written
   * outside {@code destination}. {@link Compression#GZIP} on the receiving side requires the stream
   * to be gzip-compressed.
   */
  public static Result receive(InputStream in, Path destination, Compression compression)
      throws IOException {
    if (destination == null) {
      throw new IOException("Receive directory is not set");
    }
    Path dest = destination.toAbsolutePath().normalize();
    Files.createDirectories(dest);
    Path destReal = dest.toRealPath();

    WireDigest.Input wire = new WireDigest.Input(in);
    PushbackInputStream peeked = new PushbackInputStream(wire, 2);
    boolean gzipped = WireDigest.peekGzip(peeked);
    if (compression == Compression.GZIP && !gzipped) {
      throw new IOException(
          "Sender did not compress the stream (missing 1F 8B header); remove --jn-gzip or enable it"
              + " on the sending side");
    }

    Counter counter = new Counter();
    try {
      InputStream archive = gzipped ? new GZIPInputStream(peeked, BUFFER_SIZE) : peeked;
      TarReader tar = new TarReader(archive);
      TarReader.Entry entry;
      while ((entry = tar.next()) != null) {
        Path target = resolveTarget(destReal, entry.name());
        if (entry.kind() == TarReader.Kind.DIRECTORY) {
          prepareDirectory(destReal, target);
          counter.dirs++;
        } else {
          extractFile(tar, destReal, target, entry);
          counter.files++;
        }
      }
      drain(archive);
    } catch (ZipException ex) {
      throw new IOException("Compressed stream is corrupt (" + ex.getMessage() + ")", ex);
    } catch (EOFException ex) {
      throw new IOException("Compressed stream is truncated", ex);
    }
    return new Result(wire.bytes(), wire.hexDigest(), counter.files, counter.dirs, 0, gzipped);
  }

  private static Path resolveTarget(Path destReal, String name) throws IOException {
    if (name == null || name.isEmpty()) {
      throw new IOException("Archive entry with an empty name");
    }
    if (name.indexOf('\0') >= 0) {
      throw new IOException("Archive entry with a NUL byte in its name");
    }
    if (name.startsWith("/")) {
      throw new IOException("Refusing absolute archive entry: " + name);
    }
    if (File.separatorChar == '\\' && (name.indexOf('\\') >= 0 || name.indexOf(':') >= 0)) {
      throw new IOException("Refusing archive entry '" + name + "'");
    }
    Path target = destReal;
    for (String segment : name.split("/")) {
      if (segment.isEmpty() || segment.equals(".")) {
        continue;
      }
      if (segment.equals("..")) {
        throw new IOException("Refusing archive entry with '..': " + name);
      }
      try {
        target = target.resolve(segment);
      } catch (InvalidPathException ex) {
        throw new IOException(
            "Refusing archive entry '" + name + "' (" + ex.getMessage() + ")", ex);
      }
    }
    target = target.normalize();
    if (!target.startsWith(destReal)) {
      throw new IOException("Refusing archive entry outside the destination: " + name);
    }
    return target;
  }

  private static void prepareDirectory(Path destReal, Path target) throws IOException {
    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
      if (Files.isSymbolicLink(target)) {
        throw new IOException("Refusing to write through symbolic link: " + target);
      }
      if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
        throw new IOException("Archive directory conflicts with an existing file: " + target);
      }
    } else {
      Files.createDirectories(target);
    }
    ensureInside(destReal, target);
  }

  private static void extractFile(TarReader tar, Path destReal, Path target, TarReader.Entry entry)
      throws IOException {
    Path parent = target.getParent();
    if (parent == null) {
      throw new IOException("Invalid archive entry: " + entry.name());
    }
    Files.createDirectories(parent);
    ensureInside(destReal, parent);
    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
      if (Files.isSymbolicLink(target)) {
        throw new IOException("Refusing to overwrite symbolic link: " + target);
      }
      if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
        throw new IOException("Archive file conflicts with an existing directory: " + target);
      }
    }

    Path part = target.resolveSibling(target.getFileName() + ".part");
    try {
      try (OutputStream out =
          Files.newOutputStream(
              part,
              StandardOpenOption.CREATE,
              StandardOpenOption.TRUNCATE_EXISTING,
              StandardOpenOption.WRITE)) {
        tar.readFile(out);
      }
      moveIntoPlace(part, target);
    } catch (IOException ex) {
      deleteQuietly(part);
      throw ex;
    }
    applyMtime(target, entry.mtimeSeconds());
  }

  private static void moveIntoPlace(Path part, Path target) throws IOException {
    try {
      Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException ex) {
      Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private static void ensureInside(Path destReal, Path path) throws IOException {
    if (!path.toRealPath().startsWith(destReal)) {
      throw new IOException("Refusing to write outside the destination: " + path);
    }
  }

  private static void deleteQuietly(Path path) {
    try {
      Files.deleteIfExists(path);
    } catch (IOException ignored) {
      // Best effort cleanup of the partial file
    }
  }

  private static void applyMtime(Path target, long mtimeSeconds) {
    if (mtimeSeconds <= 0) {
      return;
    }
    try {
      Files.setLastModifiedTime(target, FileTime.fromMillis(mtimeSeconds * 1000L));
    } catch (IOException ex) {
      LOG.debug("Cannot set modification time of {}: {}", target, ex.getMessage());
    }
  }

  /** Consumes the remaining bytes (end-of-archive blocks and gzip trailer) up to EOF. */
  private static void drain(InputStream in) throws IOException {
    byte[] buffer = new byte[BUFFER_SIZE];
    while (in.read(buffer) != -1) {
      // the SHA-256 has to cover the whole wire stream and the gzip trailer must be validated
    }
  }

  private static String baseName(Path absolute) {
    Path name = absolute.getFileName();
    if (name == null) {
      return "root";
    }
    String text = name.toString();
    return text.isEmpty() || text.equals(".") || text.equals("..") ? "root" : text;
  }

  private static String entryPath(String baseName, Path root, Path file) {
    StringBuilder name = new StringBuilder(baseName);
    Path relative = root.relativize(file);
    for (Path segment : relative) {
      name.append('/').append(segment.toString());
    }
    return name.toString();
  }

  private static long mtimeSeconds(BasicFileAttributes attrs) {
    long millis = attrs.lastModifiedTime().toMillis();
    return millis <= 0 ? 0 : millis / 1000;
  }

  /**
   * {@code 0755} for owner-executable files, {@code 0644} otherwise (0644 on non-POSIX systems).
   */
  private static int fileMode(Path file) {
    try {
      PosixFileAttributes posix = Files.readAttributes(file, PosixFileAttributes.class);
      return posix.permissions().contains(PosixFilePermission.OWNER_EXECUTE) ? 0755 : 0644;
    } catch (IOException | UnsupportedOperationException ex) {
      return 0644;
    }
  }

  private static final class Counter {
    int files;
    int dirs;
    int skipped;
  }
}
