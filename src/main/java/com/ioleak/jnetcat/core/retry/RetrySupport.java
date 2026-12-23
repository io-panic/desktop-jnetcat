package com.ioleak.jnetcat.core.retry;

import com.ioleak.jnetcat.config.RetryConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.time.Duration;

/**
 * Listen-mode bind retry for {@code --jn-retry}: the bind operation is attempted again after the
 * fixed retry interval until the attempts are exhausted or the interval sleep is interrupted.
 */
public final class RetrySupport {

  private static final Log LOG = Log.of(RetrySupport.class);

  /** Creates the listening tool; called once per bind attempt. */
  @FunctionalInterface
  public interface Bind {
    NetworkTool bind() throws IOException;
  }

  private RetrySupport() {}

  public static NetworkTool bindWithRetry(RetryConfig retry, Bind bind) throws IOException {
    int attempt = 0;
    while (true) {
      attempt++;
      try {
        return bind.bind();
      } catch (IOException ex) {
        if (!retry.hasAttemptsLeft(attempt)) {
          throw ex;
        }
        LOG.warn(
            "Bind attempt {}/{} failed ({}), retrying in {} ms",
            attempt,
            retry.limitLabel(),
            ex.getMessage(),
            retry.interval().toMillis());
        if (!sleep(retry.interval())) {
          throw ex;
        }
      }
    }
  }

  /** Sleeps {@code interval} milliseconds; returns false when interrupted. */
  public static boolean sleep(Duration interval) {
    if (interval == null || interval.isZero() || interval.isNegative()) {
      return true;
    }
    try {
      Thread.sleep(interval.toMillis());
      return true;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
