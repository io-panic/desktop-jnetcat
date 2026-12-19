package com.ioleak.jnetcat.core.tls;

import com.ioleak.jnetcat.util.Log;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/** Describes a TLS session (protocol, cipher, ALPN, peer certificate) for {@code --jn-tls-info}. */
public final class TlsInfo {

  private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

  private TlsInfo() {}

  public static void log(Log log, SSLSocket socket) {
    for (String line : describe(socket.getSession(), socket.getApplicationProtocol())) {
      log.info("{}", line);
    }
  }

  public static List<String> describe(SSLSession session, String alpn) {
    List<String> lines = new ArrayList<>();
    lines.add(
        String.format(
            "TLS session: %s, cipher %s, ALPN %s",
            session.getProtocol(),
            session.getCipherSuite(),
            alpn == null || alpn.isEmpty() ? "none" : alpn));

    try {
      java.security.cert.Certificate[] peerCertificates = session.getPeerCertificates();
      if (peerCertificates.length > 0 && peerCertificates[0] instanceof X509Certificate x509) {
        lines.add(describeCertificate(x509));
      }
    } catch (SSLPeerUnverifiedException ex) {
      lines.add("TLS peer certificate: none (peer not verified)");
    }

    return lines;
  }

  public static String describeCertificate(X509Certificate certificate) {
    StringBuilder line =
        new StringBuilder("TLS peer certificate: subject ")
            .append(certificate.getSubjectX500Principal().getName())
            .append(", issuer ")
            .append(certificate.getIssuerX500Principal().getName())
            .append(", valid ")
            .append(date(certificate.getNotBefore()))
            .append("..")
            .append(date(certificate.getNotAfter()));

    String sans = subjectAlternativeNames(certificate);
    if (!sans.isEmpty()) {
      line.append(", SAN ").append(sans);
    }

    return line.append(", sha256 ").append(fingerprint(certificate)).toString();
  }

  private static String date(Date date) {
    return date.toInstant().atOffset(ZoneOffset.UTC).toLocalDate().format(DATE_FORMAT);
  }

  private static String subjectAlternativeNames(X509Certificate certificate) {
    try {
      Collection<List<?>> entries = certificate.getSubjectAlternativeNames();
      if (entries == null) {
        return "";
      }
      List<String> values = new ArrayList<>();
      for (List<?> entry : entries) {
        if (entry.size() >= 2 && entry.get(0) instanceof Integer type && entry.get(1) != null) {
          String value = String.valueOf(entry.get(1));
          values.add(
              switch (type) {
                case 2 -> "dns:" + value;
                case 7 -> "ip:" + value;
                default -> value;
              });
        }
      }
      return String.join(", ", values);
    } catch (CertificateParsingException ex) {
      return "";
    }
  }

  private static String fingerprint(X509Certificate certificate) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
      StringBuilder hex = new StringBuilder(digest.length * 3);
      for (int index = 0; index < digest.length; index++) {
        if (index > 0) {
          hex.append(':');
        }
        hex.append(String.format(Locale.ROOT, "%02X", digest[index]));
      }
      return hex.toString();
    } catch (CertificateEncodingException | NoSuchAlgorithmException ex) {
      return "unavailable";
    }
  }
}
