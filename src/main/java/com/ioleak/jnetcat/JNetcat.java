package com.ioleak.jnetcat;

import com.ioleak.jnetcat.cli.CliException;
import com.ioleak.jnetcat.cli.CliOptions;
import com.ioleak.jnetcat.cli.CliParser;
import com.ioleak.jnetcat.cli.Help;
import com.ioleak.jnetcat.config.HttpClientOptions;
import com.ioleak.jnetcat.config.PingOptions;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanOptions;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.dns.DnsTool;
import com.ioleak.jnetcat.core.filter.FilterTool;
import com.ioleak.jnetcat.core.forward.TcpForwarder;
import com.ioleak.jnetcat.core.forward.UdpForwarder;
import com.ioleak.jnetcat.core.http.HttpFetchTool;
import com.ioleak.jnetcat.core.http.HttpFileServer;
import com.ioleak.jnetcat.core.ping.IcmpPinger;
import com.ioleak.jnetcat.core.ping.PingResult;
import com.ioleak.jnetcat.core.ping.Pinger;
import com.ioleak.jnetcat.core.ping.TcpPinger;
import com.ioleak.jnetcat.core.ping.report.PingCsvReport;
import com.ioleak.jnetcat.core.ping.report.PingJsonReport;
import com.ioleak.jnetcat.core.ping.report.PingTextReport;
import com.ioleak.jnetcat.core.process.PtyCommand;
import com.ioleak.jnetcat.core.proxy.ProxyServer;
import com.ioleak.jnetcat.core.scan.PortScanner;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.report.ScanCsvReport;
import com.ioleak.jnetcat.core.scan.report.ScanJsonReport;
import com.ioleak.jnetcat.core.scan.report.ScanTextReport;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.core.udp.UdpClient;
import com.ioleak.jnetcat.core.udp.UdpServer;
import com.ioleak.jnetcat.core.unix.UnixClient;
import com.ioleak.jnetcat.core.unix.UnixServer;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.format.OutputSinks;
import com.ioleak.jnetcat.format.ReportFormat;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class JNetcat {

  private static final Log LOG = Log.of(JNetcat.class);
  private static final String DEV_VERSION = "2.4.1-dev";

  private JNetcat() {}

  public static void main(String[] args) {
    System.exit(run(args, System.out, System.err, System.in));
  }

  /**
   * Runs one JNetcat session without touching {@code System.out}/{@code System.err}/{@code
   * System.in} and without calling {@code System.exit}, so it can be tested.
   *
   * @return the process exit code: 0 success, 1 error (network, usage or configuration)
   */
  public static int run(String[] args, PrintStream out, PrintStream err, InputStream stdin) {
    CliOptions cli;
    try {
      cli = new CliParser().parse(args);
    } catch (CliException ex) {
      err.println("error: " + ex.getMessage());
      err.println();
      err.println(Help.usage(version()));
      return 1;
    }

    if (cli.help()) {
      out.println(Help.usage(version()));
      return 0;
    }

    if (cli.version()) {
      out.println("jnetcat " + version());
      return 0;
    }

    RunConfig config;
    try {
      RunConfig.Builder builder = RunConfig.builder();
      if (cli.profile() != null) {
        ProfileLoader.apply(Path.of(cli.profile()), builder);
      }
      cli.applyTo(builder);
      config = builder.build();
      validateForRun(config);
    } catch (CliException | ProfileLoader.ProfileException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      return 1;
    }

    applyVerbosity(config.output().verbosity());

    if (config.isScan()) {
      return runScan(config, out, err);
    }

    if (config.isPing()) {
      return runPing(config, out, err);
    }

    if (config.isHttpClient()) {
      return runHttp(config, out, err, stdin);
    }

    if (config.isFilter()) {
      return runFilter(config, out, err, stdin);
    }

    if (config.isDns()) {
      return runDns(config, out, err);
    }

    OutputSink sink;
    try {
      sink = OutputSinks.create(config.output(), out);
    } catch (IOException ex) {
      err.println("error: cannot open output file (" + ex.getMessage() + ")");
      return 1;
    }

    NetworkTool tool;
    try {
      tool =
          switch (config.mode()) {
            case SERVER -> {
              if (config.endpoint().unix()) {
                yield UnixServer.bind(config, sink, stdin);
              }
              if (config.handler().kind() == ServerKind.HTTP) {
                yield HttpFileServer.bind(config);
              }
              yield config.protocol() == Protocol.TCP
                  ? TcpServer.bind(config, sink, stdin)
                  : UdpServer.bind(config, sink, stdin);
            }
            case CLIENT -> {
              if (config.endpoint().unix()) {
                yield UnixClient.open(config, sink, stdin);
              }
              yield config.protocol() == Protocol.TCP
                  ? new TcpClient(config, sink, stdin)
                  : UdpClient.open(config, sink, stdin);
            }
            case FORWARD ->
                config.protocol() == Protocol.TCP
                    ? TcpForwarder.bind(config)
                    : UdpForwarder.bind(config);
            case PROXY -> ProxyServer.bind(config);
            case SCAN ->
                throw new IllegalStateException("Scan mode is handled before creating a tool");
            case HTTP_CLIENT ->
                throw new IllegalStateException(
                    "HTTP request mode is handled before creating a tool");
            case PING ->
                throw new IllegalStateException("Ping mode is handled before creating a tool");
            case FILTER ->
                throw new IllegalStateException("Filter mode is handled before creating a tool");
            case DNS ->
                throw new IllegalStateException("DNS mode is handled before creating a tool");
          };
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      LOG.debug("Cannot start network tool", ex);
      closeSink(sink);
      return 1;
    }

    Thread shutdownHook = new Thread(tool::close, "jnetcat-shutdown");
    Runtime.getRuntime().addShutdownHook(shutdownHook);

    try {
      tool.start();
      return 0;
    } catch (IOException ex) {
      err.println("error: " + ex.getMessage());
      return 1;
    } catch (UncheckedIOException ex) {
      String cause = ex.getCause() == null ? "" : " (" + ex.getCause().getMessage() + ")";
      err.println("error: " + ex.getMessage() + cause);
      return 1;
    } finally {
      tool.close();
      closeSink(sink);
      try {
        Runtime.getRuntime().removeShutdownHook(shutdownHook);
      } catch (IllegalStateException ignored) {
        // The JVM is already shutting down (Ctrl+C)
      }
    }
  }

  private static int runScan(RunConfig config, PrintStream out, PrintStream err) {
    PortScanner scanner = new PortScanner(config);
    try {
      scanner.start();
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      return 1;
    } finally {
      scanner.close();
    }

    for (String error : scanner.errors()) {
      err.println("error: " + error);
    }

    ScanOptions scan = config.scan();
    List<ScanResult> results = scanner.results();
    int verbosity = config.output().verbosity();
    boolean verbose = verbosity > 0;

    if (scan.nmap()) {
      out.print(ScanTextReport.render(results, config.protocol(), verbosity));
    } else {
      for (ScanResult result : results) {
        switch (result.status()) {
          case SUCCEEDED -> out.println(result.host() + " " + result.port() + " succeeded");
          case FAILED -> {
            if (verbose) {
              out.println(result.host() + " " + result.port() + " failed");
            }
          }
          case TIMED_OUT -> {
            if (verbose) {
              out.println(result.host() + " " + result.port() + " timed out");
            }
          }
        }
      }
    }

    if (scan.reportFile() != null) {
      ReportFormat format = scan.effectiveReportFormat();
      String content =
          switch (format) {
            case TEXT -> ScanTextReport.render(results, config.protocol(), verbosity);
            case JSON -> ScanJsonReport.render(results, config.protocol(), version());
            case CSV -> ScanCsvReport.render(results, config.protocol());
          };
      try {
        Files.writeString(scan.reportFile(), content, StandardCharsets.UTF_8);
      } catch (IOException ex) {
        err.println(
            "error: cannot write report to " + scan.reportFile() + " (" + ex.getMessage() + ")");
        return 1;
      }
    }

    return scanner.anySucceeded() ? 0 : 1;
  }

  private static void applyVerbosity(int verbosity) {
    Log.setVerbosity(verbosity);
  }

  private static int runFilter(
      RunConfig config, PrintStream out, PrintStream err, InputStream stdin) {
    FilterTool tool = new FilterTool(config, stdin);
    try {
      return tool.execute(out, err);
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      LOG.debug("Filter tool failed", ex);
      return 1;
    }
  }

  private static int runDns(RunConfig config, PrintStream out, PrintStream err) {
    DnsTool tool = new DnsTool(config);
    try {
      return tool.execute(out, err);
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      LOG.debug("DNS tool failed", ex);
      return 1;
    }
  }

  private static int runPing(RunConfig config, PrintStream out, PrintStream err) {
    Pinger pinger = config.ping().icmp() ? new IcmpPinger(config) : new TcpPinger(config);
    try {
      pinger.start();
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      return 1;
    } finally {
      pinger.close();
    }

    for (String error : pinger.errors()) {
      err.println("error: " + error);
    }

    PingOptions ping = config.ping();
    List<PingResult> results = pinger.results();
    if (!ping.loop()) {
      out.print(PingTextReport.render(results, ping.top()));
    }

    if (config.scan().reportFile() != null) {
      ReportFormat format = config.scan().effectiveReportFormat();
      String content =
          switch (format) {
            case TEXT -> PingTextReport.render(results, null);
            case JSON ->
                PingJsonReport.render(
                    results,
                    ping.icmp() ? 0 : config.port(),
                    ping.count(),
                    ping.icmp() ? "icmp" : "tcp",
                    version());
            case CSV -> PingCsvReport.render(results);
          };
      try {
        Files.writeString(config.scan().reportFile(), content, StandardCharsets.UTF_8);
      } catch (IOException ex) {
        err.println(
            "error: cannot write report to "
                + config.scan().reportFile()
                + " ("
                + ex.getMessage()
                + ")");
        return 1;
      }
    }

    return pinger.anySucceeded() ? 0 : 1;
  }

  private static int runHttp(
      RunConfig config, PrintStream out, PrintStream err, InputStream stdin) {
    HttpFetchTool tool = new HttpFetchTool(config, stdin);
    try {
      return tool.execute(out, err);
    } catch (IOException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      LOG.debug("HTTP request failed", ex);
      return 1;
    }
  }

  private static void closeSink(OutputSink sink) {
    try {
      sink.close();
    } catch (RuntimeException ex) {
      LOG.debug("Cannot close output: {}", ex.getMessage());
    }
  }

  private static void validateForRun(RunConfig config) {
    if (config.transfer().isSend() && !Files.isRegularFile(config.transfer().sendFile())) {
      throw new IllegalArgumentException("Send file not found: " + config.transfer().sendFile());
    }
    if (config.isFilter()) {
      for (String input : config.filter().inputs()) {
        if (!"-".equals(input) && !Files.isRegularFile(Path.of(input))) {
          throw new IllegalArgumentException("File not found: " + input);
        }
      }
    }
    if (config.isHttpClient()
        && config.http().body().kind() == HttpClientOptions.BodyKind.FILE
        && !Files.isRegularFile(config.http().body().file())) {
      throw new IllegalArgumentException("Data file not found: " + config.http().body().file());
    }
    if (config.isHttpClient()) {
      for (HttpClientOptions.FormPart part : config.http().formParts()) {
        if (part.isFile() && !Files.isRegularFile(part.file())) {
          throw new IllegalArgumentException("Form file not found: " + part.file());
        }
      }
    }
    if (config.handler().pty() && !PtyCommand.supported()) {
      throw new IllegalArgumentException(
          "--jn-pty is only supported on Unix (it uses the OS 'script' utility; Windows has no pty"
              + " helper)");
    }
    if (config.isServer() && config.handler().kind() == ServerKind.QUOTE) {
      Path quotesFile = config.effectiveQuotesFile();
      if (!Files.isRegularFile(quotesFile)) {
        throw new IllegalArgumentException(
            "Quotes file not found: " + quotesFile + " (use --jn-quotes <file>)");
      }
    }
    if (config.isServer() && config.handler().kind() == ServerKind.HTTP) {
      Path root = config.effectiveHttpRoot();
      if (!Files.exists(root)) {
        throw new IllegalArgumentException("Web root not found: " + root);
      }
      if (!Files.isDirectory(root)) {
        throw new IllegalArgumentException("Web root is not a directory: " + root);
      }
    }
  }

  public static String version() {
    String version = JNetcat.class.getPackage().getImplementationVersion();
    if (version == null && !BuildInfo.NATIVE_VERSION.isEmpty()) {
      version = BuildInfo.NATIVE_VERSION;
    }
    return version == null ? DEV_VERSION : version;
  }
}
