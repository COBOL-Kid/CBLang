package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    assertEquals(BigDecimal.ZERO, CblData.fixDecRound(new BigDecimal("1E+999999999"), 3, 0, false));
    assertEquals(BigDecimal.ZERO, CblData.fixDecRound(new BigDecimal("1E-999999999"), 3, 0, false));
    assertEquals(new BigDecimal("-2"), CblData.fixDecRound(new BigDecimal("-1001.5"), 3, 0, true));
    assertEquals("0042", CblData.fmtLong(42L, 4));
    assertEquals("-0042", CblData.fmtLong(-42L, 4));
    assertEquals(".25", CblData.fmtDec(new BigDecimal("0.25"), 0, 2));
    assertEquals("-.25", CblData.fmtDec(new BigDecimal("-0.25"), 0, 2));
    assertEquals(".00", CblData.fmtDec(BigDecimal.ZERO, 0, 2));
    assertEquals("123.45", CblData.fmtDec(new BigDecimal("123.45"), 0, 2));
    assertEquals("-127.99", CblData.fmtDec(new BigDecimal("-127.99"), 0, 2));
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

  @Test
  void scaledNumericHelpersCmpDoubleAndControlFlowSignals() {
    assertEquals(2300L, CblData.fixScaledLong(12345L, 2, 2, false));
    assertEquals(2300L, CblData.fixScaledLong(-12345L, 2, 2, false));
    assertEquals(-2300L, CblData.fixScaledLong(-12345L, 2, 2, true));

    // Positive pScale (e.g. PIC 99PP)
    assertEquals(
        0,
        new java.math.BigDecimal("2300")
            .compareTo(
                CblData.fixScaledDec(new java.math.BigDecimal("12345.6"), 2, 2, false, false)));
    assertEquals(
        0,
        new java.math.BigDecimal("2300")
            .compareTo(
                CblData.checkFixScaledDec(new java.math.BigDecimal("2345"), 2, 2, false, false)));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.checkFixScaledDec(new java.math.BigDecimal("12345"), 2, 2, false, false));

    // Negative pScale (e.g. PIC VP(2)99)
    assertEquals(
        0,
        new java.math.BigDecimal("0.0023")
            .compareTo(
                CblData.fixScaledDec(new java.math.BigDecimal("0.01234"), 2, -2, false, false)));
    assertEquals(
        0,
        new java.math.BigDecimal("0.0023")
            .compareTo(
                CblData.checkFixScaledDec(
                    new java.math.BigDecimal("0.0023"), 2, -2, false, false)));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.checkFixScaledDec(new java.math.BigDecimal("0.0123"), 2, -2, false, false));

    assertEquals(0, CblData.cmpDouble(-0.0d, 0.0d));
    assertEquals(0, CblData.cmpDouble(0.0d, -0.0d));
    assertTrue(CblData.cmpDouble(-2.5d, 1.5d) < 0);
    assertTrue(CblData.cmpDouble(2.5d, 1.5d) > 0);
    assertEquals(0, CblData.cmpDouble(1.5d, 1.5d));
    assertNotEquals(0, CblData.cmpDouble(Double.NaN, 0.0d));
    assertNotEquals(0, CblData.cmpDouble(0.0d, Double.NaN));
    assertNotEquals(0, CblData.cmpDouble(Double.NaN, Double.NaN));
    assertNotEquals(0, CblData.cmpDouble(Double.POSITIVE_INFINITY, Double.NaN));
    assertNotEquals(0, CblData.cmpDouble(Double.NaN, Double.NEGATIVE_INFINITY));
    org.junit.jupiter.api.Assertions.assertInstanceOf(
        CblControlFlowSignal.class, CblStopRun.INSTANCE);
    org.junit.jupiter.api.Assertions.assertInstanceOf(
        CblControlFlowSignal.class, CblExitSection.INSTANCE);
  }

  @Test
  void figurativeComparisonExpandsPatternAndHandlesFigToFig() {
    assertEquals(0, CblData.cmpAlphaFigurative(" A", ""));
    assertEquals(0, CblData.cmpAlphaToFigurative("", " A"));
    assertTrue(CblData.cmpAlphaFigurative("AB", "") > 0);
    assertTrue(CblData.cmpAlphaToFigurative("", "AB") < 0);
    assertEquals(CblData.cmpAlphaFigurative("AB", ""), -CblData.cmpAlphaToFigurative("", "AB"));
    assertTrue(CblData.cmpAlphaFigurative(" A", "  ") > 0);
    assertEquals(CblData.cmpAlphaFigurative(" A", "  "), -CblData.cmpAlphaToFigurative("  ", " A"));

    assertEquals(0, CblData.cmpAlphaFigurative("AB", "A"));
    assertEquals(0, CblData.cmpAlphaToFigurative("A", "AB"));
    assertEquals(0, CblData.cmpAlphaFigurative("ABA", "AB"));
    assertEquals(0, CblData.cmpAlphaToFigurative("AB", "ABA"));
    assertEquals(0, CblData.cmpAlphaFigurative("ABABAB", "ABAB"));
    assertTrue(CblData.cmpAlphaFigurative("AB", "AC") < 0);
    assertEquals(CblData.cmpAlphaFigurative("AB", "AC"), -CblData.cmpAlphaToFigurative("AC", "AB"));

    assertEquals(0, CblData.cmpAlphaFigurative("A ", "A"));
    assertEquals(0, CblData.cmpAlphaToFigurative("A", "A "));
    assertEquals(0, CblData.cmpAlphaFigurative("  ", ""));
    assertEquals(0, CblData.cmpAlphaToFigurative("", "  "));
    assertEquals(0, CblData.cmpAlphaFigurative("AB", "ABABA"));
    assertEquals(0, CblData.cmpAlphaFigurative("", ""));
    assertEquals(0, CblData.cmpAlphaFigurative(null, ""));
    assertTrue(CblData.cmpAlphaFigurative(null, "A") < 0);
    assertEquals(CblData.cmpAlphaFigurative(null, "A"), -CblData.cmpAlphaToFigurative("A", null));

    assertEquals(0, CblData.cmpFigurativeToFigurative("0", "00"));
    assertEquals(0, CblData.cmpFigurativeToFigurative(" ", "  "));
    assertTrue(CblData.cmpFigurativeToFigurative(" ", " A") < 0);
    assertEquals(
        CblData.cmpFigurativeToFigurative(" ", " A"),
        -CblData.cmpFigurativeToFigurative(" A", " "));
    assertEquals('B' - 'A', CblData.cmpFigurativeToFigurative("AB", "ABA"));
    assertEquals(0, CblData.cmpFigurativeToFigurative("AB", "ABAB"));
    assertEquals(0, CblData.cmpFigurativeToFigurative("\"", "\"\"\""));
    assertTrue(CblData.cmpFigurativeToFigurative("", " A") < 0);
    assertEquals(0, CblData.cmpFigurativeToFigurative("", null));
    assertTrue(CblData.cmpFigurativeToFigurative("\u0000", "\u00ff\u00ff") < 0);
    // Large periodic patterns (L * R > Integer.MAX_VALUE) must compare in O(L + R) without
    // overflow.
    assertEquals(0, CblData.cmpFigurativeToFigurative("A".repeat(46341), "A".repeat(46342)));
    assertTrue(
        CblData.cmpFigurativeToFigurative("A".repeat(46340) + "B", "A".repeat(46341) + "C") > 0);
  }

  @Test
  void collationOverloadsForFigurativeComparisons() {
    CblCollation ebcdic = CblCollation.ebcdic();
    // In EBCDIC, lowercase < uppercase < digits (opposite of ASCII where digits < uppercase).
    assertTrue(CblData.cmpAlphaFigurative("A", "11", ebcdic) < 0);
    assertTrue(CblData.cmpAlphaToFigurative("11", "A", ebcdic) > 0);
    assertEquals(
        CblData.cmpAlphaFigurative("A", "11", ebcdic),
        -CblData.cmpAlphaToFigurative("11", "A", ebcdic));
    assertTrue(CblData.cmpFigurativeToFigurative("A", "1", ebcdic) < 0);
    assertTrue(CblData.cmpFigurativeToFigurative("a", "A", ebcdic) < 0);
    assertEquals(0, CblData.cmpFigurativeToFigurative("AB", "ABAB", ebcdic));
    assertTrue(CblData.cmpFigurativeToFigurative("", "A", ebcdic) < 0);
    assertEquals(0, CblData.cmpFigurativeToFigurative(null, " ", ebcdic));

    // Custom collation with ALSO equivalence and custom ordering ('Z' before 'A'/'a').
    CblCollation custom =
        CblCollation.custom(
            CblEncoding.ASCII,
            java.util.List.of(
                new CblCollation.SingleChar('Z'),
                new CblCollation.Also(
                    java.util.List.of(
                        new CblCollation.SingleChar('A'), new CblCollation.SingleChar('a')))));
    assertEquals(0, CblData.cmpAlphaFigurative("A", "aAa", custom));
    assertEquals(0, CblData.cmpAlphaToFigurative("aAa", "A", custom));
    assertEquals(0, CblData.cmpFigurativeToFigurative("A", "a", custom));
    assertTrue(CblData.cmpAlphaFigurative("Z", "AA", custom) < 0);
    assertTrue(CblData.cmpAlphaToFigurative("AA", "Z", custom) > 0);
    assertTrue(CblData.cmpFigurativeToFigurative("Z", "A", custom) < 0);
    assertTrue(CblData.cmpFigurativeToFigurative("AB", "aZ", custom) > 0);

    // Null and standard1 (native ASCII) collations match 2-arg ASCII overloads.
    assertTrue(CblData.cmpAlphaFigurative("A", "11", null) > 0);
    assertTrue(CblData.cmpAlphaToFigurative("11", "A", CblCollation.standard1()) < 0);
    assertTrue(CblData.cmpFigurativeToFigurative("A", "1", null) > 0);
    assertTrue(CblData.cmpFigurativeToFigurative("A", "1", CblCollation.standard1()) > 0);
  }

  @Test
  void clampsBigDecimalAndLongAndFixesAlphaTruncationAndComp5Unsigned() {
    assertEquals(Long.MAX_VALUE, CblData.clampToLong(new BigDecimal("99999999999999999999")));
    assertEquals(Long.MIN_VALUE, CblData.clampToLong(new BigDecimal("-99999999999999999999")));
    assertEquals(42L, CblData.clampToLong(new BigDecimal("42.9")));
    assertEquals(Integer.MAX_VALUE, CblData.clampToInt(Long.MAX_VALUE));
    assertEquals(Integer.MIN_VALUE, CblData.clampToInt(Long.MIN_VALUE));

    // intToAlpha / decIntToAlpha right-truncate when digits exceed target width m.
    assertEquals("123", CblData.intToAlpha(12345L, 5, 3));
    assertEquals("123", CblData.decIntToAlpha(new BigDecimal("12345"), 5, 3));

    assertThrows(
        ArithmeticException.class,
        () -> CblData.decToComp5Long(new BigDecimal("9223372036854775808"), 8, false, false));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.decToComp5Long(new BigDecimal("18446744073709551616"), 8, false, false));
    assertEquals(
        Long.MAX_VALUE,
        CblData.decToComp5Long(BigDecimal.valueOf(Long.MAX_VALUE), 8, false, false));
    assertEquals(Long.MIN_VALUE, CblData.fixComp5Long(Long.MIN_VALUE, 8, true));
    assertThrows(ArithmeticException.class, () -> CblData.fixComp5Long(Long.MIN_VALUE, 8, false));
    assertEquals(0L, CblData.fixComp5Long(Long.MIN_VALUE, 4, false));

    // CblCodec.isValidComp3 follows IBM 6.4 NUMPROC(NOPFD): ignores unused even-digit high nibble
    // and requires 0x0F for unsigned COMP-3 while accepting 0x0A..0x0F for signed.
    byte[] validPacked = new byte[3];
    CblCodec.putComp3Long(validPacked, 0, 4, true, -1234L);
    assertTrue(CblCodec.isValidComp3(validPacked, 0, 4, true));
    assertFalse(CblCodec.isValidComp3(validPacked, 0, 4, false));
    assertTrue(CblCodec.isValidComp3(new byte[] {0x12, 0x34, 0x5C}, 0, 4, true));
    assertFalse(CblCodec.isValidComp3(new byte[] {0x12, 0x34, 0x5C}, 0, 4, false));
    assertTrue(CblCodec.isValidComp3(new byte[] {0x12, 0x34, 0x5F}, 0, 4, false));
    assertFalse(CblCodec.isValidComp3(new byte[] {0x0A, 0x34, 0x5C}, 0, 4, true));
  }

  @Test
  void fractionalComp5AppliesNativeCapacityToTheUnscaledInteger() {
    assertEquals(
        new BigDecimal("327.67"),
        CblData.fixComp5Dec(new BigDecimal("327.679"), 2, 2, true, false));
    assertEquals(
        new BigDecimal("-327.68"),
        CblData.fixComp5Dec(new BigDecimal("327.679"), 2, 2, true, true));
    assertEquals(
        new BigDecimal("92233720368547758.07"),
        CblData.fixComp5Dec(new BigDecimal("-92233720368547758.079"), 8, 2, false, false));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.fixComp5Dec(new BigDecimal("92233720368547758.079"), 8, 2, false, true));
    assertEquals(10000L, CblData.checkDecToComp5Long(BigDecimal.valueOf(10000), 2, true, false));
  }

  @Test
  void handlesExtremeExponentsWithoutOomInComp5AndPScaledHelpers() {
    BigDecimal huge = new BigDecimal("1E+999999999");
    BigDecimal tiny = new BigDecimal("1E-999999999");

    assertEquals(0L, CblData.decToComp5Long(huge, 4, true, false));
    assertThrows(ArithmeticException.class, () -> CblData.decToComp5Long(huge, 8, false, true));
    assertEquals(0L, CblData.decToComp5Long(tiny, 4, true, false));
    assertEquals(0L, CblData.decToComp5Long(tiny, 4, true, true));
    assertThrows(
        ArithmeticException.class, () -> CblData.checkDecToComp5Long(huge, 8, true, false));
    assertEquals(0L, CblData.checkDecToComp5Long(tiny, 8, true, true));
    assertEquals(
        new BigDecimal("0.00"),
        CblData.fixComp5Dec(
            BigDecimal.ONE.scaleByPowerOfTen(Integer.MAX_VALUE), 2, 2, true, false));

    assertEquals(BigDecimal.ZERO, CblData.fixScaledDec(huge, 2, 2, false, false));
    assertEquals(BigDecimal.ZERO, CblData.fixScaledDec(tiny, 2, 2, false, true));
    assertEquals(new BigDecimal("0.0000"), CblData.fixScaledDec(huge, 2, -2, false, false));
    assertEquals(new BigDecimal("0.0000"), CblData.fixScaledDec(tiny, 2, -2, false, true));
    assertThrows(
        ArithmeticException.class, () -> CblData.checkFixScaledDec(huge, 2, 2, false, false));
    assertThrows(
        ArithmeticException.class, () -> CblData.checkFixScaledDec(huge, 2, -2, false, false));
    assertEquals(BigDecimal.ZERO, CblData.checkFixScaledDec(tiny, 2, 2, false, true));
    assertEquals(new BigDecimal("0.0000"), CblData.checkFixScaledDec(tiny, 2, -2, false, true));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.checkFixScaledDec(new BigDecimal("0.01"), 2, -2, false, false));
    assertEquals(
        new BigDecimal("0.0099"),
        CblData.checkFixScaledDec(new BigDecimal("0.00999"), 2, -2, false, false));
  }

  @Test
  void clampsExtremeExponentsParsesSeparateSignsAndCachesExitSections() {
    BigDecimal huge = new BigDecimal("1E+999999999");
    BigDecimal negHuge = new BigDecimal("-1E+999999999");
    BigDecimal tiny = new BigDecimal("1E-999999999");
    BigDecimal negTiny = new BigDecimal("-1E-999999999");

    assertEquals(Long.MAX_VALUE, CblData.clampToLong(huge));
    assertEquals(Long.MIN_VALUE, CblData.clampToLong(negHuge));
    assertEquals(0L, CblData.clampToLong(tiny));
    assertEquals(0L, CblData.clampToLong(negTiny));
    assertEquals(0L, CblData.clampToLong(null));

    assertEquals("0000", CblData.decIntToAlpha(huge, 4, 4));
    assertEquals("0000  ", CblData.decIntToAlpha(negHuge, 4, 6));
    assertEquals("0000", CblData.decIntToAlpha(tiny, 4, 4));
    assertEquals("0000", CblData.decIntToAlpha(new BigDecimal("12E+5"), 4, 4));
    assertEquals("3456", CblData.decIntToAlpha(new BigDecimal("123456"), 4, 4));

    assertEquals(new BigDecimal("42"), CblData.parseSeparateSignDec("+042", true));
    assertEquals(new BigDecimal("-42"), CblData.parseSeparateSignDec("-042", true));
    assertEquals(new BigDecimal("-42.5"), CblData.parseSeparateSignDec("  - 042.5 ", true));
    assertEquals(new BigDecimal("42"), CblData.parseSeparateSignDec("042", true));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec("+", true));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec("   ", true));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec(null, true));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec("-abc", true));

    assertEquals(new BigDecimal("42"), CblData.parseSeparateSignDec("042+", false));
    assertEquals(new BigDecimal("-42"), CblData.parseSeparateSignDec("042-", false));
    assertEquals(new BigDecimal("-42.5"), CblData.parseSeparateSignDec(" 042.5 - ", false));
    assertEquals(new BigDecimal("42"), CblData.parseSeparateSignDec("042", false));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec(" - ", false));
    assertEquals(BigDecimal.ZERO, CblData.parseSeparateSignDec("abc-", false));

    assertEquals(-1, CblExitSection.INSTANCE.sectionIndex());
    assertSame(CblExitSection.INSTANCE, CblExitSection.forSection(-1));
    for (int i = 0; i < 64; i++) {
      CblExitSection sec = CblExitSection.forSection(i);
      assertSame(sec, CblExitSection.forSection(i));
      assertEquals(i, sec.sectionIndex());
      assertEquals(0, sec.getStackTrace().length);
    }
    CblExitSection uncached = CblExitSection.forSection(64);
    assertEquals(64, uncached.sectionIndex());
    assertEquals(0, uncached.getStackTrace().length);
  }

  @Test
  void exactComputeDivAndPowPreserveWideValuesWithBoundedFallbacksAndCheckedZeroPowZero() {
    BigDecimal n18 = new BigDecimal("999999999999999999");
    BigDecimal sq = n18.multiply(n18);
    assertEquals(0, sq.compareTo(CblData.div(sq, BigDecimal.ONE)));
    assertEquals(0, sq.compareTo(CblData.pow(n18, BigDecimal.valueOf(2))));
    assertEquals(0, BigDecimal.ZERO.compareTo(CblData.div(sq, BigDecimal.ONE).subtract(sq)));
    assertEquals(
        0, BigDecimal.ZERO.compareTo(CblData.pow(n18, BigDecimal.valueOf(2)).subtract(sq)));

    BigDecimal n40 = new BigDecimal("1234567890123456789012345678901234567890");
    assertEquals(0, n40.compareTo(CblData.div(n40, BigDecimal.ONE)));
    assertEquals(0, n40.compareTo(CblData.pow(n40, BigDecimal.ONE)));
    assertEquals(0, n40.negate().compareTo(CblData.div(n40, BigDecimal.ONE.negate())));
    assertEquals(
        0,
        new BigDecimal("617283945061728394506172839450617283945")
            .compareTo(CblData.div(n40, BigDecimal.TWO)));

    BigDecimal f40 = new BigDecimal("1.234567890123456789012345678901234567890");
    assertEquals(0, f40.compareTo(CblData.div(f40, BigDecimal.ONE)));
    assertEquals(0, f40.compareTo(CblData.pow(f40, BigDecimal.ONE)));

    // Exact negative integer powers and reciprocals within the exact precision budget.
    BigDecimal twoPow100 = BigDecimal.TWO.pow(100);
    assertEquals(
        0, twoPow100.compareTo(CblData.pow(new BigDecimal("0.5"), BigDecimal.valueOf(-100))));
    BigDecimal invTwoPow100 = CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(-100));
    assertEquals(0, BigDecimal.ONE.compareTo(invTwoPow100.multiply(twoPow100)));

    // Exact 2048-digit boundary for positive powers and exact reciprocals (including 5 ** -4000).
    BigDecimal p2_3400 = CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(3400));
    BigDecimal p2_1700 = CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(1700));
    assertEquals(1024, p2_3400.precision());
    assertEquals(0, BigDecimal.ZERO.compareTo(p2_3400.subtract(p2_1700.multiply(p2_1700))));
    assertEquals(1205, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(4000)).precision());
    assertEquals(2048, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(6800)).precision());
    assertEquals(2048, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(6803)).precision());
    assertEquals(34, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(6804)).precision());
    BigDecimal inv5_4000 = CblData.pow(BigDecimal.valueOf(5), BigDecimal.valueOf(-4000));
    assertEquals(1205, inv5_4000.precision());
    assertEquals(0, BigDecimal.TWO.pow(4000).movePointLeft(4000).compareTo(inv5_4000));
    assertEquals(2048, CblData.pow(BigDecimal.valueOf(5), BigDecimal.valueOf(-6803)).precision());
    assertEquals(34, CblData.pow(BigDecimal.valueOf(5), BigDecimal.valueOf(-6804)).precision());
    assertEquals(2048, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(-2930)).precision());
    assertEquals(34, CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(-2931)).precision());
    assertEquals(34, CblData.pow(BigDecimal.valueOf(3), BigDecimal.valueOf(-100)).precision());
    assertEquals(56, CblData.pow(n40, BigDecimal.valueOf(-1)).precision());

    // Non-terminating division uses DECIMAL128 for ordinary operands and scales up for wide ones.
    BigDecimal oneThird = CblData.div(BigDecimal.ONE, BigDecimal.valueOf(3));
    assertEquals(34, oneThird.precision());
    BigDecimal wideNonTerm = CblData.div(n40.add(BigDecimal.ONE), BigDecimal.valueOf(3));
    assertEquals(56, wideNonTerm.precision());
    assertEquals(
        new BigDecimal("411522630041152263004115226300411522630"),
        wideNonTerm.setScale(0, java.math.RoundingMode.DOWN));
    assertThrows(ArithmeticException.class, () -> CblData.div(BigDecimal.ONE, BigDecimal.ZERO));

    // Extreme power-of-10 and bounded non-power-of-10 exponents stay O(1)/O(log n).
    assertEquals(
        new BigDecimal("1E+999999999"),
        CblData.pow(BigDecimal.TEN, BigDecimal.valueOf(999_999_999L)));
    assertEquals(
        new BigDecimal("1E-999999999"),
        CblData.pow(BigDecimal.TEN, BigDecimal.valueOf(-999_999_999L)));
    assertEquals(
        new BigDecimal("1E-4000000"),
        CblData.pow(new BigDecimal("0.0001"), BigDecimal.valueOf(1_000_000L)));
    BigDecimal hugeTwo = CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(999_999_999L));
    assertEquals(34, hugeTwo.precision());
    assertTrue(hugeTwo.scale() < -300_000_000);
    BigDecimal tinyTwo = CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(-999_999_999L));
    assertEquals(34, tinyTwo.precision());
    assertTrue(tinyTwo.scale() > 300_000_000);
    assertThrows(
        ArithmeticException.class,
        () -> CblData.pow(BigDecimal.TWO, BigDecimal.valueOf(1_000_000_000L)));

    // Checked 0 ** 0 throws while unchecked 0 ** 0 remains 1.
    assertEquals(BigDecimal.ONE, CblData.pow(BigDecimal.ZERO, BigDecimal.ZERO));
    assertEquals(1.0d, CblData.powDouble(0.0d, 0.0d));
    assertThrows(
        ArithmeticException.class, () -> CblData.powChecked(BigDecimal.ZERO, BigDecimal.ZERO));
    assertThrows(
        ArithmeticException.class,
        () -> CblData.powChecked(new BigDecimal("0.00"), new BigDecimal("0.00")));
    assertThrows(ArithmeticException.class, () -> CblData.powDoubleChecked(0.0d, 0.0d));
    assertThrows(ArithmeticException.class, () -> CblData.powDoubleChecked(-0.0d, 0.0d));
    assertEquals(BigDecimal.ZERO, CblData.powChecked(BigDecimal.ZERO, BigDecimal.valueOf(5)));
    assertEquals(BigDecimal.ONE, CblData.powChecked(BigDecimal.valueOf(5), BigDecimal.ZERO));
    assertEquals(0.0d, CblData.powDoubleChecked(0.0d, 5.0d));
    assertEquals(1.0d, CblData.powDoubleChecked(5.0d, 0.0d));
  }

  @Test
  void floatAndDoubleToDecPreserveExactLargeIntegersAndOrdinaryScales() {
    assertEquals(new BigDecimal("0.1"), CblData.floatToDec(0.1f));
    assertEquals(new BigDecimal("1.0E7"), CblData.floatToDec(1.0E7f));
    assertEquals(new BigDecimal("33554448"), CblData.floatToDec(33554448.0f));
    assertEquals(new BigDecimal("-1073741824"), CblData.floatToDec(-0x1.0p30f));

    assertEquals(BigDecimal.valueOf(0.1d), CblData.doubleToDec(0.1d));
    assertEquals(new BigDecimal("1.0E15"), CblData.doubleToDec(1.0E15d));
    assertEquals(new BigDecimal("18014398509481992"), CblData.doubleToDec(18014398509481992.0d));
    assertEquals(new BigDecimal("-1152921504606846976"), CblData.doubleToDec(-0x1.0p60d));
    assertEquals(new BigDecimal("18446744073709551616"), CblData.doubleToDec(0x1.0p64d));

    assertThrows(ArithmeticException.class, () -> CblData.floatToDec(Float.NaN));
    assertThrows(ArithmeticException.class, () -> CblData.doubleToDec(Double.POSITIVE_INFINITY));
  }
}
