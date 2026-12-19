package com.ioleak.jnetcat.core.tls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PemTest {

  @TempDir Path tempDir;

  @Test
  void readCertificates_fixture_returnsX509Certificate() throws Exception {
    List<X509Certificate> certificates = Pem.readCertificates(TlsFixtures.cert());

    assertEquals(1, certificates.size());
    assertTrue(certificates.get(0).getSubjectX500Principal().getName().contains("CN=localhost"));
  }

  @Test
  void readPrivateKey_fixture_returnsRsaKey() throws Exception {
    PrivateKey key = Pem.readPrivateKey(TlsFixtures.key());

    assertNotNull(key);
    assertEquals("RSA", key.getAlgorithm());
  }

  @Test
  void readCertificates_missingFile_throws() {
    IOException ex =
        assertThrows(IOException.class, () -> Pem.readCertificates(tempDir.resolve("missing.crt")));

    assertTrue(ex.getMessage().contains("not found"), ex.getMessage());
  }

  @Test
  void readCertificates_invalidContent_throws() throws Exception {
    Path file = tempDir.resolve("bad.crt");
    Files.writeString(file, "not a certificate");

    IOException ex = assertThrows(IOException.class, () -> Pem.readCertificates(file));

    assertTrue(ex.getMessage().contains("certificate"), ex.getMessage());
  }

  @Test
  void readPrivateKey_pkcs1Key_throwsWithHint() throws Exception {
    Path file = tempDir.resolve("rsa1.key");
    Files.writeString(
        file, "-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----\n");

    IOException ex = assertThrows(IOException.class, () -> Pem.readPrivateKey(file));

    assertTrue(ex.getMessage().contains("PKCS#8"), ex.getMessage());
  }

  @Test
  void readPrivateKey_encryptedKey_throws() throws Exception {
    Path file = tempDir.resolve("enc.key");
    Files.writeString(
        file, "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----\n");

    IOException ex = assertThrows(IOException.class, () -> Pem.readPrivateKey(file));

    assertTrue(ex.getMessage().contains("Encrypted"), ex.getMessage());
  }

  @Test
  void readPrivateKey_noPemBlock_throws() throws Exception {
    Path file = tempDir.resolve("empty.key");
    Files.writeString(file, "nothing here");

    assertThrows(IOException.class, () -> Pem.readPrivateKey(file));
  }
}
