package com.ioleak.jnetcat.core;

import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Bidirectional socket relay shared by port forwarding and the proxy server: two pumps with
 * half-close propagation ({@code shutdownOutput} on EOF); any error or idle timeout closes both
 * sockets so the other pump unblocks. Both sockets are closed when {@link #relay} returns.
 */
public final class SocketPump {

  private static final Log LOG = Log.of(SocketPump.class);
  private static final int BUFFER_SIZE = 8192;

  /** Bytes copied in each direction: {@code firstToSecond} from the first socket to the second. */
  public record Result(long firstToSecond, long secondToFirst) {}

  private SocketPump() {}

  public static Result relay(Socket first, Socket second, ExecutorService tasks, String label) {
    return relay(first, null, second, tasks, label);
  }

  /**
   * Relay variant where the first-to-second direction reads from {@code firstInput} instead of
   * {@code first.getInputStream()}. Used by the proxy server to keep the bytes already buffered by
   * the protocol handshake; closing and half-close still apply to {@code first}.
   */
  public static Result relay(
      Socket first, InputStream firstInput, Socket second, ExecutorService tasks, String label) {
    Future<Long> forward = tasks.submit(() -> pump(first, firstInput, second, label));
    long backward = pump(second, null, first, label);
    long firstToSecond = 0L;
    try {
      firstToSecond = forward.get();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException ex) {
      LOG.debug(
          "{} relay aborted: {}",
          label,
          ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage());
    } finally {
      Io.closeQuietly(first);
      Io.closeQuietly(second);
    }
    return new Result(firstToSecond, backward);
  }

  private static long pump(Socket from, InputStream providedInput, Socket to, String label) {
    long total = 0L;
    try {
      InputStream input = providedInput != null ? providedInput : from.getInputStream();
      OutputStream output = to.getOutputStream();
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = input.read(buffer)) != -1) {
        output.write(buffer, 0, read);
        output.flush();
        total += read;
      }
      shutdownOutput(to);
    } catch (IOException ex) {
      LOG.debug("{} pump stopped: {}", label, ex.getMessage());
      Io.closeQuietly(from);
      Io.closeQuietly(to);
    }
    return total;
  }

  private static void shutdownOutput(Socket socket) {
    try {
      socket.shutdownOutput();
    } catch (IOException ex) {
      Io.closeQuietly(socket);
    }
  }
}
