package com.ioleak.jnetcat.core.tls;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import com.ioleak.jnetcat.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TlsInfoTest {

  private static final int TIMEOUT_SECONDS = 5;

  private ExecutorService executor;
  private ByteArrayOutputStream logOut;

  @BeforeEach
  void setUp() {
    executor = Executors.newCachedThreadPool();
    Log.reset();
    logOut = new ByteArrayOutputStream();
    Log.setTarget(new PrintStream(logOut, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void tearDown() {
    Log.reset();
    executor.shutdownNow();
  }

  private String log() {
    return logOut.toString(StandardCharsets.UTF_8);
  }

  @Test
  void describeCertificate_reportsSubjectIssuerValiditySanAndFingerprint() throws Exception {
    X509Certificate certificate = Pem.readCertificates(TlsFixtures.cert()).get(0);
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
    StringBuilder expectedFingerprint = new StringBuilder();
    for (int index = 0; index < digest.length; index++) {
      if (index > 0) {
        expectedFingerprint.append(':');
      }
      expectedFingerprint.append(String.format(Locale.ROOT, "%02X", digest[index]));
    }

    String description = TlsInfo.describeCertificate(certificate);

    assertTrue(description.contains("subject CN=localhost"), description);
    assertTrue(description.contains("issuer CN=localhost"), description);
    assertTrue(description.contains("dns:localhost"), description);
    assertTrue(description.contains("ip:127.0.0.1"), description);
    assertTrue(
        description.matches(".*valid \\d{4}-\\d{2}-\\d{2}\\.\\.\\d{4}-\\d{2}-\\d{2}.*"),
        description);
    assertTrue(description.endsWith("sha256 " + expectedFingerprint), description);
  }

  @Test
  void tlsInfo_loggedOnClientAndServer_whenEnabled() throws Exception {
    RunConfig serverConfig =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("127.0.0.1")
            .port(0)
            .serverKind(ServerKind.ECHO)
            .keepListening(true)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .ssl(true)
            .sslCert(TlsFixtures.cert())
            .sslKey(TlsFixtures.key())
            .sslInfo(true)
            .build();
    TcpServer server = TcpServer.bind(serverConfig, new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RunConfig clientConfig =
        RunConfig.builder()
            .mode(Mode.CLIENT)
            .host("127.0.0.1")
            .port(server.localPort())
            .outputFormat(OutputFormat.SILENT)
            .ssl(true)
            .sslTrustfile(TlsFixtures.cert())
            .sslInfo(true)
            .build();
    TcpClient client =
        new TcpClient(clientConfig, new RecordingSink(), InputStream.nullInputStream());
    Future<?> clientFuture =
        executor.submit(
            () -> {
              client.start();
              return null;
            });
    clientFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    String logs = log();
    assertTrue(logs.contains("TLS session: TLSv"), logs);
    assertTrue(logs.contains("cipher TLS_"), logs);
    assertTrue(logs.contains("TLS peer certificate: subject CN=localhost"), logs);
    assertTrue(logs.contains("sha256 "), logs);
    assertTrue(logs.contains("ALPN none"), logs);
  }
}
