package com.ioleak.jnetcat.core.dns;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.DnsOptions;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.ReverseDns;
import com.ioleak.jnetcat.util.ReverseName;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * PTR lookups for scan and ping reports ({@code --jn-reverse-dns}): queries the DNS server selected
 * by {@code --jn-dns-server} or the system resolver with the DNS wire client, concurrently on
 * virtual threads within a total time budget. Falls back to the OS resolver ({@link ReverseDns})
 * when no DNS server can be determined. Failures and timeouts yield {@code null} (no PTR).
 */
public final class ReverseLookup {

  private static final Log LOG = Log.of(ReverseLookup.class);
  private static final int PTR_TYPE = 12;

  private final List<InetSocketAddress> servers;
  private final int timeoutMs;

  private ReverseLookup(List<InetSocketAddress> servers, int timeoutMs) {
    this.servers = servers;
    this.timeoutMs = timeoutMs;
  }

  /** Lookup through the server of {@code dns} or, without one, the system resolver. */
  public static ReverseLookup forConfig(
      DnsOptions dns, AddressFamily family, boolean resolveDns, int timeoutMs) {
    int timeout = timeoutMs <= 0 ? ReverseDns.DEFAULT_TIMEOUT_MS : timeoutMs;
    int port = dns.serverPort() == null ? 53 : dns.serverPort();
    List<InetAddress> addresses = new ArrayList<>();
    if (dns.serverHost() != null) {
      try {
        addresses.add(AddressResolver.resolveDestination(dns.serverHost(), family, resolveDns));
      } catch (IOException ex) {
        LOG.debug("DNS server {} cannot be resolved: {}", dns.serverHost(), ex.getMessage());
      }
    } else {
      for (String server : DnsSystemConfig.systemServers()) {
        try {
          addresses.add(AddressResolver.resolveDestination(server, family, resolveDns));
        } catch (IOException ex) {
          LOG.debug("System DNS server {} cannot be resolved: {}", server, ex.getMessage());
        }
      }
    }
    List<InetSocketAddress> endpoints = new ArrayList<>(addresses.size());
    for (InetAddress address : addresses) {
      endpoints.add(new InetSocketAddress(address, port));
    }
    return new ReverseLookup(List.copyOf(endpoints), timeout);
  }

  /**
   * Resolves PTR names for the given addresses. The returned map has one entry per distinct
   * address; the value is the host name or {@code null} when unknown/timed out.
   */
  public Map<InetAddress, String> resolveAll(Collection<InetAddress> addresses) {
    Map<InetAddress, String> result = new HashMap<>();
    if (addresses == null || addresses.isEmpty()) {
      return result;
    }
    if (servers.isEmpty()) {
      return ReverseDns.resolveAll(addresses, timeoutMs);
    }
    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    try {
      Map<InetAddress, Future<String>> futures = new LinkedHashMap<>();
      for (InetAddress address : new LinkedHashSet<>(addresses)) {
        futures.put(address, executor.submit(() -> lookup(address)));
      }
      long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
      for (Map.Entry<InetAddress, Future<String>> entry : futures.entrySet()) {
        String ptr = null;
        try {
          long remaining = deadline - System.nanoTime();
          if (remaining > 0) {
            ptr = entry.getValue().get(remaining, TimeUnit.NANOSECONDS);
          } else {
            entry.getValue().cancel(true);
          }
        } catch (TimeoutException ex) {
          entry.getValue().cancel(true);
        } catch (ExecutionException ex) {
          // resolution failure: no PTR
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
        }
        result.put(entry.getKey(), ptr);
      }
    } finally {
      executor.shutdownNow();
    }
    return result;
  }

  private String lookup(InetAddress address) {
    String qname = ReverseName.toArpa(address);
    int id = ThreadLocalRandom.current().nextInt(0x10000);
    byte[] query = DnsWire.encodeQuery(id, qname, PTR_TYPE);
    DnsWire.Message response = null;
    for (InetSocketAddress server : servers) {
      try {
        DnsWire.Message decoded = DnsWire.decode(DnsClient.queryUdp(server, query, id, timeoutMs));
        if (decoded.id() != id) {
          continue;
        }
        if (decoded.truncated()) {
          try (Socket tcp = DnsClient.openTcp(server, timeoutMs)) {
            decoded = DnsWire.decode(DnsClient.queryTcp(tcp, query));
          }
        }
        response = decoded;
        break;
      } catch (IOException ex) {
        LOG.debug("PTR {} via {} failed: {}", qname, server, ex.getMessage());
      }
    }
    if (response == null || response.rcode() != 0) {
      return null;
    }
    for (DnsWire.Record record : response.answers()) {
      if (record.type() == PTR_TYPE) {
        String value = record.data() == null ? "" : record.data().trim();
        while (value.endsWith(".")) {
          value = value.substring(0, value.length() - 1);
        }
        if (!value.isEmpty() && !value.equals(address.getHostAddress())) {
          return value;
        }
      }
    }
    return null;
  }
}
