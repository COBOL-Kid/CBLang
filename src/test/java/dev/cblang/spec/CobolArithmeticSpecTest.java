package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.frontend.SourceFormat;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL arithmetic verbs ({@code ADD}, {@code SUBTRACT}, {@code MULTIPLY},
 * {@code DIVIDE}, {@code COMPUTE}), aliasing, {@code ROUNDED} vs {@code REMAINDER}, {@code ON SIZE
 * ERROR} partial-target preservation, {@code COMP-5} bounds, and {@code COMPUTE} precedence and
 * precision.
 */
@Tag("spec")
class CobolArithmeticSpecTest {

  @TempDir Path tempDir;

  @Test
  void allFiveVerbsCorrespondingAndAliasing() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ARITH-VERBS-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 A PIC S9(4) VALUE 10.
        01 B PIC S9(4) VALUE 5.
        01 C PIC S9(4) VALUE 0.
        01 Q PIC S9(4) VALUE 0.
        01 R PIC S9(4) VALUE 0.
        01 G1.
           05 X PIC 9(3) VALUE 10.
           05 Y PIC 9(3) VALUE 20.
        01 G2.
           05 X PIC 9(3) VALUE 5.
           05 Y PIC 9(3) VALUE 7.
        PROCEDURE DIVISION.
           *> Evaluation-before-mutation aliasing: ADD A TO A B adds original A (10) to both.
           ADD A TO A B.
           DISPLAY "ADD=" A "|" B.
           SUBTRACT 3 FROM A GIVING C.
           MULTIPLY B BY B.
           DIVIDE 17 BY 5 GIVING Q REMAINDER R.
           DISPLAY "OP=" C "|" B "|" Q "|" R.
           ADD CORRESPONDING G1 TO G2.
           DISPLAY "ADDC=" X OF G2 "|" Y OF G2.
           SUBTRACT CORRESPONDING G1 FROM G2.
           DISPLAY "SUBC=" X OF G2 "|" Y OF G2.
           STOP RUN.
        """;
    assertEquals(
        "ADD=0020|0015\nOP=0017|0225|0003|0002\nADDC=015|027\nSUBC=005|007\n",
        runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void roundedHalfAwayFromZeroAndDivideRemainderUsesUnroundedQuotient() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ROUNDED-REM-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 A PIC 9(2) VALUE 0.
        01 B PIC 9(2) VALUE 0.
        01 C PIC S9(2) VALUE 0.
        01 D PIC 9(2)V99 VALUE 0.
        01 E PIC 9(2)V99 VALUE 0.
        01 Q PIC 9(2) VALUE 0.
        01 R PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
           ADD 1.5 TO A ROUNDED B END-ADD.
           SUBTRACT 1.5 FROM C ROUNDED END-SUBTRACT.
           DIVIDE 2 BY 3 GIVING D ROUNDED E END-DIVIDE.
           *> Per COBOL spec, REMAINDER is always derived from the UNROUNDED quotient (11 - 3*3 = 2).
           DIVIDE 11 BY 3 GIVING Q ROUNDED REMAINDER R END-DIVIDE.
           DISPLAY A "|" B "|" C "|" D "|" E "|" Q "|" R.
           STOP RUN.
        """;
    assertEquals("02|01|-02|00.67|00.66|04|02\n", runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void sizeErrorPreservationMultiTargetAndComp5CheckedBounds() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SIZE-ERROR-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 S1 PIC 9(2) VALUE 11.
        01 S2 PIC 9(4) VALUE 0.
        01 Z  PIC 9 VALUE 0.
        01 C5 PIC 9(2) COMP-5 VALUE 0.
        PROCEDURE DIVISION.
           ADD 95 TO S1
               ON SIZE ERROR DISPLAY "ADD-OVF:" S1
               NOT ON SIZE ERROR DISPLAY "BAD"
           END-ADD.
           ADD 5 TO S1
               ON SIZE ERROR DISPLAY "BAD"
               NOT ON SIZE ERROR DISPLAY "ADD-OK:" S1
           END-ADD.
           *> Multi-target: S1 overflows and keeps 16; S2 fits and updates to 0123.
           COMPUTE S1 S2 = 123
               ON SIZE ERROR DISPLAY "MULTI:" S1 "/" S2
           END-COMPUTE.
           DIVIDE 10 BY Z GIVING S1
               ON SIZE ERROR DISPLAY "DIV0:" S1
           END-DIVIDE.
           COMPUTE S1 = 0 ** 0
               ON SIZE ERROR DISPLAY "ZERO-POW-ZERO:" S1
           END-COMPUTE.
           *> COMP-5: unchecked holds native capacity (250 <= 65535); checked enforces PIC 9(2).
           COMPUTE C5 = 250.
           DISPLAY "C5-UNCHECKED=" C5.
           MOVE 12 TO C5.
           ADD 100 TO C5
               ON SIZE ERROR DISPLAY "C5-CHECKED-ERR:" C5
           END-ADD.
           STOP RUN.
        """;
    String expected =
        "ADD-OVF:11\nADD-OK:16\nMULTI:16/0123\nDIV0:16\nZERO-POW-ZERO:16\n"
            + "C5-UNCHECKED=250\nC5-CHECKED-ERR:12\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void computePrecedenceAssociativityAndExactDecimalPrecision() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPUTE-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 R-INT     PIC S9(6).
        01 R-DEC     PIC S9(6)V9(4).
        01 R-POW     PIC S9(6).
        01 R-NEG-POW PIC S9(6).
        01 R-PAR-POW PIC S9(6).
        01 R-UN-MUL  PIC S9(6).
        PROCEDURE DIVISION.
           *> ISO COBOL-85: ** is LEFT-associative: 2 ** 3 ** 2 = (2 ** 3) ** 2 = 64.
           COMPUTE R-POW = 2 ** 3 ** 2.
           *> ISO COBOL-85: unary minus binds tighter than **, * /, and + -:
           *> -2 ** 2 = (-2) ** 2 = 4, whereas -(2 ** 2) = -4.
           COMPUTE R-NEG-POW = -2 ** 2.
           COMPUTE R-PAR-POW = -(2 ** 2).
           COMPUTE R-UN-MUL = -3 * 4 + 2.
           COMPUTE R-INT = 2 + 3 * 4 - 10 / 2.
           *> Exact terminating fixed-point division and cancellation: (1 / 4) * 4 = 1.0000.
           COMPUTE R-DEC = (1 / 4) * 4.
           DISPLAY R-POW "|" R-NEG-POW "|" R-PAR-POW "|" R-UN-MUL "|" R-INT "|" R-DEC.
           STOP RUN.
        """;
    assertEquals(
        "000064|000004|-000004|-000010|000009|000001.0000\n",
        runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void inPlaceArithmeticRejectsEditedAndBlankWhenZeroTargets() {
    List<String> rejected =
        List.of(
            "ADD 1 TO WS-ED.",
            "SUBTRACT 1 FROM WS-ED.",
            "MULTIPLY 2 BY WS-ED.",
            "DIVIDE 2 INTO WS-ED.",
            "ADD 1 TO WS-BWZ.",
            "SUBTRACT 1 FROM WS-BWZ.",
            "MULTIPLY 2 BY WS-BWZ.",
            "DIVIDE 2 INTO WS-BWZ.");
    for (String stmt : rejected) {
      String cobol =
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. BAD-ARITH-TGT.
          DATA DIVISION.
          WORKING-STORAGE SECTION.
          01 WS-ED  PIC ZZ9.
          01 WS-BWZ PIC 9(4) BLANK WHEN ZERO.
          PROCEDURE DIVISION.
             %s
             STOP RUN.
          """
              .formatted(stmt);
      assertTrue(
          analyze(cobol, SourceFormat.FREE).hasErrors(),
          () -> "Expected in-place arithmetic error for: " + stmt);
    }

    // GIVING and COMPUTE accept NUMERIC_EDITED and BLANK WHEN ZERO targets.
    String accepted =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OK-ARITH-TGT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N   PIC 9(3) VALUE 10.
        01 WS-ED  PIC ZZ9.
        01 WS-BWZ PIC 9(4) BLANK WHEN ZERO.
        PROCEDURE DIVISION.
           ADD 5 TO WS-N GIVING WS-ED.
           COMPUTE WS-BWZ = WS-N - 10.
           STOP RUN.
        """;
    assertFalse(analyze(accepted, SourceFormat.FREE).hasErrors());
  }
}
