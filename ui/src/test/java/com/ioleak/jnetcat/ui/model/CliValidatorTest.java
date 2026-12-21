package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CliValidatorTest {

  @Test
  void minimalCommandsForEveryWorkflowAreValid() {
    List<List<String>> commands =
        List.of(
            List.of("-l", "8080"),
            List.of("-l", "-U", "/tmp/jnetcat-test.sock"),
            List.of("--jn-http", "8000"),
            List.of("-z", "127.0.0.1", "80"),
            List.of("-z", "--jn-nmap", "--jn-ports", "80", "127.0.0.1"),
            List.of("--jn-ping", "--jn-ports", "443", "127.0.0.1"),
            List.of("--jn-dns", "example.com"),
            List.of("--jn-dns", "--jn-dns-servers"),
            List.of("--jn-curl", "--head", "http://127.0.0.1/"),
            List.of("--jn-forward", "127.0.0.1:8080=127.0.0.1:80"),
            List.of("--jn-proxy-server", "1080"),
            List.of("--jn-hash", "sha256"),
            List.of("--jn-encode", "base64"),
            List.of("--jn-decode", "base64"),
            List.of("--jn-hexdump"),
            List.of("--jn-ping", "--jn-ping-icmp", "127.0.0.1"));
    for (List<String> args : commands) {
      CliValidator.Result result = CliValidator.validate(args);
      assertTrue(result.valid(), args + " -> " + result.message());
    }
  }

  @Test
  void missingRequiredValuesAreReportedWithTheCliMessage() {
    CliValidator.Result result = CliValidator.validate(List.of("--jn-wait"));
    assertFalse(result.valid());

    CliValidator.Result listen = CliValidator.validate(List.of("-l"));
    assertFalse(listen.valid());
    assertTrue(listen.message().contains("port is required"), listen.message());

    CliValidator.Result client = CliValidator.validate(List.of("-w", "5s", "example.com"));
    assertFalse(client.valid());
    assertTrue(client.message().contains("port is required"), client.message());
  }

  @Test
  void contradictoryOptionsAreRejectedLikeOnTheCommandLine() {
    CliValidator.Result result =
        CliValidator.validate(List.of("-l", "--udp", "--jn-handler", "http", "8080"));
    assertFalse(result.valid());
    assertTrue(result.message().contains("http handler"), result.message());
  }

  @Test
  void emptyCommandIsInvalid() {
    assertFalse(CliValidator.validate(List.of()).valid());
  }
}
