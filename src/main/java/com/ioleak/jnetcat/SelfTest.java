package com.ioleak.jnetcat;

import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.filter.FilterTool;
import com.ioleak.jnetcat.core.ping.PingOutputParser;
import com.ioleak.jnetcat.core.ping.PingResult;
import com.ioleak.jnetcat.core.ping.SystemPing;
import com.ioleak.jnetcat.core.ping.report.PingCsvReport;
import com.ioleak.jnetcat.core.ping.report.PingJsonReport;
import com.ioleak.jnetcat.core.ping.report.PingTextReport;
import com.ioleak.jnetcat.core.proxy.ProxyIo;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;
import com.ioleak.jnetcat.core.scan.report.ScanCsvReport;
import com.ioleak.jnetcat.core.scan.report.ScanJsonReport;
import com.ioleak.jnetcat.core.scan.report.ScanTextReport;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.HexOutput;
import com.ioleak.jnetcat.util.HostPort;
import com.ioleak.jnetcat.util.HostTemplate;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.PortServices;
import com.ioleak.jnetcat.util.ReverseDns;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * Build-time self-test run with the bundled {@code jlink} runtime (see pom.xml). It exercises the
 * runtime code paths: logger, profile parsing and the output formatters. Any missing JDK module
 * fails here.
 */
public final class SelfTest {

  private static final Log LOG = Log.of(SelfTest.class);

  private SelfTest() {}

  public static void main(String[] args) {
    try {
      LOG.info("self-test: logging initialized");

      RunConfig.Builder builder = RunConfig.builder();
      ProfileLoader.apply(Path.of("conf", "options.properties"), builder);
      RunConfig config = builder.build();

      ByteArrayOutputStream out = new ByteArrayOutputStream();
      HexOutput hex = new HexOutput(out);
      byte[] data = {0x41, 0x42};
      hex.onData(Direction.OUT, data, 0, data.length);
      hex.onData(Direction.IN, data, 0, data.length);

      if (out.size() == 0) {
        throw new IllegalStateException("self-test produced no output");
      }

      List<ScanResult> results =
          List.of(
              new ScanResult(
                  "127.0.0.1",
                  22,
                  ScanResult.Status.SUCCEEDED,
                  1,
                  new ServiceInfo("ssh", "OpenSSH", "9.6", "SSH-2.0-OpenSSH_9.6", null)));
      String json = ScanJsonReport.render(results, Protocol.TCP, "self-test");
      String csv = ScanCsvReport.render(results, Protocol.TCP);
      String text = ScanTextReport.render(results, Protocol.TCP, 0);
      if (!json.contains("\"portsOpen\": 1")
          || !csv.contains("127.0.0.1,22,tcp,open")
          || !text.contains("22/tcp")) {
        throw new IllegalStateException("self-test report rendering failed");
      }
      if (PortServices.top(1).isEmpty()) {
        throw new IllegalStateException("self-test port table is empty");
      }

      try (HttpClient probeClient =
          HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
        HttpRequest probeRequest =
            HttpRequest.newBuilder(URI.create("http://127.0.0.1/self-test")).GET().build();
        if (probeClient.version() != HttpClient.Version.HTTP_1_1
            || !"GET".equals(probeRequest.method())
            || !"127.0.0.1".equals(probeRequest.uri().getHost())) {
          throw new IllegalStateException("self-test HTTP client failed");
        }
      }

      ForwardSpec forward = ForwardSpec.parse("127.0.0.1:8080=127.0.0.1:80");
      if (forward.bindPort() != 8080
          || forward.targetPort() != 80
          || HostPort.parse("[::1]:1080", "--proxy").port() != 1080) {
        throw new IllegalStateException("self-test forward/proxy parsing failed");
      }
      ProxyConfig disabled = ProxyConfig.disabled();
      ProxyConfig enabledProxy = new ProxyConfig(ProxyType.SOCKS5, "127.0.0.1", 1080, "u", "p");
      if (disabled.enabled()
          || disabled.hasAuth()
          || !enabledProxy.enabled()
          || !enabledProxy.hasAuth()
          || ProxyIo.basicAuth("u", "p").isEmpty()
          || !"[::1]".equals(ProxyIo.hostForUrl("::1"))
          || !ReverseDns.resolveAll(List.of(), 100).isEmpty()) {
        throw new IllegalStateException("self-test proxy helpers failed");
      }

      HostTemplate template = HostTemplate.parse("nordvpn%d.nordvpn.com", "2000-2002");
      if (template.count() != 3
          || !"nordvpn2000.nordvpn.com".equals(template.host(2000))
          || template.expand().size() != 3) {
        throw new IllegalStateException("self-test host template failed");
      }
      List<PingResult> pings =
          List.of(
              PingResult.of(
                  "127.0.0.1", "127.0.0.1", null, 443, 2, new long[] {1_000_000, 3_000_000}),
              PingResult.of("10.0.0.9", "10.0.0.9", null, 443, 2, new long[0]));
      String pingText = PingTextReport.render(pings, null);
      String pingJson = PingJsonReport.render(pings, 443, 2, "tcp", "self-test");
      String pingCsv = PingCsvReport.render(pings);
      if (!pingText.contains("127.0.0.1")
          || !pingJson.contains("\"reachable\": 1")
          || !pingCsv.contains("127.0.0.1,127.0.0.1,443,2,2,0")
          || PingResult.ranked(pings).get(0).avgMs() != 2.0) {
        throw new IllegalStateException("self-test ping reports failed");
      }
      PingResult icmp =
          PingResult.of(
              "127.0.0.1", "127.0.0.1", null, 0, 1, new long[] {2_000_000}, Integer.valueOf(128));
      if (!PingOutputParser.parse("Reply from 127.0.0.1: bytes=32 time=2ms TTL=128")
              .map(reply -> reply.rttMs() == 2.0 && reply.ttl() != null && reply.ttl() == 128)
              .orElse(false)
          || !SystemPing.command("ping", SystemPing.Os.WINDOWS, 2000, "127.0.0.1")
              .containsAll(List.of("-n", "1", "-w", "2000", "127.0.0.1"))
          || !SystemPing.command("ping", SystemPing.Os.UNIX, 2000, "127.0.0.1")
              .containsAll(List.of("-c", "1", "-W", "2", "127.0.0.1"))
          || !PingJsonReport.render(List.of(icmp), 0, 1, "icmp", "self-test")
              .contains("\"protocol\": \"icmp\"")
          || !PingTextReport.render(List.of(icmp), null).contains("TTL")) {
        throw new IllegalStateException("self-test ICMP ping helpers failed");
      }

      RunConfig hashConfig =
          RunConfig.builder().mode(Mode.FILTER).hashAlgorithm(HashAlgorithm.SHA256).build();
      ByteArrayOutputStream hashOut = new ByteArrayOutputStream();
      ByteArrayOutputStream hashErr = new ByteArrayOutputStream();
      ByteArrayInputStream hashIn =
          new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8));
      int hashCode =
          new FilterTool(hashConfig, hashIn)
              .execute(
                  new PrintStream(hashOut, true, StandardCharsets.UTF_8),
                  new PrintStream(hashErr, true, StandardCharsets.UTF_8));
      if (hashCode != 0
          || !hashOut
              .toString(StandardCharsets.UTF_8)
              .startsWith("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824  -")) {
        throw new IllegalStateException("self-test hash filter failed");
      }
      RunConfig encodeConfig =
          RunConfig.builder().mode(Mode.FILTER).encodeFormat(CodecFormat.BASE64).build();
      ByteArrayOutputStream encoded = new ByteArrayOutputStream();
      ByteArrayOutputStream encodeErr = new ByteArrayOutputStream();
      ByteArrayInputStream encodeIn =
          new ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8));
      int encodeCode =
          new FilterTool(encodeConfig, encodeIn)
              .execute(
                  new PrintStream(encoded, true, StandardCharsets.UTF_8),
                  new PrintStream(encodeErr, true, StandardCharsets.UTF_8));
      if (encodeCode != 0 || !"aGk=".equals(encoded.toString(StandardCharsets.UTF_8))) {
        throw new IllegalStateException("self-test base64 filter failed");
      }
      RunConfig hexdumpConfig = RunConfig.builder().mode(Mode.FILTER).hexdump(true).build();
      ByteArrayOutputStream dumped = new ByteArrayOutputStream();
      ByteArrayOutputStream dumpErr = new ByteArrayOutputStream();
      int dumpCode =
          new FilterTool(
                  hexdumpConfig, new ByteArrayInputStream("hi".getBytes(StandardCharsets.UTF_8)))
              .execute(
                  new PrintStream(dumped, true, StandardCharsets.UTF_8),
                  new PrintStream(dumpErr, true, StandardCharsets.UTF_8));
      if (dumpCode != 0
          || !dumped
              .toString(StandardCharsets.US_ASCII)
              .startsWith("00000000  |hi              |  68 69")) {
        throw new IllegalStateException("self-test hexdump filter failed");
      }

      System.out.println(
          "self-test: OK ("
              + config.mode()
              + " "
              + config.protocol()
              + " port "
              + config.port()
              + ")");
      System.exit(0);
    } catch (Throwable error) {
      error.printStackTrace();
      System.exit(1);
    }
  }
}
