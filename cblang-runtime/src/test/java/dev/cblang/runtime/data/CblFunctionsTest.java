package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CblFunctionsTest {

  @Test
  void stringFunctions() {
    assertEquals(5L, CblFunctions.length("HELLO"));
    assertEquals("HI", CblFunctions.trim("   HI   "));
    assertEquals("HI   ", CblFunctions.trimLeading("   HI   "));
    assertEquals("   HI", CblFunctions.trimTrailing("   HI   "));
    assertEquals("HELLO", CblFunctions.upperCase("Hello"));
    assertEquals("hello", CblFunctions.lowerCase("Hello"));
    assertEquals("DCBA", CblFunctions.reverse("ABCD"));
  }

  @Test
  void numvalAndNumvalC() {
    assertEquals(new BigDecimal("123.45"), CblFunctions.numval("  +123.45 "));
    assertEquals(new BigDecimal("-98.5"), CblFunctions.numval(" 98.5- "));
    assertEquals(new BigDecimal("-1234.56"), CblFunctions.numvalC(" $1,234.56CR ", "$"));
    assertEquals(new BigDecimal("500.00"), CblFunctions.numvalC(" EUR 500.00 ", "EUR"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("   "));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("12A3"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("+-12"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("--12"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numvalC("+$-12", "$"));
  }

  @Test
  void numvalCAcceptsEmptyCurrencyAndMatchesExactPrefixes() {
    assertAll(
        () ->
            assertEquals(
                new BigDecimal("1234"), CblFunctions.numvalC("1,234", CblFunctions.trim("   "))),
        () -> assertEquals(new BigDecimal("1234"), CblFunctions.numvalC("$1,234", null)),
        () -> assertThrows(ArithmeticException.class, () -> CblFunctions.numvalC("$1,234", "")),
        () -> assertEquals(new BigDecimal("123"), CblFunctions.numvalC("US $ 123", "US $")),
        () ->
            assertThrows(ArithmeticException.class, () -> CblFunctions.numvalC("US$ 123", "US $")),
        () -> assertThrows(ArithmeticException.class, () -> CblFunctions.numvalC("DB 100", "db")),
        () -> assertEquals(new BigDecimal("123"), CblFunctions.numvalC("CR 123", "CR")),
        () -> assertEquals(new BigDecimal("-100"), CblFunctions.numvalC("CR 100 DB", "CR")));
  }

  @Test
  void numvalCRejectsInvalidCurrency() {
    for (String currency : new String[] {" USD", "USD ", "   ", "1", "+", "-", ".", ","}) {
      assertThrows(
          ArithmeticException.class,
          () -> CblFunctions.numvalC("123", currency),
          "currency: '" + currency + "'");
    }
  }

  @Test
  void integerFloorModMaxMinCurrentDate() {
    assertEquals(3L, CblFunctions.integer(new BigDecimal("3.7")));
    assertEquals(-4L, CblFunctions.integer(new BigDecimal("-3.2")));
    assertEquals(-4L, CblFunctions.integer(-3.2d));

    assertEquals(2L, CblFunctions.mod(11L, 3L));
    assertEquals(1L, CblFunctions.mod(-11L, 3L));
    assertEquals(-1L, CblFunctions.mod(11L, -3L));
    assertEquals(-2L, CblFunctions.mod(-11L, -3L));
    assertEquals(new BigDecimal("1"), CblFunctions.mod(new BigDecimal("-11"), new BigDecimal("3")));

    assertEquals(9L, CblFunctions.max(3L, 9L, 1L));
    assertEquals(1L, CblFunctions.min(3L, 9L, 1L));
    assertEquals("ZEBRA", CblFunctions.maxAlpha("APPLE", "ZEBRA", "MANGO"));
    assertEquals("APPLE", CblFunctions.minAlpha("APPLE", "ZEBRA", "MANGO"));

    String dt = CblFunctions.currentDate();
    assertEquals(21, dt.length());
    assertTrue(dt.matches("\\d{16}[+-]\\d{4}"));
  }

  @Test
  void integerDecArbitraryPrecisionAndBoundaries() {
    assertEquals(new BigDecimal("3"), CblFunctions.integerDec(new BigDecimal("3.7")));
    assertEquals(new BigDecimal("-4"), CblFunctions.integerDec(new BigDecimal("-3.2")));
    assertEquals(new BigDecimal("-1"), CblFunctions.integerDec(new BigDecimal("-0.01")));
    assertEquals(new BigDecimal("-3"), CblFunctions.integerDec(new BigDecimal("-3.00")));
    assertEquals(BigDecimal.ZERO, CblFunctions.integerDec(new BigDecimal("0.00")));
    assertEquals(BigDecimal.ZERO, CblFunctions.integerDec(new BigDecimal("-0.00")));

    assertEquals(
        new BigDecimal("10000000000000000000000000"),
        CblFunctions.integerDec(new BigDecimal("1E+25")));
    assertEquals(new BigDecimal("-1"), CblFunctions.integerDec(new BigDecimal("-1E-30")));

    assertEquals(
        new BigDecimal("123456789012345678901234567890"),
        CblFunctions.integerDec(new BigDecimal("123456789012345678901234567890.99")));
    assertEquals(
        new BigDecimal("-123456789012345678901234567891"),
        CblFunctions.integerDec(new BigDecimal("-123456789012345678901234567890.01")));
    assertEquals(
        new BigDecimal("-12345678901234567890"),
        CblFunctions.integerDec(new BigDecimal("-12345678901234567890.00")));

    assertEquals(
        new BigDecimal("9223372036854775807"),
        CblFunctions.integerDec(new BigDecimal("9223372036854775807.9")));
    assertEquals(
        new BigDecimal("9223372036854775808"),
        CblFunctions.integerDec(new BigDecimal("9223372036854775808.1")));
    assertEquals(
        new BigDecimal("-9223372036854775808"),
        CblFunctions.integerDec(new BigDecimal("-9223372036854775808.0")));
    assertEquals(
        new BigDecimal("-9223372036854775809"),
        CblFunctions.integerDec(new BigDecimal("-9223372036854775808.1")));

    assertEquals(Long.MAX_VALUE, CblFunctions.integer(new BigDecimal("9223372036854775807.9")));
    assertEquals(Long.MIN_VALUE, CblFunctions.integer(new BigDecimal("-9223372036854775808.0")));
    assertThrows(
        ArithmeticException.class,
        () -> CblFunctions.integer(new BigDecimal("9223372036854775808.1")));
    assertThrows(
        ArithmeticException.class,
        () -> CblFunctions.integer(new BigDecimal("-9223372036854775808.1")));

    // integer(double) overflow, NUMVAL validation, and commutative NaN max/min.
    assertThrows(ArithmeticException.class, () -> CblFunctions.integer(1e20d));
    assertThrows(ArithmeticException.class, () -> CblFunctions.integer(-1e20d));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("1E5"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("1,23"));
    assertThrows(ArithmeticException.class, () -> CblFunctions.numval("\uFF11\uFF12\uFF13"));
    assertTrue(Double.isNaN(CblFunctions.max(Double.NaN, 5.0d)));
    assertTrue(Double.isNaN(CblFunctions.max(5.0d, Double.NaN)));
    assertTrue(Double.isNaN(CblFunctions.min(Double.NaN, 5.0d)));
    assertTrue(Double.isNaN(CblFunctions.min(5.0d, Double.NaN)));

    // Extreme fractional and positive exponents complete in O(1) without materializing 10^scale.
    assertEquals(BigDecimal.ZERO, CblFunctions.integerDec(new BigDecimal("1E-999999999")));
    assertEquals(BigDecimal.ONE.negate(), CblFunctions.integerDec(new BigDecimal("-1E-999999999")));
    assertEquals(BigDecimal.ZERO, CblFunctions.integerDec(new BigDecimal("0E-999999999")));
    assertEquals(BigDecimal.ZERO, CblFunctions.integerDec(new BigDecimal("0E+999999999")));
    assertEquals(0, CblFunctions.integerDec(new BigDecimal("1E+25")).scale());
    assertEquals(
        0,
        new BigDecimal("1E+500000000")
            .compareTo(CblFunctions.integerDec(new BigDecimal("1E+500000000"))));
    assertEquals(
        0,
        new BigDecimal("1E+999999999")
            .compareTo(CblFunctions.integerDec(new BigDecimal("1E+999999999"))));
    assertThrows(
        ArithmeticException.class, () -> CblFunctions.integer(new BigDecimal("1E+500000000")));
  }

  @Test
  void upperCaseAndLowerCaseFoldAsciiLettersOnlyWithoutExpandingOrCrashingOnHighBytes() {
    // Latin-1 high bytes: 0xFF (HIGH-VALUES -> 'ÿ'), 0xB5 ('µ'), 0xDF ('ß') must stay unchanged.
    String mixed = "aZ\u00FF\u00B5\u00DF";
    assertEquals("AZ\u00FF\u00B5\u00DF", CblFunctions.upperCase(mixed));
    assertEquals(mixed.length(), CblFunctions.upperCase(mixed).length());
    assertEquals("az\u00FF\u00B5\u00DF", CblFunctions.lowerCase("AZ\u00FF\u00B5\u00DF"));
    assertEquals("", CblFunctions.upperCase(""));
    assertEquals("", CblFunctions.lowerCase(""));
  }
}
