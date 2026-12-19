package com.ioleak.jnetcat.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliOptionsTest {

  @TempDir Path tempDir;

  private final CliParser parser = new CliParser();

  private RunConfig parseToConfig(String... args) {
    CliOptions options = parser.parse(args);
    RunConfig.Builder builder = RunConfig.builder();
    options.applyTo(builder);
    return builder.build();
  }

  @Test
  void apply_clientPositionals_setHostAndPort() {
    RunConfig config = parseToConfig("example.com", "1234");

    assertEquals(Mode.CLIENT, config.mode());
    assertEquals("example.com", config.endpoint().host());
    assertEquals(1234, config.port());
  }

  @Test
  void apply_listenPositional_setsListenPort() {
    RunConfig config = parseToConfig("-l", "9000");

    assertEquals(Mode.SERVER, config.mode());
    assertEquals(9000, config.port());
    assertNull(config.endpoint().host());
  }

  @Test
  void apply_listenWithDashP_usesItAsListenPort() {
    RunConfig config = parseToConfig("-l", "-p", "9000");

    assertEquals(Mode.SERVER, config.mode());
    assertEquals(9000, config.port());
    assertNull(config.io().sourcePort());
  }

  @Test
  void apply_listenWithPositionalAndDashP_throws() {
    CliOptions options = parser.parse(new String[] {"-l", "-p", "9000", "9001"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("specified twice"), ex.getMessage());
  }

  @Test
  void apply_clientRangePositional_throws() {
    CliOptions options = parser.parse(new String[] {"example.com", "20-30"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("-z"), ex.getMessage());
  }

  @Test
  void apply_serverMultiplePositionals_throws() {
    CliOptions options = parser.parse(new String[] {"-l", "9000", "9001"});

    assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
  }

  @Test
  void apply_scanPositionals_holdHostPortsAndRanges() {
    RunConfig config = parseToConfig("-zv", "127.0.0.1", "80", "20-30");

    assertEquals(Mode.SCAN, config.mode());
    assertEquals("127.0.0.1", config.endpoint().host());
    assertEquals(List.of(PortRange.of(80), new PortRange(20, 30)), config.endpoint().ports());
    assertEquals(1, config.output().verbosity());
  }

  @Test
  void apply_clientHostOnly_keepsProfilePort() {
    CliOptions options = parser.parse(new String[] {"example.com"});
    RunConfig.Builder builder = RunConfig.builder().ports(List.of(PortRange.of(1111)));

    options.applyTo(builder);
    RunConfig config = builder.build();

    assertEquals("example.com", config.endpoint().host());
    assertEquals(1111, config.port());
  }

  @Test
  void apply_dashPInClientMode_isSourcePort() {
    RunConfig config = parseToConfig("-p", "5000", "example.com", "80");

    assertEquals(5000, config.io().sourcePort());
    assertEquals(80, config.port());
  }

  @Test
  void apply_jnBindOutsideListenMode_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-bind", "127.0.0.1", "example.com", "80"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("listen mode"), ex.getMessage());
  }

  @Test
  void apply_jnBindInListenMode_overridesHost() {
    RunConfig config = parseToConfig("-l", "--jn-bind", "127.0.0.1", "9000");

    assertEquals("127.0.0.1", config.endpoint().host());
    assertEquals(9000, config.port());
  }

  @Test
  void apply_flags_mapToConfig() {
    RunConfig config =
        parseToConfig(
            "-l",
            "-k",
            "-u",
            "-4",
            "-n",
            "-C",
            "--no-shutdown",
            "--append-output",
            "--jn-format",
            "hex",
            "-v",
            "9000");

    assertEquals(Protocol.UDP, config.protocol());
    assertEquals(AddressFamily.IPV4, config.endpoint().family());
    assertFalse(config.endpoint().resolveDns());
    assertTrue(config.io().keepListening());
    assertTrue(config.io().crlf());
    assertFalse(config.io().shutdownOnEof());
    assertTrue(config.output().append());
    assertEquals(OutputFormat.HEX, config.output().format());
    assertEquals(1, config.output().verbosity());
  }

  @Test
  void apply_recvOnlyAndSendOnly_flags() {
    RunConfig recvOnly = parseToConfig("--recv-only", "example.com", "80");
    assertFalse(recvOnly.io().readStdin());
    assertTrue(recvOnly.io().readSocket());

    RunConfig sendOnly = parseToConfig("--send-only", "example.com", "80");
    assertTrue(sendOnly.io().readStdin());
    assertFalse(sendOnly.io().readSocket());
  }

  @Test
  void apply_maxConnectionsAndTuning_mapToConfig() {
    RunConfig config = parseToConfig("-l", "-k", "-m", "3", "-I", "4096", "-O", "8192", "9000");

    assertEquals(3, config.maxConnections());
    assertEquals(4096, config.tuning().receiveBufferSize());
    assertEquals(8192, config.tuning().sendBufferSize());
  }

  @Test
  void apply_allowList_mapToConfig() {
    RunConfig config = parseToConfig("-l", "--allow", "127.0.0.1,10.0.0.0/8", "9000");

    assertEquals(List.of("127.0.0.1", "10.0.0.0/8"), config.io().access().allow());
    assertTrue(config.io().access().deny().isEmpty());
  }

  @Test
  void apply_denyFile_readsPatterns() throws Exception {
    Path file = tempDir.resolve("deny.txt");
    Files.writeString(file, "# comment\n10.0.0.0/8\n\n192.168.1.5\n");

    RunConfig config = parseToConfig("-l", "--denyfile", file.toString(), "9000");

    assertEquals(List.of("10.0.0.0/8", "192.168.1.5"), config.io().access().deny());
  }

  @Test
  void apply_allowFileMissing_throwsCliException() {
    CliOptions options =
        parser.parse(new String[] {"-l", "--allowfile", "nope/missing.txt", "9000"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("allowfile"), ex.getMessage());
  }

  @Test
  void apply_allowAndDenyTogether_throwsCliException() {
    CliOptions options =
        parser.parse(new String[] {"-l", "--allow", "127.0.0.1", "--deny", "10.0.0.0/8", "9000"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void apply_keepOpenInClientMode_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("-k", "example.com", "80"));

    assertTrue(ex.getMessage().contains("listen mode"), ex.getMessage());
  }

  @Test
  void apply_broadcastWithTcp_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("-b", "example.com", "80"));

    assertTrue(ex.getMessage().contains("UDP"), ex.getMessage());
  }

  @Test
  void apply_broadcastWithUdp_setsTuning() {
    RunConfig config = parseToConfig("-ub", "example.com", "80");

    assertTrue(config.tuning().broadcast());
  }

  @Test
  void apply_tlsOptions_mapToConfig() {
    RunConfig config =
        parseToConfig(
            "--ssl",
            "--ssl-cert",
            "c.pem",
            "--ssl-key",
            "k.pem",
            "--ssl-trustfile",
            "t.pem",
            "--ssl-noverify",
            "--ssl-ciphers",
            "TLS_AES_256_GCM_SHA384",
            "--ssl-servername",
            "www.example.com",
            "--ssl-alpn",
            "h2,http/1.1",
            "example.com",
            "443");

    assertTrue(config.tls().enabled());
    assertFalse(config.tls().verify());
    assertEquals(Path.of("c.pem"), config.tls().certFile());
    assertEquals(Path.of("k.pem"), config.tls().keyFile());
    assertEquals(Path.of("t.pem"), config.tls().trustFile());
    assertEquals(List.of("TLS_AES_256_GCM_SHA384"), config.tls().ciphers());
    assertEquals("www.example.com", config.tls().serverName());
    assertEquals(List.of("h2", "http/1.1"), config.tls().alpn());
  }

  @Test
  void apply_sslCertWithoutSsl_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--ssl-cert", "c.pem", "example.com", "443"));

    assertTrue(ex.getMessage().contains("require --ssl"), ex.getMessage());
  }

  @Test
  void apply_sslListenWithoutCert_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> parseToConfig("-l", "--ssl", "8443"));

    assertTrue(ex.getMessage().contains("--ssl-cert"), ex.getMessage());
  }

  @Test
  void apply_v21Options_mapToConfig() {
    RunConfig client =
        parseToConfig("--jn-timestamp", "--jn-format", "hex", "-W", "64", "example.com", "80");
    assertTrue(client.output().timestamp());
    assertEquals(64, client.io().receiveLimit());

    RunConfig send =
        parseToConfig("--jn-send", "in.bin", "--ssl", "--jn-tls-info", "example.com", "443");
    assertEquals(Path.of("in.bin"), send.transfer().sendFile());
    assertTrue(send.tls().info());

    RunConfig server = parseToConfig("-l", "--jn-receive", "out.bin", "9000");
    assertEquals(Path.of("out.bin"), server.transfer().receiveFile());

    RunConfig scan = parseToConfig("-z", "--jn-scan-threads", "8", "127.0.0.1", "80");
    assertEquals(8, scan.io().scanThreads());
  }

  @Test
  void apply_timestampWithoutHex_throwsAtBuild() {
    assertThrows(IllegalArgumentException.class, () -> parseToConfig("--jn-timestamp", "h", "80"));
  }

  @Test
  void apply_receiveLimitOnServer_throwsAtBuild() {
    assertThrows(IllegalArgumentException.class, () -> parseToConfig("-l", "-W", "5", "9000"));
  }

  @Test
  void apply_tlsInfoWithoutSsl_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("--jn-tls-info", "h", "443"));

    assertTrue(ex.getMessage().contains("require --ssl"), ex.getMessage());
  }

  @Test
  void apply_jnHttp_setsHttpServerAndGivenPort() {
    RunConfig config = parseToConfig("--jn-http", "8080");

    assertEquals(Mode.SERVER, config.mode());
    assertEquals(ServerKind.HTTP, config.handler().kind());
    assertTrue(config.io().keepListening());
    assertEquals(8080, config.port());
    assertEquals(RunConfig.DEFAULT_HTTP_ROOT, config.effectiveHttpRoot());
  }

  @Test
  void apply_jnHttpWithoutPort_defaultsTo8000() {
    RunConfig config = parseToConfig("--jn-http");

    assertEquals(RunConfig.DEFAULT_HTTP_PORT, config.port());
    assertEquals(8000, config.port());
    assertEquals(Mode.SERVER, config.mode());
  }

  @Test
  void apply_jnHttpWithRootAndBind_mapsToConfig() {
    RunConfig config =
        parseToConfig("--jn-http", "--jn-root", "public", "--jn-bind", "127.0.0.1", "9000");

    assertEquals(Path.of("public"), config.handler().httpRoot());
    assertEquals("127.0.0.1", config.endpoint().host());
    assertEquals(9000, config.port());
  }

  @Test
  void apply_httpHandlerLongForm_mapsToConfig() {
    RunConfig config =
        parseToConfig("-l", "-k", "--jn-handler", "http", "--jn-root", "public", "9000");

    assertEquals(ServerKind.HTTP, config.handler().kind());
    assertTrue(config.io().keepListening());
    assertEquals(Path.of("public"), config.effectiveHttpRoot());
  }

  @Test
  void apply_httpHandlerWithoutKeepOpen_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-l", "--jn-handler", "http", "9000"));

    assertTrue(ex.getMessage().contains("-k"), ex.getMessage());
  }

  @Test
  void apply_httpHandlerOverUdp_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("--jn-http", "-u", "9000"));

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void apply_jnRootWithoutHttpHandler_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-l", "--jn-root", "public", "9000"));

    assertTrue(ex.getMessage().contains("--jn-root"), ex.getMessage());
  }

  @Test
  void apply_httpHandlerWithExec_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-http", "-c", "echo hi", "9000"));

    assertTrue(ex.getMessage().contains("-e/-c"), ex.getMessage());
  }

  @Test
  void apply_nmap_defaultsToTargetsAndTop100Ports() {
    RunConfig config = parseToConfig("--jn-nmap", "192.168.1.0/24");

    assertEquals(Mode.SCAN, config.mode());
    assertTrue(config.scan().nmap());
    assertFalse(config.scan().service());
    assertEquals(List.of("192.168.1.0/24"), config.scan().targets());
    assertEquals("192.168.1.0/24", config.endpoint().host());
    assertEquals(100, config.endpoint().ports().size());
    assertEquals(80, config.port());
  }

  @Test
  void apply_nmapPortsServiceProfileExcludeAndReport_mapToConfig() {
    RunConfig config =
        parseToConfig(
            "--jn-service",
            "--jn-ports",
            "22,80-82,ssh",
            "--jn-scan-profile",
            "T4",
            "--jn-exclude",
            "10.0.0.1",
            "--jn-report",
            "out.json",
            "10.0.0.0/30");

    assertEquals(Mode.SCAN, config.mode());
    assertTrue(config.scan().nmap());
    assertTrue(config.scan().service());
    assertEquals(ScanProfile.T4, config.scan().profile());
    assertEquals(List.of("10.0.0.1"), config.scan().exclude());
    assertEquals(Path.of("out.json"), config.scan().reportFile());
    assertEquals(ReportFormat.JSON, config.scan().effectiveReportFormat());
    assertEquals(
        List.of(22, 80, 81, 82, 22),
        config.endpoint().ports().stream().flatMap(range -> range.ports().boxed()).toList());
  }

  @Test
  void apply_plainScanWithJnPorts_acceptsCommaListAndServiceNames() {
    RunConfig config = parseToConfig("-z", "--jn-ports", "ssh,https", "127.0.0.1");

    assertEquals(Mode.SCAN, config.mode());
    assertEquals(List.of(22, 443), config.endpoint().ports().stream().map(PortRange::low).toList());
  }

  @Test
  void apply_topPortsInPlainScan_selectsRankedPorts() {
    RunConfig config = parseToConfig("-z", "--jn-top-ports", "3", "127.0.0.1");

    assertEquals(
        List.of(80, 443, 22), config.endpoint().ports().stream().map(PortRange::low).toList());
  }

  @Test
  void apply_nmapTargetFile_readsTargetsFromFile() throws Exception {
    Path targets = tempDir.resolve("targets.txt");
    Files.writeString(targets, "# comment\n10.0.0.1\n10.0.0.2\n");

    RunConfig config =
        parseToConfig("--jn-nmap", "--jn-target-file", targets.toString(), "--jn-ports", "80");

    assertEquals(List.of("10.0.0.1", "10.0.0.2"), config.scan().targets());
    assertEquals("10.0.0.1", config.endpoint().host());
    assertEquals(80, config.port());
  }

  @Test
  void apply_nmapNumericPositional_throwsWithHint() {
    CliOptions options = parser.parse(new String[] {"--jn-nmap", "10.0.0.1", "80"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(ex.getMessage().contains("--jn-ports"), ex.getMessage());
  }

  @Test
  void apply_nmapWithoutTarget_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-nmap"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(ex.getMessage().contains("at least one target"), ex.getMessage());
  }

  @Test
  void apply_excludeOrTargetFileWithoutNmap_throw() {
    CliOptions exclude = parser.parse(new String[] {"-z", "--jn-exclude", "10.0.0.1", "h", "80"});
    CliException excludeEx =
        assertThrows(CliException.class, () -> exclude.applyTo(RunConfig.builder()));
    assertTrue(excludeEx.getMessage().contains("--jn-nmap"), excludeEx.getMessage());

    CliOptions targetFile =
        parser.parse(new String[] {"-z", "--jn-target-file", "targets.txt", "h", "80"});
    CliException fileEx =
        assertThrows(CliException.class, () -> targetFile.applyTo(RunConfig.builder()));
    assertTrue(fileEx.getMessage().contains("--jn-nmap"), fileEx.getMessage());
  }

  @Test
  void apply_scanOnlyOptionsOutsideScanMode_throw() {
    CliOptions ports = parser.parse(new String[] {"--jn-ports", "80", "h", "80"});
    CliException portsEx =
        assertThrows(CliException.class, () -> ports.applyTo(RunConfig.builder()));
    assertTrue(portsEx.getMessage().contains("--jn-ports"), portsEx.getMessage());
    assertTrue(portsEx.getMessage().contains("require -z"), portsEx.getMessage());

    CliOptions profile = parser.parse(new String[] {"--jn-scan-profile", "T4", "h", "80"});
    CliException profileEx =
        assertThrows(CliException.class, () -> profile.applyTo(RunConfig.builder()));
    assertTrue(profileEx.getMessage().contains("--jn-scan-profile"), profileEx.getMessage());

    CliOptions listen = parser.parse(new String[] {"-l", "--jn-report", "r.json", "9000"});
    CliException listenEx =
        assertThrows(CliException.class, () -> listen.applyTo(RunConfig.builder()));
    assertTrue(listenEx.getMessage().contains("--jn-report"), listenEx.getMessage());
  }

  @Test
  void apply_reportFormatWithoutReport_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-z", "--jn-report-format", "csv", "h", "80"));

    assertTrue(ex.getMessage().contains("--jn-report"), ex.getMessage());
  }

  @Test
  void apply_jnPortsWithPositionalPorts_throws() {
    CliOptions options = parser.parse(new String[] {"-z", "--jn-ports", "22,80", "h", "80"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(ex.getMessage().contains("specified twice"), ex.getMessage());
  }

  @Test
  void apply_jnPortsAndTopPorts_areMutuallyExclusive() {
    CliOptions options =
        parser.parse(new String[] {"-z", "--jn-ports", "80", "--jn-top-ports", "10", "h"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void apply_invalidPortSpec_throwsCliException() {
    CliOptions options = parser.parse(new String[] {"-z", "--jn-ports", "nope", "h"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(ex.getMessage().contains("nope"), ex.getMessage());
  }

  @Test
  void apply_jnServiceOverUdp_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("--jn-service", "-u", "h"));

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void apply_nmapReverseDns_mapsToConfig() {
    RunConfig config = parseToConfig("--jn-nmap", "--jn-reverse-dns", "192.168.1.0/24");

    assertTrue(config.scan().reverseDns());
  }

  @Test
  void apply_reverseDnsValidation_throws() {
    IllegalArgumentException noNmap =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-z", "--jn-reverse-dns", "h", "80"));
    assertTrue(noNmap.getMessage().contains("--jn-nmap"), noNmap.getMessage());

    IllegalArgumentException nodns =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-n", "--jn-nmap", "--jn-reverse-dns", "h"));
    assertTrue(nodns.getMessage().contains("-n/--nodns"), nodns.getMessage());
  }

  @Test
  void apply_forward_mapsSpecsAndOptions() {
    RunConfig config =
        parseToConfig(
            "--jn-forward",
            "8080=10.0.0.5:80",
            "--jn-forward",
            "127.0.0.1:8443=10.0.0.6:443",
            "-m",
            "5",
            "--jn-bind",
            "127.0.0.1");

    assertEquals(Mode.FORWARD, config.mode());
    assertEquals(2, config.forward().specs().size());
    assertEquals("10.0.0.5", config.forward().specs().get(0).targetHost());
    assertEquals(5, config.maxConnections());
    assertEquals("127.0.0.1", config.endpoint().host());
  }

  @Test
  void apply_forwardDefaults_maxConnections100() {
    RunConfig config = parseToConfig("--jn-forward", "8080=10.0.0.5:80");

    assertEquals(100, config.maxConnections());
    assertFalse(config.io().keepListening());
  }

  @Test
  void apply_forwardRejectsPositionalsAndTls() {
    CliOptions options = parser.parse(new String[] {"--jn-forward", "8080=10.0.0.5:80", "extra"});
    CliException positional =
        assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
    assertTrue(positional.getMessage().contains("positional"), positional.getMessage());

    IllegalArgumentException tls =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-forward", "8080=10.0.0.5:80", "--ssl"));
    assertTrue(tls.getMessage().contains("--ssl"), tls.getMessage());
  }

  @Test
  void apply_proxyServer_mapsPortAuthBindAndLimit() {
    RunConfig config =
        parseToConfig(
            "--jn-proxy-server",
            "1080",
            "--proxy-auth",
            "user:pass",
            "--jn-bind",
            "127.0.0.1",
            "-m",
            "7");

    assertEquals(Mode.PROXY, config.mode());
    assertEquals(1080, config.port());
    assertEquals("127.0.0.1", config.endpoint().host());
    assertEquals("user", config.proxy().username());
    assertEquals("pass", config.proxy().password());
    assertFalse(config.proxy().enabled());
    assertEquals(7, config.maxConnections());
  }

  @Test
  void apply_proxyServer_rejectsPositionalsOutboundProxyAndType() {
    CliOptions positional = parser.parse(new String[] {"--jn-proxy-server", "1080", "extra"});
    CliException posEx =
        assertThrows(CliException.class, () -> positional.applyTo(RunConfig.builder()));
    assertTrue(posEx.getMessage().contains("positional"), posEx.getMessage());

    CliOptions both =
        parser.parse(new String[] {"--jn-proxy-server", "1080", "--proxy", "corp:8080"});
    CliException bothEx = assertThrows(CliException.class, () -> both.applyTo(RunConfig.builder()));
    assertTrue(bothEx.getMessage().contains("--proxy is only valid"), bothEx.getMessage());

    CliOptions type =
        parser.parse(new String[] {"--jn-proxy-server", "1080", "--proxy-type", "socks5"});
    CliException typeEx = assertThrows(CliException.class, () -> type.applyTo(RunConfig.builder()));
    assertTrue(typeEx.getMessage().contains("--proxy-type"), typeEx.getMessage());
  }

  @Test
  void apply_proxyClient_mapsToConfig() {
    RunConfig config =
        parseToConfig(
            "--proxy",
            "corp:8080",
            "--proxy-type",
            "socks5",
            "--proxy-auth",
            "u:p",
            "target",
            "443");

    assertTrue(config.proxy().enabled());
    assertEquals(ProxyType.SOCKS5, config.proxy().type());
    assertEquals("corp", config.proxy().host());
    assertEquals(8080, config.proxy().port());
    assertEquals("u", config.proxy().username());
    assertEquals("p", config.proxy().password());
  }

  @Test
  void apply_proxyTypeOrAuthWithoutProxy_throws() {
    CliOptions type = parser.parse(new String[] {"--proxy-type", "socks5", "h", "80"});
    CliException typeEx = assertThrows(CliException.class, () -> type.applyTo(RunConfig.builder()));
    assertTrue(typeEx.getMessage().contains("requires --proxy"), typeEx.getMessage());

    CliOptions auth = parser.parse(new String[] {"--proxy-auth", "u:p", "h", "80"});
    CliException authEx = assertThrows(CliException.class, () -> auth.applyTo(RunConfig.builder()));
    assertTrue(authEx.getMessage().contains("requires --proxy"), authEx.getMessage());
  }

  @Test
  void apply_proxyInListenMode_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("-l", "--proxy", "corp:8080", "9000"));

    assertTrue(ex.getMessage().contains("--proxy is only valid"), ex.getMessage());
  }

  @Test
  void apply_ping_defaultsToPort443AndTargetsFromPositionals() {
    RunConfig config =
        parseToConfig("--jn-ping", "--jn-ping-count", "5", "--jn-ping-top", "3", "h1", "h2");

    assertEquals(Mode.PING, config.mode());
    assertEquals(443, config.port());
    assertEquals(List.of("h1", "h2"), config.scan().targets());
    assertEquals("h1", config.endpoint().host());
    assertEquals(5, config.ping().count());
    assertEquals(3, config.ping().top());
  }

  @Test
  void apply_pingWithPortsReportAndScanOptions_mapsToConfig() {
    RunConfig config =
        parseToConfig(
            "--jn-ping",
            "--jn-ports",
            "8443",
            "--jn-ping-count",
            "2",
            "--jn-ping-interval",
            "50ms",
            "--jn-report",
            "ping.json",
            "--jn-scan-threads",
            "8",
            "--jn-scan-profile",
            "T4",
            "h1");

    assertEquals(8443, config.port());
    assertEquals(2, config.ping().count());
    assertEquals(Duration.ofMillis(50), config.ping().interval());
    assertEquals(Path.of("ping.json"), config.scan().reportFile());
    assertEquals(ReportFormat.JSON, config.scan().effectiveReportFormat());
    assertEquals(8, config.io().scanThreads());
    assertEquals(ScanProfile.T4, config.scan().effectiveProfile());
  }

  @Test
  void apply_pingWithTemplate_generatesTargetsWithoutPositionals() {
    RunConfig config =
        parseToConfig(
            "--jn-ping",
            "--jn-ping-template",
            "nordvpn%d.nordvpn.com",
            "--jn-ping-range",
            "2000-2004",
            "--jn-ping-interval",
            "100ms");

    assertEquals(Mode.PING, config.mode());
    assertEquals(5, config.ping().hostTemplate().count());
    assertEquals("nordvpn2000.nordvpn.com", config.ping().hostTemplate().host(2000));
    assertEquals(443, config.port());
    assertEquals(Duration.ofMillis(100), config.ping().interval());
  }

  @Test
  void apply_pingTemplateAndRangeAlone_throw() {
    CliOptions templateOnly =
        parser.parse(new String[] {"--jn-ping", "--jn-ping-template", "h%d.example.com"});
    CliException templateEx =
        assertThrows(CliException.class, () -> templateOnly.applyTo(RunConfig.builder()));
    assertTrue(templateEx.getMessage().contains("together"), templateEx.getMessage());

    CliOptions rangeOnly = parser.parse(new String[] {"--jn-ping", "--jn-ping-range", "1-5"});
    CliException rangeEx =
        assertThrows(CliException.class, () -> rangeOnly.applyTo(RunConfig.builder()));
    assertTrue(rangeEx.getMessage().contains("together"), rangeEx.getMessage());
  }

  @Test
  void apply_pingTemplateWithPositionals_throws() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-ping",
              "--jn-ping-template",
              "h%d.example.com",
              "--jn-ping-range",
              "1-2",
              "other.example"
            });

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("--jn-ping-template"), ex.getMessage());
  }

  @Test
  void apply_pingOptionOutsidePingMode_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-ping-count", "3", "h", "80"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("--jn-ping-count"), ex.getMessage());
    assertTrue(ex.getMessage().contains("--jn-ping"), ex.getMessage());
  }

  @Test
  void apply_pingWithMultiplePorts_throwsAtBuild() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-ping", "--jn-ports", "80,443", "h"));

    assertTrue(ex.getMessage().contains("single port"), ex.getMessage());
  }

  @Test
  void apply_pingWithTopPorts_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-ping", "--jn-top-ports", "5", "h"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("--jn-top-ports"), ex.getMessage());
  }

  @Test
  void apply_pingWithoutTargets_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-ping"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("--jn-ping"), ex.getMessage());
  }

  @Test
  void apply_pingIcmp_hasNoPortAndKeepsOptions() {
    RunConfig config =
        parseToConfig(
            "--jn-ping",
            "--jn-ping-icmp",
            "--jn-ping-icmp-bin",
            "/usr/bin/ping",
            "--jn-ping-count",
            "2",
            "h.example");

    assertEquals(Mode.PING, config.mode());
    assertTrue(config.ping().icmp());
    assertEquals("/usr/bin/ping", config.ping().icmpBinary());
    assertTrue(config.endpoint().ports().isEmpty());
    assertEquals(2, config.ping().count());
  }

  @Test
  void apply_pingIcmpWithPorts_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-ping", "--jn-ping-icmp", "--jn-ports", "443", "h.example"));

    assertTrue(ex.getMessage().contains("--jn-ports"), ex.getMessage());
    assertTrue(ex.getMessage().contains("--jn-ping-icmp"), ex.getMessage());
  }

  @Test
  void apply_pingIcmpWithProxySourceOrBuffers_throwsAtBuild() {
    IllegalArgumentException proxy =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                parseToConfig("--jn-ping", "--jn-ping-icmp", "--proxy", "corp:8080", "h.example"));
    assertTrue(proxy.getMessage().contains("--proxy"), proxy.getMessage());

    IllegalArgumentException source =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-ping", "--jn-ping-icmp", "-s", "127.0.0.1", "h.example"));
    assertTrue(source.getMessage().contains("-s/--source"), source.getMessage());

    IllegalArgumentException buffers =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-ping", "--jn-ping-icmp", "-I", "4096", "h.example"));
    assertTrue(buffers.getMessage().contains("-I/-O"), buffers.getMessage());
  }

  @Test
  void apply_pingIcmpWithTemplate_needsNoPortOrPositionals() {
    RunConfig config =
        parseToConfig(
            "--jn-ping",
            "--jn-ping-icmp",
            "--jn-ping-template",
            "10.0.0.%d",
            "--jn-ping-range",
            "1-3");

    assertTrue(config.ping().icmp());
    assertEquals(3, config.ping().hostTemplate().count());
    assertTrue(config.endpoint().ports().isEmpty());
  }

  @Test
  void apply_pingIcmpOptionOutsidePingMode_throws() {
    CliOptions options = parser.parse(new String[] {"--jn-ping-icmp-bin", "ping", "h", "80"});

    CliException ex = assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("--jn-ping-icmp-bin"), ex.getMessage());
  }

  @Test
  void apply_hash_mapsAlgorithmCheckAndInputs() {
    RunConfig config =
        parseToConfig(
            "--jn-hash",
            "sha256",
            "--jn-hash-check",
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            "a.bin",
            "b.bin");

    assertEquals(Mode.FILTER, config.mode());
    assertTrue(config.isFilter());
    assertTrue(config.filter().isHash());
    assertEquals(HashAlgorithm.SHA256, config.filter().algorithm());
    assertEquals(
        "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
        config.filter().expectedHash());
    assertEquals(List.of("a.bin", "b.bin"), config.filter().inputs());
  }

  @Test
  void apply_encodeAndDecode_mapFormatAndInputs() {
    RunConfig encode = parseToConfig("--jn-encode", "base64", "in.bin");
    assertEquals(Mode.FILTER, encode.mode());
    assertEquals(CodecFormat.BASE64, encode.filter().codec());
    assertFalse(encode.filter().decode());
    assertEquals(List.of("in.bin"), encode.filter().inputs());

    RunConfig decode = parseToConfig("--jn-decode", "hex");
    assertEquals(CodecFormat.HEX, decode.filter().codec());
    assertTrue(decode.filter().decode());
    assertTrue(decode.filter().inputs().isEmpty());
  }

  @Test
  void apply_filterConflicts_throwAtBuild() {
    IllegalArgumentException hashAndEncode =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-hash", "md5", "--jn-encode", "hex", "a.bin"));
    assertTrue(
        hashAndEncode.getMessage().contains("mutually exclusive"), hashAndEncode.getMessage());

    IllegalArgumentException encodeAndDecode =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-encode", "hex", "--jn-decode", "hex", "a.bin"));
    assertTrue(
        encodeAndDecode.getMessage().contains("mutually exclusive"), encodeAndDecode.getMessage());

    IllegalArgumentException singleInput =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-encode", "hex", "a.bin", "b.bin"));
    assertTrue(singleInput.getMessage().contains("single input"), singleInput.getMessage());
  }

  @Test
  void apply_hashCheckAlone_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-hash-check", "abcd", "a.bin"));

    assertTrue(ex.getMessage().contains("--jn-hash-check requires --jn-hash"), ex.getMessage());
  }

  @Test
  void apply_hexdump_mapsModeAndInputs() {
    RunConfig config = parseToConfig("--jn-hexdump", "dump.bin");

    assertEquals(Mode.FILTER, config.mode());
    assertTrue(config.filter().isHexdump());
    assertFalse(config.filter().isHash());
    assertFalse(config.filter().isCodec());
    assertEquals(List.of("dump.bin"), config.filter().inputs());
  }

  @Test
  void apply_hexdumpConflicts_throwAtBuild() {
    IllegalArgumentException withHash =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-hexdump", "--jn-hash", "md5", "a.bin"));
    assertTrue(withHash.getMessage().contains("--jn-hexdump"), withHash.getMessage());

    IllegalArgumentException withEncode =
        assertThrows(
            IllegalArgumentException.class,
            () -> parseToConfig("--jn-hexdump", "--jn-encode", "hex", "a.bin"));
    assertTrue(withEncode.getMessage().contains("--jn-hexdump"), withEncode.getMessage());

    IllegalArgumentException singleInput =
        assertThrows(
            IllegalArgumentException.class, () -> parseToConfig("--jn-hexdump", "a.bin", "b.bin"));
    assertTrue(singleInput.getMessage().contains("single input"), singleInput.getMessage());
  }

  @Test
  void apply_hexdumpWithNetworkOption_throws() {
    CliOptions udp = parser.parse(new String[] {"--jn-hexdump", "-u", "a.bin"});

    CliException ex = assertThrows(CliException.class, () -> udp.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("-u/--udp"), ex.getMessage());
    assertTrue(ex.getMessage().contains("--jn-hexdump"), ex.getMessage());
  }

  @Test
  void apply_filterWithNetworkOptions_throws() {
    CliOptions udp = parser.parse(new String[] {"--jn-hash", "md5", "-u", "a.bin"});

    CliException ex = assertThrows(CliException.class, () -> udp.applyTo(RunConfig.builder()));

    assertTrue(ex.getMessage().contains("-u/--udp"), ex.getMessage());
    assertTrue(ex.getMessage().contains("not supported"), ex.getMessage());

    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-encode", "base64", "-l", "9000"}));
  }

  @Test
  void apply_filterWithOutputFile_isAccepted() {
    RunConfig config = parseToConfig("--jn-encode", "base64", "-o", "out.b64", "in.bin");

    assertEquals(Path.of("out.b64"), config.output().outputFile());
    assertEquals(List.of("in.bin"), config.filter().inputs());
  }
}
