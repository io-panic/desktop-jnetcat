package com.ioleak.jnetcat.core.http;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Simple HTML directory listing with escaped names and URL-encoded links. */
public final class DirectoryListing {

  private static final DateTimeFormatter MODIFIED =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneOffset.UTC);

  private DirectoryListing() {}

  public static String html(String requestPath, Path directory) throws IOException {
    List<Path> entries = new ArrayList<>();
    try (Stream<Path> stream = Files.list(directory)) {
      stream.forEach(entries::add);
    }
    entries.sort(Comparator.comparing(path -> fileName(path).toLowerCase(Locale.ROOT)));

    StringBuilder html = new StringBuilder(512);
    html.append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>Index of ")
        .append(escape(requestPath))
        .append("</title></head><body>\n<h1>Index of ")
        .append(escape(requestPath))
        .append("</h1>\n<hr><pre>\n");

    if (!"/".equals(requestPath)) {
      html.append("<a href=\"../\">../</a>\n");
    }

    for (Path entry : entries) {
      String name = fileName(entry);
      boolean isDirectory = Files.isDirectory(entry);
      String display = escape(name) + (isDirectory ? "/" : "");
      String href = UrlPaths.encodePath(name) + (isDirectory ? "/" : "");
      int padding = Math.max(1, 40 - display.length());
      String size = isDirectory ? "      &lt;dir&gt;" : formatSize(fileSize(entry));
      Instant modified = lastModified(entry);

      html.append("<a href=\"")
          .append(href)
          .append("\">")
          .append(display)
          .append("</a>")
          .append(" ".repeat(padding))
          .append(size)
          .append("  ")
          .append(modified == null ? "?" : MODIFIED.format(modified))
          .append("\n");
    }

    html.append("</pre><hr></body></html>\n");
    return html.toString();
  }

  private static String fileName(Path path) {
    Path fileName = path.getFileName();
    return fileName == null ? path.toString() : fileName.toString();
  }

  private static String formatSize(long size) {
    return size < 0 ? "             -" : String.format(Locale.ROOT, "%12d", size);
  }

  private static long fileSize(Path entry) {
    try {
      return Files.size(entry);
    } catch (IOException ex) {
      return -1;
    }
  }

  private static Instant lastModified(Path entry) {
    try {
      return Files.getLastModifiedTime(entry).toInstant();
    } catch (IOException ex) {
      return null;
    }
  }

  static String escape(String text) {
    StringBuilder escaped = new StringBuilder(text.length() + 8);
    for (int index = 0; index < text.length(); index++) {
      char character = text.charAt(index);
      switch (character) {
        case '&' -> escaped.append("&amp;");
        case '<' -> escaped.append("&lt;");
        case '>' -> escaped.append("&gt;");
        case '"' -> escaped.append("&quot;");
        case '\'' -> escaped.append("&#39;");
        default -> escaped.append(character);
      }
    }
    return escaped.toString();
  }
}
