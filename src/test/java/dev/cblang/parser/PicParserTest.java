package dev.cblang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.PicClause;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class PicParserTest {
  private static final SourceSpan SPAN = new SourceSpan("pic.cbl", 5, 25, 5, 34);

  private static void assertValidPic(
      String raw,
      DataCategory expectedCategory,
      boolean expectedSigned,
      int expectedIntDigits,
      int expectedFracDigits) {
    DiagnosticBag bag = new DiagnosticBag();
    PicClause pic = PicParser.parse(raw, SPAN, bag);
    assertNotNull(pic, "Expected valid PIC for: " + raw + ", errors: " + bag.errors());
    assertFalse(bag.hasErrors(), "Unexpected errors for " + raw + ": " + bag.errors());
    assertFalse(bag.hasWarnings(), "Unexpected warnings for " + raw + ": " + bag.warnings());
    assertEquals(raw, pic.raw());
    assertEquals(expectedCategory, pic.category());
    assertEquals(expectedSigned, pic.signed());
    assertEquals(expectedIntDigits, pic.integerDigits());
    assertEquals(expectedFracDigits, pic.fractionalDigits());
    assertEquals(expectedIntDigits + expectedFracDigits, pic.totalDigits());
    assertEquals(expectedIntDigits + expectedFracDigits, pic.length());
    assertEquals(SPAN, pic.span());
  }

  private static void assertInvalidPic(String raw) {
    DiagnosticBag bag = new DiagnosticBag();
    PicClause pic = PicParser.parse(raw, SPAN, bag);
    assertNull(pic, "Expected null PicClause for invalid PIC: " + raw);
    assertEquals(1, bag.errors().size(), "Expected exactly 1 error for invalid PIC: " + raw);
    assertEquals(SPAN.start(), bag.errors().get(0).position());
    assertFalse(bag.hasWarnings(), "Unexpected warnings for invalid PIC: " + raw);
  }

  @Test
  void parsesAlphanumericAndAlphabeticPics() {
    assertValidPic("X", DataCategory.ALPHANUMERIC, false, 1, 0);
    assertValidPic("XXX", DataCategory.ALPHANUMERIC, false, 3, 0);
    assertValidPic("X(20)", DataCategory.ALPHANUMERIC, false, 20, 0);
    assertValidPic("x(5)", DataCategory.ALPHANUMERIC, false, 5, 0);
    assertValidPic("XX(3)X", DataCategory.ALPHANUMERIC, false, 5, 0);
    assertValidPic("X(005)", DataCategory.ALPHANUMERIC, false, 5, 0);
    assertValidPic("X(2147483647)", DataCategory.ALPHANUMERIC, false, Integer.MAX_VALUE, 0);

    assertValidPic("A", DataCategory.ALPHABETIC, false, 1, 0);
    assertValidPic("AAA", DataCategory.ALPHABETIC, false, 3, 0);
    assertValidPic("A(5)", DataCategory.ALPHABETIC, false, 5, 0);
    assertValidPic("a(12)", DataCategory.ALPHABETIC, false, 12, 0);
    assertValidPic("AA(2)A", DataCategory.ALPHABETIC, false, 4, 0);
    assertValidPic("A(01)", DataCategory.ALPHABETIC, false, 1, 0);
  }

  @Test
  void parsesNumericPicsWithSignDecimalMixedFormsAndTrailingV() {
    assertValidPic("9", DataCategory.NUMERIC, false, 1, 0);
    assertValidPic("999", DataCategory.NUMERIC, false, 3, 0);
    assertValidPic("9(3)", DataCategory.NUMERIC, false, 3, 0);
    assertValidPic("9(18)", DataCategory.NUMERIC, false, 18, 0);
    assertValidPic("9(25)", DataCategory.NUMERIC, false, 25, 0);
    assertValidPic("99(3)", DataCategory.NUMERIC, false, 4, 0);
    assertValidPic("9(003)", DataCategory.NUMERIC, false, 3, 0);
    assertValidPic("9(0000000000000000003)", DataCategory.NUMERIC, false, 3, 0);

    assertValidPic("S9", DataCategory.NUMERIC, true, 1, 0);
    assertValidPic("S999", DataCategory.NUMERIC, true, 3, 0);
    assertValidPic("S9(5)", DataCategory.NUMERIC, true, 5, 0);
    assertValidPic("s9(4)", DataCategory.NUMERIC, true, 4, 0);

    assertValidPic("999V99", DataCategory.NUMERIC, false, 3, 2);
    assertValidPic("S999V99", DataCategory.NUMERIC, true, 3, 2);
    assertValidPic("S9(5)V9(2)", DataCategory.NUMERIC, true, 5, 2);
    assertValidPic("S9(5)V99", DataCategory.NUMERIC, true, 5, 2);
    assertValidPic("s9(3)v99", DataCategory.NUMERIC, true, 3, 2);
    assertValidPic("9(2)99(3)V9(1)9", DataCategory.NUMERIC, false, 6, 2);

    assertValidPic("V9", DataCategory.NUMERIC, false, 0, 1);
    assertValidPic("V9(2)", DataCategory.NUMERIC, false, 0, 2);
    assertValidPic("v99", DataCategory.NUMERIC, false, 0, 2);
    assertValidPic("SV9(2)", DataCategory.NUMERIC, true, 0, 2);
    assertValidPic("sV9(4)", DataCategory.NUMERIC, true, 0, 4);

    // ISO COBOL-85 permits a trailing V with zero fractional digits.
    assertValidPic("99V", DataCategory.NUMERIC, false, 2, 0);
    assertValidPic("9(3)V", DataCategory.NUMERIC, false, 3, 0);
    assertValidPic("S9(4)V", DataCategory.NUMERIC, true, 4, 0);
    assertValidPic("9(2147483647)V", DataCategory.NUMERIC, false, Integer.MAX_VALUE, 0);
    assertValidPic("V9(2147483647)", DataCategory.NUMERIC, false, 0, Integer.MAX_VALUE);
  }

  @Test
  void handlesCaseInsensitivityUnderTurkishLocale() {
    Locale original = Locale.getDefault();
    Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    try {
      assertValidPic("s9(5)v9(2)", DataCategory.NUMERIC, true, 5, 2);
      assertValidPic("x(10)", DataCategory.ALPHANUMERIC, false, 10, 0);
      assertValidPic("a(5)", DataCategory.ALPHABETIC, false, 5, 0);
      assertValidPic("v99", DataCategory.NUMERIC, false, 0, 2);
      assertInvalidPic("ı");
      assertInvalidPic("İ");
    } finally {
      Locale.setDefault(original);
    }
  }

  @Test
  void rejectsInvalidSignDecimalPlacementZeroDigitsAndCategoryMixing() {
    List<String> invalid =
        List.of(
            // Sign placement & repeat on S
            "9S9",
            "99S",
            "SS9",
            "S9S9",
            "VS9",
            "S(1)9",
            "S(2)9",
            // Decimal placement & repeat on V
            "9V9V9",
            "9VV9",
            "VV9",
            "V9V",
            "9V(1)9",
            "9V(2)9",
            "9(3)V(1)",
            // Sign/decimal on non-numeric or zero-digit specs
            "SX(5)",
            "X(5)V",
            "SA",
            "A(5)V",
            "VX",
            "VA",
            "S",
            "V",
            "SV",
            "",
            "   ",
            // Category mixing
            "X9",
            "9X",
            "A9",
            "9A",
            "XA",
            "AX",
            "S9X",
            "9V9X");
    for (String raw : invalid) {
      assertInvalidPic(raw);
    }
  }

  @Test
  void rejectsMalformedRepeatCountsOverflowsAndUnsupportedSymbols() {
    List<String> invalid =
        List.of(
            // Repeat syntax and domain
            "9(0)",
            "9(00)",
            "X(0)",
            "A(0)",
            "9(-1)",
            "9(+3)",
            "9( 3 )",
            "9(3 )",
            "9()",
            "9(3",
            "9(3V9",
            "9(3))",
            "(3)",
            "9(2)(3)",
            "9(abc)",
            "9(3.5)",
            "9(３)",
            "9(0)V9(2)",
            "9(2)V9(0)",
            // Individual and total overflows
            "9(2147483648)",
            "X(99999999999999999999)",
            "9(2147483647)9",
            "9(2147483647)9(1)",
            "9(2000000000)V9(2000000000)",
            "X(1500000000)X(1500000000)",
            "A(2147483647)A",
            "9(1)V9(2147483647)",
            // Invalid edited/P-scaled and unsupported symbols / whitespace
            "9P9",
            "P9P",
            "PPP",
            "SZZ9",
            "ZZ*9",
            "99.9.9",
            "99V9.9",
            "+99-",
            "99CRDB",
            "CR99",
            "99Z9",
            "9E9",
            "IS",
            "IS(5)",
            " 999",
            "999 ",
            "9 9",
            "\t9");
    for (String raw : invalid) {
      assertInvalidPic(raw);
    }
  }

  @Test
  void parsesEditedAndPScaledPics() {
    DiagnosticBag bag = new DiagnosticBag();
    PicClause ne = PicParser.parse("$ZZ,ZZ9.99CR", SPAN, bag);
    assertFalse(bag.hasErrors());
    assertEquals(DataCategory.NUMERIC_EDITED, ne.category());
    assertEquals(5, ne.integerDigits());
    assertEquals(2, ne.fractionalDigits());
    assertEquals(12, ne.displayLength());
    assertEquals("$ZZ,ZZ9.99CR", ne.normalizedMask());

    PicClause ae = PicParser.parse("XXB99/990", SPAN, bag);
    assertFalse(bag.hasErrors());
    assertEquals(DataCategory.ALPHANUMERIC_EDITED, ae.category());
    assertEquals(9, ae.displayLength());
    assertEquals("XXB99/990", ae.normalizedMask());

    PicClause trailP = PicParser.parse("99PPP", SPAN, bag);
    assertFalse(bag.hasErrors());
    assertEquals(DataCategory.NUMERIC, trailP.category());
    assertEquals(5, trailP.integerDigits());
    assertEquals(0, trailP.fractionalDigits());
    assertEquals(3, trailP.scalingPositions());
    assertEquals(2, trailP.storageDigits());

    PicClause leadP = PicParser.parse("SVPPP99", SPAN, bag);
    assertFalse(bag.hasErrors());
    assertEquals(DataCategory.NUMERIC, leadP.category());
    assertEquals(0, leadP.integerDigits());
    assertEquals(5, leadP.fractionalDigits());
    assertEquals(-3, leadP.scalingPositions());
    assertEquals(2, leadP.storageDigits());
  }

  @Test
  void rejectsNullArguments() {
    DiagnosticBag bag = new DiagnosticBag();
    assertThrows(NullPointerException.class, () -> PicParser.parse(null, SPAN, bag));
    assertThrows(NullPointerException.class, () -> PicParser.parse("9(3)", null, bag));
    assertThrows(NullPointerException.class, () -> PicParser.parse("9(3)", SPAN, null));
    assertTrue(bag.all().isEmpty());
  }

  @Test
  void rejectsInvalidMixedNineAndSuppressOrFloatingAfterNineWhilePreservingDotFloatNine() {
    for (String invalid :
        List.of(
            "+99.99+", "-99.99-", "$99.99$", "ZZ.99ZZ", "++.99++", "99.ZZ", "ZZ.Z9", "+++$9",
            "---$9", "+$+9", "P99V99", "PV99", "$$.$9", "++.+9", "--.-9", "999,", "ZZZ,", "99,99,",
            "$+++9", "$---9", "$++,++9")) {
      DiagnosticBag bag = new DiagnosticBag();
      assertNull(PicParser.parse(invalid, SPAN, bag), "Expected invalid PIC: " + invalid);
      assertTrue(bag.hasErrors(), "Expected diagnostic for invalid PIC: " + invalid);
    }
    for (String valid :
        List.of(".$$$", ".$$9", "99.99+", "+99.99", "+$99.99", "-$99.99", "ZZ.ZZ", "ZZ.99")) {
      DiagnosticBag bag = new DiagnosticBag();
      assertNotNull(PicParser.parse(valid, SPAN, bag), "Expected valid PIC: " + valid);
      assertFalse(bag.hasErrors(), () -> "Unexpected errors for " + valid + ": " + bag.errors());
    }
  }
}
