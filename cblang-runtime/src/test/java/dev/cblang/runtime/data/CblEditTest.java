package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CblEditTest {

  @Test
  void formatFixedCurrencyAndZeroSuppression() {
    assertEquals(
        "$ 1,234.56", CblEdit.formatNumericEdited(new BigDecimal("1234.56"), "$ZZ,ZZ9.99", false));
    assertEquals("$     0.00", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$ZZ,ZZ9.99", false));
    assertEquals("          ", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$ZZ,ZZ9.99", true));
    assertEquals("  123", CblEdit.formatNumericEdited(123L, "ZZZZ9", false));
    assertEquals("     ", CblEdit.formatNumericEdited(0L, "ZZZZZ", false));
  }

  @Test
  void formatFloatingCurrencyAndSign() {
    assertEquals(
        "    $42.50", CblEdit.formatNumericEdited(new BigDecimal("42.50"), "$$$,$$9.99", false));
    assertEquals(
        "$12,345.67", CblEdit.formatNumericEdited(new BigDecimal("12345.67"), "$$$,$$9.99", false));
    assertEquals(
        "    -42.00", CblEdit.formatNumericEdited(new BigDecimal("-42.00"), "---,--9.99", false));
    assertEquals(
        "     42.00", CblEdit.formatNumericEdited(new BigDecimal("42.00"), "---,--9.99", false));
    assertEquals(
        "    +42.00", CblEdit.formatNumericEdited(new BigDecimal("42.00"), "+++,++9.99", false));
    assertEquals(
        "    -42.00", CblEdit.formatNumericEdited(new BigDecimal("-42.00"), "+++,++9.99", false));
  }

  @Test
  void formatCheckProtectionAndCreditDebitAndInsertions() {
    assertEquals(
        "*****7.50", CblEdit.formatNumericEdited(new BigDecimal("7.50"), "**,**9.99", false));
    assertEquals("***.**", CblEdit.formatNumericEdited(BigDecimal.ZERO, "***.**", false));
    assertEquals("*****.***", CblEdit.formatNumericEdited(BigDecimal.ZERO, "*,***.**+", false));
    assertEquals("*****.***", CblEdit.formatNumericEdited(BigDecimal.ZERO, "*,***.**-", false));
    assertEquals("****.****", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$***.**CR", false));
    assertEquals(
        "***********.******",
        CblEdit.formatNumericEdited(BigDecimal.ZERO, "$B*,***,***.**BBDB", false));
    assertEquals("********", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$***V**CR", false));
    assertEquals("$***.00  ", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$***.99CR", false));
    assertEquals(
        "$**1.25CR", CblEdit.formatNumericEdited(new BigDecimal("-1.25"), "$***.**CR", false));
    assertEquals(
        "   123.45CR",
        CblEdit.formatNumericEdited(new BigDecimal("-123.45"), "ZZ,ZZ9.99CR", false));
    assertEquals(
        "   123.45  ", CblEdit.formatNumericEdited(new BigDecimal("123.45"), "ZZ,ZZ9.99CR", false));
    assertEquals(
        "   123.45DB",
        CblEdit.formatNumericEdited(new BigDecimal("-123.45"), "ZZ,ZZ9.99DB", false));
    assertEquals("05/12/2026", CblEdit.formatNumericEdited(5122026L, "99/99/9999", false));
    assertEquals("123 456", CblEdit.formatNumericEdited(123456L, "999B999", false));
    assertEquals("12300", CblEdit.formatNumericEdited(123L, "99900", false));
  }

  @Test
  void formatAlphanumericEdited() {
    assertEquals("AB 12/340", CblEdit.formatAlphanumericEdited("AB1234", "XXB99/990"));
    assertEquals("A  /  ", CblEdit.formatAlphanumericEdited("A", "XXB/XX"));
  }

  @Test
  void deeditNumericRecoversSignedBigDecimal() {
    assertEquals(new BigDecimal("1234.56"), CblEdit.deeditNumeric("$ 1,234.56", "$ZZ,ZZ9.99"));
    assertEquals(new BigDecimal("-123.45"), CblEdit.deeditNumeric("   123.45CR", "ZZ,ZZ9.99CR"));
    assertEquals(new BigDecimal("-42.00"), CblEdit.deeditNumeric("    -42.00", "---,--9.99"));
    assertEquals(new BigDecimal("7.50"), CblEdit.deeditNumeric("*****7.50", "**,**9.99"));
    assertEquals(BigDecimal.ZERO, CblEdit.deeditNumeric("          ", "$ZZ,ZZ9.99"));
  }

  @Test
  void simpleInsertionAdjacentToFloatingAndSuppression() {
    assertEquals(
        "$ ***12,345.67  DB",
        CblEdit.formatNumericEdited(new BigDecimal("-12345.67"), "$B*,***,***.**BBDB", false));
    assertEquals(
        new BigDecimal("-12345.67"),
        CblEdit.deeditNumeric("$ ***12,345.67  DB", "$B*,***,***.**BBDB"));

    assertEquals("   12", CblEdit.formatNumericEdited(12L, "ZZ/99", false));
    assertEquals(" 1/23", CblEdit.formatNumericEdited(123L, "ZZ/99", false));
    assertEquals("***12", CblEdit.formatNumericEdited(12L, "**B99", false));
    assertEquals("*1 23", CblEdit.formatNumericEdited(123L, "**B99", false));
    assertEquals("   $12", CblEdit.formatNumericEdited(12L, "$$$B99", false));
    assertEquals(" $1 23", CblEdit.formatNumericEdited(123L, "$$$B99", false));
    assertEquals("   $12", CblEdit.formatNumericEdited(12L, "$$$/99", false));
    assertEquals(" $1/23", CblEdit.formatNumericEdited(123L, "$$$/99", false));
    assertEquals("   $12", CblEdit.formatNumericEdited(12L, "$$$099", false));
    assertEquals(" $1023", CblEdit.formatNumericEdited(123L, "$$$099", false));
    assertEquals("   12", CblEdit.formatNumericEdited(12L, "ZZ099", false));
    assertEquals(" 1023", CblEdit.formatNumericEdited(123L, "ZZ099", false));

    assertEquals("   $05", CblEdit.formatNumericEdited(5L, "$$$099", false));
    assertEquals("   $00", CblEdit.formatNumericEdited(0L, "$$$099", false));
    assertEquals("      ", CblEdit.formatNumericEdited(0L, "$$$099", true));
    assertEquals("0**5", CblEdit.formatNumericEdited(5L, "0***", false));
    assertEquals("0125", CblEdit.formatNumericEdited(125L, "0***", false));
    assertEquals("****", CblEdit.formatNumericEdited(0L, "0***", false));
    assertEquals("    05", CblEdit.formatNumericEdited(5L, "ZZZ/99", false));
    assertEquals("123/45", CblEdit.formatNumericEdited(12345L, "ZZZ/99", false));

    assertEquals("   +12", CblEdit.formatNumericEdited(12L, "+++B99", false));
    assertEquals("   -12", CblEdit.formatNumericEdited(-12L, "+++B99", false));
    assertEquals(" +1 23", CblEdit.formatNumericEdited(123L, "+++B99", false));
    assertEquals("   -12", CblEdit.formatNumericEdited(-12L, "---/99", false));
    assertEquals("    12", CblEdit.formatNumericEdited(12L, "---/99", false));
    assertEquals("   $.50", CblEdit.formatNumericEdited(new BigDecimal("0.50"), "$$$B.99", false));
    assertEquals(" $1 .50", CblEdit.formatNumericEdited(new BigDecimal("1.50"), "$$$B.99", false));
    assertEquals("****.50", CblEdit.formatNumericEdited(new BigDecimal("0.50"), "***B.99", false));

    assertEquals(new BigDecimal("12"), CblEdit.deeditNumeric("   12", "ZZ/99"));
    assertEquals(new BigDecimal("123"), CblEdit.deeditNumeric("*1 23", "**B99"));
    assertEquals(new BigDecimal("12"), CblEdit.deeditNumeric("   $12", "$$$B99"));
    assertEquals(new BigDecimal("123"), CblEdit.deeditNumeric(" $1023", "$$$099"));
    assertEquals(new BigDecimal("5"), CblEdit.deeditNumeric("0**5", "0***"));
    assertEquals(new BigDecimal("-12"), CblEdit.deeditNumeric("   -12", "---/99"));
  }

  @Test
  void commaSuppressionWithLeadingSuppressionAndFloatingSigns() {
    assertEquals("    0", CblEdit.formatNumericEdited(0L, "Z,ZZ9", false));
    assertEquals("  123", CblEdit.formatNumericEdited(123L, "Z,ZZ9", false));
    assertEquals("1,234", CblEdit.formatNumericEdited(1234L, "Z,ZZ9", false));
    assertEquals("     ", CblEdit.formatNumericEdited(0L, "Z,ZZZ", false));
    assertEquals("****5", CblEdit.formatNumericEdited(5L, "*,**9", false));
    assertEquals(
        "    $5.00", CblEdit.formatNumericEdited(new BigDecimal("5.00"), "$$,$$9.99", false));
    assertEquals("    +5", CblEdit.formatNumericEdited(5L, "++,++9", false));
    assertEquals("    -5", CblEdit.formatNumericEdited(-5L, "--,--9", false));
    assertEquals("     5", CblEdit.formatNumericEdited(5L, "--,--9", false));
    assertEquals("0,000", CblEdit.formatNumericEdited(0L, "0,009", false));
    assertEquals("      0", CblEdit.formatNumericEdited(0L, "ZZ0,ZZ9", false));
  }

  @Test
  void numericEditedRangeValidation() {
    assertTrue(
        CblEdit.isNumericEditedInRange("   5", "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertTrue(
        CblEdit.isNumericEditedInRange("   0", "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertFalse(
        CblEdit.isNumericEditedInRange("    ", "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertTrue(
        CblEdit.isNumericEditedInRange("    ", "ZZZ9", true, BigDecimal.ZERO, BigDecimal.TEN));
    assertTrue(
        CblEdit.isNumericEditedInRange("    ", "ZZZZ", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertFalse(
        CblEdit.isNumericEditedInRange("  11", "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertFalse(
        CblEdit.isNumericEditedInRange("XXXX", "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
    assertFalse(
        CblEdit.isNumericEditedInRange(null, "ZZZ9", false, BigDecimal.ZERO, BigDecimal.TEN));
  }

  @Test
  void afterDecimalFloatingInsertionAndRoundTrip() {
    assertEquals(".$25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".$$$", false));
    assertEquals(".$05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), ".$$$", false));
    assertEquals(".$25", CblEdit.formatNumericEdited(new BigDecimal("-0.25"), ".$$$", false));
    assertEquals(".$34", CblEdit.formatNumericEdited(new BigDecimal("12.34"), ".$$$", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$$$", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$$$", true));
    assertEquals("    ", CblEdit.formatNumericEdited(new BigDecimal("1.00"), ".$$$", false));

    assertEquals(".$25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".$$9", false));
    assertEquals(".$05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), ".$$9", false));
    assertEquals(".$00", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$$9", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$$9", true));

    assertEquals(".+25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".+++", false));
    assertEquals(".-25", CblEdit.formatNumericEdited(new BigDecimal("-0.25"), ".+++", false));
    assertEquals(".+05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), ".+++", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".+++", false));

    assertEquals(". 25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".---", false));
    assertEquals(".-25", CblEdit.formatNumericEdited(new BigDecimal("-0.25"), ".---", false));
    assertEquals(". 05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), ".---", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".---", false));

    assertEquals("$25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), "V$$$", false));
    assertEquals("$05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), "V$$$", false));
    assertEquals("   ", CblEdit.formatNumericEdited(BigDecimal.ZERO, "V$$$", false));
    assertEquals("$25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), "V$$9", false));
    assertEquals("$00", CblEdit.formatNumericEdited(BigDecimal.ZERO, "V$$9", false));
    assertEquals("   ", CblEdit.formatNumericEdited(BigDecimal.ZERO, "V$$9", true));

    assertEquals(".$25CR", CblEdit.formatNumericEdited(new BigDecimal("-0.25"), ".$$$CR", false));
    assertEquals(".$25  ", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".$$$CR", false));
    assertEquals("      ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$$$CR", false));
    assertEquals("$.25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), "$.$$", false));
    assertEquals("$.05", CblEdit.formatNumericEdited(new BigDecimal("0.05"), "$.$$", false));
    assertEquals("    ", CblEdit.formatNumericEdited(BigDecimal.ZERO, "$.$$", false));
    assertEquals(".0$25", CblEdit.formatNumericEdited(new BigDecimal("0.25"), ".0$$$", false));
    assertEquals("     ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".0$$$", false));

    assertEquals(new BigDecimal("0.25"), CblEdit.deeditNumeric(".$25", ".$$$"));
    assertEquals(new BigDecimal("0.05"), CblEdit.deeditNumeric(".$05", ".$$9"));
    assertEquals(new BigDecimal("-0.25"), CblEdit.deeditNumeric(".-25", ".+++"));
    assertEquals(new BigDecimal("0.25"), CblEdit.deeditNumeric(". 25", ".---"));
    assertEquals(new BigDecimal("0.25"), CblEdit.deeditNumeric("$25", "V$$$"));
    assertEquals(new BigDecimal("-0.25"), CblEdit.deeditNumeric(".$25CR", ".$$$CR"));
    assertEquals(new BigDecimal("0.25"), CblEdit.deeditNumeric(".0$25", ".0$$$"));
    assertEquals(BigDecimal.ZERO, CblEdit.deeditNumeric("    ", ".$$$"));

    assertTrue(
        CblEdit.isNumericEditedInRange(".$25", ".$$$", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange("    ", ".$$$", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertFalse(
        CblEdit.isNumericEditedInRange(".$00", ".$$$", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange(".$00", ".$$9", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertFalse(
        CblEdit.isNumericEditedInRange("    ", ".$$9", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange("    ", ".$$9", true, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange("$25", "V$$$", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange(
            ".-25", ".+++", false, new BigDecimal("-1"), BigDecimal.ZERO));
    assertTrue(
        CblEdit.isNumericEditedInRange(". 25", ".---", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange(
            ".$25CR", ".$$$CR", false, new BigDecimal("-1"), BigDecimal.ZERO));
    assertTrue(
        CblEdit.isNumericEditedInRange("$.25", "$.$$", false, BigDecimal.ZERO, BigDecimal.ONE));
    assertTrue(
        CblEdit.isNumericEditedInRange(".0$25", ".0$$$", false, BigDecimal.ZERO, BigDecimal.ONE));

    // Preceding simple insertions stay literal before floating $, +, -; enclosed ones participate.
    assertEquals("0   $5", CblEdit.formatNumericEdited(new BigDecimal("5"), "0$,$$$", false));
    assertEquals("0 +5", CblEdit.formatNumericEdited(new BigDecimal("5"), "0+++", false));
    assertEquals(". $050", CblEdit.formatNumericEdited(new BigDecimal("0.05"), ".$,$$$", false));
    assertEquals("      ", CblEdit.formatNumericEdited(BigDecimal.ZERO, ".$,$$$", false));
    assertEquals(
        "   0.00", CblEdit.formatNumericEdited(new BigDecimal("1E+999999999"), "ZZZ9.99", false));
    assertEquals(
        "   0.00", CblEdit.formatNumericEdited(new BigDecimal("1E-999999999"), "ZZZ9.99", false));
  }
}
