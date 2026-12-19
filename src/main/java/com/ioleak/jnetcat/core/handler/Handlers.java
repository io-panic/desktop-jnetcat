package com.ioleak.jnetcat.core.handler;

import com.ioleak.jnetcat.config.RunConfig;

public final class Handlers {

  private Handlers() {}

  public static SocketHandler socketHandler(RunConfig config) {
    return switch (config.handler().kind()) {
      case BASIC -> new BasicHandler();
      case ECHO -> new EchoHandler();
      case SHELL -> new ExecHandler();
      case QUOTE ->
          throw new IllegalArgumentException("The quote server is only available over UDP");
      case HTTP ->
          throw new IllegalArgumentException(
              "The http handler is served by the static HTTP server");
    };
  }

  public static DatagramHandler datagramHandler(RunConfig config) {
    return switch (config.handler().kind()) {
      case BASIC -> new BasicHandler();
      case ECHO -> new EchoHandler();
      case QUOTE -> new QuoteHandler(config.effectiveQuotesFile());
      case SHELL -> new ExecHandler();
      case HTTP ->
          throw new IllegalArgumentException("The http handler is only available over TCP");
    };
  }
}
