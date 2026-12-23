package com.ioleak.jnetcat.core.retry;

import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RetryConfig;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.core.unix.UnixClient;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.io.InputStream;

/**
 * Client wrapper for {@code --jn-retry}: each attempt builds a fresh client (new socket; proxy, TLS
 * and STARTTLS are negotiated again) and runs it. A failed attempt is retried after the fixed retry
 * interval until the attempts are exhausted. A session that ended normally is only retried when
 * stdin was not consumed ({@code -e/-c} or {@code --recv-only}), e.g. a persistent exec shell.
 */
public final class RetryingClient implements NetworkTool {

  private static final Log LOG = Log.of(RetryingClient.class);

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private final RetryConfig retry;

  private volatile NetworkTool current;
  private volatile Thread sleeping;
  private volatile boolean closed;

  public RetryingClient(RunConfig config, OutputSink sink, InputStream stdin) {
    this.config = config;
    this.sink = sink;
    this.stdin = stdin;
    this.retry = config.retry();
  }

  /** True when a session that ended normally should be followed by a new attempt. */
  public static boolean retriesAfterSession(RunConfig config) {
    return !config.io().readStdin() || config.handler().hasExec();
  }

  @Override
  public void start() throws IOException {
    int attempt = 0;
    while (!closed) {
      attempt++;
      NetworkTool tool = open();
      current = tool;
      if (closed) {
        tool.close();
        return;
      }
      try {
        tool.start();
      } catch (IOException ex) {
        tool.close();
        current = null;
        if (!retry.hasAttemptsLeft(attempt)) {
          throw ex;
        }
        LOG.warn(
            "Attempt {}/{} failed ({}), retrying in {} ms",
            attempt,
            retry.limitLabel(),
            ex.getMessage(),
            retry.interval().toMillis());
        if (!waitBeforeRetry()) {
          return;
        }
        continue;
      }
      tool.close();
      current = null;
      if (!retriesAfterSession(config) || !retry.hasAttemptsLeft(attempt)) {
        return;
      }
      LOG.info(
          "Session {}/{} ended, reconnecting in {} ms",
          attempt,
          retry.limitLabel(),
          retry.interval().toMillis());
      if (!waitBeforeRetry()) {
        return;
      }
    }
  }

  private NetworkTool open() {
    if (config.endpoint().unix()) {
      return UnixClient.open(config, sink, stdin);
    }
    if (config.protocol() == Protocol.TCP) {
      return new TcpClient(config, sink, stdin);
    }
    throw new IllegalStateException(
        "Retry is only supported for TCP and Unix socket clients, not UDP");
  }

  /** Sleeps the retry interval; returns false when {@link #close()} stopped the loop. */
  private boolean waitBeforeRetry() {
    sleeping = Thread.currentThread();
    try {
      return RetrySupport.sleep(retry.interval()) && !closed;
    } finally {
      sleeping = null;
    }
  }

  @Override
  public void close() {
    closed = true;
    NetworkTool tool = current;
    if (tool != null) {
      tool.close();
    }
    Thread waiter = sleeping;
    if (waiter != null) {
      waiter.interrupt();
    }
  }

  @Override
  public int localPort() {
    NetworkTool tool = current;
    return tool == null ? -1 : tool.localPort();
  }

  @Override
  public boolean isRunning() {
    NetworkTool tool = current;
    return !closed && tool != null && tool.isRunning();
  }
}
