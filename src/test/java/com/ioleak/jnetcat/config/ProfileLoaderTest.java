package com.ioleak.jnetcat.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.cli.CliParser;
import com.ioleak.jnetcat.format.OutputFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileLoaderTest {

  @TempDir Path tempDir;

  private Path writeProfile(String name, String content) throws IOException {
    Path file = tempDir.resolve(name);
    Files.writeString(file, content, StandardCharsets.UTF_8);
    return file;
  }

  @Test
  void apply_scanProfile_appliesNmapFields() throws IOException {
    Path file =
        writeProfile(
            "scan.properties",
            """
        mode = scan
        nmap = true
        service = true
        topPorts = 5
        scanProfile = T4
        targets = 10.0.0.1,10.0.0.2
        exclude = 10.0.0.1
        reportFile = scan.json
        reportFormat = json
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(Mode.SCAN, config.mode());
    assertTrue(config.scan().nmap());
    assertTrue(config.scan().service());
    assertEquals(ScanProfile.T4, config.scan().effectiveProfile());
    assertEquals(
        List.of(80, 443, 22, 21, 25),
        config.endpoint().ports().stream().flatMap(range -> range.ports().boxed()).toList());
    assertEquals(List.of("10.0.0.1", "10.0.0.2"), config.scan().targets());
    assertEquals("10.0.0.1", config.endpoint().host());
    assertEquals(List.of("10.0.0.1"), config.scan().exclude());
    assertEquals(Path.of("scan.json"), config.scan().reportFile());
    assertEquals(
        com.ioleak.jnetcat.format.ReportFormat.JSON, config.scan().effectiveReportFormat());
  }

  @Test
  void apply_scanProfileInvalidValues_throwProfileException() throws IOException {
    Path badProfile =
        writeProfile("bad-scan.properties", "mode=scan\nscanProfile=T9\nhost=h\nports=80\n");
    ProfileLoader.ProfileException profileEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badProfile, RunConfig.builder()));
    assertTrue(profileEx.getMessage().contains("scanProfile"), profileEx.getMessage());

    Path badTop = writeProfile("bad-top.properties", "mode=scan\ntopPorts=9999\nhost=h\n");
    ProfileLoader.ProfileException topEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badTop, RunConfig.builder()));
    assertTrue(topEx.getMessage().contains("topPorts"), topEx.getMessage());

    Path badFormat =
        writeProfile("bad-format.properties", "mode=scan\nreportFormat=xml\nhost=h\nports=80\n");
    ProfileLoader.ProfileException formatEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badFormat, RunConfig.builder()));
    assertTrue(formatEx.getMessage().contains("reportFormat"), formatEx.getMessage());
  }

  @Test
  void apply_pivotProfileKeys_applied() throws IOException {
    Path proxyProfile =
        writeProfile(
            "proxy.properties",
            """
        mode = proxy
        host = 127.0.0.1
        ports = 1080
        proxyAuth = user:pass
        """);
    RunConfig.Builder proxyBuilder = RunConfig.builder();
    ProfileLoader.apply(proxyProfile, proxyBuilder);
    RunConfig proxy = proxyBuilder.build();

    assertEquals(Mode.PROXY, proxy.mode());
    assertEquals(1080, proxy.port());
    assertEquals("127.0.0.1", proxy.endpoint().host());
    assertTrue(proxy.proxy().hasAuth());
    assertEquals("user", proxy.proxy().username());
    assertEquals("pass", proxy.proxy().password());

    Path forwardProfile =
        writeProfile(
            "forward.properties",
            """
        forward = 127.0.0.1:8080=10.0.0.5:80,8443=10.0.0.6:443
        """);
    RunConfig.Builder forwardBuilder = RunConfig.builder();
    ProfileLoader.apply(forwardProfile, forwardBuilder);
    RunConfig forward = forwardBuilder.build();

    assertEquals(Mode.FORWARD, forward.mode());
    assertEquals(2, forward.forward().specs().size());
    assertEquals("127.0.0.1", forward.forward().specs().get(0).bindHost());
    assertEquals(8443, forward.forward().specs().get(1).bindPort());

    Path clientProfile =
        writeProfile(
            "client-proxy.properties",
            """
        host = target
        ports = 443
        proxy = corp:8080
        proxyType = socks5
        proxyAuth = user:pass
        """);
    RunConfig.Builder clientBuilder = RunConfig.builder();
    ProfileLoader.apply(clientProfile, clientBuilder);
    RunConfig client = clientBuilder.build();

    assertTrue(client.proxy().enabled());
    assertEquals(com.ioleak.jnetcat.config.ProxyType.SOCKS5, client.proxy().type());
    assertEquals("corp", client.proxy().host());
    assertEquals(8080, client.proxy().port());
    assertTrue(client.proxy().hasAuth());

    Path reverseProfile =
        writeProfile(
            "reverse.properties",
            """
        mode = scan
        nmap = true
        host = 127.0.0.1
        ports = 80
        reverseDns = true
        """);
    RunConfig.Builder reverseBuilder = RunConfig.builder();
    ProfileLoader.apply(reverseProfile, reverseBuilder);

    assertTrue(reverseBuilder.build().scan().reverseDns());
  }

  @Test
  void apply_pivotInvalidProfileValues_throwProfileException() throws IOException {
    Path badProxy = writeProfile("bad-proxy.properties", "proxy=nocolon\n");
    ProfileLoader.ProfileException proxyEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badProxy, RunConfig.builder()));
    assertTrue(proxyEx.getMessage().contains("proxy"), proxyEx.getMessage());

    Path badType = writeProfile("bad-proxy-type.properties", "proxy=auth:8080\nproxyType=socks4\n");
    ProfileLoader.ProfileException typeEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badType, RunConfig.builder()));
    assertTrue(typeEx.getMessage().contains("SOCKS4"), typeEx.getMessage());

    Path badAuth =
        writeProfile("bad-proxy-auth.properties", "proxy=auth:8080\nproxyAuth=nocolon\n");
    ProfileLoader.ProfileException authEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badAuth, RunConfig.builder()));
    assertTrue(authEx.getMessage().contains("proxyAuth"), authEx.getMessage());

    Path badForward = writeProfile("bad-forward.properties", "forward=8080\n");
    ProfileLoader.ProfileException forwardEx =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badForward, RunConfig.builder()));
    assertTrue(forwardEx.getMessage().contains("forward"), forwardEx.getMessage());
  }

  @Test
  void apply_fullProfile_appliesEveryField() throws IOException {
    Path file =
        writeProfile(
            "full.properties",
            """
        # full profile
        mode = server
        protocol = udp
        host = 10.0.0.1
        ports = 9100
        addressFamily = ipv4
        nodns = true
        handler = quote
        quotesFile = conf/quotes.txt
        keepOpen = true
        sourceAddress = 10.0.0.2
        sourcePort = 1234
        readStdin = false
        readSocket = true
        shutdownOnEof = false
        crlf = true
        quitAfterEof = 2s
        connectTimeout = 500ms
        idleTimeout = 1m
        delay = 10ms
        format = hex
        outputFile = session.bin
        hexDumpFile = session.hex
        appendOutput = true
        verbosity = 2
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(Mode.SERVER, config.mode());
    assertEquals(Protocol.UDP, config.protocol());
    assertEquals("10.0.0.1", config.endpoint().host());
    assertEquals(9100, config.port());
    assertEquals(AddressFamily.IPV4, config.endpoint().family());
    assertFalse(config.endpoint().resolveDns());
    assertEquals(ServerKind.QUOTE, config.handler().kind());
    assertEquals(Path.of("conf", "quotes.txt"), config.handler().quotesFile());
    assertTrue(config.io().keepListening());
    assertEquals("10.0.0.2", config.io().sourceAddress());
    assertEquals(1234, config.io().sourcePort());
    assertFalse(config.io().readStdin());
    assertTrue(config.io().readSocket());
    assertFalse(config.io().shutdownOnEof());
    assertTrue(config.io().crlf());
    assertEquals(Duration.ofSeconds(2), config.io().quitAfterEof());
    assertEquals(Duration.ofMillis(500), config.timing().connectTimeout());
    assertEquals(Duration.ofMinutes(1), config.timing().idleTimeout());
    assertEquals(Duration.ofMillis(10), config.timing().delay());
    assertEquals(OutputFormat.HEX, config.output().format());
    assertEquals(Path.of("session.bin"), config.output().outputFile());
    assertEquals(Path.of("session.hex"), config.output().hexDumpFile());
    assertTrue(config.output().append());
    assertEquals(2, config.output().verbosity());
  }

  @Test
  void apply_portsListWithNumbersAndRanges_isParsed() throws IOException {
    Path file =
        writeProfile(
            "ports.properties",
            """
        mode=scan
        host=127.0.0.1
        ports=80, 8000-8002
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(List.of(PortRange.of(80), new PortRange(8000, 8002)), config.endpoint().ports());
  }

  @Test
  void apply_execAndShExec_setExecMode() throws IOException {
    Path exec = writeProfile("exec.properties", "mode=server\nports=9000\nexec=cmd.exe\n");
    RunConfig.Builder execBuilder = RunConfig.builder();
    ProfileLoader.apply(exec, execBuilder);
    RunConfig execConfig = execBuilder.build();
    assertEquals(ExecMode.EXEC, execConfig.handler().execMode());
    assertEquals("cmd.exe", execConfig.handler().execCommand());

    Path shExec = writeProfile("shExec.properties", "mode=server\nports=9000\nshExec=echo hi\n");
    RunConfig.Builder shBuilder = RunConfig.builder();
    ProfileLoader.apply(shExec, shBuilder);
    assertEquals(ExecMode.SH_EXEC, shBuilder.build().handler().execMode());
  }

  @Test
  void apply_bothExecAndShExec_throws() throws IOException {
    Path file = writeProfile("both.properties", "mode=server\nports=9000\nexec=a\nshExec=b\n");

    assertThrows(
        ProfileLoader.ProfileException.class, () -> ProfileLoader.apply(file, RunConfig.builder()));
  }

  @Test
  void apply_partialProfile_keepsDefaults() throws IOException {
    Path file = writeProfile("partial.properties", "host=example.com\nports=8080\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals("example.com", config.endpoint().host());
    assertEquals(8080, config.port());
    assertEquals(Mode.CLIENT, config.mode());
    assertEquals(Protocol.TCP, config.protocol());
    assertEquals(OutputFormat.RAW, config.output().format());
    assertEquals(Duration.ofSeconds(10), config.timing().connectTimeout());
  }

  @Test
  void apply_cliOverridesProfile() throws IOException {
    Path file = writeProfile("profile.properties", "host=10.0.0.1\nports=1111\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    new CliParser().parse(new String[] {"-w", "5", "10.0.0.2", "2222"}).applyTo(builder);
    RunConfig config = builder.build();

    assertEquals("10.0.0.2", config.endpoint().host());
    assertEquals(2222, config.port());
    assertEquals(Duration.ofSeconds(5), config.timing().connectTimeout());
  }

  @Test
  void apply_invalidDuration_throwsWithFieldName() throws IOException {
    Path file = writeProfile("duration.properties", "connectTimeout=abc\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("connectTimeout"), ex.getMessage());
  }

  @Test
  void apply_invalidPorts_throwsWithFieldName() throws IOException {
    Path file = writeProfile("ports.properties", "ports=abc\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("ports"), ex.getMessage());
  }

  @Test
  void apply_invalidBoolean_throwsWithFieldName() throws IOException {
    Path file = writeProfile("bool.properties", "crlf=yes\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("crlf"), ex.getMessage());
  }

  @Test
  void apply_invalidInteger_throwsWithFieldName() throws IOException {
    Path file = writeProfile("int.properties", "maxConnections=many\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("maxConnections"), ex.getMessage());
  }

  @Test
  void apply_unknownHandler_throws() throws IOException {
    Path file = writeProfile("handler.properties", "handler=telnet\n");

    assertThrows(
        ProfileLoader.ProfileException.class, () -> ProfileLoader.apply(file, RunConfig.builder()));
  }

  @Test
  void apply_unknownField_throwsWithFieldName() throws IOException {
    Path file = writeProfile("unknown.properties", "ports=8080\nbogus=true\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("bogus"), ex.getMessage());
  }

  @Test
  void apply_blankValue_throwsWithFieldName() throws IOException {
    Path file = writeProfile("blank.properties", "ports=8080\nhost=\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("host"), ex.getMessage());
  }

  @Test
  void apply_listWithEmptyEntry_throws() throws IOException {
    Path file = writeProfile("emptyentry.properties", "host=h\nports=80,\n");

    assertThrows(
        ProfileLoader.ProfileException.class, () -> ProfileLoader.apply(file, RunConfig.builder()));
  }

  @Test
  void apply_missingFile_throws() {
    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(tempDir.resolve("nope.properties"), RunConfig.builder()));

    assertTrue(ex.getMessage().contains("not found"), ex.getMessage());
  }

  @Test
  void apply_malformedEscape_throws() throws IOException {
    Path file = writeProfile("escape.properties", "mode=\\uZZZZ\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("Invalid profile"), ex.getMessage());
  }

  @Test
  void apply_nullFile_doesNothing() {
    RunConfig.Builder builder = RunConfig.builder().host("h").port(80);

    ProfileLoader.apply(null, builder);

    assertEquals(80, builder.build().port());
  }

  @Test
  void apply_concurrencyAccessAndTuningFields() throws IOException {
    Path allowFile = writeProfile("allow.txt", "# allowed\n127.0.0.0/8\n\n");
    String allowPath = allowFile.toString().replace("\\", "/");
    Path file =
        writeProfile(
            "limited.properties",
            """
        mode=server
        ports=9000
        keepOpen=true
        maxConnections=5
        allowFile=%s
        receiveBufferSize=16384
        sendBufferSize=32768
        broadcast=false
        """
                .formatted(allowPath));

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(5, config.io().maxConnections());
    assertEquals(List.of("127.0.0.0/8"), config.io().access().allow());
    assertEquals(16384, config.tuning().receiveBufferSize());
    assertEquals(32768, config.tuning().sendBufferSize());
    assertFalse(config.tuning().broadcast());
  }

  @Test
  void apply_allowAndDenyInProfile_throws() throws IOException {
    Path file =
        writeProfile(
            "conflict.properties", "mode=server\nports=9000\nallow=127.0.0.1\ndeny=10.0.0.0/8\n");

    assertThrows(
        ProfileLoader.ProfileException.class, () -> ProfileLoader.apply(file, RunConfig.builder()));
  }

  @Test
  void apply_missingAllowFile_throws() throws IOException {
    Path file =
        writeProfile("nofile.properties", "mode=server\nports=9000\nallowFile=nope/missing.txt\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("allowFile"), ex.getMessage());
  }

  @Test
  void apply_tlsFields_areMapped() throws IOException {
    Path file =
        writeProfile(
            "tls.properties",
            """
        mode=server
        ports=8443
        ssl=true
        sslCert=conf/server.crt
        sslKey=conf/server.key
        sslTrustfile=conf/clients.pem
        sslVerify=false
        sslCiphers=TLS_AES_256_GCM_SHA384, TLS_AES_128_GCM_SHA256
        sslServername=www.example.com
        sslAlpn=h2, http/1.1
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertTrue(config.tls().enabled());
    assertEquals(Path.of("conf", "server.crt"), config.tls().certFile());
    assertEquals(Path.of("conf", "server.key"), config.tls().keyFile());
    assertEquals(Path.of("conf", "clients.pem"), config.tls().trustFile());
    assertFalse(config.tls().verify());
    assertEquals(
        List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"), config.tls().ciphers());
    assertEquals("www.example.com", config.tls().serverName());
    assertEquals(List.of("h2", "http/1.1"), config.tls().alpn());
  }

  @Test
  void apply_commentsBlankLinesAndSpaces_areIgnored() throws IOException {
    Path file =
        writeProfile(
            "comments.properties",
            """
        # comment line
        ! another comment

        host = example.com
        ports = 8080
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals("example.com", config.endpoint().host());
    assertEquals(8080, config.port());
  }

  @Test
  void apply_v21Fields_areMapped() throws IOException {
    Path clientFile =
        writeProfile(
            "v21-client.properties",
            """
        host=example.com
        ports=443
        format=hex
        timestamp=true
        ssl=true
        sslInfo=true
        receiveLimit=64
        """);
    RunConfig.Builder clientBuilder = RunConfig.builder();
    ProfileLoader.apply(clientFile, clientBuilder);
    RunConfig client = clientBuilder.build();
    assertTrue(client.output().timestamp());
    assertTrue(client.tls().info());
    assertEquals(64, client.io().receiveLimit());

    Path scanFile =
        writeProfile("v21-scan.properties", "mode=scan\nhost=127.0.0.1\nports=80\nscanThreads=8\n");
    RunConfig.Builder scanBuilder = RunConfig.builder();
    ProfileLoader.apply(scanFile, scanBuilder);
    assertEquals(8, scanBuilder.build().io().scanThreads());

    Path serverFile =
        writeProfile("v21-server.properties", "mode=server\nports=9000\nreceiveFile=out.bin\n");
    RunConfig.Builder serverBuilder = RunConfig.builder();
    ProfileLoader.apply(serverFile, serverBuilder);
    assertEquals(Path.of("out.bin"), serverBuilder.build().transfer().receiveFile());

    Path sendFile =
        writeProfile("v21-send.properties", "host=example.com\nports=9000\nsendFile=in.bin\n");
    RunConfig.Builder sendBuilder = RunConfig.builder();
    ProfileLoader.apply(sendFile, sendBuilder);
    assertEquals(Path.of("in.bin"), sendBuilder.build().transfer().sendFile());
  }

  @Test
  void apply_directoryTransferFields_areMapped() throws IOException {
    Path sendFile =
        writeProfile(
            "dir-send.properties", "host=example.com\nports=9000\nsendDir=reports\ngzip=true\n");
    RunConfig.Builder sendBuilder = RunConfig.builder();
    ProfileLoader.apply(sendFile, sendBuilder);
    RunConfig send = sendBuilder.build();
    assertEquals(List.of(Path.of("reports")), send.transfer().sendDirs());
    assertEquals(Compression.GZIP, send.transfer().compression());

    Path receiveFile =
        writeProfile("dir-receive.properties", "mode=server\nports=9000\nreceiveDir=incoming\n");
    RunConfig.Builder receiveBuilder = RunConfig.builder();
    ProfileLoader.apply(receiveFile, receiveBuilder);
    assertEquals(Path.of("incoming"), receiveBuilder.build().transfer().receiveDir());
  }

  @Test
  void apply_httpFields_areMapped() throws IOException {
    Path file =
        writeProfile(
            "http.properties",
            """
        mode=server
        ports=8080
        handler=http
        keepOpen=true
        httpRoot=public
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(ServerKind.HTTP, config.handler().kind());
    assertEquals(Path.of("public"), config.effectiveHttpRoot());
    assertTrue(config.io().keepListening());
  }

  @Test
  void apply_pingProfile_mapsEveryFieldAndTemplate() throws IOException {
    Path file =
        writeProfile(
            "ping.properties",
            """
        mode=ping
        ports=8443
        pingCount=3
        pingInterval=250ms
        pingTop=5
        pingTemplate=nordvpn%d.nordvpn.com
        pingRange=2000-2004
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(Mode.PING, config.mode());
    assertEquals(8443, config.port());
    assertEquals(3, config.ping().count());
    assertEquals(Duration.ofMillis(250), config.ping().interval());
    assertEquals(5, config.ping().top());
    assertEquals("nordvpn%d.nordvpn.com 2000-2004", config.ping().hostTemplate().describe());
    assertEquals(5, config.ping().hostTemplate().count());
  }

  @Test
  void apply_pingTemplateWithoutRange_throws() throws IOException {
    Path file = writeProfile("ping-bad.properties", "mode=ping\npingTemplate=h%d.example.com\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("pingRange"), ex.getMessage());
  }

  @Test
  void apply_pingLoopFields_areMapped() throws IOException {
    Path file =
        writeProfile(
            "ping-loop.properties",
            """
        mode=ping
        host=vpn.example.com
        ports=443
        pingLoop=true
        pingInterval=2s
        pingFailStop=3
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertTrue(config.ping().loop());
    assertEquals(3, config.ping().failStop());
    assertEquals(Duration.ofSeconds(2), config.ping().interval());
  }

  @Test
  void apply_pingIcmpProfile_mapsIcmpFields() throws IOException {
    Path file =
        writeProfile(
            "ping-icmp.properties",
            """
        mode=ping
        host=vpn.example.com
        pingIcmp=true
        pingIcmpBin=/opt/ping
        pingCount=2
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertTrue(config.ping().icmp());
    assertEquals("/opt/ping", config.ping().icmpBinary());
    assertEquals(2, config.ping().count());
    assertTrue(config.endpoint().ports().isEmpty());
  }

  @Test
  void apply_filterProfile_hashImpliesFilterMode() throws IOException {
    Path file =
        writeProfile(
            "hash.properties",
            """
        hash=sha256
        hashCheck=2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824
        """);

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(Mode.FILTER, config.mode());
    assertEquals(HashAlgorithm.SHA256, config.filter().algorithm());
    assertEquals(
        "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
        config.filter().expectedHash());
  }

  @Test
  void apply_filterProfile_encodeAndDecode_implyFilterMode() throws IOException {
    Path encode = writeProfile("encode.properties", "encode=base64url\n");
    RunConfig.Builder encodeBuilder = RunConfig.builder();
    ProfileLoader.apply(encode, encodeBuilder);
    RunConfig encoded = encodeBuilder.build();
    assertEquals(Mode.FILTER, encoded.mode());
    assertEquals(CodecFormat.BASE64URL, encoded.filter().codec());
    assertFalse(encoded.filter().decode());

    Path decode = writeProfile("decode.properties", "decode=hex\n");
    RunConfig.Builder decodeBuilder = RunConfig.builder();
    ProfileLoader.apply(decode, decodeBuilder);
    RunConfig decoded = decodeBuilder.build();
    assertTrue(decoded.filter().decode());
    assertEquals(CodecFormat.HEX, decoded.filter().codec());
  }

  @Test
  void apply_filterProfileInvalidValues_throw() throws IOException {
    Path badHash = writeProfile("bad-hash.properties", "hash=blake2\n");
    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(badHash, RunConfig.builder()));
    assertTrue(ex.getMessage().contains("Invalid 'hash'"), ex.getMessage());

    Path badEncode = writeProfile("bad-encode.properties", "encode=rot13\n");
    assertThrows(
        ProfileLoader.ProfileException.class,
        () -> ProfileLoader.apply(badEncode, RunConfig.builder()));
  }

  @Test
  void apply_hexdumpProfileKey_impliesFilterMode() throws IOException {
    Path file = writeProfile("hexdump.properties", "hexdump=true\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(Mode.FILTER, config.mode());
    assertTrue(config.filter().isHexdump());
    assertTrue(config.filter().inputs().isEmpty());

    Path disabled = writeProfile("hexdump-off.properties", "host=h\nports=80\nhexdump=false\n");
    RunConfig.Builder disabledBuilder = RunConfig.builder();
    ProfileLoader.apply(disabled, disabledBuilder);
    RunConfig disabledConfig = disabledBuilder.build();
    assertEquals(Mode.CLIENT, disabledConfig.mode());
    assertFalse(disabledConfig.filter().isHexdump());
  }

  @Test
  void apply_reportFormatTxtAlias_isAccepted() throws IOException {
    Path file =
        writeProfile(
            "txt-report.properties",
            "mode=scan\nhost=h\nports=80\nreportFile=r.txt\nreportFormat=txt\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);

    assertEquals(
        com.ioleak.jnetcat.format.ReportFormat.TEXT, builder.build().scan().reportFormat());
  }
}
