package com.ioleak.jnetcat.core.tls;

import com.ioleak.jnetcat.config.StartTlsProtocol;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Client-side STARTTLS negotiation performed on a plaintext socket before the TLS handshake:
 *
 * <ul>
 *   <li>SMTP: read the 220 greeting, send {@code EHLO}, read the 250 reply, send {@code STARTTLS},
 *       expect 220;
 *   <li>IMAP: read the {@code * OK} greeting, send {@code a001 STARTTLS}, expect {@code a001 OK};
 *   <li>POP3: read the {@code +OK} greeting, send {@code STLS}, expect {@code +OK};
 *   <li>LDAP: send an ExtendedRequest (OID {@code 1.3.6.1.4.1.1466.20037}) and expect an
 *       ExtendedResponse with resultCode 0.
 * </ul>
 *
 * Every read is bounded; the socket timeout configured on the connection applies to the
 * negotiation.
 */
public final class StartTls {

  private static final int MAX_LINE = 4096;
  private static final int MAX_LDAP_MESSAGE = 65536;
  private static final String LDAP_STARTTLS_OID = "1.3.6.1.4.1.1466.20037";

  private StartTls() {}

  /**
   * Performs the plaintext STARTTLS exchange on the connected socket. On return the socket is ready
   * for the TLS handshake.
   *
   * @throws IOException when the peer refuses, sends an unexpected reply or closes the connection
   */
  public static void negotiate(StartTlsProtocol protocol, Socket socket, String targetHost)
      throws IOException {
    InputStream input = socket.getInputStream();
    OutputStream output = socket.getOutputStream();
    switch (protocol) {
      case SMTP -> smtp(input, output, ehloName(targetHost));
      case IMAP -> imap(input, output);
      case POP3 -> pop3(input, output);
      case LDAP -> ldap(input, output);
    }
  }

  private static void smtp(InputStream input, OutputStream output, String ehloName)
      throws IOException {
    expectSmtp(input, 220, "greeting");
    writeAscii(output, "EHLO " + ehloName + "\r\n");
    expectSmtp(input, 250, "EHLO");
    writeAscii(output, "STARTTLS\r\n");
    expectSmtp(input, 220, "STARTTLS");
  }

  /** EHLO takes a domain or an address literal; IP literals would need brackets, so use a token. */
  private static String ehloName(String host) {
    if (host == null || host.isBlank()) {
      return "jnetcat";
    }
    String name = host.trim();
    if (name.contains(":") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
      return "jnetcat";
    }
    return name;
  }

  private static void expectSmtp(InputStream input, int expected, String step) throws IOException {
    String line = readLine(input);
    if (line == null) {
      throw new IOException("connection closed by server during " + step);
    }
    if (!line.matches("\\d{3}.*")) {
      throw new IOException("unexpected reply to " + step + ": '" + line + "'");
    }
    int code = Integer.parseInt(line.substring(0, 3));
    String last = line;
    while (last.length() > 3 && last.charAt(3) == '-') {
      last = readLine(input);
      if (last == null) {
        throw new IOException("connection closed by server during " + step);
      }
    }
    if (code != expected) {
      throw new IOException("server answered '" + last + "' during " + step);
    }
  }

  private static void imap(InputStream input, OutputStream output) throws IOException {
    String greeting = readLine(input);
    if (greeting == null) {
      throw new IOException("connection closed by server during greeting");
    }
    if (!greeting.startsWith("* OK") && !greeting.startsWith("* PREAUTH")) {
      throw new IOException("unexpected greeting '" + greeting + "'");
    }
    writeAscii(output, "a001 STARTTLS\r\n");
    while (true) {
      String line = readLine(input);
      if (line == null) {
        throw new IOException("connection closed by server during STARTTLS");
      }
      if (line.startsWith("a001 ")) {
        if (!line.startsWith("a001 OK")) {
          throw new IOException("server answered '" + line + "'");
        }
        return;
      }
    }
  }

  private static void pop3(InputStream input, OutputStream output) throws IOException {
    String greeting = readLine(input);
    if (greeting == null) {
      throw new IOException("connection closed by server during greeting");
    }
    if (!greeting.toUpperCase(Locale.ROOT).startsWith("+OK")) {
      throw new IOException("unexpected greeting '" + greeting + "'");
    }
    writeAscii(output, "STLS\r\n");
    String reply = readLine(input);
    if (reply == null) {
      throw new IOException("connection closed by server during STLS");
    }
    if (!reply.toUpperCase(Locale.ROOT).startsWith("+OK")) {
      throw new IOException("server answered '" + reply + "'");
    }
  }

  private static void ldap(InputStream input, OutputStream output) throws IOException {
    output.write(ldapStartTlsRequest());
    output.flush();

    int tag = input.read();
    if (tag < 0) {
      throw new IOException("connection closed by server during StartTLS request");
    }
    if (tag != 0x30) {
      throw new IOException("unexpected LDAP response tag 0x" + Integer.toHexString(tag));
    }
    int length = readBerLength(input);
    if (length < 0 || length > MAX_LDAP_MESSAGE) {
      throw new IOException("LDAP response too large (" + length + " bytes)");
    }
    byte[] body = readFully(input, length);

    BerCursor cursor = new BerCursor(body);
    int messageTag = cursor.readTag();
    if (messageTag != 0x02) {
      throw new IOException("unexpected LDAP messageID tag 0x" + Integer.toHexString(messageTag));
    }
    cursor.skipValue();
    int opTag = cursor.readTag();
    if (opTag != 0x78) {
      throw new IOException(
          "server answered with LDAP operation tag 0x" + Integer.toHexString(opTag));
    }
    int opLength = cursor.readLength();
    int opEnd = cursor.position() + opLength;
    int resultTag = cursor.readTag();
    if (resultTag != 0x0a) {
      throw new IOException("unexpected LDAP resultCode tag 0x" + Integer.toHexString(resultTag));
    }
    int resultCode = cursor.readInteger();
    if (resultCode != 0) {
      String diagnostic = readLdapDiagnostic(cursor, opEnd);
      throw new IOException(
          "server refused StartTLS (resultCode "
              + resultCode
              + (diagnostic.isEmpty() ? "" : ": " + diagnostic)
              + ")");
    }
  }

  private static String readLdapDiagnostic(BerCursor cursor, int opEnd) {
    try {
      // matchedDN [0x04] then diagnosticMessage [0x04]
      if (cursor.position() < opEnd && cursor.readTag() == 0x04) {
        cursor.skipValue();
      }
      if (cursor.position() < opEnd && cursor.readTag() == 0x04) {
        int length = cursor.readLength();
        return new String(cursor.readBytes(length), StandardCharsets.UTF_8);
      }
    } catch (IOException ignored) {
      // A malformed diagnostic message is not worth failing for; the resultCode is enough
    }
    return "";
  }

  private static byte[] ldapStartTlsRequest() {
    byte[] oid = LDAP_STARTTLS_OID.getBytes(StandardCharsets.US_ASCII);

    ByteArrayOutputStream request = new ByteArrayOutputStream();
    request.write(0x80); // [0] requestName
    writeBerLength(request, oid.length);
    request.writeBytes(oid);

    ByteArrayOutputStream message = new ByteArrayOutputStream();
    message.write(0x02); // messageID
    message.write(0x01);
    message.write(0x01);
    message.write(0x77); // [APPLICATION 23] ExtendedRequest
    writeBerLength(message, request.size());
    message.writeBytes(request.toByteArray());

    ByteArrayOutputStream envelope = new ByteArrayOutputStream();
    envelope.write(0x30); // LDAPMessage SEQUENCE
    writeBerLength(envelope, message.size());
    envelope.writeBytes(message.toByteArray());
    return envelope.toByteArray();
  }

  private static void writeBerLength(ByteArrayOutputStream output, int length) {
    if (length < 0x80) {
      output.write(length);
    } else if (length <= 0xff) {
      output.write(0x81);
      output.write(length);
    } else {
      output.write(0x82);
      output.write((length >> 8) & 0xff);
      output.write(length & 0xff);
    }
  }

  private static int readBerLength(InputStream input) throws IOException {
    int first = input.read();
    if (first < 0) {
      throw new IOException("connection closed by server during StartTLS request");
    }
    if ((first & 0x80) == 0) {
      return first;
    }
    int count = first & 0x7f;
    if (count < 1 || count > 4) {
      throw new IOException("unsupported BER length encoding (" + count + " bytes)");
    }
    int length = 0;
    for (int index = 0; index < count; index++) {
      int next = input.read();
      if (next < 0) {
        throw new IOException("connection closed by server during StartTLS request");
      }
      length = (length << 8) | next;
    }
    return length;
  }

  private static byte[] readFully(InputStream input, int length) throws IOException {
    byte[] buffer = new byte[length];
    int total = 0;
    while (total < length) {
      int read = input.read(buffer, total, length - total);
      if (read < 0) {
        throw new EOFException("connection closed by server during StartTLS request");
      }
      total += read;
    }
    return buffer;
  }

  /** Reads one CRLF/LF terminated line; {@code null} on EOF before any byte. */
  private static String readLine(InputStream input) throws IOException {
    StringBuilder line = new StringBuilder();
    int value;
    while ((value = input.read()) >= 0) {
      if (value == '\n') {
        int length = line.length();
        if (length > 0 && line.charAt(length - 1) == '\r') {
          line.setLength(length - 1);
        }
        return line.toString();
      }
      line.append((char) value);
      if (line.length() > MAX_LINE) {
        throw new IOException("response line too long (more than " + MAX_LINE + " characters)");
      }
    }
    return line.length() == 0 ? null : line.toString();
  }

  private static void writeAscii(OutputStream output, String text) throws IOException {
    output.write(text.getBytes(StandardCharsets.US_ASCII));
    output.flush();
  }

  /** Minimal BER cursor over the body of one LDAPMessage (definite lengths only). */
  private static final class BerCursor {

    private final byte[] data;
    private int position;

    private BerCursor(byte[] data) {
      this.data = data;
    }

    int position() {
      return position;
    }

    int readTag() throws IOException {
      if (position >= data.length) {
        throw new IOException("truncated LDAP response");
      }
      return data[position++] & 0xff;
    }

    int readLength() throws IOException {
      if (position >= data.length) {
        throw new IOException("truncated LDAP response");
      }
      int first = data[position++] & 0xff;
      if ((first & 0x80) == 0) {
        return first;
      }
      int count = first & 0x7f;
      if (count < 1 || count > 4) {
        throw new IOException("unsupported BER length encoding (" + count + " bytes)");
      }
      int length = 0;
      for (int index = 0; index < count; index++) {
        if (position >= data.length) {
          throw new IOException("truncated LDAP response");
        }
        length = (length << 8) | (data[position++] & 0xff);
      }
      return length;
    }

    byte[] readBytes(int length) throws IOException {
      if (length < 0 || position + length > data.length) {
        throw new IOException("truncated LDAP response");
      }
      byte[] result = new byte[length];
      System.arraycopy(data, position, result, 0, length);
      position += length;
      return result;
    }

    void skipValue() throws IOException {
      int length = readLength();
      if (length < 0 || position + length > data.length) {
        throw new IOException("truncated LDAP response");
      }
      position += length;
    }

    int readInteger() throws IOException {
      int length = readLength();
      if (length < 1 || length > 4) {
        throw new IOException("invalid BER integer length " + length);
      }
      int value = 0;
      for (byte item : readBytes(length)) {
        value = (value << 8) | (item & 0xff);
      }
      return value;
    }
  }
}
