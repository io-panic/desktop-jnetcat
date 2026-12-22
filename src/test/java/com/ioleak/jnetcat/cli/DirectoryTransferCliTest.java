package com.ioleak.jnetcat.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class DirectoryTransferCliTest {

  private final CliParser parser = new CliParser();

  private RunConfig config(String... args) {
    CliOptions options = parser.parse(args);
    RunConfig.Builder builder = RunConfig.builder();
    options.applyTo(builder);
    return builder.build();
  }

  private IllegalArgumentException buildError(String... args) {
    CliOptions options = parser.parse(args);
    return assertThrows(
        IllegalArgumentException.class,
        () -> {
          RunConfig.Builder builder = RunConfig.builder();
          options.applyTo(builder);
          builder.build();
        });
  }

  private CliException applyError(String... args) {
    CliOptions options = parser.parse(args);
    return assertThrows(CliException.class, () -> options.applyTo(RunConfig.builder()));
  }

  @Test
  void sendDir_isRepeatableAndSelectsGzip() {
    RunConfig config =
        config("--jn-send-dir", "a", "--jn-send-dir", "b", "--jn-gzip", "example.com", "9000");

    assertEquals(List.of(Path.of("a"), Path.of("b")), config.transfer().sendDirs());
    assertEquals(Compression.GZIP, config.transfer().compression());
    assertTrue(config.transfer().isSendDir());
    assertTrue(config.transfer().gzip());
    assertEquals(Mode.CLIENT, config.mode());
  }

  @Test
  void receiveDir_defaultsToAutoDetectedTar() {
    RunConfig config = config("-l", "--jn-receive-dir", "incoming", "9000");

    assertEquals(Path.of("incoming"), config.transfer().receiveDir());
    assertEquals(Compression.NONE, config.transfer().compression());
    assertTrue(config.transfer().isReceiveDir());
    assertEquals(Mode.SERVER, config.mode());
  }

  @Test
  void sendAndReceiveModes_areMutuallyExclusive() {
    assertTrue(
        buildError("--jn-send", "in.bin", "--jn-send-dir", "a", "h", "9000")
            .getMessage()
            .contains("mutually exclusive"));
    assertTrue(
        buildError("-l", "--jn-receive", "out.bin", "--jn-receive-dir", "a", "9000")
            .getMessage()
            .contains("mutually exclusive"));
    assertTrue(
        buildError("--jn-send-dir", "a", "--jn-receive-dir", "b", "h", "9000")
            .getMessage()
            .contains("mutually exclusive"));
    assertTrue(
        buildError("--jn-send-dir", "a", "--jn-receive", "out.bin", "h", "9000")
            .getMessage()
            .contains("mutually exclusive"));
  }

  @Test
  void gzip_requiresATransferOption() {
    assertTrue(buildError("--jn-gzip", "h", "9000").getMessage().contains("--jn-gzip requires"));
    assertTrue(
        buildError("-z", "--jn-gzip", "127.0.0.1", "80")
            .getMessage()
            .contains("--jn-gzip requires"));
    assertTrue(
        applyError("--jn-curl", "--jn-gzip", "http://h/").getMessage().contains("--jn-gzip"));
    assertTrue(applyError("--jn-hexdump", "--jn-gzip").getMessage().contains("--jn-gzip"));
  }

  @Test
  void directoryTransferOptions_areOnlyValidInTheirModeAndOverTcp() {
    assertTrue(buildError("-l", "--jn-send-dir", "a", "9000").getMessage().contains("client mode"));
    assertTrue(buildError("-u", "--jn-send-dir", "a", "h", "9000").getMessage().contains("TCP"));
    assertTrue(
        buildError("--jn-receive-dir", "a", "h", "9000").getMessage().contains("listen mode"));
    assertTrue(
        buildError("-l", "-u", "--jn-receive-dir", "a", "9000").getMessage().contains("TCP"));
  }

  @Test
  void directoryTransferOptions_rejectRecvLimitAndExec() {
    assertTrue(
        buildError("-l", "--jn-receive-dir", "a", "-W", "10", "9000")
            .getMessage()
            .contains("recv-limit"));
    assertTrue(
        buildError("-l", "--jn-receive-dir", "a", "-e", "cmd", "9000")
            .getMessage()
            .contains("--jn-receive-dir"));
    assertTrue(
        buildError("--jn-send-dir", "a", "-c", "cmd", "h", "9000")
            .getMessage()
            .contains("--jn-send-dir"));
  }

  @Test
  void gzip_onReceiveFile_isAccepted() {
    RunConfig config = config("-l", "--jn-receive", "out.bin", "--jn-gzip", "9000");

    assertEquals(Compression.GZIP, config.transfer().compression());
    assertEquals(Path.of("out.bin"), config.transfer().receiveFile());
  }
}
