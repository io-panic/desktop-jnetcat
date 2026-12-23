package com.ioleak.jnetcat.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.SocketTuning;
import com.ioleak.jnetcat.config.StdinMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SocketAndRetryCliTest {

  @TempDir Path tempDir;

  private final CliParser parser = new CliParser();

  private RunConfig config(String... args) {
    CliOptions options = parser.parse(args);
    RunConfig.Builder builder = RunConfig.builder();
    options.applyTo(builder);
    return builder.build();
  }

  private CliException cliError(String... args) {
    CliOptions options = parser.parse(args);
    return assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
  }

  private IllegalArgumentException configError(String... args) {
    return assertThrows(IllegalArgumentException.class, () -> config(args));
  }

  @Test
  void stdin_defaultsToAuto_andRawIsAccepted() {
    assertEquals(StdinMode.AUTO, config("example.com", "80").io().stdinMode());
    assertEquals(StdinMode.RAW, config("--jn-stdin", "raw", "example.com", "80").io().stdinMode());
    assertEquals(StdinMode.LINES, config("-l", "--jn-stdin", "lines", "9000").io().stdinMode());
  }

  @Test
  void stdin_invalidValue_isRejectedAtParse() {
    CliException ex =
        assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-stdin", "weird"}));

    assertTrue(ex.getMessage().contains("--jn-stdin"), ex.getMessage());
  }

  @Test
  void stdin_rawWithCrlf_isRejected() {
    IllegalArgumentException ex = configError("--jn-stdin", "raw", "-C", "example.com", "80");

    assertTrue(ex.getMessage().contains("-C/--crlf"), ex.getMessage());
  }

  @Test
  void stdin_inScanMode_isRejected() {
    IllegalArgumentException ex = configError("--jn-stdin", "raw", "-z", "example.com", "80");

    assertTrue(ex.getMessage().contains("client mode or listen mode"), ex.getMessage());
  }

  @Test
  void nodelay_isAppliedInClientAndListenMode() {
    assertTrue(config("--jn-nodelay", "example.com", "80").tuning().noDelay());
    assertTrue(config("-l", "--jn-nodelay", "9000").tuning().noDelay());
  }

  @Test
  void nodelay_overUdpOrUnix_isRejected() {
    assertTrue(
        configError("--jn-nodelay", "-u", "example.com", "53")
            .getMessage()
            .contains("only supported over TCP"));
    assertTrue(
        configError("--jn-nodelay", "-U", "/tmp/app.sock").getMessage().contains("unixsock"));
  }

  @Test
  void keepAlive_parsesIdleIntervalAndCount() {
    SocketTuning.KeepAlive keepAlive =
        config(
                "--jn-keepalive",
                "--jn-keepalive-idle",
                "30s",
                "--jn-keepalive-interval",
                "5s",
                "--jn-keepalive-count",
                "3",
                "example.com",
                "80")
            .tuning()
            .keepAlive();

    assertNotNull(keepAlive);
    assertEquals(30, keepAlive.idleSeconds());
    assertEquals(5, keepAlive.intervalSeconds());
    assertEquals(3, keepAlive.count());
  }

  @Test
  void keepAlive_subOptionsRequireTheFlag() {
    CliException ex = cliError("--jn-keepalive-idle", "30s", "example.com", "80");

    assertTrue(ex.getMessage().contains("--jn-keepalive"), ex.getMessage());
  }

  @Test
  void keepAlive_idleBelowOneSecond_isRejected() {
    IllegalArgumentException ex =
        configError("--jn-keepalive", "--jn-keepalive-idle", "500ms", "example.com", "80");

    assertTrue(ex.getMessage().contains("at least 1s"), ex.getMessage());
  }

  @Test
  void keepAlive_countOutOfRange_isRejectedAtParse() {
    CliException ex =
        assertThrows(
            CliException.class,
            () ->
                parser.parse(
                    new String[] {
                      "--jn-keepalive", "--jn-keepalive-count", "0", "example.com", "80"
                    }));

    assertTrue(ex.getMessage().contains("--jn-keepalive-count"), ex.getMessage());
  }

  @Test
  void reuseAddress_isAppliedInListenMode() {
    assertTrue(config("-l", "--jn-reuseaddr", "9000").tuning().reuseAddress());
    assertTrue(config("-l", "-u", "--jn-reuseaddr", "9000").tuning().reuseAddress());
    assertTrue(
        configError("--jn-reuseaddr", "example.com", "80").getMessage().contains("listen mode"));
  }

  @Test
  void retry_defaultsToOneAttemptWithOneSecondInterval() {
    RunConfig config = config("example.com", "80");

    assertFalse(config.retry().enabled());
    assertEquals(1, config.retry().maxAttempts());
    assertEquals(Duration.ofSeconds(1), config.retry().interval());
  }

  @Test
  void retry_parsesCountForeverAndInterval() {
    RunConfig counted = config("--jn-retry", "3", "example.com", "80");
    assertTrue(counted.retry().enabled());
    assertEquals(3, counted.retry().maxAttempts());
    assertEquals(Duration.ofSeconds(1), counted.retry().interval());

    RunConfig forever =
        config("--jn-retry", "forever", "--jn-retry-interval", "250ms", "example.com", "80");
    assertTrue(forever.retry().forever());
    assertTrue(forever.retry().enabled());
    assertEquals(Duration.ofMillis(250), forever.retry().interval());
  }

  @Test
  void retry_intervalWithoutRetry_isRejected() {
    CliException ex = cliError("--jn-retry-interval", "2s", "example.com", "80");

    assertTrue(ex.getMessage().contains("requires --jn-retry"), ex.getMessage());
  }

  @Test
  void retry_invalidCount_isRejectedAtParse() {
    assertTrue(
        assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-retry", "0"}))
            .getMessage()
            .contains("--jn-retry"));
    assertTrue(
        assertThrows(CliException.class, () -> parser.parse(new String[] {"--jn-retry", "abc"}))
            .getMessage()
            .contains("--jn-retry"));
  }

  @Test
  void retry_isRejectedInUnsupportedModesAndCombinations() {
    assertTrue(
        configError("--jn-retry", "3", "-z", "example.com", "80")
            .getMessage()
            .contains("client mode or listen mode"));
    assertTrue(
        configError("--jn-retry", "3", "-u", "example.com", "53")
            .getMessage()
            .contains("not -u/--udp"));
    assertTrue(
        configError("--jn-retry", "3", "--jn-send", "report.bin", "example.com", "80")
            .getMessage()
            .contains("--jn-send"));
  }

  @Test
  void retry_isAcceptedInListenMode() {
    RunConfig config = config("-l", "--jn-retry", "forever", "9000");

    assertTrue(config.retry().forever());
  }

  @Test
  void profile_socketAndRetryKeysAreApplied() throws IOException {
    Path file = tempDir.resolve("socket.properties");
    Files.writeString(
        file,
        "mode=client\nhost=example.com\nports=80\nstdin=raw\nnoDelay=true\nkeepAlive=true\n"
            + "keepAliveIdle=30s\nkeepAliveCount=3\nreuseAddress=false\nretry=5\n"
            + "retryInterval=200ms\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);
    RunConfig config = builder.build();

    assertEquals(StdinMode.RAW, config.io().stdinMode());
    assertTrue(config.tuning().noDelay());
    assertEquals(30, config.tuning().keepAlive().idleSeconds());
    assertEquals(3, config.tuning().keepAlive().count());
    assertEquals(5, config.retry().maxAttempts());
    assertEquals(Duration.ofMillis(200), config.retry().interval());
  }

  @Test
  void profile_retryForever_isApplied() throws IOException {
    Path file = tempDir.resolve("retry.properties");
    Files.writeString(file, "mode=client\nhost=example.com\nports=80\nretry=forever\n");

    RunConfig.Builder builder = RunConfig.builder();
    ProfileLoader.apply(file, builder);

    assertTrue(builder.build().retry().forever());
  }

  @Test
  void profile_invalidRetry_isReported() throws IOException {
    Path file = tempDir.resolve("bad-retry.properties");
    Files.writeString(file, "mode=client\nhost=example.com\nports=80\nretry=often\n");

    ProfileLoader.ProfileException ex =
        assertThrows(
            ProfileLoader.ProfileException.class,
            () -> ProfileLoader.apply(file, RunConfig.builder()));

    assertTrue(ex.getMessage().contains("retry"), ex.getMessage());
  }
}
