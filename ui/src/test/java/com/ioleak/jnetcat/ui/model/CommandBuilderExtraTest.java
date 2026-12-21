package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommandBuilderExtraTest {

  @Test
  void httpRequestRepeatsHeadersAndLines() {
    FormValues values = new FormValues();
    values.set("http.url", "https://example.com/api");
    values.set("--request", "POST");
    values.set("--header", "Accept: application/json\nX-Test: 1");
    values.set("--data", "a=1\nb=2");
    values.setChecked("--location", true);

    List<String> args = CommandBuilder.build(Workflow.HTTP_REQUEST, values);
    assertTrue(args.containsAll(List.of("--jn-curl", "POST", "--request")));
    assertEquals(2, args.stream().filter("--header"::equals).count());
    assertEquals(2, args.stream().filter("--data"::equals).count());
    assertEquals("https://example.com/api", args.get(args.size() - 1));
  }

  @Test
  void forwardRepeatsTheSpec() {
    FormValues values = new FormValues();
    values.set("--jn-forward", "8080=10.0.0.5:80\n9090=10.0.0.6:443");
    values.setChecked("--udp", true);

    assertEquals(
        List.of("--udp", "--jn-forward", "8080=10.0.0.5:80", "--jn-forward", "9090=10.0.0.6:443"),
        CommandBuilder.build(Workflow.FORWARD, values));
  }

  @Test
  void proxyServerPortBecomesAnOption() {
    FormValues values = new FormValues();
    values.set("--jn-proxy-server", "1080");
    values.set("--jn-bind", "127.0.0.1");
    values.set("--proxy-auth", "user:secret");

    assertEquals(
        List.of(
            "--jn-bind", "127.0.0.1", "--proxy-auth", "user:secret", "--jn-proxy-server", "1080"),
        CommandBuilder.build(Workflow.PROXY, values));
  }

  @Test
  void hashUsesFilesAsPositionals() {
    FormValues values = new FormValues();
    values.set("--jn-hash", "sha256");
    values.set("hash.inputs", "C:\\data\\file one.bin\nfile2.bin");

    assertEquals(
        List.of("--jn-hash", "sha256", "C:\\data\\file one.bin", "file2.bin"),
        CommandBuilder.build(Workflow.HASH, values));
  }

  @Test
  void encodeUsesChoiceAndSingleInput() {
    FormValues values = new FormValues();
    values.set("--jn-encode", "base64");
    values.set("filter.input", "file.bin");

    assertEquals(
        List.of("--jn-encode", "base64", "file.bin"),
        CommandBuilder.build(Workflow.ENCODE, values));
  }

  @Test
  void hexdumpOnlyAddsInputWhenGiven() {
    FormValues values = new FormValues();
    assertEquals(List.of("--jn-hexdump"), CommandBuilder.build(Workflow.HEXDUMP, values));
  }

  @Test
  void flagChoicesEmitTheSelectedTokenAlone() {
    FormValues values = new FormValues();
    values.set("family", "-4");
    values.set("sslVerify", "--ssl-noverify");
    values.set("client.host", "127.0.0.1");
    values.set("client.port", "443");

    List<String> args = CommandBuilder.build(Workflow.CLIENT, values);
    assertEquals(List.of("-4", "--ssl-noverify", "127.0.0.1", "443"), args);
  }

  @Test
  void verbosityIsRepeated() {
    FormValues values = new FormValues();
    values.set(OptionCatalog.ID_VERBOSE, "2");
    values.set("client.host", "127.0.0.1");
    values.set("client.port", "80");

    assertEquals(
        List.of("-v", "-v", "127.0.0.1", "80"), CommandBuilder.build(Workflow.CLIENT, values));
  }

  @Test
  void invalidVerbosityIsForwardedToTheCliValidation() {
    FormValues values = new FormValues();
    values.set(OptionCatalog.ID_VERBOSE, "x");
    values.set("client.host", "127.0.0.1");
    values.set("client.port", "80");

    List<String> args = CommandBuilder.build(Workflow.CLIENT, values);
    assertTrue(args.contains("x"));
  }
}
