package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CblDataTest {

  @Test
  void alphaFormattingAndComparison() {
    assertEquals("HI   ", CblData.fixAlpha("HI", 5));
    assertEquals("ABC", CblData.fixAlpha("ABCDEF", 3));
    assertEquals(0, CblData.cmpAlpha("HI", "HI   "));
    assertEquals(0, CblData.cmpAlpha("", "   "));
    assertEquals('A' - 'B', CblData.cmpAlpha("A", "B"));
    assertEquals("0042  ", CblData.intToAlpha(-42L, 4, 6));
    assertEquals("0042", CblData.decIntToAlpha(new BigDecimal("-42.99"), 4, 4));
  }

  @Test
  void numericTruncationRoundingAndSizeErrorChecks() {
    assertEquals(345L, CblData.fixLong(12345L, 1000L, true));
    assertEquals(42L, CblData.fixLong(-42L, 1000L, false));
    assertEquals(123L, CblData.decToLong(new BigDecimal("123.99"), 1000L, true));
    assertEquals(124L, CblData.decToLongRound(new BigDecimal("123.50"), 1000L, true));
    assertEquals(1L, CblData.decToLongRound(new BigDecimal("0.5"), 1000L, true));

    assertEquals(new BigDecimal("23.45"), CblData.fixDec(new BigDecimal("123.459"), 2, 2, true));
    assertEquals(new BigDecimal("0.01"), CblData.fixDecRound(new BigDecimal("0.005"), 2, 2, true));
    assertEquals("0042", CblData.fmtLong(42L, 4));
    assertEquals("-0042", CblData.fmtLong(-42L, 4));
    assertEquals(".25", CblData.fmtDec(new BigDecimal("0.25"), 0, 2));
    assertEquals("-007.25", CblData.fmtDec(new BigDecimal("-7.25"), 3, 2));

    assertEquals(99L, CblData.checkDecToLong(new BigDecimal("99.4"), 2, true, true));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.checkDecToLong(new BigDecimal("99.5"), 2, true, true));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.checkFixDec(new BigDecimal("100.00"), 2, 2, true, false));
    assertThrows(ArithmeticException.class, () -> CblData.checkFloat(Float.POSITIVE_INFINITY));
    assertThrows(ArithmeticException.class, () -> CblData.checkDouble(Double.NaN));
  }

  @Test
  void powDivParseSubscriptAndControlFlowSingletons() {
    assertEquals(new BigDecimal("8"), CblData.pow(new BigDecimal("2"), new BigDecimal("3")));
    assertThrows(
        ArithmeticException.class, () -> CblData.pow(BigDecimal.ZERO, new BigDecimal("-1")));
    assertThrows(ArithmeticException.class, () -> CblData.divDouble(1.0, 0.0));
    assertEquals(2.5d, CblData.divDouble(5.0, 2.0));
    assertEquals(new BigDecimal("12.5"), CblData.parseDec("  12.5 "));
    assertEquals(BigDecimal.ZERO, CblData.parseDec("not-a-number"));

    assertEquals(0, CblData.idxCheck(1L, 5));
    assertEquals(4, CblData.idxCheck(5L, 5));
    assertThrows(IndexOutOfBoundsException.class, () -> CblData.idxCheck(0L, 5));
    assertThrows(IndexOutOfBoundsException.class, () -> CblData.idxCheck(6L, 5));

    assertSame(CblStopRun.INSTANCE, CblStopRun.INSTANCE);
    assertEquals(0, CblStopRun.INSTANCE.getStackTrace().length);
    assertSame(CblExitSection.INSTANCE, CblExitSection.INSTANCE);
    assertEquals(0, CblExitSection.INSTANCE.getStackTrace().length);
  }
}
