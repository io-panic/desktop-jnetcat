package com.ioleak.jnetcat.core.tls;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal PEM reader: X.509 certificate chains and unencrypted PKCS#8 private keys ({@code
 * -----BEGIN PRIVATE KEY-----}, RSA or EC).
 */
public final class Pem {

  private static final Pattern BLOCK =
      Pattern.compile("-----BEGIN ([A-Z0-9 ]+)-----\\s*(.*?)\\s*-----END \\1-----", Pattern.DOTALL);

  private Pem() {}

  public static List<X509Certificate> readCertificates(Path file) throws IOException {
    String content = read(file);
    List<X509Certificate> certificates = new ArrayList<>();

    try {
      CertificateFactory factory = CertificateFactory.getInstance("X.509");
      for (Certificate certificate :
          factory.generateCertificates(
              new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII)))) {
        if (certificate instanceof X509Certificate x509) {
          certificates.add(x509);
        }
      }
    } catch (CertificateException ex) {
      throw new IOException("Invalid PEM certificate file " + file + ": " + ex.getMessage(), ex);
    }

    if (certificates.isEmpty()) {
      throw new IOException("No PEM certificate (-----BEGIN CERTIFICATE-----) found in " + file);
    }
    return certificates;
  }

  public static PrivateKey readPrivateKey(Path file) throws IOException {
    String content = read(file);
    Matcher matcher = BLOCK.matcher(content);

    while (matcher.find()) {
      String type = matcher.group(1).trim();
      if (type.equals("ENCRYPTED PRIVATE KEY")) {
        throw new IOException(
            "Encrypted private keys are not supported ("
                + file
                + "): decrypt it first (openssl pkcs8 -topk8 -nocrypt)");
      }
      if (type.equals("RSA PRIVATE KEY") || type.equals("EC PRIVATE KEY")) {
        throw new IOException(
            "PKCS#1/SEC1 private keys are not supported ("
                + file
                + "): convert it to PKCS#8 (openssl pkcs8 -topk8 -nocrypt)");
      }
      if (type.equals("PRIVATE KEY")) {
        byte[] der = decode(matcher.group(2), file);
        PrivateKey key = tryKeyFactory("RSA", der);
        if (key == null) {
          key = tryKeyFactory("EC", der);
        }
        if (key == null) {
          throw new IOException(
              "Unsupported private key algorithm in " + file + " (supported: RSA, EC)");
        }
        return key;
      }
    }

    throw new IOException("No PKCS#8 private key (-----BEGIN PRIVATE KEY-----) found in " + file);
  }

  private static String read(Path file) throws IOException {
    if (file == null || !Files.isRegularFile(file)) {
      throw new IOException("TLS file not found: " + file);
    }
    try {
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new IOException("Cannot read TLS file " + file + ": " + ex.getMessage(), ex);
    }
  }

  private static byte[] decode(String base64, Path file) throws IOException {
    try {
      return Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
    } catch (IllegalArgumentException ex) {
      throw new IOException("Invalid base64 content in private key " + file, ex);
    }
  }

  private static PrivateKey tryKeyFactory(String algorithm, byte[] der) {
    try {
      return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(der));
    } catch (GeneralSecurityException ex) {
      return null;
    }
  }
}
