package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CblCodecTest {

  @Test
  void roundTripsAlphaZonedComp3BinaryAndFloatCodecs() {
    byte[] buf = new byte[64];

    CblCodec.putAlpha(buf, 0, 5, "AB");
    assertEquals("AB   ", CblCodec.getAlpha(buf, 0, 5));

    // Zoned decimal: unsigned (0), trailing overpunch (1), leading overpunch (2),
    // trailing separate (3), leading separate (4).
    for (int signMode = 1; signMode <= 4; signMode++) {
      CblCodec.putZonedLong(buf, 8, 5, signMode, -12345L);
      assertEquals(-12345L, CblCodec.getZonedLong(buf, 8, 5, signMode));
      CblCodec.putZonedDec(buf, 8, 3, 2, signMode, new BigDecimal("-123.45"));
      assertEquals(new BigDecimal("-123.45"), CblCodec.getZonedDec(buf, 8, 3, 2, signMode));
    }

    // COMP-3 packed decimal
    CblCodec.putComp3Long(buf, 20, 5, true, -98765L);
    assertEquals(-98765L, CblCodec.getComp3Long(buf, 20, 5, true));
    CblCodec.putComp3Dec(buf, 20, 3, 2, true, new BigDecimal("-987.65"));
    assertEquals(new BigDecimal("-987.65"), CblCodec.getComp3Dec(buf, 20, 3, 2, true));

    // Big-endian BINARY (2, 4, 8 bytes)
    CblCodec.putBinLong(buf, 30, 2, -1234L);
    assertEquals(-1234L, CblCodec.getBinLong(buf, 30, 2, true));
    CblCodec.putBinLong(buf, 32, 4, 3_000_000_000L);
    assertEquals(3_000_000_000L, CblCodec.getBinLong(buf, 32, 4, false));
    CblCodec.putBinDec(buf, 36, 8, 2, new BigDecimal("123456.78"));
    assertEquals(12345678L, CblCodec.getBinLong(buf, 36, 8, true));

    // COMP-1 and COMP-2 IEEE-754
    CblCodec.putComp1(buf, 44, 3.5f);
    assertEquals(3.5f, CblCodec.getComp1(buf, 44));
    CblCodec.putComp2(buf, 48, -123.456789d);
    assertEquals(-123.456789d, CblCodec.getComp2(buf, 48));
  }

  @Test
  void handlesLongMinValueWithoutOverflowInZonedAndComp3() {
    byte[] buf = new byte[32];

    for (int signMode = 1; signMode <= 4; signMode++) {
      CblCodec.putZonedLong(buf, 0, 19, signMode, Long.MIN_VALUE);
      assertEquals(
          BigDecimal.valueOf(Long.MIN_VALUE), CblCodec.getZonedDec(buf, 0, 19, 0, signMode));

      CblCodec.putZonedLong(buf, 0, 18, signMode, Long.MIN_VALUE);
      assertEquals(-223_372_036_854_775_808L, CblCodec.getZonedLong(buf, 0, 18, signMode));
    }

    CblCodec.putComp3Long(buf, 0, 19, true, Long.MIN_VALUE);
    assertEquals(BigDecimal.valueOf(Long.MIN_VALUE), CblCodec.getComp3Dec(buf, 0, 19, 0, true));

    CblCodec.putComp3Long(buf, 0, 18, true, Long.MIN_VALUE);
    assertEquals(-223_372_036_854_775_808L, CblCodec.getComp3Long(buf, 0, 18, true));
  }

  @Test
  void handlesUnsigned8ByteBinaryAndTruncatedZeroSignCanonicalization() {
    byte[] buf = new byte[16];

    // Unsigned eight-byte values must fit in the runtime's long representation.
    CblCodec.putBinLong(buf, 0, 8, Long.MAX_VALUE);
    assertEquals(Long.MAX_VALUE, CblCodec.getBinLong(buf, 0, 8, false));
    assertEquals(Long.MAX_VALUE, CblCodec.getBinLong(buf, 0, 8, true));

    CblCodec.putBinLong(buf, 0, 8, Long.MIN_VALUE);
    assertThrows(ArithmeticException.class, () -> CblCodec.getBinLong(buf, 0, 8, false));
    assertEquals(Long.MIN_VALUE, CblCodec.getBinLong(buf, 0, 8, true));

    CblCodec.putBinLong(buf, 0, 8, -1L);
    assertThrows(ArithmeticException.class, () -> CblCodec.getBinLong(buf, 0, 8, false));
    assertEquals(-1L, CblCodec.getBinLong(buf, 0, 8, true));

    // High-order truncation of negative values to all zeros emits positive zero ({, +, 0x0C).
    CblCodec.putZonedLong(buf, 0, 3, 1, -1000L);
    assertEquals("00{", CblCodec.getAlpha(buf, 0, 3));
    CblCodec.putZonedLong(buf, 0, 3, 2, -1000L);
    assertEquals("{00", CblCodec.getAlpha(buf, 0, 3));
    CblCodec.putZonedLong(buf, 0, 3, 3, -1000L);
    assertEquals("000+", CblCodec.getAlpha(buf, 0, 4));
    CblCodec.putZonedLong(buf, 0, 3, 4, -1000L);
    assertEquals("+000", CblCodec.getAlpha(buf, 0, 4));

    CblCodec.putZonedDec(buf, 0, 2, 1, 1, new BigDecimal("-100.0"));
    assertEquals("00{", CblCodec.getAlpha(buf, 0, 3));
    CblCodec.putZonedDec(buf, 0, 2, 1, 2, new BigDecimal("-100.0"));
    assertEquals("{00", CblCodec.getAlpha(buf, 0, 3));
    CblCodec.putZonedDec(buf, 0, 2, 1, 3, new BigDecimal("-100.0"));
    assertEquals("000+", CblCodec.getAlpha(buf, 0, 4));
    CblCodec.putZonedDec(buf, 0, 2, 1, 4, new BigDecimal("-100.0"));
    assertEquals("+000", CblCodec.getAlpha(buf, 0, 4));

    // Fractional truncation to zero also yields positive zero.
    CblCodec.putZonedDec(buf, 0, 2, 2, 1, new BigDecimal("-0.001"));
    assertEquals("000{", CblCodec.getAlpha(buf, 0, 4));

    CblCodec.putComp3Long(buf, 0, 3, true, -1000L);
    assertEquals(0x00, buf[0] & 0xFF);
    assertEquals(0x0C, buf[1] & 0xFF);
    assertEquals(0L, CblCodec.getComp3Long(buf, 0, 3, true));

    CblCodec.putComp3Dec(buf, 0, 2, 1, true, new BigDecimal("-100.0"));
    assertEquals(0x00, buf[0] & 0xFF);
    assertEquals(0x0C, buf[1] & 0xFF);
    assertEquals(0, BigDecimal.ZERO.compareTo(CblCodec.getComp3Dec(buf, 0, 2, 1, true)));

    // Non-zero truncated negative keeps negative sign.
    CblCodec.putZonedLong(buf, 0, 3, 1, -1001L);
    assertEquals("00J", CblCodec.getAlpha(buf, 0, 3));
    CblCodec.putComp3Long(buf, 0, 3, true, -1001L);
    assertEquals(0x1D, buf[1] & 0xFF);
  }

  @Test
  void supportsEbcdicAlphaZonedOverpunchAltZonesSeparateSignsAndRawToAlpha() {
    byte[] buf = new byte[32];

    // EBCDIC alpha + 0x40 space padding
    CblCodec.putAlpha(buf, 0, 5, "AB", CblEncoding.IBM_1047);
    assertEquals((byte) 0xC1, buf[0]);
    assertEquals((byte) 0xC2, buf[1]);
    assertEquals((byte) 0x40, buf[2]);
    assertEquals((byte) 0x40, buf[4]);
    assertEquals("AB   ", CblCodec.getAlpha(buf, 0, 5, CblEncoding.IBM_1047));

    // EBCDIC zoned decimal across sign modes 0..4
    CblCodec.putZonedLong(buf, 0, 3, 0, 123L, CblEncoding.IBM_037);
    assertEquals((byte) 0xF1, buf[0]);
    assertEquals((byte) 0xF2, buf[1]);
    assertEquals((byte) 0xF3, buf[2]);
    assertEquals(123L, CblCodec.getZonedLong(buf, 0, 3, 0, CblEncoding.IBM_037));

    for (int signMode = 1; signMode <= 4; signMode++) {
      CblCodec.putZonedLong(buf, 0, 4, signMode, -1230L, CblEncoding.IBM_1047);
      assertEquals(-1230L, CblCodec.getZonedLong(buf, 0, 4, signMode, CblEncoding.IBM_1047));
      org.junit.jupiter.api.Assertions.assertTrue(
          CblCodec.isZonedNumeric(buf, 0, 4, signMode, CblEncoding.IBM_1047));

      CblCodec.putZonedDec(buf, 0, 2, 2, signMode, new BigDecimal("12.34"), CblEncoding.IBM_1047);
      assertEquals(
          new BigDecimal("12.34"),
          CblCodec.getZonedDec(buf, 0, 2, 2, signMode, CblEncoding.IBM_1047));
    }

    // Separate EBCDIC signs: '+'=0x4E, '-'=0x60
    CblCodec.putZonedLong(buf, 0, 2, 3, -5L, CblEncoding.IBM_037);
    assertEquals((byte) 0x60, buf[2]);
    CblCodec.putZonedLong(buf, 0, 2, 3, 5L, CblEncoding.IBM_037);
    assertEquals((byte) 0x4E, buf[2]);

    // Positive/negative EBCDIC overpunch zero: 0xC0 / 0xD0
    CblCodec.putZonedLong(buf, 0, 2, 1, -100L, CblEncoding.IBM_037);
    assertEquals((byte) 0xC0, buf[1]); // truncated -100 -> +0

    // Alternate decode zones: 0xA/0xE/0xF positive, 0xB negative.
    buf[0] = (byte) 0xF1;
    buf[1] = (byte) 0xA2;
    assertEquals(12L, CblCodec.getZonedLong(buf, 0, 2, 1, CblEncoding.IBM_037));
    org.junit.jupiter.api.Assertions.assertTrue(
        CblCodec.isZonedNumeric(buf, 0, 2, 1, CblEncoding.IBM_037));
    buf[1] = (byte) 0xE3;
    assertEquals(13L, CblCodec.getZonedLong(buf, 0, 2, 1, CblEncoding.IBM_037));
    buf[1] = (byte) 0xB4;
    assertEquals(-14L, CblCodec.getZonedLong(buf, 0, 2, 1, CblEncoding.IBM_037));
    org.junit.jupiter.api.Assertions.assertTrue(
        CblCodec.isZonedNumeric(buf, 0, 2, 1, CblEncoding.IBM_037));

    // ASCII explicit '{' (+0) decode
    CblCodec.putAlpha(buf, 0, 3, "01{");
    assertEquals(10L, CblCodec.getZonedLong(buf, 0, 3, 1));
    assertEquals(new BigDecimal("1.0"), CblCodec.getZonedDec(buf, 0, 2, 1, 1));

    // Invalid EBCDIC zoned byte (ASCII '1' = 0x31 is NOT an EBCDIC digit)
    buf[0] = 0x31;
    buf[1] = (byte) 0xF2;
    org.junit.jupiter.api.Assertions.assertFalse(
        CblCodec.isZonedNumeric(buf, 0, 2, 0, CblEncoding.IBM_1047));

    // *ToAlpha must remain raw byte-preserving Latin-1 (not EBCDIC-transcoded).
    String comp3Raw = CblCodec.comp3LongToAlpha(3, true, 123L);
    assertEquals(2, comp3Raw.length());
    assertEquals(0x12, comp3Raw.charAt(0));
    assertEquals(0x3C, comp3Raw.charAt(1));

    // putRawAlpha copies raw binary bytes verbatim, pads tail with padByte, and truncates safely.
    byte[] rawDst = new byte[5];
    CblCodec.putRawAlpha(rawDst, 1, 4, comp3Raw, CblEncoding.IBM_037.spaceByte());
    assertEquals((byte) 0x00, rawDst[0]);
    assertEquals((byte) 0x12, rawDst[1]);
    assertEquals((byte) 0x3C, rawDst[2]);
    assertEquals((byte) 0x40, rawDst[3]);
    assertEquals((byte) 0x40, rawDst[4]);

    byte[] truncDst = new byte[1];
    CblCodec.putRawAlpha(truncDst, 0, 1, comp3Raw, (byte) 0x40);
    assertEquals((byte) 0x12, truncDst[0]);
  }

  @Test
  void putAlphaRejectsNonLatin1CharactersAcrossEncodings() {
    byte[] buf = new byte[8];
    assertThrows(IllegalArgumentException.class, () -> CblCodec.putAlpha(buf, 0, 4, "A\u20AC"));
    assertThrows(
        IllegalArgumentException.class, () -> CblCodec.putAlpha(buf, 0, 4, "A\u0100", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblCodec.putAlpha(buf, 0, 4, "A\u20AC", CblEncoding.ASCII));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblCodec.putAlpha(buf, 0, 4, "A\u0100", CblEncoding.IBM_1047));
    // Full Latin-1 range 0x00..0xFF remains accepted.
    CblCodec.putAlpha(buf, 0, 3, "\u0000A\u00FF", CblEncoding.ASCII);
    assertEquals(0x00, buf[0] & 0xFF);
    assertEquals('A', buf[1] & 0xFF);
    assertEquals(0xFF, buf[2] & 0xFF);
  }

  @Test
  void zonedToAlphaOverloadsHonorEncodingAndPreserveAsciiCompatibility() {
    byte[] buf = new byte[16];
    for (int signMode = 0; signMode <= 4; signMode++) {
      long longVal = signMode == 0 ? 1230L : -1230L;
      String legacyLong = CblCodec.zonedLongToAlpha(4, signMode, longVal);
      assertEquals(legacyLong, CblCodec.zonedLongToAlpha(4, signMode, longVal, null));
      assertEquals(legacyLong, CblCodec.zonedLongToAlpha(4, signMode, longVal, CblEncoding.ASCII));

      String ebcdicLong = CblCodec.zonedLongToAlpha(4, signMode, longVal, CblEncoding.IBM_1047);
      int byteLen = 4 + (signMode == 3 || signMode == 4 ? 1 : 0);
      assertEquals(byteLen, ebcdicLong.length());
      CblCodec.putRawAlpha(buf, 0, byteLen, ebcdicLong, CblEncoding.IBM_1047.spaceByte());
      assertEquals(longVal, CblCodec.getZonedLong(buf, 0, 4, signMode, CblEncoding.IBM_1047));

      BigDecimal decVal = signMode == 0 ? new BigDecimal("12.34") : new BigDecimal("-12.34");
      String legacyDec = CblCodec.zonedDecToAlpha(2, 2, signMode, decVal);
      assertEquals(legacyDec, CblCodec.zonedDecToAlpha(2, 2, signMode, decVal, null));
      assertEquals(legacyDec, CblCodec.zonedDecToAlpha(2, 2, signMode, decVal, CblEncoding.ASCII));

      String ebcdicDec = CblCodec.zonedDecToAlpha(2, 2, signMode, decVal, CblEncoding.IBM_037);
      assertEquals(byteLen, ebcdicDec.length());
      CblCodec.putRawAlpha(buf, 0, byteLen, ebcdicDec, CblEncoding.IBM_037.spaceByte());
      assertEquals(decVal, CblCodec.getZonedDec(buf, 0, 2, 2, signMode, CblEncoding.IBM_037));
    }

    // Verify exact raw EBCDIC zoned bytes for trailing overpunch (-1230 -> F1 F2 F3 D0)
    // and trailing separate (-12.34 -> F1 F2 F3 F4 60).
    String rawNegOverpunch = CblCodec.zonedLongToAlpha(4, 1, -1230L, CblEncoding.IBM_1047);
    assertEquals("\u00F1\u00F2\u00F3\u00D0", rawNegOverpunch);
    String rawNegSeparate =
        CblCodec.zonedDecToAlpha(2, 2, 3, new BigDecimal("-12.34"), CblEncoding.IBM_037);
    assertEquals("\u00F1\u00F2\u00F3\u00F4\u0060", rawNegSeparate);
  }

  @Test
  void getAlphaAndPutRawAlphaValidateBoundsAndLatin1Atomically() {
    byte[] sentinel = new byte[] {10, 20, 30, 40};
    byte[] buf = sentinel.clone();

    assertThrows(NullPointerException.class, () -> CblCodec.getAlpha(null, 0, 0));
    assertThrows(IndexOutOfBoundsException.class, () -> CblCodec.getAlpha(buf, -1, 0));
    assertThrows(IndexOutOfBoundsException.class, () -> CblCodec.getAlpha(buf, buf.length + 1, 0));
    assertThrows(IndexOutOfBoundsException.class, () -> CblCodec.getAlpha(buf, 0, -1));
    assertThrows(IndexOutOfBoundsException.class, () -> CblCodec.getAlpha(buf, 2, 3));
    assertThrows(
        IndexOutOfBoundsException.class, () -> CblCodec.getAlpha(buf, Integer.MAX_VALUE, 1));
    assertEquals("", CblCodec.getAlpha(buf, buf.length, 0));

    assertThrows(NullPointerException.class, () -> CblCodec.putRawAlpha(null, 0, 0, "A", (byte) 0));
    assertThrows(
        NullPointerException.class, () -> CblCodec.putRawAlpha(buf, 0, 0, null, (byte) 0x20));
    org.junit.jupiter.api.Assertions.assertArrayEquals(sentinel, buf);
    assertThrows(
        IndexOutOfBoundsException.class, () -> CblCodec.putRawAlpha(buf, -1, 1, "A", (byte) 0x20));
    assertThrows(
        IndexOutOfBoundsException.class, () -> CblCodec.putRawAlpha(buf, 3, 2, "AB", (byte) 0x20));
    assertThrows(
        IndexOutOfBoundsException.class,
        () -> CblCodec.putRawAlpha(buf, Integer.MAX_VALUE, 1, "A", (byte) 0x20));
    org.junit.jupiter.api.Assertions.assertArrayEquals(sentinel, buf);

    // Non-Latin-1 character must fail atomically before mutating any byte of buf.
    assertThrows(
        IllegalArgumentException.class,
        () -> CblCodec.putRawAlpha(buf, 0, 4, "A\u20AC", (byte) 0x20));
    org.junit.jupiter.api.Assertions.assertArrayEquals(sentinel, buf);

    // Valid empty slice at end of buffer leaves buf untouched.
    CblCodec.putRawAlpha(buf, buf.length, 0, "AB", (byte) 0x20);
    org.junit.jupiter.api.Assertions.assertArrayEquals(sentinel, buf);
  }

  @Test
  void isZonedNumericReturnsFalseOnNullOrOutOfBoundsSlicesAndComp3MatchesIbm64() {
    byte[] asciiBuf = new byte[] {'1', '2', '3', '+'};
    byte[] ebcdicBuf = new byte[] {(byte) 0xF1, (byte) 0xF2, (byte) 0xF3, 0x4E};

    for (CblEncoding enc : new CblEncoding[] {null, CblEncoding.ASCII, CblEncoding.IBM_1047}) {
      byte[] src = (enc != null && enc.isEbcdic()) ? ebcdicBuf : asciiBuf;
      org.junit.jupiter.api.Assertions.assertTrue(CblCodec.isZonedNumeric(src, 0, 3, 0, enc));
      org.junit.jupiter.api.Assertions.assertTrue(CblCodec.isZonedNumeric(src, 0, 3, 3, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(null, 0, 3, 0, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(src, -1, 2, 0, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(src, 0, 0, 0, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(src, 0, 0, 3, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(src, 2, 3, 0, enc));
      org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isZonedNumeric(src, 1, 3, 3, enc));
      org.junit.jupiter.api.Assertions.assertFalse(
          CblCodec.isZonedNumeric(src, Integer.MAX_VALUE, 1, 0, enc));
    }

    // IBM Enterprise COBOL 6.4 NUMPROC(NOPFD) COMP-3 IS NUMERIC rules:
    // - Unsigned accepts ONLY 0x0F sign nibble (not 0xA/0xC/0xE or negative 0xB/0xD).
    // - Signed accepts 0x0A..0x0F.
    // - Unused leftmost high nibble on even-digit COMP-3 is ignored (even non-zero or 0xA..0xF).
    for (int sign = 0x00; sign <= 0x0F; sign++) {
      byte[] oddPacked = new byte[] {0x12, (byte) (0x30 | sign)};
      boolean expectSigned = sign >= 0x0A;
      boolean expectUnsigned = sign == 0x0F;
      assertEquals(expectSigned, CblCodec.isValidComp3(oddPacked, 0, 3, true));
      assertEquals(expectUnsigned, CblCodec.isValidComp3(oddPacked, 0, 3, false));
    }

    // Even-digit COMP-3 (4 digits -> 3 bytes): leftmost high nibble is unused and ignored.
    org.junit.jupiter.api.Assertions.assertTrue(
        CblCodec.isValidComp3(new byte[] {(byte) 0xF1, 0x23, 0x4C}, 0, 4, true));
    org.junit.jupiter.api.Assertions.assertTrue(
        CblCodec.isValidComp3(new byte[] {(byte) 0xA1, 0x23, 0x4F}, 0, 4, false));
    org.junit.jupiter.api.Assertions.assertFalse(
        CblCodec.isValidComp3(new byte[] {(byte) 0xA1, 0x23, 0x4C}, 0, 4, false));
    // Invalid digit nibble (0xA) in an active digit position is still rejected.
    org.junit.jupiter.api.Assertions.assertFalse(
        CblCodec.isValidComp3(new byte[] {0x0A, 0x23, 0x4F}, 0, 4, false));
    // Null, OOB, zero-digit, and overflow guards return false.
    org.junit.jupiter.api.Assertions.assertFalse(CblCodec.isValidComp3(null, 0, 3, true));
    org.junit.jupiter.api.Assertions.assertFalse(
        CblCodec.isValidComp3(new byte[] {0x12, 0x3F}, 0, 0, false));
    org.junit.jupiter.api.Assertions.assertFalse(
        CblCodec.isValidComp3(new byte[] {0x12, 0x3F}, Integer.MAX_VALUE, 3, false));
  }
}
