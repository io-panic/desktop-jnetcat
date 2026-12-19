package com.ioleak.jnetcat.core.scan;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

import com.ioleak.jnetcat.config.Endpoint;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;

/**
 * {@code -z} zero-I/O port scan. TCP: connect then close immediately. UDP: a datagram is sent
 * and the port is reported as succeeded unless sending failed (same caveat as {@code nc -uz}).
 */
public final class PortScanner implements NetworkTool {

  private final RunConfig config;
  private final List<ScanResult> results = new CopyOnWriteArrayList<>();

  private volatile Socket activeSocket;
  private volatile boolean closed;

  public PortScanner(RunConfig config) {
    if (!config.isScan()) {
      throw new IllegalArgumentException("PortScanner requires a scan configuration (-z)");
    }
    this.config = config;
  }

  @Override
  public void start() throws IOException {
    Endpoint endpoint = config.endpoint();

    InetAddress address;
    try {
      address = AddressResolver.resolveDestination(endpoint.host(), endpoint.family(), endpoint.resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException("Cannot resolve host " + endpoint.host() + " (" + ex.getMessage() + ")", ex);
    }

    int timeoutMs = config.timing().connectTimeoutMs();

    for (PortRange range : endpoint.ports()) {
      for (int port = range.low(); port <= range.high() && !closed; port++) {
        if (config.protocol() == Protocol.TCP) {
          scanTcp(endpoint.host(), address, port, timeoutMs);
        } else {
          scanUdp(endpoint.host(), address, port);
        }
      }
    }
  }

  private void scanTcp(String host, InetAddress address, int port, int timeoutMs) {
    long start = System.nanoTime();
    try (Socket socket = new Socket()) {
      activeSocket = socket;
      if (closed) {
        return;
      }
      InetSocketAddress target = new InetSocketAddress(address, port);
      if (timeoutMs > 0) {
        socket.connect(target, timeoutMs);
      } else {
        socket.connect(target);
      }
      if (config.tls().enabled()) {
        String name = TlsContexts.verificationName(config.tls(), host);
        SSLContext context = TlsContexts.context(config.tls(), false);
        SSLSocket sslSocket = (SSLSocket) context.getSocketFactory().createSocket(socket, name, port, true);
        sslSocket.setSSLParameters(TlsContexts.parameters(config.tls(), false, name));
        sslSocket.startHandshake();
      }
      results.add(new ScanResult(host, port, ScanResult.Status.SUCCEEDED, elapsedMs(start)));
    } catch (SocketTimeoutException ex) {
      results.add(new ScanResult(host, port, ScanResult.Status.TIMED_OUT, elapsedMs(start)));
    } catch (IOException ex) {
      results.add(new ScanResult(host, port, ScanResult.Status.FAILED, elapsedMs(start)));
    } finally {
      activeSocket = null;
    }
  }

  private void scanUdp(String host, InetAddress address, int port) {
    long start = System.nanoTime();
    try (DatagramSocket socket = new DatagramSocket()) {
      socket.send(new DatagramPacket(new byte[1], 1, address, port));
      results.add(new ScanResult(host, port, ScanResult.Status.SUCCEEDED, elapsedMs(start)));
    } catch (IOException ex) {
      results.add(new ScanResult(host, port, ScanResult.Status.FAILED, elapsedMs(start)));
    }
  }

  public List<ScanResult> results() {
    return List.copyOf(results);
  }

  public boolean anySucceeded() {
    return results.stream().anyMatch(result -> result.status() == ScanResult.Status.SUCCEEDED);
  }

  @Override
  public void close() {
    closed = true;
    Socket socket = activeSocket;
    if (socket != null) {
      Io.closeQuietly(socket);
    }
  }

  @Override
  public int localPort() {
    return -1;
  }

  @Override
  public boolean isRunning() {
    return !closed;
  }

  private static long elapsedMs(long startNanos) {
    return (System.nanoTime() - startNanos) / 1_000_000L;
  }
}
