package com.ioleak.jnetcat.testsupport;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;

/** Self-signed localhost certificate/key committed under {@code src/test/resources/tls}. */
public final class TlsFixtures {

  private TlsFixtures() {
  }

  public static Path cert() {
    return resource("server.crt");
  }

  public static Path key() {
    return resource("server.key");
  }

  private static Path resource(String name) {
    URL url = TlsFixtures.class.getResource("/tls/" + name);
    if (url == null) {
      throw new IllegalStateException("Missing test resource /tls/" + name);
    }
    try {
      return Path.of(url.toURI());
    } catch (URISyntaxException ex) {
      throw new IllegalStateException("Invalid test resource URI for /tls/" + name, ex);
    }
  }
}
