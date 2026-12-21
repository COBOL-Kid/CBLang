package dev.cblang.ast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.SourceSpan;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class AstModelTest {

  private static final SourceSpan SPAN = new SourceSpan("test.cbl", 1, 8, 1, 20);

  @Test
  void picClauseHelpersAndValidation() {
    PicClause alphaNum = new PicClause("X(20)", DataCategory.ALPHANUMERIC, false, 20, 0, SPAN);
    assertEquals(20, alphaNum.totalDigits());
    assertEquals(20, alphaNum.length());

    PicClause signedDec = new PicClause("S9(5)V9(2)", DataCategory.NUMERIC, true, 5, 2, SPAN);
    assertEquals(7, signedDec.totalDigits());
    assertEquals(7, signedDec.length());
    assertTrue(signedDec.signed());

    PicClause fracOnly = new PicClause("V9(2)", DataCategory.NUMERIC, false, 0, 2, SPAN);
    assertEquals(2, fracOnly.totalDigits());
    assertEquals(2, fracOnly.length());

    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, -1, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, 0, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, Integer.MAX_VALUE, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("X(5)", DataCategory.ALPHANUMERIC, true, 5, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("X(5)", DataCategory.ALPHANUMERIC, false, 5, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("A(5)", DataCategory.ALPHABETIC, true, 5, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("   ", DataCategory.NUMERIC, false, 1, 0, SPAN));
  }

  @Test
  void numericLiteralParsingAndInvariants() {
    NumericLiteral plusDec = NumericLiteral.of("+12.34", SPAN);
    assertEquals("+12.34", plusDec.raw());
    assertEquals(new BigDecimal("12.34"), plusDec.value());
    assertFalse(plusDec.isNegative());

    NumericLiteral negLeadDot = NumericLiteral.of("-.5", SPAN);
    assertEquals("-0.5", negLeadDot.value().toPlainString());
    assertTrue(negLeadDot.isNegative());

    NumericLiteral negZero = NumericLiteral.of("-0.00", SPAN);
    assertEquals("0.00", negZero.value().toPlainString());
    assertFalse(negZero.isNegative());

    String big25 = "1234567890123456789012345";
    assertEquals(big25, NumericLiteral.of(big25, SPAN).value().toPlainString());

    for (String invalid : List.of("", " ", "abc", "12.", ".", "-", "+", "1e5", " 42")) {
      assertThrows(IllegalArgumentException.class, () -> NumericLiteral.of(invalid, SPAN), invalid);
    }
    assertThrows(
        IllegalArgumentException.class, () -> new NumericLiteral("5", BigDecimal.TEN, SPAN));
  }

  @Test
  void statementAndProgramInvariantChecks() {
    IdentifierRef a = new IdentifierRef("A", SPAN);
    IdentifierRef b = new IdentifierRef("B", SPAN);

    AddStmt add =
        new AddStmt(
            List.of(a),
            List.of(b),
            List.of(true),
            List.of(),
            List.of(new ContinueStmt(SPAN)),
            List.of(),
            SPAN);
    assertTrue(add.isToRounded(0));
    assertTrue(add.hasSizeError());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new AddStmt(
                List.of(a),
                List.of(b),
                List.of(true, false),
                List.of(),
                List.of(),
                List.of(),
                SPAN));

    FileControlEntry fc =
        new FileControlEntry(
            "IN-FILE",
            "in.txt",
            true,
            FileOrganization.LINE_SEQUENTIAL,
            new IdentifierRef("WS-ST", SPAN),
            SPAN);
    FileDescription fd = new FileDescription("IN-FILE", List.of(), SPAN);
    Program withoutFiles = new Program("P5", SPAN, List.of(), List.of(), SPAN);
    Program withFiles =
        new Program(
            "P9", SPAN, List.of(fc), List.of(fd), List.of(), List.of(), List.of(), List.of(), SPAN);
    assertFalse(withoutFiles.hasFiles());
    assertTrue(withFiles.hasFiles());

    WriteStmt writeCompat = new WriteStmt(new IdentifierRef("OUT-REC", SPAN), null, SPAN);
    assertNull(writeCompat.advancing());
    assertThrows(IllegalArgumentException.class, () -> new OpenStmt(List.of(), SPAN));
    assertThrows(IllegalArgumentException.class, () -> new CloseStmt(List.of(), SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new WriteStmt.AdvancingClause(WriteStmt.AdvancingPosition.BEFORE, null, false, SPAN));
  }
}
