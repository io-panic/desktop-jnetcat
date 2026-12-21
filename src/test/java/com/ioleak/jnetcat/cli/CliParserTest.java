package com.ioleak.jnetcat.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.DnsRecordType;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.format.ReportFormat;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class CliParserTest {

  private final CliParser parser = new CliParser();

  @Test
  void parse_hostAndPort_arePositionals() {
    CliOptions options = parser.parse(new String[] {"example.com", "1234"});

    assertEquals(List.of("example.com", "1234"), options.positionals());
    assertNull(options.mode());
    assertNull(options.protocol());
    assertNull(options.bindHost());
    assertNull(options.sourcePort());
  }

  @Test
  void parse_listenWithPort_setsServerModeAndPositional() {
    CliOptions options = parser.parse(new String[] {"-l", "9000"});

    assertEquals(Mode.SERVER, options.mode());
    assertEquals(List.of("9000"), options.positionals());
  }

  @Test
  void parse_groupedShortFlags_setsEveryFlag() {
    CliOptions scan = parser.parse(new String[] {"-zv", "host", "20-30"});
    assertEquals(Mode.SCAN, scan.mode());
    assertEquals(1, scan.verbosity());
    assertEquals(List.of("host", "20-30"), scan.positionals());

    CliOptions listen = parser.parse(new String[] {"-lkv", "9000"});
    assertEquals(Mode.SERVER, listen.mode());
    assertEquals(Boolean.TRUE, listen.keepOpen());
    assertEquals(1, listen.verbosity());
  }

  @Test
  void parse_attachedValues_areAccepted() {
    CliOptions options =
        parser.parse(
            new String[] {"-w5", "-p8080", "-q0", "-o=session.bin", "-x", "dump.hex", "h", "80"});

    assertEquals(Duration.ofSeconds(5), options.connectTimeout());
    assertEquals(8080, options.sourcePort());
    assertEquals(Duration.ZERO, options.quitAfterEof());
    assertEquals("session.bin", options.outputFile());
    assertEquals("dump.hex", options.hexDumpFile());
  }

  @Test
  void parse_longOptionsWithEquals_areAccepted() {
    CliOptions options =
        parser.parse(
            new String[] {"--wait=250ms", "--idle-timeout=2m", "--source-port=1234", "h", "80"});

    assertEquals(Duration.ofMillis(250), options.connectTimeout());
    assertEquals(Duration.ofMinutes(2), options.idleTimeout());
    assertEquals(1234, options.sourcePort());
  }

  @Test
  void parse_ncatLongOptions_setsEveryField() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--listen",
              "--udp",
              "--keep-open",
              "--source-port",
              "1234",
              "--source",
              "127.0.0.1",
              "--nodns",
              "--crlf",
              "--recv-only",
              "--no-shutdown",
              "--append-output",
              "--output",
              "o.bin",
              "--hex-dump",
              "d.hex",
              "--exec",
              "cmd.exe /c x",
              "-4",
              "--verbose",
              "--verbose",
              "9000"
            });

    assertEquals(Mode.SERVER, options.mode());
    assertEquals(Protocol.UDP, options.protocol());
    assertEquals(Boolean.TRUE, options.keepOpen());
    assertEquals(1234, options.sourcePort());
    assertEquals("127.0.0.1", options.source());
    assertEquals(Boolean.TRUE, options.nodns());
    assertEquals(Boolean.TRUE, options.crlf());
    assertEquals(Boolean.TRUE, options.recvOnly());
    assertEquals(Boolean.TRUE, options.noShutdown());
    assertEquals(Boolean.TRUE, options.appendOutput());
    assertEquals("o.bin", options.outputFile());
    assertEquals("d.hex", options.hexDumpFile());
    assertEquals(ExecMode.EXEC, options.execMode());
    assertEquals("cmd.exe /c x", options.execCommand());
    assertEquals(AddressFamily.IPV4, options.family());
    assertEquals(2, options.verbosity());
  }

  @Test
  void parse_shExecAndJndkOptions_setsEveryField() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--sh-exec=echo hi",
              "--jn-format",
              "hex",
              "--jn-handler",
              "echo",
              "--jn-quotes",
              "q.txt",
              "--jn-profile",
              "p.json",
              "--jn-bind",
              "127.0.0.1",
              "-l",
              "9000"
            });

    assertEquals(ExecMode.SH_EXEC, options.execMode());
    assertEquals("echo hi", options.execCommand());
    assertEquals(OutputFormat.HEX, options.outputFormat());
    assertEquals(ServerKind.ECHO, options.handlerKind());
    assertEquals("q.txt", options.quotesFile());
    assertEquals("p.json", options.profile());
    assertEquals("127.0.0.1", options.bindHost());
  }

  @Test
  void parse_handlerAliases_shellAndExecMapToShell() {
    assertEquals(
        ServerKind.SHELL,
        parser.parse(new String[] {"--jn-handler", "shell", "-l", "9000"}).handlerKind());
    assertEquals(
        ServerKind.SHELL,
        parser.parse(new String[] {"--jn-handler", "exec", "-l", "9000"}).handlerKind());
  }

  @Test
  void parse_helpAndVersion_areFlags() {
    assertTrue(parser.parse(new String[] {"-h"}).help());
    assertTrue(parser.parse(new String[] {"--version"}).version());
  }

  @Test
  void parse_endOfOptions_keepsFollowingTokensAsPositionals() {
    CliOptions options = parser.parse(new String[] {"--", "-weird", "80"});

    assertEquals(List.of("-weird", "80"), options.positionals());
  }

  @Test
  void parse_telnetOption_isReportedAsUnsupported() {
    CliException ex =
        assertThrows(
            CliException.class, () -> parser.parse(new String[] {"-t", "127.0.0.1", "80"}));

    assertTrue(ex.getMessage().contains("not supported"), ex.getMessage());
    assertTrue(ex.getMessage().contains("telnet"), ex.getMessage());
  }

  @Test
  void parse_unsupportedOptions_areReported() {
    assertTrue(
        assertThrows(
                CliException.class,
                () -> parser.parse(new String[] {"--lua-exec", "x.lua", "h", "443"}))
            .getMessage()
            .contains("not supported"));
    assertTrue(
        assertThrows(CliException.class, () -> parser.parse(new String[] {"--sctp", "h", "443"}))
            .getMessage()
            .contains("not supported"));
  }

  @Test
  void parse_unixsockFlag_setsUnixMode() {
    CliOptions options = parser.parse(new String[] {"-l", "-U", "/tmp/jnc.sock"});

    assertTrue(options.unixSocket());
    assertEquals(Mode.SERVER, options.mode());
    assertEquals(List.of("/tmp/jnc.sock"), options.positionals());
  }

  @Test
  void parse_unknownOption_throws() {
    CliException ex = assertThrows(CliException.class, () -> parser.parse(new String[] {"--nope"}));

    assertTrue(ex.getMessage().contains("Unknown option: --nope"), ex.getMessage());
  }

  @Test
  void parse_flagWithValue_throws() {
    CliException ex =
        assertThrows(
            CliException.class, () -> parser.parse(new String[] {"--listen=true", "9000"}));

    assertTrue(ex.getMessage().contains("does not take a value"), ex.getMessage());
  }

  @Test
  void parse_missingValue_throws() {
    CliException ex = assertThrows(CliException.class, () -> parser.parse(new String[] {"-w"}));

    assertTrue(ex.getMessage().contains("requires a value"), ex.getMessage());
  }

  @Test
  void parse_invalidDuration_throws() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-w", "abc", "h", "80"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--idle-timeout", "-1", "h", "80"}));
  }

  @Test
  void parse_invalidSourcePort_throws() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-p", "70000", "h", "80"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-p", "abc", "h", "80"}));
  }

  @Test
  void parse_invalidFormatOrHandler_throws() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-format", "bogus", "h", "80"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"-l", "--jn-handler", "proxy", "9000"}));
  }

  @Test
  void parse_execAndShExec_areMutuallyExclusive() {
    CliException ex =
        assertThrows(
            CliException.class,
            () -> parser.parse(new String[] {"-l", "-e", "a", "-c", "b", "9000"}));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void parse_ipv4AndIpv6_areMutuallyExclusive() {
    CliException ex =
        assertThrows(CliException.class, () -> parser.parse(new String[] {"-4", "-6", "h", "80"}));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void parse_listenAndScan_areMutuallyExclusive() {
    CliException ex =
        assertThrows(CliException.class, () -> parser.parse(new String[] {"-l", "-z", "9000"}));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void parse_concurrencyAndTuningOptions_setsEveryField() {
    CliOptions options =
        parser.parse(
            new String[] {
              "-l", "-k", "-m", "5", "-I", "4096", "-O8192", "-b", "--max-conns=7", "9000"
            });

    assertEquals(Mode.SERVER, options.mode());
    assertEquals(Boolean.TRUE, options.keepOpen());
    assertEquals(7, options.maxConnections());
    assertEquals(4096, options.receiveBufferSize());
    assertEquals(8192, options.sendBufferSize());
    assertTrue(options.broadcast());
  }

  @Test
  void parse_allowAndDenyOptions_splitLists() {
    CliOptions allow =
        parser.parse(new String[] {"-l", "--allow", "127.0.0.1, 10.0.0.0/8", "9000"});
    assertEquals(List.of("127.0.0.1", "10.0.0.0/8"), allow.allow());
    assertNull(allow.deny());

    CliOptions deny =
        parser.parse(
            new String[] {"-l", "--deny", "192.168.0.0/16", "--denyfile", "d.txt", "9000"});
    assertEquals(List.of("192.168.0.0/16"), deny.deny());
    assertEquals("d.txt", deny.denyFile());

    CliOptions allowFile = parser.parse(new String[] {"-l", "--allowfile", "a.txt", "9000"});
    assertEquals("a.txt", allowFile.allowFile());
  }

  @Test
  void parse_invalidNumericValues_throw() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"-l", "-k", "-m", "0", "9000"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"-l", "-k", "-m", "abc", "9000"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-I", "0", "h", "80"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-O", "-5", "h", "80"}));
  }

  @Test
  void parse_allowWithEmptyEntry_throws() {
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"-l", "--allow", "127.0.0.1,", "9000"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-l", "--deny", "", "9000"}));
  }

  @Test
  void parse_sslOptions_setsEveryField() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--ssl",
              "--ssl-cert",
              "c.pem",
              "--ssl-key",
              "k.pem",
              "--ssl-trustfile",
              "t.pem",
              "--ssl-ciphers",
              "TLS_AES_256_GCM_SHA384, TLS_AES_128_GCM_SHA256",
              "--ssl-servername",
              "www.example.com",
              "--ssl-alpn",
              "h2,http/1.1",
              "example.com",
              "443"
            });

    assertTrue(options.ssl());
    assertEquals("c.pem", options.sslCert());
    assertEquals("k.pem", options.sslKey());
    assertEquals("t.pem", options.sslTrustfile());
    assertEquals(List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"), options.sslCiphers());
    assertEquals("www.example.com", options.sslServername());
    assertEquals(List.of("h2", "http/1.1"), options.sslAlpn());
    assertNull(options.sslVerify());
  }

  @Test
  void parse_sslVerifyFlags_setValue() {
    assertEquals(
        Boolean.TRUE, parser.parse(new String[] {"--ssl", "--ssl-verify", "h", "443"}).sslVerify());
    assertEquals(
        Boolean.FALSE,
        parser.parse(new String[] {"--ssl", "--ssl-noverify", "h", "443"}).sslVerify());
  }

  @Test
  void parse_sslVerifyAndNoVerify_areMutuallyExclusive() {
    CliException ex =
        assertThrows(
            CliException.class,
            () ->
                parser.parse(new String[] {"--ssl", "--ssl-verify", "--ssl-noverify", "h", "443"}));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void parse_sslCiphersEmptyEntry_throws() {
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--ssl", "--ssl-ciphers", "A,", "h", "443"}));
  }

  @Test
  void parse_v21Options_setsEveryField() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-timestamp",
              "--jn-tls-info",
              "--jn-send",
              "in.bin",
              "-W512",
              "--jn-scan-threads",
              "8",
              "-l",
              "9000"
            });

    assertTrue(options.timestamp());
    assertTrue(options.sslInfo());
    assertEquals("in.bin", options.sendFile());
    assertEquals(512, options.receiveLimit());
    assertEquals(8, options.scanThreads());

    assertEquals(
        "out.bin", parser.parse(new String[] {"-l", "--jn-receive=out.bin", "9000"}).receiveFile());
    assertEquals(64, parser.parse(new String[] {"--recv-limit", "64", "h", "80"}).receiveLimit());
  }

  @Test
  void parse_invalidV21Values_throw() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-scan-threads", "0", "h", "80"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-scan-threads", "2000", "h", "80"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-W", "0", "h", "80"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"-W", "abc", "h", "80"}));
  }

  @Test
  void parse_jnHttp_setServerDefaultsAndRoot() {
    CliOptions options = parser.parse(new String[] {"--jn-http", "--jn-root", "public", "8080"});

    assertEquals(Mode.SERVER, options.mode());
    assertEquals(Boolean.TRUE, options.keepOpen());
    assertTrue(options.jnHttp());
    assertEquals("public", options.httpRoot());
    assertNull(options.handlerKind());
    assertEquals(List.of("8080"), options.positionals());
  }

  @Test
  void parse_httpHandler_parsesHttpAndWebAliases() {
    assertEquals(
        ServerKind.HTTP,
        parser.parse(new String[] {"-l", "--jn-handler", "http", "9000"}).handlerKind());
    assertEquals(
        ServerKind.HTTP,
        parser.parse(new String[] {"-l", "--jn-handler", "web", "9000"}).handlerKind());
  }

  @Test
  void parse_jnHttpWithConflictingHandler_throws() {
    CliException ex =
        assertThrows(
            CliException.class,
            () -> parser.parse(new String[] {"--jn-http", "--jn-handler", "echo", "9000"}));

    assertTrue(ex.getMessage().contains("--jn-http"), ex.getMessage());
  }

  @Test
  void parse_jnHttpWithScan_areMutuallyExclusive() {
    CliException ex =
        assertThrows(
            CliException.class, () -> parser.parse(new String[] {"--jn-http", "-z", "9000"}));

    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());
  }

  @Test
  void parse_jnRootWithoutValue_throws() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-http", "--jn-root"}));
  }

  @Test
  void parse_nmapOptions_setsScanModeAndFields() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-nmap",
              "--jn-ports",
              "22,80",
              "--jn-scan-profile",
              "T4",
              "--jn-exclude",
              "10.0.0.1,10.0.0.2",
              "--jn-report",
              "out.json",
              "--jn-target-file",
              "targets.txt",
              "192.168.1.0/24"
            });

    assertEquals(Mode.SCAN, options.mode());
    assertTrue(options.nmap());
    assertFalse(options.service());
    assertEquals("22,80", options.portsSpec());
    assertEquals(ScanProfile.T4, options.scanProfile());
    assertEquals(List.of("10.0.0.1", "10.0.0.2"), options.exclude());
    assertEquals("out.json", options.reportFile());
    assertEquals("targets.txt", options.targetFile());
    assertEquals(List.of("192.168.1.0/24"), options.positionals());
  }

  @Test
  void parse_jnService_impliesNmapMode() {
    CliOptions options = parser.parse(new String[] {"--jn-service", "example.com"});

    assertEquals(Mode.SCAN, options.mode());
    assertTrue(options.nmap());
    assertTrue(options.service());
  }

  @Test
  void parse_reportFormat_parsesAliases() {
    assertEquals(
        ReportFormat.CSV,
        parser
            .parse(new String[] {"-z", "--jn-report", "r.csv", "--jn-report-format", "csv", "h"})
            .reportFormat());
    assertEquals(
        ReportFormat.JSON,
        parser
            .parse(new String[] {"-z", "--jn-report", "r.txt", "--jn-report-format", "JSON", "h"})
            .reportFormat());
    assertEquals(
        ReportFormat.TEXT,
        parser
            .parse(new String[] {"-z", "--jn-report", "r.txt", "--jn-report-format", "txt", "h"})
            .reportFormat());
  }

  @Test
  void parse_listenAndNmap_areMutuallyExclusive() {
    CliException ex =
        assertThrows(
            CliException.class, () -> parser.parse(new String[] {"-l", "--jn-nmap", "9000"}));
    assertTrue(ex.getMessage().contains("mutually exclusive"), ex.getMessage());

    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-nmap", "-l", "9000"}));
  }

  @Test
  void parse_nmapInvalidValues_throw() {
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-top-ports", "0", "h"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-top-ports", "9999", "h"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-top-ports", "abc", "h"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-scan-profile", "T9", "h"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-report-format", "xml", "h"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-nmap", "--jn-ports", " ", "h"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-nmap", "--jn-ports"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-nmap", "--jn-exclude", "10.0.0.1,", "h"}));
  }

  @Test
  void parse_forwardOptions_setForwardModeAndRepeatableSpecs() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-forward", "8080=10.0.0.5:80", "--jn-forward", "127.0.0.1:8443=example.com:443"
            });

    assertEquals(Mode.FORWARD, options.mode());
    assertEquals(2, options.forwards().size());
    ForwardSpec first = options.forwards().get(0);
    assertEquals(null, first.bindHost());
    assertEquals(8080, first.bindPort());
    assertEquals("10.0.0.5", first.targetHost());
    assertEquals(80, first.targetPort());
    assertEquals("127.0.0.1", options.forwards().get(1).bindHost());
    assertEquals(443, options.forwards().get(1).targetPort());
  }

  @Test
  void parse_forwardInvalidSpec_throws() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-forward", "8080"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-forward", "8080=host:0"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-forward"}));
  }

  @Test
  void parse_proxyServerOptions_setProxyModeAndFields() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-proxy-server", "1080", "--proxy-auth", "user:pass", "--proxy-type", "socks5"
            });

    assertEquals(Mode.PROXY, options.mode());
    assertEquals(1080, options.proxyServerPort());
    assertEquals("user", options.proxyUsername());
    assertEquals("pass", options.proxyPassword());
    assertEquals(ProxyType.SOCKS5, options.proxyType());
  }

  @Test
  void parse_proxyClientOptions_setFields() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--proxy", "corp:8080", "--proxy-type", "http", "--proxy-auth", "u:p", "target", "443"
            });

    assertNull(options.mode());
    assertEquals("corp", options.proxyHost());
    assertEquals(8080, options.proxyPort());
    assertEquals(ProxyType.HTTP, options.proxyType());
    assertEquals("u", options.proxyUsername());
    assertEquals("p", options.proxyPassword());
    assertEquals(List.of("target", "443"), options.positionals());
  }

  @Test
  void parse_proxyOptions_invalidValues_throw() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--proxy", "nohost"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--proxy-type", "socks4", "h", "80"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--proxy-type", "nope", "h", "80"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--proxy-auth", "nocolon", "h", "80"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-proxy-server", "0"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-proxy-server", "70000"}));
  }

  @Test
  void parse_newModes_areMutuallyExclusive() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"-l", "--jn-forward", "8080=h:80"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-forward", "8080=h:80", "-z", "h"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-forward", "8080=h:80", "--jn-http"}));
    assertThrows(
        CliException.class,
        () ->
            parser.parse(new String[] {"--jn-forward", "8080=h:80", "--jn-proxy-server", "1080"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-proxy-server", "1080", "-l", "9000"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-proxy-server", "1080", "--jn-http"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-proxy-server", "1080", "--jn-nmap", "h"}));
  }

  @Test
  void parse_reverseDnsFlag_withNmap() {
    CliOptions options = parser.parse(new String[] {"--jn-nmap", "--jn-reverse-dns", "h"});

    assertTrue(options.reverseDns());
    assertTrue(options.nmap());
    assertEquals(Mode.SCAN, options.mode());
  }

  @Test
  void parse_pingOptions_areMapped() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-ping",
              "--jn-ping-count",
              "3",
              "--jn-ping-interval",
              "250ms",
              "--jn-ping-top",
              "10",
              "--jn-ping-template",
              "nordvpn%d.nordvpn.com",
              "--jn-ping-range",
              "2000-4000",
              "--jn-ping-loop",
              "--jn-ping-stop-on-up",
              "--jn-ping-fail-stop",
              "2",
              "host.example"
            });

    assertEquals(Mode.PING, options.mode());
    assertEquals(3, options.pingCount());
    assertEquals(Duration.ofMillis(250), options.pingInterval());
    assertEquals(10, options.pingTop());
    assertEquals("nordvpn%d.nordvpn.com", options.pingTemplate());
    assertEquals("2000-4000", options.pingRange());
    assertTrue(options.pingLoop());
    assertTrue(options.pingStopOnUp());
    assertEquals(2, options.pingFailStop());
    assertEquals(List.of("host.example"), options.positionals());
  }

  @Test
  void parse_pingCountOutOfRange_throws() {
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-ping", "--jn-ping-count", "0", "host.example"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-ping", "--jn-ping-count", "101", "host.example"}));
  }

  @Test
  void parse_pingAndOtherModes_areMutuallyExclusive() {
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-ping", "-l", "9000"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-ping", "-z", "host.example"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-ping", "--jn-nmap", "host.example"}));
    assertThrows(
        CliException.class,
        () -> parser.parse(new String[] {"--jn-ping", "--jn-curl", "http://host/"}));
  }

  @Test
  void parse_pingIcmpOptions_areMapped() {
    CliOptions options =
        parser.parse(
            new String[] {
              "--jn-ping", "--jn-ping-icmp", "--jn-ping-icmp-bin", "/usr/bin/ping", "h.example"
            });

    assertEquals(Mode.PING, options.mode());
    assertTrue(options.pingIcmp());
    assertEquals("/usr/bin/ping", options.pingIcmpBin());
  }

  @Test
  void parse_filterOptions_areMapped() {
    CliOptions options =
        parser.parse(new String[] {"--jn-hash", "SHA-256", "--jn-hash-check", "abcd", "a.bin"});

    assertEquals(Mode.FILTER, options.mode());
    assertEquals(HashAlgorithm.SHA256, options.hashAlgorithm());
    assertEquals("abcd", options.hashCheck());
    assertEquals(List.of("a.bin"), options.positionals());

    CliOptions encode = parser.parse(new String[] {"--jn-encode", "base64", "in.bin"});
    assertEquals(Mode.FILTER, encode.mode());
    assertEquals(CodecFormat.BASE64, encode.encodeFormat());

    CliOptions decode = parser.parse(new String[] {"--jn-decode", "hex"});
    assertEquals(Mode.FILTER, decode.mode());
    assertEquals(CodecFormat.HEX, decode.decodeFormat());
  }

  @Test
  void parse_invalidHashOrFormat_throws() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-hash", "blake2", "a.bin"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-encode", "rot13", "a.bin"}));
  }

  @Test
  void parse_filterWithNetworkMode_isMutuallyExclusive() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-hash", "md5", "-l", "9000"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-encode", "hex", "-z", "h"}));
  }

  @Test
  void parse_hexdump_setsFilterModeAndKeepsPositionals() {
    CliOptions options = parser.parse(new String[] {"--jn-hexdump", "a.bin"});

    assertEquals(Mode.FILTER, options.mode());
    assertTrue(options.hexdump());
    assertNull(options.hashAlgorithm());
    assertNull(options.encodeFormat());
    assertEquals(List.of("a.bin"), options.positionals());

    CliOptions stdin = parser.parse(new String[] {"--jn-hexdump"});
    assertEquals(Mode.FILTER, stdin.mode());
    assertTrue(stdin.hexdump());
    assertTrue(stdin.positionals().isEmpty());
  }

  @Test
  void parse_hashCheckAlone_selectsFilterMode() {
    CliOptions options = parser.parse(new String[] {"--jn-hash-check", "abcd", "a.bin"});

    assertEquals(Mode.FILTER, options.mode());
    assertEquals("abcd", options.hashCheck());
  }

  @Test
  void parse_dnsWithoutType_selectsDnsModeAndKeepsTheNameAsPositional() {
    CliOptions options = parser.parse(new String[] {"--jn-dns", "example.com"});

    assertEquals(Mode.DNS, options.mode());
    assertTrue(options.dnsTypes().isEmpty());
    assertEquals(List.of("example.com"), options.positionals());
  }

  @Test
  void parse_dnsWithType_consumesTheTypeToken() {
    CliOptions single = parser.parse(new String[] {"--jn-dns", "MX", "example.com"});
    assertEquals(Mode.DNS, single.mode());
    assertEquals(List.of(DnsRecordType.MX), single.dnsTypes());
    assertEquals(List.of("example.com"), single.positionals());

    CliOptions list = parser.parse(new String[] {"--jn-dns", "A,AAAA", "example.com"});
    assertEquals(List.of(DnsRecordType.A, DnsRecordType.AAAA), list.dnsTypes());
    assertEquals(List.of("example.com"), list.positionals());
  }

  @Test
  void parse_dnsTypeStopsAtTheNextOption() {
    CliOptions typed =
        parser.parse(new String[] {"--jn-dns", "MX", "--jn-dns-server", "1.1.1.1", "example.com"});
    assertEquals(List.of(DnsRecordType.MX), typed.dnsTypes());
    assertEquals("1.1.1.1", typed.dnsServer());
    assertEquals(List.of("example.com"), typed.positionals());

    CliOptions auto =
        parser.parse(new String[] {"--jn-dns", "--jn-dns-server", "1.1.1.1", "example.com"});
    assertTrue(auto.dnsTypes().isEmpty());
    assertEquals(List.of("example.com"), auto.positionals());
  }

  @Test
  void parse_dnsIpLiteral_isANameNotAType() {
    CliOptions options = parser.parse(new String[] {"--jn-dns", "10.0.0.5"});

    assertTrue(options.dnsTypes().isEmpty());
    assertEquals(List.of("10.0.0.5"), options.positionals());
  }

  @Test
  void parse_dnsInlineValue_mustBeAType() {
    CliOptions options = parser.parse(new String[] {"--jn-dns=AAAA", "example.com"});

    assertEquals(List.of(DnsRecordType.AAAA), options.dnsTypes());
    assertEquals(List.of("example.com"), options.positionals());
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-dns=example.com"}));
    assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-dns="}));
  }

  @Test
  void parse_dnsUnknownTypeToken_throws() {
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-dns", "BOGUS", "example.com"}));
    assertThrows(
        CliException.class, () -> parser.parse(new String[] {"--jn-dns", "TYPE99", "example.com"}));
  }

  @Test
  void parse_dnsServersFlag_selectsDnsMode() {
    CliOptions options = parser.parse(new String[] {"--jn-dns-servers"});

    assertEquals(Mode.DNS, options.mode());
    assertTrue(options.dnsServers());
  }
}
