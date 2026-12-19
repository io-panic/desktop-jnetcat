package com.ioleak.jnetcat;

import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.proxy.ProxyIo;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;
import com.ioleak.jnetcat.core.scan.report.ScanCsvReport;
import com.ioleak.jnetcat.core.scan.report.ScanJsonReport;
import com.ioleak.jnetcat.core.scan.report.ScanTextReport;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.HexOutput;
import com.ioleak.jnetcat.util.HostPort;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.PortServices;
import com.ioleak.jnetcat.util.ReverseDns;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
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
