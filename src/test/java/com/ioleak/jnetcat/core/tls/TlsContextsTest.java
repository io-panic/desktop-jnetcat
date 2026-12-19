package com.ioleak.jnetcat.core.tls;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import org.junit.jupiter.api.Test;

class TlsContextsTest {

  @Test
  void verificationName_serverNameOverridesTarget() {
    TlsConfig withName =
        new TlsConfig(true, null, null, null, true, List.of(), "www.example.com", List.of());
    TlsConfig noName = new TlsConfig(true, null, null, null, true, List.of(), null, List.of());

    assertEquals("www.example.com", TlsContexts.verificationName(withName, "10.0.0.1"));
    assertEquals("10.0.0.1", TlsContexts.verificationName(noName, "10.0.0.1"));
  }

  @Test
  void parameters_client_setsAlpnCiphersEndpointIdentificationAndSni() {
    TlsConfig tls =
        new TlsConfig(
            true,
            null,
            null,
            null,
            true,
            List.of("TLS_AES_256_GCM_SHA384", "TLS_AES_128_GCM_SHA256"),
            "example.com",
            List.of("h2", "http/1.1"));

    SSLParameters parameters = TlsContexts.parameters(tls, false, "example.com");

    assertArrayEquals(new String[] {"h2", "http/1.1"}, parameters.getApplicationProtocols());
    assertEquals(2, parameters.getCipherSuites().length);
    assertEquals("HTTPS", parameters.getEndpointIdentificationAlgorithm());
    List<SNIServerName> names = parameters.getServerNames();
    assertNotNull(names);
    assertEquals("example.com", ((SNIHostName) names.get(0)).getAsciiName());
  }

  @Test
  void parameters_clientNoVerify_hasNoEndpointIdentificationButStillSni() {
    TlsConfig tls = new TlsConfig(true, null, null, null, false, List.of(), null, List.of());

    SSLParameters parameters = TlsContexts.parameters(tls, false, "example.com");

    assertNull(parameters.getEndpointIdentificationAlgorithm());
    assertNotNull(parameters.getServerNames());
    assertEquals(1, parameters.getServerNames().size());
  }

  @Test
  void parameters_clientWithIpHost_omitsSni() {
    TlsConfig tls = new TlsConfig(true, null, null, null, true, List.of(), null, List.of());

    SSLParameters parameters = TlsContexts.parameters(tls, false, "127.0.0.1");

    assertEquals("HTTPS", parameters.getEndpointIdentificationAlgorithm());
    List<SNIServerName> names = parameters.getServerNames();
    assertTrue(names == null || names.isEmpty());
  }

  @Test
  void parameters_server_needsClientAuthOnlyWithTrustFile() {
    TlsConfig withTrust =
        new TlsConfig(
            true,
            TlsFixtures.cert(),
            TlsFixtures.key(),
            TlsFixtures.cert(),
            true,
            List.of(),
            null,
            List.of());
    TlsConfig withoutTrust =
        new TlsConfig(
            true, TlsFixtures.cert(), TlsFixtures.key(), null, true, List.of(), null, List.of());

    assertTrue(TlsContexts.parameters(withTrust, true, null).getNeedClientAuth());
    assertFalse(TlsContexts.parameters(withoutTrust, true, null).getNeedClientAuth());
  }

  @Test
  void context_serverWithoutCertificate_throws() {
    TlsConfig tls = new TlsConfig(true, null, null, null, true, List.of(), null, List.of());

    IOException ex = assertThrows(IOException.class, () -> TlsContexts.context(tls, true));

    assertTrue(ex.getMessage().contains("certificate"), ex.getMessage());
  }

  @Test
  void context_serverWithFixtures_isCreated() throws Exception {
    TlsConfig tls =
        new TlsConfig(
            true, TlsFixtures.cert(), TlsFixtures.key(), null, true, List.of(), null, List.of());

    assertNotNull(TlsContexts.context(tls, true));
    assertNotNull(TlsContexts.context(tls, false));
  }

  @Test
  void context_missingCertFile_throwsIOException() {
    TlsConfig tls =
        new TlsConfig(
            true,
            Path.of("missing.crt"),
            TlsFixtures.key(),
            null,
            true,
            List.of(),
            null,
            List.of());

    IOException ex = assertThrows(IOException.class, () -> TlsContexts.context(tls, true));

    assertTrue(ex.getMessage().contains("not found"), ex.getMessage());
  }
}
