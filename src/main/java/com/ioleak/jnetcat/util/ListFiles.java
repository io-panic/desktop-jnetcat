package com.ioleak.jnetcat.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads pattern files ({@code --allowfile}, {@code --denyfile}): one entry per line, '#' comments.
 */
public final class ListFiles {

  private ListFiles() {}

  public static List<String> readLines(Path file) throws IOException {
    List<String> result = new ArrayList<>();
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      String value = line.trim();
      if (!value.isEmpty() && !value.startsWith("#")) {
        result.add(value);
      }
    }
    return result;
  }
}
