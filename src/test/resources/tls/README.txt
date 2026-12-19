Test TLS fixtures for JNetcat unit tests.

server.crt  self-signed certificate, CN=localhost, SAN=dns:localhost,ip:127.0.0.1,
            RSA 2048, SHA256withRSA, validity 3650 days.
server.key  matching private key in PKCS#8 PEM (-----BEGIN PRIVATE KEY-----).

They are used as server certificate, as client certificate (mTLS) and as trust file.

Regenerate (from the repository root, JDK 21 on PATH):

  keytool -genkeypair -alias jnetcat -keyalg RSA -keysize 2048 -sigalg SHA256withRSA ^
    -validity 3650 -storetype PKCS12 -keystore target/tlsgen/keystore.p12 ^
    -storepass changeit -keypass changeit -dname "CN=localhost" ^
    -ext "SAN=dns:localhost,ip:127.0.0.1"
  java Convert.java target/tlsgen/keystore.p12 src/test/resources/tls

Convert.java (one-off helper) loads the PKCS12 keystore (password "changeit", alias
"jnetcat") and writes the certificate chain (Base64 PEM) and the private key
(key.getEncoded() is PKCS#8) as PEM files.
