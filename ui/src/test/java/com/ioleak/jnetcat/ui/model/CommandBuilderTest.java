package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommandBuilderTest {

  @Test
  void clientCommandUsesOptionsThenPositionals() {
    FormValues values = new FormValues();
    values.set("client.host", "example.com");
    values.set("client.port", "8080");
    values.set("--wait", "5s");
    values.setChecked("--ssl", true);

    List<String> args = CommandBuilder.build(Workflow.CLIENT, values);
    assertEquals(List.of("--wait", "5s", "--ssl", "example.com", "8080"), args);
  }

  @Test
  void clientUnixSocketDropsThePort() {
    FormValues values = new FormValues();
    values.set("client.host", "/tmp/app.sock");
    values.set("client.port", "8080");
    values.setChecked(OptionCatalog.ID_UNIX, true);

    assertEquals(List.of("-U", "/tmp/app.sock"), CommandBuilder.build(Workflow.CLIENT, values));
  }

  @Test
  void listenUnixSocketUsesTheSocketPath() {
    FormValues values = new FormValues();
    values.set("listen.port", "8080");
    values.set("listen.path", "/tmp/jnetcat.sock");
    values.setChecked(OptionCatalog.ID_UNIX, true);

    assertEquals(
        List.of("-l", "-U", "/tmp/jnetcat.sock"), CommandBuilder.build(Workflow.LISTEN, values));
  }

  @Test
  void listenKeepOpenAndHandler() {
    FormValues values = new FormValues();
    values.set("listen.port", "8080");
    values.setChecked("--keep-open", true);
    values.set("--jn-handler", "echo");

    List<String> args = CommandBuilder.build(Workflow.LISTEN, values);
    assertEquals(List.of("-l", "--keep-open", "--jn-handler", "echo", "8080"), args);
  }

  @Test
  void httpServerOmitsTheDefaultPortWhenEmpty() {
    FormValues values = new FormValues();
    values.set("--jn-root", "C:\\www");

    assertEquals(
        List.of("--jn-http", "--jn-root", "C:\\www"),
        CommandBuilder.build(Workflow.HTTP_SERVER, values));
  }

  @Test
  void scanNmapUsesLineTargets() {
    FormValues values = new FormValues();
    values.setChecked(OptionCatalog.ID_NMAP, true);
    values.set("--jn-ports", "22,80");
    values.set("scan.targets", "192.168.1.0/24\n10.0.0.1-20\n");

    List<String> args = CommandBuilder.build(Workflow.SCAN, values);
    assertEquals(
        List.of("-z", "--jn-nmap", "--jn-ports", "22,80", "192.168.1.0/24", "10.0.0.1-20"), args);
  }

  @Test
  void scanPlainUsesHostThenPortWords() {
    FormValues values = new FormValues();
    values.set("scan.host", "127.0.0.1");
    values.set("scan.ports", "22 80,443 8000-8010");

    assertEquals(
        List.of("-z", "127.0.0.1", "22", "80,443", "8000-8010"),
        CommandBuilder.build(Workflow.SCAN, values));
  }

  @Test
  void dnsTypeComesBeforeNames() {
    FormValues values = new FormValues();
    values.set("dns.type", "MX");
    values.set("dns.names", "example.com\nexample.org");

    assertEquals(
        List.of("--jn-dns", "MX", "example.com", "example.org"),
        CommandBuilder.build(Workflow.DNS, values));
  }

  @Test
  void dnsServersOnlyOmitsNamesAndType() {
    FormValues values = new FormValues();
    values.setChecked(OptionCatalog.ID_DNS_SERVERS, true);
    values.set("dns.type", "A");
    values.set("dns.names", "example.com");

    assertEquals(
        List.of("--jn-dns", "--jn-dns-servers"), CommandBuilder.build(Workflow.DNS, values));
  }
}
