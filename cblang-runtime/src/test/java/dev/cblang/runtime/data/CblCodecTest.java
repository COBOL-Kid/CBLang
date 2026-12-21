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
}
