package com.ioleak.jnetcat.core.dns;

import com.ioleak.jnetcat.config.DnsOptions;
import com.ioleak.jnetcat.config.DnsRecordType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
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
 * One-shot DNS queries ({@code --jn-dns <type> <name...>}): sends a recursive query over UDP to the
 * configured server (the system resolver address by default), retries over TCP when the response is
 * truncated, and prints one tab-separated line per record ({@code name ttl class type data}).
 * {@code AXFR} always uses TCP and prints every record of the zone transfer. Exit code 0 when every
 * query succeeded (NOERROR), 1 otherwise.
 */
public final class DnsTool {

  private static final Log LOG = Log.of(DnsTool.class);
  private static final int DEFAULT_TIMEOUT_MS = 10_000;
  private static final int SOA_TYPE = 6;

  private final RunConfig config;

  public DnsTool(RunConfig config) {
    if (!config.isDns()) {
      throw new IllegalArgumentException("DnsTool requires a DNS configuration (--jn-dns <type>)");
    }
    this.config = config;
  }

  /** Runs every query; returns 0 when all succeeded, 1 on any error or error RCODE. */
  public int execute(PrintStream out, PrintStream err) throws IOException {
    DnsOptions options = config.dns();
    DnsRecordType type = options.type();
    List<InetSocketAddress> servers = resolveServers(options);
    int timeoutMs = config.timing().connectTimeoutMs();
    if (timeoutMs <= 0) {
      timeoutMs = DEFAULT_TIMEOUT_MS;
    }

    Path outputFile = config.output().outputFile();
    OutputStream target =
        outputFile == null ? out : Io.openOutput(outputFile, config.output().append());
    boolean allOk = true;
    try {
      for (String name : options.names()) {
        boolean ok =
            type == DnsRecordType.AXFR
                ? axfr(type, name, servers, timeoutMs, target, err)
                : query(type, name, servers, timeoutMs, target, err);
        allOk &= ok;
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

  private List<InetSocketAddress> resolveServers(DnsOptions options) throws IOException {
    int port = options.serverPort() == null ? 53 : options.serverPort();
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
      for (String server : DnsSystemConfig.systemServers()) {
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

  private boolean query(
      DnsRecordType type,
      String name,
      List<InetSocketAddress> servers,
      int timeoutMs,
      OutputStream target,
      PrintStream err)
      throws IOException {
    int id = ThreadLocalRandom.current().nextInt(0x10000);
    byte[] message = encodeQuery(id, name, type);

    DnsWire.Message response = null;
    InetSocketAddress used = null;
    IOException lastError = null;
    for (InetSocketAddress server : servers) {
      try {
        response = issue(type, name, message, id, server, timeoutMs);
        used = server;
        lastError = null;
        break;
      } catch (IOException ex) {
        lastError = ex;
        response = null;
        LOG.debug("DNS query {} {} via {} failed: {}", type, name, server, ex.getMessage());
      }
    }
    if (response == null) {
      err.println(
          "error: DNS query "
              + type.name()
              + " "
              + name
              + " failed ("
              + (lastError == null ? "no DNS server available" : lastError.getMessage())
              + ")");
      return false;
    }
    if (response.rcode() != 0) {
      err.println(
          "error: DNS query "
              + type.name()
              + " "
              + name
              + ": "
              + DnsWire.rcodeText(response.rcode()));
      return false;
    }
    writeRecords(target, response.answers());
    writeRecords(target, response.authority());
    writeRecords(target, response.additional());
    LOG.debug("{} {} via {} -> {} record(s)", name, type, used, response.recordCount());
    return true;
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
      DnsRecordType type,
      String name,
      List<InetSocketAddress> servers,
      int timeoutMs,
      OutputStream target,
      PrintStream err)
      throws IOException {
    int id = ThreadLocalRandom.current().nextInt(0x10000);
    byte[] query = encodeQuery(id, name, type);
    IOException lastError = null;
    for (InetSocketAddress server : servers) {
      try {
        return transferZone(server, name, query, id, target, err, timeoutMs);
      } catch (IOException ex) {
        lastError = ex;
        LOG.debug("AXFR {} via {} failed: {}", name, server, ex.getMessage());
      }
    }
    err.println(
        "error: AXFR "
            + name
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
          writeRecord(target, record);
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

  private static void writeRecords(OutputStream target, List<DnsWire.Record> records)
      throws IOException {
    for (DnsWire.Record record : records) {
      writeRecord(target, record);
    }
  }

  private static void writeRecord(OutputStream target, DnsWire.Record record) throws IOException {
    String line =
        record.name()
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
