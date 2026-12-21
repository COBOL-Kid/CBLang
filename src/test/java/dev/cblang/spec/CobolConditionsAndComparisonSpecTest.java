package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.frontend.SourceFormat;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL comparison and condition semantics: algebraic numeric equality across
 * scales/signs/usages, space-padded nonnumeric comparison, figurative periodicity, relational/sign/
 * class/level-88 conditions, boolean precedence, and abbreviated combined conditions.
 */
@Tag("spec")
class CobolConditionsAndComparisonSpecTest {

  @TempDir Path tempDir;

  @Test
  void numericCrossScaleAndNonnumericRightSpacePadding() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CMP-RULES-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 N-INT  PIC S9(4) VALUE 5.
        01 N-DEC  PIC S9(4)V99 VALUE 5.00.
        01 N-C3   PIC S9(4)V99 COMP-3 VALUE 5.00.
        01 N-C5   PIC S9(4) COMP-5 VALUE 5.
        01 N-F1   USAGE COMP-1 VALUE -0.0.
        01 N-F2   USAGE COMP-2 VALUE +0.0.
        01 S-A    PIC X(3) VALUE "ABC".
        01 S-B    PIC X(6) VALUE "ABC   ".
        01 S-E    PIC X(4) VALUE SPACES.
        PROCEDURE DIVISION.
           IF N-INT = N-DEC AND N-DEC = N-C3 AND N-C3 = N-C5
              DISPLAY "NUM-EQ"
           END-IF.
           IF N-F1 = N-F2 AND N-F1 = ZERO
              DISPLAY "NEG-ZERO-EQ"
           END-IF.
           IF S-A = S-B AND S-A = "ABC" AND S-E = SPACES AND "" = SPACES
              DISPLAY "ALPHA-PAD-EQ"
           END-IF.
           STOP RUN.
        """;
    assertEquals("NUM-EQ\nNEG-ZERO-EQ\nALPHA-PAD-EQ\n", runFree(cobol, tempDir).normalizedStdout());

    // Illegal mixed-category numeric-vs-alphanumeric comparison must be rejected.
    String illegal =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-CMP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9(3) VALUE 1.
        01 WS-S PIC X(3) VALUE "1".
        PROCEDURE DIVISION.
           IF WS-N = WS-S DISPLAY "BAD" END-IF.
           STOP RUN.
        """;
    assertTrue(analyze(illegal, SourceFormat.FREE).hasErrors());
  }

  @Test
  void figurativeExpansionAndPeriodicity() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LIMIT PIC 9(2) VALUE 3.
        01 WS-ODO.
           05 WS-CH PIC X(1) OCCURS 0 TO 5 TIMES DEPENDING ON WS-LIMIT.
        01 WS-HI    PIC X(4) VALUE HIGH-VALUES.
        01 WS-LO    PIC X(4) VALUE LOW-VALUES.
        01 WS-QUO   PIC X(3) VALUE QUOTES.
        PROCEDURE DIVISION.
           MOVE ALL "AB" TO WS-ODO.
           DISPLAY "[" WS-ODO "]".
           IF WS-ODO = "ABA"
              DISPLAY "ODO-FIG-EQ"
           END-IF.
           IF ALL "AB" = ALL "ABAB"
              DISPLAY "FIG-PERIOD-EQ"
           END-IF.
           IF WS-LO < WS-HI AND WS-QUO = QUOTE
              DISPLAY "FIG-ORDER-OK"
           END-IF.
           STOP RUN.
        """;
    assertEquals(
        "[ABA]\nODO-FIG-EQ\nFIG-PERIOD-EQ\nFIG-ORDER-OK\n",
        runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void signClassAndLevel88ConditionsOnPlainAndBufferedItems() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CLASS-SIGN-88.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-POS   PIC S9(3) VALUE +5.
        01 WS-NEG   PIC S9(3) VALUE -5.
        01 WS-ZERO  PIC S9(3) VALUE 0.
        01 WS-LOWER PIC X(4) VALUE "abcd".
        01 WS-UPPER PIC X(4) VALUE "ABCD".
        01 WS-MIXED PIC X(4) VALUE "AbCd".
        01 WS-DIG   PIC X(4) VALUE "1234".
        01 WS-BADN  PIC X(4) VALUE "12A4".
        01 WS-GRP.
           05 G-SIGN PIC S9(3) VALUE -7.
              88 G-IS-RANGE VALUES -10 THRU -1 10 20.
           05 G-LOW  PIC X(3) VALUE "xyz".
        01 WS-RAW REDEFINES WS-GRP PIC X(6).
        PROCEDURE DIVISION.
           IF WS-POS IS POSITIVE AND WS-NEG IS NEGATIVE AND WS-ZERO IS ZERO
              AND WS-POS IS NOT NEGATIVE
              DISPLAY "SIGN-OK"
           END-IF.
           IF WS-LOWER IS ALPHABETIC-LOWER AND WS-UPPER IS ALPHABETIC-UPPER
              AND WS-LOWER IS ALPHABETIC AND WS-DIG IS NUMERIC
              AND WS-BADN IS NOT NUMERIC AND WS-MIXED IS NOT ALPHABETIC-UPPER
              AND G-SIGN IS NUMERIC AND G-LOW IS ALPHABETIC-LOWER
              DISPLAY "CLASS-OK"
           END-IF.
           IF G-IS-RANGE AND NOT G-SIGN = 0
              DISPLAY "88-OK"
           END-IF.
           MOVE 0 TO G-SIGN.
           IF NOT G-IS-RANGE
              DISPLAY "88-NEG-OK"
           END-IF.
           STOP RUN.
        """;
    assertEquals(
        "SIGN-OK\nCLASS-OK\n88-OK\n88-NEG-OK\n", runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void englishRelopsBooleanPrecedenceAndAbbreviatedConditions() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BOOL-ABBREV-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 A PIC 9(2) VALUE 5.
        01 B PIC 9(2) VALUE 10.
        PROCEDURE DIVISION.
           IF A IS LESS THAN B AND B IS GREATER THAN OR EQUAL TO 10
              AND A IS NOT EQUAL TO B
              DISPLAY "ENG-RELOP-OK"
           END-IF.
           *> Precedence: NOT > AND > OR. (1=1 OR 1=2 AND 1=3) => TRUE.
           IF A = 5 OR B = 99 AND A = 99
              DISPLAY "PREC-OK"
           END-IF.
           *> Abbreviated combined conditions: implied subject, implied operator, negated AND.
           IF A = 3 OR 5
              DISPLAY "ABBR-SUBJ"
           END-IF.
           IF A > 1 AND < 10
              DISPLAY "ABBR-OP"
           END-IF.
           IF A NOT = 1 AND 2
              DISPLAY "ABBR-NEG-AND"
           END-IF.
           *> Implied NOT = distributes to both: (5 NOT = 1) AND (5 NOT = 5) => FALSE.
           IF A NOT = 1 AND 5
              DISPLAY "BAD"
           ELSE
              DISPLAY "ABBR-NEG-FALSE"
           END-IF.
           STOP RUN.
        """;
    assertEquals(
        "ENG-RELOP-OK\nPREC-OK\nABBR-SUBJ\nABBR-OP\nABBR-NEG-AND\nABBR-NEG-FALSE\n",
        runFree(cobol, tempDir).normalizedStdout());
  }
}
