package com.ioleak.jnetcat.core.dns;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Finds the system DNS servers used when {@code --jn-dns-server} is not given: the {@code
 * nameserver} entries of {@code /etc/resolv.conf} on Unix, the {@code NameServer}/{@code
 * DhcpNameServer} values of the Windows TCP/IP registry interfaces on Windows (read through {@code
 * reg.exe}, like {@code ping} is used for ICMP echo).
 */
public final class DnsSystemConfig {

  private static final int REG_TIMEOUT_SECONDS = 5;

  private DnsSystemConfig() {}

  /** System DNS servers in configuration order; empty when none could be determined. */
  public static List<String> systemServers() {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.contains("win")) {
      return windowsServers();
    }
    return unixServers();
  }

  private static List<String> unixServers() {
    List<String> servers = new ArrayList<>();
    Path resolvConf = Path.of("/etc/resolv.conf");
    try {
      for (String line : Files.readAllLines(resolvConf, StandardCharsets.UTF_8)) {
        String trimmed = line.trim();
        if (trimmed.startsWith("#") || trimmed.startsWith(";")) {
          continue;
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length >= 2 && parts[0].equals("nameserver")) {
          addServer(servers, parts[1]);
        }
      }
    } catch (IOException ignored) {
      // No resolv.conf: the caller reports that no server could be determined
    }
    return servers;
  }

  private static List<String> windowsServers() {
    List<String> servers = new ArrayList<>();
    collectRegistryServers(servers, "NameServer");
    if (servers.isEmpty()) {
      collectRegistryServers(servers, "DhcpNameServer");
    }
    return servers;
  }

  private static void collectRegistryServers(List<String> servers, String valueName) {
    List<String> command =
        List.of(
            "reg",
            "query",
            "HKLM\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces",
            "/s",
            "/v",
            valueName);
    String output;
    Process process = null;
    try {
      process = new ProcessBuilder(command).redirectErrorStream(true).start();
      if (!process.waitFor(REG_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        return;
      }
      output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      return;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      if (process != null) {
        process.destroyForcibly();
      }
      return;
    }
    for (String line : output.split("\\R")) {
      int marker = line.indexOf("REG_SZ");
      if (marker < 0) {
        continue;
      }
      String value = line.substring(marker + "REG_SZ".length()).trim();
      for (String token : value.split("[,\\s]+")) {
        addServer(servers, token);
      }
    }
  }

  private static void addServer(List<String> servers, String candidate) {
    if (candidate == null) {
      return;
    }
    String value = candidate.trim();
    if (value.isEmpty() || servers.contains(value)) {
      return;
    }
    if (value.matches("\\d{1,3}(\\.\\d{1,3}){3}") || value.contains(":")) {
      servers.add(value);
    }
  }
}
