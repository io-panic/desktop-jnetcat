package com.ioleak.jnetcat.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.HostTemplate;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class RunConfigTest {

  @Test
  void builder_defaults_clientTcp() {
    RunConfig config = RunConfig.builder().host("example.com").port(80).build();

    assertEquals(Mode.CLIENT, config.mode());
    assertEquals(Protocol.TCP, config.protocol());
    assertEquals("example.com", config.endpoint().host());
    assertEquals(80, config.port());
    assertEquals(AddressFamily.ANY, config.endpoint().family());
    assertTrue(config.endpoint().resolveDns());
    assertEquals(ServerKind.BASIC, config.handler().kind());
    assertEquals(ExecMode.NONE, config.handler().execMode());
    assertNull(config.handler().quotesFile());
    assertTrue(config.io().readStdin());
    assertTrue(config.io().readSocket());
    assertTrue(config.io().shutdownOnEof());
    assertFalse(config.io().crlf());
    assertFalse(config.io().keepListening());
    assertNull(config.io().quitAfterEof());
    assertEquals(Duration.ofSeconds(10), config.timing().connectTimeout());
    assertEquals(Duration.ZERO, config.timing().idleTimeout());
    assertEquals(Duration.ZERO, config.timing().delay());
    assertEquals(OutputFormat.RAW, config.output().format());
    assertEquals(0, config.output().verbosity());
    assertNull(config.output().outputFile());
  }

  @Test
  void build_hostRequiredInClientMode() {
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> RunConfig.builder().port(80).build());

    assertTrue(ex.getMessage().contains("host is required"), ex.getMessage());
  }

  @Test
  void build_portRequired() {
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> RunConfig.builder().host("h").build());

    assertTrue(ex.getMessage().contains("port is required"), ex.getMessage());
  }

  @Test
  void build_clientPortZero_throws() {
    assertThrows(
        IllegalArgumentException.class, () -> RunConfig.builder().host("h").port(0).build());
  }

  @Test
  void build_clientRange_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").ports(List.of(new PortRange(20, 30))).build());

    assertTrue(ex.getMessage().contains("-z"), ex.getMessage());
  }

  @Test
  void build_serverPortZero_allowed() {
    RunConfig config = RunConfig.builder().mode(Mode.SERVER).port(0).build();

    assertEquals(0, config.port());
    assertEquals(ServerKind.BASIC, config.handler().kind());
  }

  @Test
  void build_serverBlankHost_isNormalizedToNullWildcard() {
    RunConfig config = RunConfig.builder().mode(Mode.SERVER).host("  ").port(9000).build();

    assertNull(config.endpoint().host());
  }

  @Test
  void build_serverMultiplePorts_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .ports(List.of(PortRange.of(80), PortRange.of(81)))
                    .build());

    assertTrue(ex.getMessage().contains("single port"), ex.getMessage());
  }

  @Test
  void build_negativeTimeout_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            RunConfig.builder().host("h").port(80).connectTimeout(Duration.ofSeconds(-1)).build());
  }

  @Test
  void build_quoteServerOverTcp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .serverKind(ServerKind.QUOTE)
                    .port(9000)
                    .build());

    assertTrue(ex.getMessage().contains("UDP"), ex.getMessage());
  }

  @Test
  void build_quoteServerOverUdp_allowed() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .serverKind(ServerKind.QUOTE)
            .port(9000)
            .build();

    assertEquals(RunConfig.DEFAULT_QUOTES_FILE, config.effectiveQuotesFile());
  }

  @Test
  void build_handlerOutsideListenMode_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).serverKind(ServerKind.ECHO).build());

    assertTrue(ex.getMessage().contains("listen mode"), ex.getMessage());
  }

  @Test
  void build_execOverUdp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .protocol(Protocol.UDP)
                    .port(9000)
                    .execMode(ExecMode.SH_EXEC)
                    .execCommand("echo hi")
                    .build());

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void build_execWithoutCommand_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().mode(Mode.SERVER).port(9000).execMode(ExecMode.EXEC).build());
  }

  @Test
  void build_recvOnlyAndSendOnly_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder().host("h").port(80).readStdin(false).readSocket(false).build());

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void build_sourcePortOutOfRange_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(80).sourcePort(70000).build());
  }

  @Test
  void build_scanMode_allowsRangesAndLists() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("h")
            .ports(List.of(new PortRange(20, 30), PortRange.of(80)))
            .build();

    assertTrue(config.isScan());
    assertEquals(2, config.endpoint().ports().size());
  }

  @Test
  void build_scanPortZero_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.SCAN).host("h").port(0).build());

    assertTrue(ex.getMessage().contains("scan"), ex.getMessage());
  }

  @Test
  void build_scanRequiresHost() {
    assertThrows(
        IllegalArgumentException.class, () -> RunConfig.builder().mode(Mode.SCAN).port(80).build());
  }

  @Test
  void effectiveQuotesFile_whenProvided_returnsIt() {
    Path custom = Path.of("custom", "quotes.txt");
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .serverKind(ServerKind.QUOTE)
            .port(0)
            .quotesFile(custom)
            .build();

    assertEquals(custom, config.effectiveQuotesFile());
  }

  @Test
  void build_keepOpenOutsideListenMode_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).keepListening(true).build());

    assertTrue(ex.getMessage().contains("listen mode"), ex.getMessage());
  }

  @Test
  void build_maxConnectionsOutsideListenMode_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(80).maxConnections(5).build());
  }

  @Test
  void build_maxConnectionsWithoutKeepOpen_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.SERVER).port(9000).maxConnections(5).build());

    assertTrue(ex.getMessage().contains("-k"), ex.getMessage());
  }

  @Test
  void build_maxConnectionsOverUdp_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            RunConfig.builder()
                .mode(Mode.SERVER)
                .protocol(Protocol.UDP)
                .port(9000)
                .keepListening(true)
                .maxConnections(5)
                .build());
  }

  @Test
  void maxConnections_effectiveDefaults() {
    assertEquals(1, RunConfig.builder().mode(Mode.SERVER).port(0).build().maxConnections());
    assertEquals(
        100,
        RunConfig.builder().mode(Mode.SERVER).port(0).keepListening(true).build().maxConnections());
    assertEquals(
        5,
        RunConfig.builder()
            .mode(Mode.SERVER)
            .port(0)
            .keepListening(true)
            .maxConnections(5)
            .build()
            .maxConnections());
  }

  @Test
  void build_broadcastOverTcp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.SERVER).port(0).broadcast(true).build());

    assertTrue(ex.getMessage().contains("UDP"), ex.getMessage());
  }

  @Test
  void build_invalidBufferSizes_throw() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(80).receiveBufferSize(0).build());
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(80).sendBufferSize(-1).build());
  }

  @Test
  void build_accessPolicyOutsideListenMode_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            RunConfig.builder()
                .host("h")
                .port(80)
                .accessPolicy(new AccessPolicy(List.of("127.0.0.1"), List.of()))
                .build());
  }

  @Test
  void accessPolicy_allowAndDenyTogether_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new AccessPolicy(List.of("127.0.0.1"), List.of("10.0.0.0/8")));
  }

  @Test
  void build_accessPolicyInListenMode_allowed() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .port(0)
            .accessPolicy(new AccessPolicy(List.of("127.0.0.1"), List.of()))
            .build();

    assertEquals(List.of("127.0.0.1"), config.io().access().allow());
  }

  @Test
  void build_tlsDefaults_disabledAndVerifying() {
    RunConfig config = RunConfig.builder().host("h").port(443).build();

    assertFalse(config.tls().enabled());
    assertTrue(config.tls().verify());
    assertTrue(config.tls().ciphers().isEmpty());
    assertTrue(config.tls().alpn().isEmpty());
    assertNull(config.tls().serverName());
    assertNull(config.tls().certFile());
  }

  @Test
  void build_tlsOptionWithoutSsl_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(443).sslCert(Path.of("c.pem")).build());

    assertTrue(ex.getMessage().contains("require --ssl"), ex.getMessage());
  }

  @Test
  void build_sslNoverifyWithoutSsl_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(443).sslVerify(false).build());
  }

  @Test
  void build_sslOverUdp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .protocol(Protocol.UDP)
                    .port(9000)
                    .ssl(true)
                    .sslCert(Path.of("c.pem"))
                    .sslKey(Path.of("k.pem"))
                    .build());

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void build_tlsListenWithoutCertAndKey_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.SERVER).port(8443).ssl(true).build());

    assertTrue(ex.getMessage().contains("--ssl-cert"), ex.getMessage());
  }

  @Test
  void build_tlsListenWithCertAndKey_allowed() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .port(8443)
            .ssl(true)
            .sslCert(Path.of("c.pem"))
            .sslKey(Path.of("k.pem"))
            .build();

    assertTrue(config.tls().enabled());
    assertEquals(Path.of("c.pem"), config.tls().certFile());
  }

  @Test
  void build_tlsClientWithoutCertificate_allowed() {
    RunConfig config = RunConfig.builder().host("h").port(443).ssl(true).build();

    assertTrue(config.tls().enabled());
    assertNull(config.tls().certFile());
  }

  @Test
  void build_timestampWithoutHex_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).timestamp(true).build());

    assertTrue(ex.getMessage().contains("--jn-format hex"), ex.getMessage());
  }

  @Test
  void build_timestampWithHex_allowed() {
    RunConfig config =
        RunConfig.builder()
            .host("h")
            .port(80)
            .outputFormat(OutputFormat.HEX)
            .timestamp(true)
            .build();

    assertTrue(config.output().timestamp());
  }

  @Test
  void build_scanThreadsOutsideScan_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).scanThreads(4).build());

    assertTrue(ex.getMessage().contains("-z"), ex.getMessage());
  }

  @Test
  void build_scanThreadsOutOfRange_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().mode(Mode.SCAN).host("h").port(80).scanThreads(0).build());
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().mode(Mode.SCAN).host("h").port(80).scanThreads(1025).build());
  }

  @Test
  void build_scanThreadsInScan_allowed() {
    RunConfig config =
        RunConfig.builder().mode(Mode.SCAN).host("h").port(80).scanThreads(8).build();

    assertEquals(8, config.io().scanThreads());
  }

  @Test
  void build_sendAndReceiveTogether_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .host("h")
                    .port(80)
                    .sendFile(Path.of("in.bin"))
                    .receiveFile(Path.of("out.bin"))
                    .build());

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void build_sendOutsideClientMode_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder().mode(Mode.SERVER).port(0).sendFile(Path.of("in.bin")).build());

    assertTrue(ex.getMessage().contains("client mode"), ex.getMessage());
  }

  @Test
  void build_sendOverUdp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .host("h")
                    .port(80)
                    .protocol(Protocol.UDP)
                    .sendFile(Path.of("in.bin"))
                    .build());

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void build_receiveOutsideListenMode_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).receiveFile(Path.of("out.bin")).build());

    assertTrue(ex.getMessage().contains("listen mode"), ex.getMessage());
  }

  @Test
  void build_receiveOverUdp_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            RunConfig.builder()
                .mode(Mode.SERVER)
                .protocol(Protocol.UDP)
                .port(0)
                .receiveFile(Path.of("out.bin"))
                .build());
  }

  @Test
  void build_receiveWithHandler_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .port(0)
                    .serverKind(ServerKind.ECHO)
                    .receiveFile(Path.of("out.bin"))
                    .build());

    assertTrue(ex.getMessage().contains("cannot be combined"), ex.getMessage());
  }

  @Test
  void build_receiveLimitOutsideTcpClient_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().mode(Mode.SERVER).port(0).receiveLimit(5).build());

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .host("h")
                    .port(80)
                    .protocol(Protocol.UDP)
                    .receiveLimit(5)
                    .build());
    assertTrue(ex.getMessage().contains("TCP clients"), ex.getMessage());
  }

  @Test
  void build_receiveLimitWithTransfer_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .host("h")
                    .port(80)
                    .receiveLimit(5)
                    .sendFile(Path.of("in.bin"))
                    .build());

    assertTrue(ex.getMessage().contains("cannot be used"), ex.getMessage());
  }

  @Test
  void build_receiveLimitZero_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RunConfig.builder().host("h").port(80).receiveLimit(0).build());
  }

  @Test
  void build_receiveLimitOnClient_allowed() {
    RunConfig config = RunConfig.builder().host("h").port(80).receiveLimit(100).build();

    assertEquals(100, config.io().receiveLimit());
  }

  @Test
  void build_sslInfoWithoutSsl_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(443).sslInfo(true).build());

    assertTrue(ex.getMessage().contains("require --ssl"), ex.getMessage());
  }

  @Test
  void build_sslInfoWithSsl_allowed() {
    RunConfig config = RunConfig.builder().host("h").port(443).ssl(true).sslInfo(true).build();

    assertTrue(config.tls().info());
  }

  @Test
  void build_httpHandler_requiresKeepOpen() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder().mode(Mode.SERVER).serverKind(ServerKind.HTTP).port(0).build());

    assertTrue(ex.getMessage().contains("-k"), ex.getMessage());
  }

  @Test
  void build_httpHandlerOverUdp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .protocol(Protocol.UDP)
                    .serverKind(ServerKind.HTTP)
                    .keepListening(true)
                    .port(0)
                    .build());

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void build_httpHandlerWithExec_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .serverKind(ServerKind.HTTP)
                    .keepListening(true)
                    .port(0)
                    .execMode(ExecMode.SH_EXEC)
                    .execCommand("echo hi")
                    .build());

    assertTrue(ex.getMessage().contains("-e/-c"), ex.getMessage());
  }

  @Test
  void build_httpRootWithoutHttpHandler_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .keepListening(true)
                    .port(0)
                    .httpRoot(Path.of("public"))
                    .build());

    assertTrue(ex.getMessage().contains("--jn-root"), ex.getMessage());
  }

  @Test
  void effectiveHttpRoot_defaultsToCurrentDirectory() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .serverKind(ServerKind.HTTP)
            .keepListening(true)
            .port(0)
            .build();

    assertEquals(RunConfig.DEFAULT_HTTP_ROOT, config.effectiveHttpRoot());
    assertEquals(Path.of("."), config.effectiveHttpRoot());
  }

  @Test
  void effectiveHttpRoot_whenProvided_returnsIt() {
    Path custom = Path.of("public");
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .serverKind(ServerKind.HTTP)
            .keepListening(true)
            .port(0)
            .httpRoot(custom)
            .build();

    assertEquals(custom, config.effectiveHttpRoot());
  }

  @Test
  void build_scanOptionsOutsideScanMode_throw() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).scanNmap(true).build());
    assertTrue(ex.getMessage().contains("-z"), ex.getMessage());

    IllegalArgumentException reportEx =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).scanReportFile(Path.of("r.json")).build());
    assertTrue(reportEx.getMessage().contains("scan mode"), reportEx.getMessage());
  }

  @Test
  void build_serviceRequiresNmap() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.SCAN).host("h").port(80).scanService(true).build());

    assertTrue(ex.getMessage().contains("--jn-nmap"), ex.getMessage());
  }

  @Test
  void build_serviceOverUdp_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .protocol(Protocol.UDP)
                    .host("h")
                    .port(80)
                    .scanNmap(true)
                    .scanService(true)
                    .build());

    assertTrue(ex.getMessage().contains("TCP"), ex.getMessage());
  }

  @Test
  void build_excludeAndTargetsWithoutNmap_throw() {
    IllegalArgumentException excludeEx =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .host("h")
                    .port(80)
                    .scanExclude(List.of("10.0.0.1"))
                    .build());
    assertTrue(excludeEx.getMessage().contains("--jn-nmap"), excludeEx.getMessage());

    IllegalArgumentException targetsEx =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .host("h")
                    .port(80)
                    .scanTargets(List.of("10.0.0.1"))
                    .build());
    assertTrue(targetsEx.getMessage().contains("--jn-nmap"), targetsEx.getMessage());
  }

  @Test
  void build_reportFormatWithoutReport_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .host("h")
                    .port(80)
                    .scanReportFormat(ReportFormat.JSON)
                    .build());

    assertTrue(ex.getMessage().contains("--jn-report"), ex.getMessage());
  }

  @Test
  void build_scanNmapWithTargets_isAccepted() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("10.0.0.1")
            .port(80)
            .scanNmap(true)
            .scanTargets(List.of("10.0.0.0/30"))
            .scanProfile(ScanProfile.T4)
            .scanExclude(List.of("10.0.0.1"))
            .scanReportFile(Path.of("out.json"))
            .build();

    assertTrue(config.scan().nmap());
    assertEquals(ScanProfile.T4, config.scan().effectiveProfile());
    assertEquals(List.of("10.0.0.0/30"), config.scan().targets());
    assertEquals(ReportFormat.JSON, config.scan().effectiveReportFormat());
  }

  @Test
  void effectiveReportFormat_derivesFromExtension() {
    assertEquals(
        ReportFormat.JSON,
        new ScanOptions(true, false, null, List.of(), List.of(), Path.of("out.JSON"), null)
            .effectiveReportFormat());
    assertEquals(
        ReportFormat.CSV,
        new ScanOptions(true, false, null, List.of(), List.of(), Path.of("out.csv"), null)
            .effectiveReportFormat());
    assertEquals(
        ReportFormat.TEXT,
        new ScanOptions(true, false, null, List.of(), List.of(), Path.of("out.txt"), null)
            .effectiveReportFormat());
    assertEquals(
        ReportFormat.CSV,
        new ScanOptions(
                true, false, null, List.of(), List.of(), Path.of("out.txt"), ReportFormat.CSV)
            .effectiveReportFormat());
    assertEquals(ReportFormat.TEXT, ScanOptions.defaults().effectiveReportFormat());
    assertEquals(ScanProfile.T3, ScanOptions.defaults().effectiveProfile());
  }

  @Test
  void build_forwardMode_validatesSpecsAndDefaults() {
    IllegalArgumentException empty =
        assertThrows(
            IllegalArgumentException.class, () -> RunConfig.builder().mode(Mode.FORWARD).build());
    assertTrue(empty.getMessage().contains("--jn-forward"), empty.getMessage());

    RunConfig config =
        RunConfig.builder()
            .mode(Mode.FORWARD)
            .forwards(List.of(new ForwardSpec("127.0.0.1", 8080, "10.0.0.5", 80)))
            .build();
    assertEquals(Mode.FORWARD, config.mode());
    assertTrue(config.isForward());
    assertEquals(100, config.maxConnections());
  }

  @Test
  void build_forwardMode_rejectsUdpExecOutputSourcePortAndSsl() {
    List<ForwardSpec> specs = List.of(new ForwardSpec("127.0.0.1", 8080, "10.0.0.5", 80));

    IllegalArgumentException udp =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FORWARD)
                    .forwards(specs)
                    .protocol(Protocol.UDP)
                    .build());
    assertTrue(udp.getMessage().contains("--jn-forward"), udp.getMessage());

    IllegalArgumentException exec =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FORWARD)
                    .forwards(specs)
                    .execMode(ExecMode.SH_EXEC)
                    .execCommand("id")
                    .build());
    assertTrue(exec.getMessage().contains("-e/-c"), exec.getMessage());

    IllegalArgumentException output =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FORWARD)
                    .forwards(specs)
                    .outputFile(Path.of("out.bin"))
                    .build());
    assertTrue(output.getMessage().contains("-o/-x"), output.getMessage());

    IllegalArgumentException sourcePort =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.FORWARD).forwards(specs).sourcePort(1234).build());
    assertTrue(sourcePort.getMessage().contains("-p/--source-port"), sourcePort.getMessage());

    IllegalArgumentException ssl =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.FORWARD).forwards(specs).ssl(true).build());
    assertTrue(ssl.getMessage().contains("--ssl"), ssl.getMessage());
  }

  @Test
  void build_proxyMode_validatesPortAndTls() {
    IllegalArgumentException noPort =
        assertThrows(
            IllegalArgumentException.class, () -> RunConfig.builder().mode(Mode.PROXY).build());
    assertTrue(noPort.getMessage().contains("port"), noPort.getMessage());

    IllegalArgumentException range =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PROXY).ports(List.of(new PortRange(1, 2))).build());
    assertTrue(range.getMessage().contains("single port"), range.getMessage());

    RunConfig config = RunConfig.builder().mode(Mode.PROXY).port(1080).build();
    assertTrue(config.isProxy());
    assertEquals(100, config.maxConnections());

    IllegalArgumentException tls =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PROXY).port(1080).ssl(true).build());
    assertTrue(tls.getMessage().contains("--ssl-cert"), tls.getMessage());

    IllegalArgumentException udp =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PROXY).protocol(Protocol.UDP).port(1080).build());
    assertTrue(udp.getMessage().contains("TCP"), udp.getMessage());
  }

  @Test
  void build_proxyConfig_validations() {
    IllegalArgumentException serverProxy =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SERVER)
                    .port(9000)
                    .proxyHost("corp")
                    .proxyPort(8080)
                    .build());
    assertTrue(
        serverProxy.getMessage().contains("--proxy is only valid"), serverProxy.getMessage());

    IllegalArgumentException udpProxy =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .protocol(Protocol.UDP)
                    .host("h")
                    .port(53)
                    .proxyHost("corp")
                    .proxyPort(8080)
                    .build());
    assertTrue(udpProxy.getMessage().contains("TCP"), udpProxy.getMessage());

    IllegalArgumentException auth =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .host("h")
                    .port(80)
                    .proxyUsername("u")
                    .proxyPassword("p")
                    .build());
    assertTrue(auth.getMessage().contains("--proxy-auth"), auth.getMessage());

    RunConfig client =
        RunConfig.builder()
            .host("h")
            .port(443)
            .proxyHost("corp")
            .proxyPort(8080)
            .proxyType(ProxyType.SOCKS5)
            .proxyUsername("u")
            .proxyPassword("p")
            .build();
    assertTrue(client.proxy().enabled());
    assertEquals(ProxyType.SOCKS5, client.proxy().type());
    assertTrue(client.proxy().hasAuth());
  }

  @Test
  void build_reverseDns_validations() {
    IllegalArgumentException noNmap =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .host("h")
                    .port(80)
                    .scanReverseDns(true)
                    .build());
    assertTrue(noNmap.getMessage().contains("--jn-nmap"), noNmap.getMessage());

    IllegalArgumentException nodns =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.SCAN)
                    .host("h")
                    .port(80)
                    .scanNmap(true)
                    .scanReverseDns(true)
                    .resolveDns(false)
                    .build());
    assertTrue(nodns.getMessage().contains("-n/--nodns"), nodns.getMessage());

    RunConfig ok =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("10.0.0.0/30")
            .port(80)
            .scanNmap(true)
            .scanReverseDns(true)
            .build();
    assertTrue(ok.scan().reverseDns());
  }

  @Test
  void build_pingMode_acceptsSinglePortAndDefaults() {
    RunConfig config = RunConfig.builder().mode(Mode.PING).host("example.com").port(443).build();

    assertTrue(config.isPing());
    assertEquals(443, config.port());
    assertEquals(5, config.ping().count());
  }

  @Test
  void build_pingMode_validatesHostPortProtocolAndTls() {
    IllegalArgumentException hostMissing =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PING).port(443).build());
    assertTrue(
        hostMissing.getMessage().contains("host is required in ping mode"),
        hostMissing.getMessage());

    IllegalArgumentException range =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .ports(List.of(new PortRange(1, 5)))
                    .build());
    assertTrue(range.getMessage().contains("single port"), range.getMessage());

    IllegalArgumentException udp =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .protocol(Protocol.UDP)
                    .host("h")
                    .port(443)
                    .build());
    assertTrue(udp.getMessage().contains("TCP"), udp.getMessage());

    IllegalArgumentException ssl =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PING).host("h").port(443).ssl(true).build());
    assertTrue(ssl.getMessage().contains("--ssl"), ssl.getMessage());
  }

  @Test
  void build_pingTemplateWithoutHost_isAccepted() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .port(443)
            .pingTemplate(HostTemplate.parse("h%d.example.com", "1-2"))
            .build();

    assertNull(config.endpoint().host());
    assertEquals(2, config.ping().hostTemplate().count());
  }

  @Test
  void build_pingLoopRules_areValidated() {
    IllegalArgumentException failStop =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PING).host("h").port(443).pingFailStop(2).build());
    assertTrue(failStop.getMessage().contains("--jn-ping-loop"), failStop.getMessage());

    IllegalArgumentException stopOnUp =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder().mode(Mode.PING).host("h").port(443).pingStopOnUp(true).build());
    assertTrue(stopOnUp.getMessage().contains("--jn-ping-loop"), stopOnUp.getMessage());

    IllegalArgumentException multiple =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .port(443)
                    .scanTargets(List.of("a", "b"))
                    .pingLoop(true)
                    .build());
    assertTrue(multiple.getMessage().contains("single target"), multiple.getMessage());
  }

  @Test
  void build_pingOptionsOutsidePingMode_throw() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().host("h").port(80).pingTop(3).build());

    assertTrue(ex.getMessage().contains("--jn-ping"), ex.getMessage());
  }

  @Test
  void build_pingIcmpMode_needsNoPort() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("example.com")
            .pingIcmp(true)
            .pingIcmpBinary("/bin/ping")
            .build();

    assertTrue(config.ping().icmp());
    assertEquals("/bin/ping", config.ping().icmpBinary());
    assertTrue(config.endpoint().ports().isEmpty());
    assertTrue(config.isPing());
  }

  @Test
  void build_pingIcmpMode_rejectsPortAndUnsupportedOptions() {
    IllegalArgumentException ports =
        assertThrows(
            IllegalArgumentException.class,
            () -> RunConfig.builder().mode(Mode.PING).host("h").port(443).pingIcmp(true).build());
    assertTrue(ports.getMessage().contains("does not use a port"), ports.getMessage());

    IllegalArgumentException proxy =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .pingIcmp(true)
                    .proxyHost("corp")
                    .proxyPort(8080)
                    .build());
    assertTrue(proxy.getMessage().contains("--proxy"), proxy.getMessage());

    IllegalArgumentException source =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .pingIcmp(true)
                    .sourceAddress("127.0.0.1")
                    .build());
    assertTrue(source.getMessage().contains("-s/--source"), source.getMessage());

    IllegalArgumentException buffers =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .pingIcmp(true)
                    .receiveBufferSize(1024)
                    .build());
    assertTrue(buffers.getMessage().contains("-I/-O"), buffers.getMessage());

    IllegalArgumentException binaryWithoutIcmp =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.PING)
                    .host("h")
                    .port(443)
                    .pingIcmpBinary("ping")
                    .build());
    assertTrue(
        binaryWithoutIcmp.getMessage().contains("--jn-ping-icmp-bin"),
        binaryWithoutIcmp.getMessage());
  }

  @Test
  void build_filterMode_requiresFilterOption() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> RunConfig.builder().mode(Mode.FILTER).build());

    assertTrue(ex.getMessage().contains("filter mode requires"), ex.getMessage());
  }

  @Test
  void build_filterOptionsOutsideFilterMode_throw() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder().host("h").port(80).hashAlgorithm(HashAlgorithm.SHA256).build());

    assertTrue(ex.getMessage().contains("--jn-hash"), ex.getMessage());
  }

  @Test
  void build_filterMode_rejectsUdpSslAndProxy() {
    IllegalArgumentException udp =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FILTER)
                    .protocol(Protocol.UDP)
                    .hashAlgorithm(HashAlgorithm.MD5)
                    .build());
    assertTrue(udp.getMessage().contains("-u/--udp"), udp.getMessage());

    IllegalArgumentException ssl =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FILTER)
                    .hashAlgorithm(HashAlgorithm.MD5)
                    .ssl(true)
                    .build());
    assertTrue(ssl.getMessage().contains("--ssl"), ssl.getMessage());

    IllegalArgumentException proxy =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FILTER)
                    .hashAlgorithm(HashAlgorithm.MD5)
                    .proxyHost("corp")
                    .proxyPort(8080)
                    .build());
    assertTrue(proxy.getMessage().contains("--proxy"), proxy.getMessage());
  }

  @Test
  void build_filterMode_acceptsHashAndCodecWithoutPort() {
    RunConfig hash =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .hashAlgorithm(HashAlgorithm.SHA256)
            .filterInputs(List.of("a.bin"))
            .build();
    assertTrue(hash.isFilter());
    assertTrue(hash.filter().isHash());
    assertEquals(List.of("a.bin"), hash.filter().inputs());

    RunConfig decode = RunConfig.builder().mode(Mode.FILTER).decodeFormat(CodecFormat.HEX).build();
    assertTrue(decode.filter().isCodec());
    assertTrue(decode.filter().decode());
  }

  @Test
  void build_filterMode_acceptsHexdumpWithoutPort() {
    RunConfig hexdump =
        RunConfig.builder().mode(Mode.FILTER).hexdump(true).filterInputs(List.of("a.bin")).build();

    assertTrue(hexdump.isFilter());
    assertTrue(hexdump.filter().isHexdump());
    assertEquals(List.of("a.bin"), hexdump.filter().inputs());

    IllegalArgumentException conflict =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                RunConfig.builder()
                    .mode(Mode.FILTER)
                    .hexdump(true)
                    .hashAlgorithm(HashAlgorithm.MD5)
                    .build());
    assertTrue(conflict.getMessage().contains("--jn-hexdump"), conflict.getMessage());
  }
}
