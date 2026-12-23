package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Guards against forgetting a CLI flag when a new option is added to the CLI. */
class OptionCatalogCoverageTest {

  private static final String SUPPORTED_FLAGS =
      "-4 -6 -U -u --udp -k --keep-open -m --max-conns -p --source-port -s --source"
          + " -w --wait -i --idle-timeout -d --delay -I --receive-buffer -O --send-buffer -b -q"
          + " -W --recv-limit --no-shutdown --recv-only --send-only -n --nodns -C --crlf"
          + " -e --exec -c --sh-exec --jn-pty -o --output -x --hex-dump --append-output"
          + " --allow --allowfile --deny --denyfile --ssl --ssl-cert --ssl-key --ssl-trustfile"
          + " --ssl-verify --ssl-noverify --ssl-ciphers --ssl-servername --ssl-alpn"
          + " --jn-tls-info --jn-starttls --proxy --proxy-type --proxy-auth --jn-format"
          + " --jn-handler --jn-http --jn-root --jn-curl --jn-quotes --jn-bind --jn-send"
          + " --jn-receive --jn-send-dir --jn-receive-dir --jn-gzip --jn-timestamp"
          + " --jn-top-ports --jn-scan-profile --jn-target-file --jn-exclude --jn-report"
          + " --jn-report-format --jn-reverse-dns --jn-ping --jn-ping-count --jn-ping-interval"
          + " --jn-ping-top --jn-ping-icmp --jn-ping-icmp-bin --jn-ping-template"
          + " --jn-ping-range --jn-ping-loop --jn-ping-stop-on-up --jn-ping-fail-stop"
          + " --jn-hash --jn-hash-check --jn-encode --jn-decode --jn-hexdump --jn-forward"
          + " --jn-proxy-server --jn-dns --jn-dns-server --jn-dns-servers -v --jn-profile"
          + " --jn-stdin --jn-nodelay --jn-keepalive --jn-keepalive-idle --jn-keepalive-interval"
          + " --jn-keepalive-count --jn-reuseaddr --jn-retry --jn-retry-interval"
          + " -X --request --data --header --user --cookie --cookie-jar -F --form --include"
          + " --head --silent -L --location --max-redirs --timeout -l -z";

  @Test
  void catalogCoversEverySupportedCliFlag() {
    Set<String> catalog = normalise(OptionCatalog.flags());
    Set<String> missing =
        new HashSet<>(normalise(new HashSet<>(Arrays.asList(SUPPORTED_FLAGS.split(" ")))));
    missing.removeAll(catalog);
    assertTrue(missing.isEmpty(), "flags missing from the UI catalog: " + missing);
  }

  /** Adds the canonical short alias of each catalog long flag so both spellings match. */
  private static Set<String> normalise(Set<String> flags) {
    Set<String> result = new HashSet<>(flags);
    for (String flag : flags) {
      switch (flag) {
        case "--udp" -> result.add("-u");
        case "--keep-open" -> result.add("-k");
        case "--max-conns" -> result.add("-m");
        case "--source-port" -> result.add("-p");
        case "--source" -> result.add("-s");
        case "--wait" -> result.add("-w");
        case "--idle-timeout" -> result.add("-i");
        case "--delay" -> result.add("-d");
        case "--receive-buffer" -> result.add("-I");
        case "--send-buffer" -> result.add("-O");
        case "--recv-limit" -> result.add("-W");
        case "--nodns" -> result.add("-n");
        case "--crlf" -> result.add("-C");
        case "--exec" -> result.add("-e");
        case "--sh-exec" -> result.add("-c");
        case "--output" -> result.add("-o");
        case "--hex-dump" -> result.add("-x");
        case "--request" -> result.add("-X");
        case "--header" -> result.add("-H");
        case "--form" -> result.add("-F");
        case "--location" -> result.add("-L");
        case "verbose" -> result.add("-v");
        case "--jn-profile" -> result.add("-f");
        default -> {
          // No short alias
        }
      }
    }
    return result;
  }
}
