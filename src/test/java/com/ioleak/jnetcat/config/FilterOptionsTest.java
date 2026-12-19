package com.ioleak.jnetcat.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class FilterOptionsTest {

  private static final String SHA256_HELLO =
      "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";

  @Test
  void hashAlgorithm_parseAcceptsAliases() {
    assertEquals(HashAlgorithm.MD5, HashAlgorithm.parse("md5"));
    assertEquals(HashAlgorithm.SHA1, HashAlgorithm.parse("SHA-1"));
    assertEquals(HashAlgorithm.SHA256, HashAlgorithm.parse(" sha_256 "));
    assertEquals(HashAlgorithm.SHA384, HashAlgorithm.parse("Sha-384"));
    assertEquals(HashAlgorithm.SHA512, HashAlgorithm.parse("SHA512"));
    assertEquals("SHA-256", HashAlgorithm.SHA256.jcaName());
    assertEquals(64, HashAlgorithm.SHA256.hexLength());
    assertEquals("sha256", HashAlgorithm.SHA256.label());

    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> HashAlgorithm.parse("blake2"));
    assertTrue(ex.getMessage().contains("Invalid hash algorithm"), ex.getMessage());
  }

  @Test
  void codecFormat_parseAcceptsAliases() {
    assertEquals(CodecFormat.BASE64, CodecFormat.parse("base64"));
    assertEquals(CodecFormat.BASE64, CodecFormat.parse("B64"));
    assertEquals(CodecFormat.BASE64URL, CodecFormat.parse("base64-url"));
    assertEquals(CodecFormat.BASE64URL, CodecFormat.parse("b64url"));
    assertEquals(CodecFormat.HEX, CodecFormat.parse("HEX"));

    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> CodecFormat.parse("rot13"));
    assertTrue(ex.getMessage().contains("Invalid codec format"), ex.getMessage());
  }

  @Test
  void defaults_haveNoOptions() {
    FilterOptions options = FilterOptions.defaults();

    assertFalse(options.hasOptions());
    assertFalse(options.isHash());
    assertFalse(options.isCodec());
    assertFalse(options.isHexdump());
    assertTrue(options.inputs().isEmpty());
  }

  @Test
  void hexdumpOption_isExclusiveWithHashAndCodecAndAcceptsOneInput() {
    FilterOptions dump = new FilterOptions(null, null, null, false, true, List.of("a.bin"));
    assertTrue(dump.hasOptions());
    assertTrue(dump.isHexdump());
    assertFalse(dump.isHash());
    assertFalse(dump.isCodec());

    FilterOptions noInput = new FilterOptions(null, null, null, false, true, null);
    assertTrue(noInput.isHexdump());
    assertTrue(noInput.inputs().isEmpty());

    IllegalArgumentException withHash =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(HashAlgorithm.MD5, null, null, false, true, List.of()));
    assertTrue(withHash.getMessage().contains("--jn-hexdump"), withHash.getMessage());

    IllegalArgumentException withCodec =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(null, null, CodecFormat.HEX, false, true, List.of()));
    assertTrue(withCodec.getMessage().contains("--jn-hexdump"), withCodec.getMessage());

    IllegalArgumentException tooManyInputs =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(null, null, null, false, true, List.of("a.bin", "b.bin")));
    assertTrue(tooManyInputs.getMessage().contains("single input"), tooManyInputs.getMessage());
  }

  @Test
  void constructor_rejectsConflictsAndInvalidExpectedHash() {
    IllegalArgumentException both =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new FilterOptions(
                    HashAlgorithm.SHA256, null, CodecFormat.BASE64, false, List.of()));
    assertTrue(both.getMessage().contains("mutually exclusive"), both.getMessage());

    IllegalArgumentException checkOnly =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(null, SHA256_HELLO, null, false, List.of()));
    assertTrue(checkOnly.getMessage().contains("--jn-hash-check"), checkOnly.getMessage());

    IllegalArgumentException wrongLength =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(HashAlgorithm.SHA256, "abcd", null, false, List.of()));
    assertTrue(wrongLength.getMessage().contains("expected 64 hex"), wrongLength.getMessage());

    IllegalArgumentException notHex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new FilterOptions(
                    HashAlgorithm.MD5, "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz", null, false, List.of()));
    assertTrue(notHex.getMessage().contains("Invalid expected hash"), notHex.getMessage());

    IllegalArgumentException tooManyInputs =
        assertThrows(
            IllegalArgumentException.class,
            () -> new FilterOptions(null, null, CodecFormat.HEX, true, List.of("a.bin", "b.bin")));
    assertTrue(tooManyInputs.getMessage().contains("single input"), tooManyInputs.getMessage());
  }

  @Test
  void constructor_normalisesExpectedHashVariants() {
    String colon =
        "2C:F2:4D:BA:5F:B0:A3:0E:26:E8:3B:2A:C5:B9:E2:9E:1B:16:1E:5C:1F:A7:42:5E:73:04:33:62:93:8B:98:24";
    FilterOptions options =
        new FilterOptions(HashAlgorithm.SHA256, "SHA256:" + colon, null, false, List.of());

    assertEquals(SHA256_HELLO, options.expectedHash());
    assertTrue(options.hasOptions());
    assertTrue(options.isHash());
    assertFalse(options.isCodec());

    FilterOptions spaced =
        new FilterOptions(
            HashAlgorithm.SHA256,
            " 2cf24 dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824 ",
            null,
            false,
            List.of());
    assertEquals(SHA256_HELLO, spaced.expectedHash());
  }
}
