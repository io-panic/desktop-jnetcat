package com.ioleak.jnetcat;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.cli.CliException;
import com.ioleak.jnetcat.cli.CliOptions;
import com.ioleak.jnetcat.cli.CliParser;
import com.ioleak.jnetcat.cli.Help;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.core.udp.UdpClient;
import com.ioleak.jnetcat.core.udp.UdpServer;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.format.OutputSinks;

public final class JNetcat {

  private static final Logger LOG = LogManager.getLogger(JNetcat.class);
  private static final String DEV_VERSION = "2.0.0-dev";

  private JNetcat() {
  }

  public static void main(String[] args) {
    System.exit(run(args, System.out, System.err, System.in));
  }

  /**
   * Runs one JNetcat session without touching {@code System.out}/{@code System.err}/{@code System.in}
   * and without calling {@code System.exit}, so it can be tested.
   *
   * @return the process exit code: 0 success, 1 network error, 2 usage/config error
   */
  public static int run(String[] args, PrintStream out, PrintStream err, InputStream stdin) {
    CliOptions cli;
    try {
      cli = new CliParser().parse(args);
    } catch (CliException ex) {
      err.println("error: " + ex.getMessage());
      err.println();
      err.println(Help.usage(version()));
      return 2;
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
    } catch (ProfileLoader.ProfileException | IllegalArgumentException ex) {
      err.println("error: " + ex.getMessage());
      return 2;
    }

    OutputSink sink = OutputSinks.create(config.output(), out);
    NetworkTool tool;

    try {
      tool = switch (config.mode()) {
        case SERVER -> config.protocol() == Protocol.TCP
                ? TcpServer.bind(config, sink)
                : UdpServer.bind(config, sink);
        case CLIENT -> config.protocol() == Protocol.TCP
                ? new TcpClient(config, sink, stdin)
                : UdpClient.open(config, sink, stdin);
      };
    } catch (IOException ex) {
      err.println("error: " + ex.getMessage());
      LOG.debug("Cannot start network tool", ex);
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
    } finally {
      tool.close();
      try {
        Runtime.getRuntime().removeShutdownHook(shutdownHook);
      } catch (IllegalStateException ignored) {
        // The JVM is already shutting down (Ctrl+C)
      }
    }
  }

  private static void validateForRun(RunConfig config) {
    if (config.isServer() && config.serverKind() == ServerKind.QUOTE) {
      Path quotesFile = config.effectiveQuotesFile();
      if (!Files.isRegularFile(quotesFile)) {
        throw new IllegalArgumentException("Quotes file not found: " + quotesFile + " (use --quotes <file>)");
      }
    }
  }

  public static String version() {
    String version = JNetcat.class.getPackage().getImplementationVersion();
    return version == null ? DEV_VERSION : version;
  }
}
