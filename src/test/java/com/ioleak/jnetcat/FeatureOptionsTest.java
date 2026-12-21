package com.ioleak.jnetcat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ioleak.jnetcat.config.DnsRecordType;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.StartTlsProtocol;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FeatureOptionsTest {

  @TempDir Path tempDir;

  private record Result(int code, String out, String err) {}

  private static Result run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, InputStream.nullInputStream());
      return new Result(
          code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
  }

  private static void assertConfigError(Result result, String expected) {
    assertEquals(1, result.code(), result.out() + result.err());
    assertTrue(result.err().contains(expected), result.err());
  }

  @Test
  void startTls_validations() {
    assertConfigError(run("-l", "--jn-starttls", "smtp", "9000"), "only valid in client mode");
    assertConfigError(
        run("--jn-starttls", "bogus", "127.0.0.1", "25"), "Invalid value for --jn-starttls");
    assertConfigError(
        run("-u", "--jn-starttls", "smtp", "127.0.0.1", "25"), "only supported over TCP");
    assertConfigError(
        run("--jn-curl", "--jn-starttls", "smtp", "http://127.0.0.1:1/"),
        "only valid in client mode");
  }

  @Test
  void unixSocket_validations() {
    assertConfigError(
        run("-U", "/tmp/jnc.sock", "--proxy", "127.0.0.1:8080"), "--proxy is not supported");
    assertConfigError(
        run("-l", "-U", "/tmp/jnc.sock", "--jn-http"), "http handler is not supported");
    assertConfigError(run("-u", "-U", "/tmp/jnc.sock"), "only supported over TCP");
    assertConfigError(run("-z", "-U", "/tmp/jnc.sock"), "only valid in client mode or listen mode");
    assertConfigError(run("-U", "/tmp/jnc.sock", "-e", "id"), "-e/-c is not supported");
    assertConfigError(
        run("-l", "-U", "/tmp/jnc.sock", "--allow", "10.0.0.0/8"),
        "--allow/--deny are not supported");
    assertConfigError(run("-4", "-U", "/tmp/jnc.sock"), "-4/-6 are not supported");
    assertConfigError(run("-i", "5", "-U", "/tmp/jnc.sock"), "-i/--idle-timeout is not supported");
    assertConfigError(
        run("-l", "-U", "/tmp/jnc.sock", "-p", "9000"), "-p/--source-port is not supported");
    assertConfigError(run("-U"), "Unix socket path is required in client mode");
    assertConfigError(run("-U", "/tmp/a.sock", "/tmp/b.sock"), "accepts a single socket path");
    assertConfigError(
        run("-l", "-U", "/tmp/jnc.sock", "--jn-bind", "127.0.0.1"),
        "--jn-bind is not supported with -U/--unixsock");
  }

  @Test
  void dnsMode_validations() {
    assertConfigError(run("--jn-dns", "A"), "DNS mode requires at least one name");
    assertConfigError(
        run("--jn-dns-server", "1.1.1.1", "example.com"),
        "Option --jn-dns-server requires --jn-dns (or --jn-reverse-dns");
    assertConfigError(
        run("--jn-dns", "A", "--jn-dns-server", "127.0.0.1:1", "-u", "example.com"),
        "not supported with --jn-dns");
    assertConfigError(
        run("--jn-dns", "A", "--jn-dns-server", "127.0.0.1:notaport", "example.com"),
        "Invalid port in --jn-dns-server");
    assertConfigError(run("--jn-dns", "BOGUS", "example.com"), "Invalid value for --jn-dns");
    assertConfigError(run("--jn-dns=A,BOGUS", "example.com"), "Invalid value for --jn-dns");
    assertConfigError(
        run("--jn-dns", "A", "--jn-dns-server", "127.0.0.1:1", "-k", "example.com"),
        "not supported with --jn-dns");
    assertConfigError(
        run("--jn-dns", "A", "-e", "id", "example.com"), "not supported with --jn-dns");
    assertConfigError(run("--jn-dns-servers", "example.com"), "--jn-dns-servers does not accept");
    assertConfigError(
        run("--jn-dns-servers", "--jn-dns", "A", "example.com"),
        "--jn-dns-servers does not accept");
    assertConfigError(
        run("--jn-dns-servers", "--jn-dns-server", "1.1.1.1"),
        "--jn-dns-servers does not use --jn-dns-server");
  }

  @Test
  void dnsMode_autoReportsTheServerBeforeQuerying() {
    // Unreachable server: the automatic type selection starts with A and reports the server used
    Result result = run("--jn-dns", "-w", "100ms", "--jn-dns-server", "127.0.0.1:1", "example.com");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("dns: querying 127.0.0.1:1 (--jn-dns-server)"), result.err());
    assertTrue(result.err().contains("DNS query A example.com failed"), result.err());
  }

  @Test
  void dnsMode_autoReverseLookupUsesPtr() {
    Result result = run("--jn-dns", "-w", "100ms", "--jn-dns-server", "127.0.0.1:1", "10.0.0.5");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("DNS query PTR 10.0.0.5 failed"), result.err());
  }

  @Test
  void dnsMode_serverOptionWithoutReverseDnsIsRejectedInScanMode() {
    assertConfigError(
        run("--jn-nmap", "--jn-dns-server", "1.1.1.1", "127.0.0.1"),
        "Option --jn-dns-server requires --jn-dns (or --jn-reverse-dns");
  }

  @Test
  void pingReverseDns_acceptsDnsServerOption() {
    Result result =
        run(
            "--jn-ping",
            "--jn-reverse-dns",
            "--jn-dns-server",
            "127.0.0.1:1",
            "--jn-ports",
            "1",
            "--jn-ping-count",
            "1",
            "-w",
            "100ms",
            "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.out().contains("Unreachable targets"), result.out());
    assertFalse(result.err().contains("--jn-dns-server requires"), result.err());
  }

  @Test
  void dnsMode_acceptsMinimalOptions() {
    // Syntax check only: the server address is unreachable, the configuration must still build.
    Result result =
        run("--jn-dns", "A", "-w", "100ms", "--jn-dns-server", "127.0.0.1:1", "example.com");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("DNS query A example.com failed"), result.err());
  }

  @Test
  void pty_requiresExecOption() {
    assertConfigError(run("-l", "--jn-pty", "9000"), "--jn-pty requires -e/--exec or -c/--sh-exec");
  }

  @Test
  void pty_onWindows_isRejectedBeforeRunning() {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    assumeTrue(windows, "Windows-only validation");

    Result result = run("-l", "-c", "dir", "--jn-pty", "9000");

    assertConfigError(result, "--jn-pty is only supported on Unix");
  }

  @Test
  void forwardUdp_rejectsExecAndOutputOptions() {
    assertConfigError(
        run("-u", "--jn-forward", "5353=127.0.0.1:53", "-e", "cmd.exe"),
        "-e/-c cannot be used in forward or proxy mode");
    assertConfigError(
        run("-u", "--jn-forward", "5353=127.0.0.1:53", "-o", "out.bin"),
        "-o/-x are not supported in forward or proxy mode");
    assertConfigError(
        run("-u", "--jn-forward", "5353=127.0.0.1:53", "--ssl"),
        "--ssl is only supported over TCP");
  }

  @Test
  void profile_loadsStartTlsUnixSocketPtyAndDnsKeys() throws IOException {
    Path startTlsProfile = tempDir.resolve("starttls.properties");
    Files.writeString(
        startTlsProfile,
        "mode=client\nhost=mail.example.com\nports=587\nstartTls=smtp\n",
        StandardCharsets.UTF_8);
    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(startTlsProfile, builder);
    RunConfig startTls = builder.build();
    assertEquals(StartTlsProtocol.SMTP, startTls.tls().startTls());
    assertTrue(startTls.tls().enabled());
    assertEquals(Mode.CLIENT, startTls.mode());

    Path unixProfile = tempDir.resolve("unix.properties");
    Files.writeString(
        unixProfile,
        "mode=server\nhandler=echo\nunixSocket=true\nhost=/tmp/jnc.sock\n",
        StandardCharsets.UTF_8);
    builder = RunConfig.builder();
    ProfileLoader.apply(unixProfile, builder);
    RunConfig unix = builder.build();
    assertTrue(unix.endpoint().unix());
    assertEquals(Mode.SERVER, unix.mode());
    assertEquals("/tmp/jnc.sock", unix.endpoint().host());

    Path ptyProfile = tempDir.resolve("pty.properties");
    Files.writeString(
        ptyProfile, "mode=server\nports=9000\nshExec=id\npty=true\n", StandardCharsets.UTF_8);
    builder = RunConfig.builder();
    ProfileLoader.apply(ptyProfile, builder);
    assertTrue(builder.build().handler().pty());

    Path dnsProfile = tempDir.resolve("dns.properties");
    Files.writeString(
        dnsProfile, "dns=A\ndnsServer=127.0.0.1:5353\nhost=example.com\n", StandardCharsets.UTF_8);
    builder = RunConfig.builder();
    ProfileLoader.apply(dnsProfile, builder);
    RunConfig dns = builder.build();
    assertEquals(Mode.DNS, dns.mode());
    assertEquals(List.of(DnsRecordType.A), dns.dns().types());
    assertEquals("127.0.0.1", dns.dns().serverHost());
    assertEquals(5353, dns.dns().serverPort());
    assertEquals(List.of("example.com"), dns.dns().names());

    Path dnsAutoProfile = tempDir.resolve("dns-auto.properties");
    Files.writeString(dnsAutoProfile, "dns=auto\nhost=example.com\n", StandardCharsets.UTF_8);
    builder = RunConfig.builder();
    ProfileLoader.apply(dnsAutoProfile, builder);
    RunConfig dnsAuto = builder.build();
    assertEquals(Mode.DNS, dnsAuto.mode());
    assertTrue(dnsAuto.dns().auto());
    assertEquals(List.of("example.com"), dnsAuto.dns().names());

    Path dnsListProfile = tempDir.resolve("dns-list.properties");
    Files.writeString(dnsListProfile, "dns=A,AAAA\nhost=example.com\n", StandardCharsets.UTF_8);
    builder = RunConfig.builder();
    ProfileLoader.apply(dnsListProfile, builder);
    RunConfig dnsList = builder.build();
    assertEquals(List.of(DnsRecordType.A, DnsRecordType.AAAA), dnsList.dns().types());
  }
}
