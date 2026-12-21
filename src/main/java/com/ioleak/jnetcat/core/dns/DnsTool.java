package com.ioleak.jnetcat.core.dns;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.DnsOptions;
import com.ioleak.jnetcat.config.DnsRecordType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.ReverseName;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One-shot DNS queries ({@code --jn-dns [type] <name...>}): sends a recursive query over UDP to the
 * configured server (the system resolver address by default), retries over TCP when the response is
 * truncated, and prints one tab-separated line per record ({@code name ttl class type data}).
 * {@code AXFR} always uses TCP and prints every record of the zone transfer. Without a type the
 * query type is chosen from the input: IP literals use {@code PTR} ({@code in-addr.arpa}/{@code
 * ip6.arpa}), host names {@code A} and {@code AAAA} (-4/-6 restrict the family). {@code
 * --jn-dns-servers} prints the resolver configuration instead of querying. Exit code 0 when every
 * query succeeded (NOERROR), 1 otherwise.
 */
public final class DnsTool {

  private static final Log LOG = Log.of(DnsTool.class);
  private static final int DEFAULT_TIMEOUT_MS = 10_000;
  private static final int SOA_TYPE = 6;

  private enum Outcome {
    OK,
    FAILED
  }

  private record Query(String label, String name, DnsRecordType type) {}

  private final RunConfig config;

  public DnsTool(RunConfig config) {
    if (!config.isDns()) {
      throw new IllegalArgumentException("DnsTool requires a DNS configuration (--jn-dns)");
    }
    this.config = config;
  }

  /** Runs every query; returns 0 when all succeeded, 1 on any error or error RCODE. */
  public int execute(PrintStream out, PrintStream err) throws IOException {
    DnsOptions options = config.dns();
    DnsSystemConfig.ResolverConfig system = DnsSystemConfig.resolve();
    List<InetSocketAddress> servers = resolveServers(options, system);
    int timeoutMs = config.timing().connectTimeoutMs();
    if (timeoutMs <= 0) {
      timeoutMs = DEFAULT_TIMEOUT_MS;
    }

    Path outputFile = config.output().outputFile();
    OutputStream target =
        outputFile == null ? out : Io.openOutput(outputFile, config.output().append());
    boolean allOk = true;
    try {
      if (options.showServers()) {
        writeResolverConfig(target, system);
      } else {
        reportServers(servers, system, options, err);
        for (String name : options.names()) {
          boolean nameOk = true;
          for (Query query : plan(name, options)) {
            Outcome outcome =
                query.type() == DnsRecordType.AXFR
                    ? (axfr(query, servers, timeoutMs, target, err) ? Outcome.OK : Outcome.FAILED)
                    : send(query, servers, timeoutMs, target, err);
            if (outcome == Outcome.FAILED) {
              nameOk = false;
              break; // NXDOMAIN or transport error: skip the remaining types of this name
            }
          }
          allOk &= nameOk;
        }
      }
      target.flush();
      if (outputFile == null && out.checkError()) {
        throw new IOException("Cannot write DNS output to stdout");
      }
    } finally {
      if (outputFile != null) {
        target.close();
      }
    }
    return allOk ? 0 : 1;
  }

  private List<InetSocketAddress> resolveServers(
      DnsOptions options, DnsSystemConfig.ResolverConfig system) throws IOException {
    int port = options.serverPort() == null ? 53 : options.serverPort();
    if (options.showServers()) {
      return List.of();
    }
    List<InetAddress> addresses = new ArrayList<>();
    if (options.serverHost() != null) {
      try {
        addresses.add(
            AddressResolver.resolveDestination(
                options.serverHost(), config.endpoint().family(), config.endpoint().resolveDns()));
      } catch (UnknownHostException ex) {
        throw new IOException(
            "Cannot resolve DNS server " + options.serverHost() + " (" + ex.getMessage() + ")", ex);
      }
    } else {
      for (String server : system.addresses()) {
        try {
          addresses.add(
              AddressResolver.resolveDestination(
                  server, config.endpoint().family(), config.endpoint().resolveDns()));
        } catch (UnknownHostException ex) {
          LOG.debug("System DNS server {} cannot be resolved: {}", server, ex.getMessage());
        }
      }
      if (addresses.isEmpty()) {
        throw new IOException(
            "Cannot determine the system DNS server (use --jn-dns-server <host[:port]>)");
      }
    }
    List<InetSocketAddress> endpoints = new ArrayList<>(addresses.size());
    for (InetAddress address : addresses) {
      endpoints.add(new InetSocketAddress(address, port));
    }
    return endpoints;
  }

  /** {@code --jn-dns-servers}: source, servers and search domains of the system resolver. */
  private static void writeResolverConfig(
      OutputStream target, DnsSystemConfig.ResolverConfig system) throws IOException {
    if (system.isEmpty()) {
      throw new IOException(
          "Cannot determine the system DNS server (source: "
              + system.source()
              + "; use --jn-dns-server <host[:port]>)");
    }
    List<String> lines = new ArrayList<>();
    lines.add("source\t" + system.source());
    for (DnsSystemConfig.Server server : system.servers()) {
      StringBuilder details = new StringBuilder(originText(server.origin()));
      if (server.adapter() != null && !server.adapter().isBlank()) {
        details.append(' ').append(server.adapter());
      }
      lines.add("nameserver\t" + server.address() + ":" + server.port() + "\t" + details);
    }
    for (String domain : system.searchDomains()) {
      lines.add("search\t" + domain);
    }
    for (String line : lines) {
      target.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }
  }

  private static String originText(DnsSystemConfig.Origin origin) {
    return switch (origin) {
      case RESOLV_CONF -> "resolv.conf";
      case REGISTRY_STATIC -> "registry NameServer";
      case REGISTRY_DHCP -> "registry DhcpNameServer";
    };
  }

  /**
   * Automatic mode always reports the server on stderr (one line, stdout stays the record data);
   * with an explicit type the server is only logged with -v.
   */
  private static void reportServers(
      List<InetSocketAddress> servers,
      DnsSystemConfig.ResolverConfig system,
      DnsOptions options,
      PrintStream err) {
    String endpoint = formatServers(servers);
    String origin =
        options.serverHost() != null ? "--jn-dns-server" : "system resolver, " + system.source();
    if (options.auto()) {
      err.println("dns: querying " + endpoint + " (" + origin + ")");
    } else {
      LOG.debug("dns: querying {} ({})", endpoint, origin);
    }
  }

  private static String formatServers(List<InetSocketAddress> servers) {
    StringBuilder text = new StringBuilder();
    for (InetSocketAddress server : servers) {
      if (text.length() > 0) {
        text.append(", ");
      }
      String host = server.getAddress().getHostAddress();
      text.append(host.indexOf(':') >= 0 ? "[" + host + "]" : host)
          .append(':')
          .append(server.getPort());
    }
    return text.toString();
  }

  /** Expands one input into the queries to send (explicit types or the automatic selection). */
  private List<Query> plan(String name, DnsOptions options) {
    if (!options.auto()) {
      List<Query> queries = new ArrayList<>(options.types().size());
      for (DnsRecordType type : options.types()) {
        queries.add(new Query(name, queryName(name, type), type));
      }
      return queries;
    }
    if (ReverseName.isIpLiteral(name)) {
      return List.of(new Query(name, ReverseName.toQueryName(name), DnsRecordType.PTR));
    }
    AddressFamily family = config.endpoint().family();
    List<Query> queries = new ArrayList<>(2);
    if (family != AddressFamily.IPV6) {
      queries.add(new Query(name, name, DnsRecordType.A));
    }
    if (family != AddressFamily.IPV4) {
      queries.add(new Query(name, name, DnsRecordType.AAAA));
    }
    return queries;
  }

  /**
   * PTR queries convert IP literals to {@code in-addr.arpa}/{@code ip6.arpa}; other types keep it.
   */
  private static String queryName(String name, DnsRecordType type) {
    return type == DnsRecordType.PTR ? ReverseName.toQueryName(name) : name;
  }

  private Outcome send(
      Query query,
      List<InetSocketAddress> servers,
      int timeoutMs,
      OutputStream target,
      PrintStream err)
      throws IOException {
    int id = ThreadLocalRandom.current().nextInt(0x10000);
    byte[] message = encodeQuery(id, query.name(), query.type());

    DnsWire.Message response = null;
    InetSocketAddress used = null;
    IOException lastError = null;
    for (InetSocketAddress server : servers) {
      try {
        response = issue(query.type(), query.name(), message, id, server, timeoutMs);
        used = server;
        lastError = null;
        break;
      } catch (IOException ex) {
        lastError = ex;
        response = null;
        LOG.debug(
            "DNS query {} {} via {} failed: {}",
            query.type(),
            query.name(),
            server,
            ex.getMessage());
      }
    }
    if (response == null) {
      err.println(
          "error: DNS query "
              + query.type().name()
              + " "
              + query.label()
              + " failed ("
              + (lastError == null ? "no DNS server available" : lastError.getMessage())
              + ")");
      return Outcome.FAILED;
    }
    if (response.rcode() != 0) {
      err.println(
          "error: DNS query "
              + query.type().name()
              + " "
              + query.label()
              + ": "
              + DnsWire.rcodeText(response.rcode()));
      return Outcome.FAILED;
    }
    // PTR answers of an IP literal are labelled with the address the user typed; every other record
    // keeps its own owner name (CNAME chains stay visible).
    String header =
        query.type() == DnsRecordType.PTR && !query.label().equals(query.name())
            ? query.label()
            : null;
    writeRecords(target, header, response.answers());
    writeRecords(target, header, response.authority());
    writeRecords(target, header, response.additional());
    LOG.debug(
        "{} {} via {} -> {} record(s)", query.name(), query.type(), used, response.recordCount());
    return Outcome.OK;
  }

  private DnsWire.Message issue(
      DnsRecordType type,
      String name,
      byte[] query,
      int id,
      InetSocketAddress server,
      int timeoutMs)
      throws IOException {
    DnsWire.Message response;
    if (type == DnsRecordType.AXFR) {
      throw new IllegalStateException("AXFR uses the zone transfer path");
    }
    byte[] udp = DnsClient.queryUdp(server, query, id, timeoutMs);
    response = DnsWire.decode(udp);
    if (response.id() != id) {
      throw new IOException("response id does not match the query");
    }
    if (response.truncated()) {
      LOG.debug("DNS response for {} from {} is truncated, retrying over TCP", name, server);
      try (Socket tcp = DnsClient.openTcp(server, timeoutMs)) {
        response = DnsWire.decode(DnsClient.queryTcp(tcp, query));
      }
      if (response.id() != id) {
        throw new IOException("response id does not match the query");
      }
    }
    return response;
  }

  private boolean axfr(
      Query query,
      List<InetSocketAddress> servers,
      int timeoutMs,
      OutputStream target,
      PrintStream err)
      throws IOException {
    int id = ThreadLocalRandom.current().nextInt(0x10000);
    byte[] message = encodeQuery(id, query.name(), query.type());
    IOException lastError = null;
    for (InetSocketAddress server : servers) {
      try {
        return transferZone(server, query.name(), message, id, target, err, timeoutMs);
      } catch (IOException ex) {
        lastError = ex;
        LOG.debug("AXFR {} via {} failed: {}", query.name(), server, ex.getMessage());
      }
    }
    err.println(
        "error: AXFR "
            + query.name()
            + " failed ("
            + (lastError == null ? "no DNS server available" : lastError.getMessage())
            + ")");
    return false;
  }

  private boolean transferZone(
      InetSocketAddress server,
      String name,
      byte[] query,
      int id,
      OutputStream target,
      PrintStream err,
      int timeoutMs)
      throws IOException {
    try (Socket socket = DnsClient.openTcp(server, timeoutMs)) {
      OutputStream output = socket.getOutputStream();
      output.write((query.length >> 8) & 0xff);
      output.write(query.length & 0xff);
      output.write(query);
      output.flush();
      InputStream input = socket.getInputStream();
      int soaRecords = 0;
      int written = 0;
      while (true) {
        byte[] raw;
        try {
          raw = DnsClient.readTcpMessage(input);
        } catch (IOException ex) {
          throw new IOException("AXFR " + name + " ended early (" + ex.getMessage() + ")", ex);
        }
        DnsWire.Message response = DnsWire.decode(raw);
        if (response.rcode() != 0) {
          err.println("error: AXFR " + name + ": " + DnsWire.rcodeText(response.rcode()));
          return false;
        }
        for (DnsWire.Record record : response.answers()) {
          writeRecord(target, record.name(), record);
          written++;
          if (record.type() == SOA_TYPE) {
            soaRecords++;
          }
        }
        if (soaRecords >= 2) {
          break;
        }
      }
      LOG.debug("AXFR {} from {} -> {} record(s)", name, server, written);
      if (written == 0) {
        err.println("error: AXFR " + name + ": empty zone transfer");
        return false;
      }
      return true;
    }
  }

  private static byte[] encodeQuery(int id, String name, DnsRecordType type) throws IOException {
    try {
      return DnsWire.encodeQuery(id, name, type.code());
    } catch (IllegalArgumentException ex) {
      throw new IOException(ex.getMessage(), ex);
    }
  }

  private static void writeRecords(OutputStream target, String header, List<DnsWire.Record> records)
      throws IOException {
    for (DnsWire.Record record : records) {
      writeRecord(target, header == null ? record.name() : header, record);
    }
  }

  private static void writeRecord(OutputStream target, String name, DnsWire.Record record)
      throws IOException {
    String line =
        name
            + "\t"
            + record.ttl()
            + "\t"
            + DnsWire.className(record.recordClass())
            + "\t"
            + DnsWire.typeName(record.type())
            + "\t"
            + record.data()
            + "\n";
    target.write(line.getBytes(StandardCharsets.UTF_8));
  }
}
