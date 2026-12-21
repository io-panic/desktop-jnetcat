package com.ioleak.jnetcat.core.dns;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Finds the system DNS servers used when {@code --jn-dns-server} is not given: the {@code
 * nameserver} entries of {@code /etc/resolv.conf} on Unix, the {@code NameServer}/{@code
 * DhcpNameServer} values of the Windows TCP/IP registry interfaces on Windows (read through {@code
 * reg.exe}, like {@code ping} is used for ICMP echo). Also reports the search domains and the
 * source the configuration was read from ({@code --jn-dns-servers}).
 */
public final class DnsSystemConfig {

  private static final int REG_TIMEOUT_SECONDS = 5;
  private static final String INTERFACES_KEY =
      "HKLM\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces";
  private static final String PARAMETERS_KEY =
      "HKLM\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters";
  private static final String ADAPTER_KEY_PREFIX =
      "HKLM\\SYSTEM\\CurrentControlSet\\Control\\Network"
          + "\\{4D36E972-E325-11CE-BFC1-08002BE10318}\\";

  /** Where a server entry comes from. */
  public enum Origin {
    RESOLV_CONF,
    REGISTRY_STATIC,
    REGISTRY_DHCP
  }

  /** One configured DNS server and its origin. */
  public record Server(String address, int port, Origin origin, String adapter) {}

  /** Resolver configuration: servers to query (in order), search domains and the source read. */
  public record ResolverConfig(List<Server> servers, List<String> searchDomains, String source) {
    public ResolverConfig {
      servers = servers == null ? List.of() : List.copyOf(servers);
      searchDomains = searchDomains == null ? List.of() : List.copyOf(searchDomains);
    }

    public boolean isEmpty() {
      return servers.isEmpty();
    }

    /** Server addresses in configuration order (without ports). */
    public List<String> addresses() {
      List<String> result = new ArrayList<>(servers.size());
      for (Server server : servers) {
        result.add(server.address());
      }
      return result;
    }
  }

  private DnsSystemConfig() {}

  /** System DNS servers in configuration order; empty when none could be determined. */
  public static List<String> systemServers() {
    return resolve().addresses();
  }

  /** Resolver configuration of the current OS; servers are empty when none could be determined. */
  public static ResolverConfig resolve() {
    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    if (os.contains("win")) {
      return windows();
    }
    return unix();
  }

  private static ResolverConfig unix() {
    Path resolvConf = Path.of("/etc/resolv.conf");
    try {
      return parseResolvConf(resolvConf, Files.readAllLines(resolvConf, StandardCharsets.UTF_8));
    } catch (IOException ignored) {
      // No resolv.conf: the caller reports that no server could be determined
      return new ResolverConfig(List.of(), List.of(), resolvConf.toString());
    }
  }

  /** Parses the {@code nameserver}, {@code search} and {@code domain} lines of a resolv.conf. */
  static ResolverConfig parseResolvConf(Path source, List<String> lines) {
    List<Server> servers = new ArrayList<>();
    List<String> search = new ArrayList<>();
    for (String line : lines) {
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) {
        continue;
      }
      String[] parts = trimmed.split("\\s+");
      if (parts.length < 2) {
        continue;
      }
      switch (parts[0]) {
        case "nameserver" -> addServer(servers, parts[1], Origin.RESOLV_CONF, null);
        case "search" -> {
          for (int index = 1; index < parts.length; index++) {
            addDomain(search, parts[index]);
          }
        }
        case "domain" -> addDomain(search, parts[1]);
        default -> {
          // other directives (options, sortlist...) do not apply to the queries
        }
      }
    }
    return new ResolverConfig(servers, search, source.toString());
  }

  private static ResolverConfig windows() {
    List<String> search = windowsSearchDomains();
    List<Server> staticServers =
        parseRegistryServers(
            regQuery("query", INTERFACES_KEY, "/s", "/v", "NameServer"),
            "NameServer",
            Origin.REGISTRY_STATIC,
            DnsSystemConfig::adapterName);
    if (!staticServers.isEmpty()) {
      return new ResolverConfig(staticServers, search, INTERFACES_KEY);
    }
    List<Server> dhcpServers =
        parseRegistryServers(
            regQuery("query", INTERFACES_KEY, "/s", "/v", "DhcpNameServer"),
            "DhcpNameServer",
            Origin.REGISTRY_DHCP,
            DnsSystemConfig::adapterName);
    return new ResolverConfig(dhcpServers, search, INTERFACES_KEY);
  }

  /**
   * Extracts the {@code valueName} values of a {@code reg query ... /s /v <valueName>} output. Each
   * key line ({@code ...\Interfaces\{guid}}) gives the adapter of the values below it; deeper
   * subkeys keep the interface GUID of their first segment. {@code adapterLookup} maps a GUID to
   * the adapter name ({@code null} when unknown).
   */
  static List<Server> parseRegistryServers(
      String output, String valueName, Origin origin, Function<String, String> adapterLookup) {
    List<Server> servers = new ArrayList<>();
    if (output == null || output.isBlank()) {
      return servers;
    }
    Map<String, String> adapters = new HashMap<>();
    String adapter = null;
    for (String line : output.split("\\R")) {
      String trimmed = line.trim();
      if (trimmed.startsWith("HKEY_")) {
        String guid = interfaceGuid(trimmed);
        adapter = guid == null ? null : adapters.computeIfAbsent(guid, adapterLookup);
        continue;
      }
      int marker = trimmed.indexOf("REG_SZ");
      if (marker < 0 || !trimmed.startsWith(valueName)) {
        continue;
      }
      String value = trimmed.substring(marker + "REG_SZ".length()).trim();
      for (String token : value.split("[,\\s]+")) {
        addServer(servers, token, origin, adapter);
      }
    }
    return servers;
  }

  private static String interfaceGuid(String key) {
    int marker = key.indexOf("\\Interfaces\\");
    if (marker < 0) {
      return null;
    }
    String rest = key.substring(marker + "\\Interfaces\\".length());
    if (!rest.startsWith("{")) {
      return null;
    }
    int close = rest.indexOf('}');
    return close < 0 ? null : rest.substring(0, close + 1);
  }

  private static String adapterName(String guid) {
    String output = regQuery("query", ADAPTER_KEY_PREFIX + guid + "\\Connection", "/v", "Name");
    for (String line : output.split("\\R")) {
      int marker = line.indexOf("REG_SZ");
      if (marker >= 0) {
        String name = line.substring(marker + "REG_SZ".length()).trim();
        if (!name.isEmpty()) {
          return name;
        }
      }
    }
    return null;
  }

  private static List<String> windowsSearchDomains() {
    List<String> domains = new ArrayList<>();
    addRegValues(domains, regQuery("query", PARAMETERS_KEY, "/v", "SearchList"), "SearchList");
    addRegValues(domains, regQuery("query", PARAMETERS_KEY, "/v", "Domain"), "Domain");
    addRegValues(
        domains, regQuery("query", INTERFACES_KEY, "/s", "/v", "DhcpDomain"), "DhcpDomain");
    return domains;
  }

  private static void addRegValues(List<String> domains, String output, String valueName) {
    for (String line : output.split("\\R")) {
      String trimmed = line.trim();
      int marker = trimmed.indexOf("REG_SZ");
      if (marker < 0 || !trimmed.startsWith(valueName)) {
        continue;
      }
      String value = trimmed.substring(marker + "REG_SZ".length()).trim();
      for (String token : value.split("[,\\s]+")) {
        addDomain(domains, token);
      }
    }
  }

  private static String regQuery(String... arguments) {
    List<String> command = new ArrayList<>(arguments.length + 1);
    command.add("reg");
    for (String argument : arguments) {
      command.add(argument);
    }
    Process process = null;
    try {
      process = new ProcessBuilder(command).redirectErrorStream(true).start();
      if (!process.waitFor(REG_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        return "";
      }
      return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException ex) {
      return "";
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      if (process != null) {
        process.destroyForcibly();
      }
      return "";
    }
  }

  private static void addServer(
      List<Server> servers, String candidate, Origin origin, String adapter) {
    if (candidate == null) {
      return;
    }
    String value = candidate.trim();
    if (value.isEmpty()) {
      return;
    }
    if (!value.matches("\\d{1,3}(\\.\\d{1,3}){3}") && value.indexOf(':') < 0) {
      return;
    }
    if (value.equals("0.0.0.0") || value.equals("::") || value.equals("0:0:0:0:0:0:0:0")) {
      return; // DHCP "no server" placeholder on some adapters
    }
    for (Server server : servers) {
      if (server.address().equalsIgnoreCase(value)) {
        return;
      }
    }
    servers.add(new Server(value, 53, origin, adapter));
  }

  private static void addDomain(List<String> domains, String candidate) {
    if (candidate == null) {
      return;
    }
    String value = candidate.trim();
    if (value.isEmpty() || domains.contains(value)) {
      return;
    }
    domains.add(value);
  }
}
