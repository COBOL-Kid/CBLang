package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
