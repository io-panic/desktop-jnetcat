package com.ioleak.jnetcat.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Built-in ranked table of well-known TCP ports and their common service names (JNetcat's own list,
 * not Nmap's {@code nmap-services} database). Used by {@code --jn-top-ports}, {@code --jn-ports}
 * service names and default service labels.
 */
public final class PortServices {

  private static final String RESOURCE = "/com/ioleak/jnetcat/util/ports.txt";

  private record Entry(int port, String name) {}

  private static final List<Entry> RANKED = load();
  private static final Map<Integer, String> BY_PORT = byPort();
  private static final Map<String, Integer> BY_NAME = byName();

  private PortServices() {}

  /** Number of entries in the built-in table. */
  public static int size() {
    return RANKED.size();
  }

  /** The {@code count} most common ports, in rank order. */
  public static List<Integer> top(int count) {
    if (count < 1 || count > RANKED.size()) {
      throw new IllegalArgumentException(
          "top-ports must be between 1 and " + RANKED.size() + " (got " + count + ")");
    }
    List<Integer> ports = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      ports.add(RANKED.get(index).port());
    }
    return List.copyOf(ports);
  }

  /** Service name of the built-in table for a port, or {@code null} when unknown. */
  public static String name(int port) {
    return BY_PORT.get(port);
  }

  /** First (best ranked) port of a service name, or {@code null} when unknown. */
  public static Integer portForName(String name) {
    if (name == null) {
      return null;
    }
    return BY_NAME.get(name.trim().toLowerCase(Locale.ROOT));
  }

  private static List<Entry> load() {
    InputStream stream = PortServices.class.getResourceAsStream(RESOURCE);
    if (stream == null) {
      throw new IllegalStateException("Missing port table resource " + RESOURCE);
    }

    List<Entry> entries = new ArrayList<>();
    java.util.Set<Integer> seen = new HashSet<>();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      int lineNumber = 0;
      while ((line = reader.readLine()) != null) {
        lineNumber++;
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
          continue;
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length != 2) {
          throw new IllegalStateException(
              "Invalid port table line " + lineNumber + " in " + RESOURCE + ": " + line);
        }
        int port;
        try {
          port = Integer.parseInt(parts[0]);
        } catch (NumberFormatException ex) {
          throw new IllegalStateException(
              "Invalid port on line " + lineNumber + " in " + RESOURCE + ": " + line);
        }
        if (port < 1 || port > 65535) {
          throw new IllegalStateException(
              "Port out of range on line " + lineNumber + " in " + RESOURCE + ": " + line);
        }
        if (!seen.add(port)) {
          continue;
        }
        entries.add(new Entry(port, parts[1].toLowerCase(Locale.ROOT)));
      }
    } catch (IOException ex) {
      throw new IllegalStateException(
          "Cannot read port table resource " + RESOURCE + ": " + ex.getMessage(), ex);
    }
    return List.copyOf(entries);
  }

  private static Map<Integer, String> byPort() {
    Map<Integer, String> result = new HashMap<>();
    for (Entry entry : RANKED) {
      result.putIfAbsent(entry.port(), entry.name());
    }
    return Map.copyOf(result);
  }

  private static Map<String, Integer> byName() {
    Map<String, Integer> result = new HashMap<>();
    for (Entry entry : RANKED) {
      result.putIfAbsent(entry.name(), entry.port());
    }
    return Map.copyOf(result);
  }
}
