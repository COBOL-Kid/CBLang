package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.frontend.SourceFormat;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL data movement semantics: {@code MOVE} category legality matrix,
 * padding/truncation rules, {@code JUSTIFIED RIGHT}, raw group {@code MOVE}, edited {@code PIC}
 * formatting and de-editing, {@code MOVE CORRESPONDING}, {@code INITIALIZE [REPLACING]}, and {@code
 * SET}.
 */
@Tag("spec")
class CobolDataMovementSpecTest {

  @TempDir Path tempDir;

  @Test
  void alphanumericNumericAndGroupMoveRules() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MOVE-RULES-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X6     PIC X(6).
        01 WS-X3     PIC X(3).
        01 WS-JR     PIC X(6) JUSTIFIED RIGHT VALUE "HI".
        01 WS-N4     PIC 9(4).
        01 WS-N3     PIC 9(3).
        01 WS-SN4    PIC S9(4).
        01 WS-DEC22  PIC 9(2)V9(2).
        01 WS-DEC41  PIC 9(4)V9(1).
        01 WS-A      PIC 9(2) VALUE 12.
        01 WS-B      PIC 9(2) VALUE 34.
        01 SRC-GRP.
           05 SG-NUM PIC S9(3) VALUE -5.
           05 SG-TXT PIC X(3) VALUE "XYZ".
        01 DST-GRP.
           05 DG-RAW PIC X(6).
        PROCEDURE DIVISION.
           MOVE "HI" TO WS-X6.
           MOVE "ABCDEF" TO WS-X3.
           DISPLAY "[" WS-X6 "][" WS-X3 "][" WS-JR "]".
           MOVE "ABCDEFGH" TO WS-JR.
           DISPLAY "[" WS-JR "]".
           *> Numeric: left-truncate integer digits, truncate fractional digits (never round),
           *> and strip sign into unsigned targets.
           MOVE 12345 TO WS-N4.
           MOVE -42 TO WS-N3.
           MOVE -42 TO WS-SN4.
           MOVE 123.459 TO WS-DEC22.
           MOVE 98.76 TO WS-DEC41.
           DISPLAY WS-N4 "|" WS-N3 "|" WS-SN4 "|" WS-DEC22 "|" WS-DEC41.
           *> Multi-target MOVE is non-chaining (all targets receive original value of WS-A).
           MOVE WS-A TO WS-B WS-A.
           DISPLAY WS-A "|" WS-B.
           *> Group MOVE transfers raw alphanumeric bytes without numeric conversion.
           MOVE SRC-GRP TO DST-GRP.
           DISPLAY "[" DG-RAW "]".
           STOP RUN.
        """;
    // -5 in S9(3) zoned trailing overpunch = "00N".
    String expected =
        "[HI    ][ABC][    HI]\n[CDEFGH]\n2345|042|-0042|23.45|0098.7\n12|12\n[00NXYZ]\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void moveLegalityMatrixRejectsIllegalCategoryTransfers() {
    List<String> illegalMoves =
        List.of(
            "MOVE WS-FRAC TO WS-X.",
            "MOVE WS-F1 TO WS-X.",
            "MOVE WS-ALPHA TO WS-N.",
            "MOVE WS-IX TO WS-X.",
            "MOVE WS-IX TO WS-N.");
    for (String stmt : illegalMoves) {
      String cobol =
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. ILLEGAL-MOVE.
          DATA DIVISION.
          WORKING-STORAGE SECTION.
          01 WS-X     PIC X(4).
          01 WS-ALPHA PIC A(4).
          01 WS-N     PIC 9(4).
          01 WS-FRAC  PIC 9(2)V9(2).
          01 WS-F1    USAGE COMP-1.
          01 WS-IX    USAGE INDEX.
          PROCEDURE DIVISION.
             %s
             STOP RUN.
          """
              .formatted(stmt);
      assertTrue(
          analyze(cobol, SourceFormat.FREE).hasErrors(), () -> "Expected error for: " + stmt);
    }
  }

  @Test
  void editedPicsDeeditingAndBlankWhenZero() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EDIT-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-AMT    PIC S9(5)V99 VALUE 1234.56.
        01 WS-NEG    PIC S9(5)V99 VALUE -123.45.
        01 WS-ED1    PIC $ZZ,ZZ9.99.
        01 WS-ED2    PIC $$$,$$9.99-.
        01 WS-ED3    PIC ZZ,ZZ9.99CR.
        01 WS-ED4    PIC **,**9.99.
        01 WS-ED5    PIC ZZ,ZZ9.99DB.
        01 WS-BWZ    PIC ZZ,ZZ9.99 BLANK WHEN ZERO.
        01 WS-BWZ-N  PIC 9(4) BLANK WHEN ZERO.
        01 WS-AE     PIC XXB99/990.
        01 WS-DEEDIT PIC S9(5)V99.
        PROCEDURE DIVISION.
           MOVE WS-AMT TO WS-ED1.
           MOVE WS-NEG TO WS-ED2 WS-ED3 WS-ED5.
           MOVE 7.50 TO WS-ED4.
           MOVE 0 TO WS-BWZ WS-BWZ-N.
           MOVE "AB1234" TO WS-AE.
           MOVE WS-ED3 TO WS-DEEDIT.
           DISPLAY "[" WS-ED1 "][" WS-ED2 "][" WS-ED3 "][" WS-ED4 "][" WS-ED5 "]".
           DISPLAY "[" WS-BWZ "][" WS-BWZ-N "][" WS-AE "][" WS-DEEDIT "]".
           STOP RUN.
        """;
    String expected =
        "[$ 1,234.56][   $123.45-][   123.45CR][*****7.50][   123.45DB]\n"
            + "[         ][    ][AB 12/340][-00123.45]\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void moveCorrespondingInitializeReplacingAndSet() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CORR-INIT-SET.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC.
           05 ID-NUM PIC 9(3) VALUE 101.
           05 NAME   PIC X(5) VALUE "ALICE".
           05 ONLY-S PIC X(2) VALUE "NO".
        01 DST.
           05 NAME   PIC X(5) VALUE "-----".
           05 ID-NUM PIC 9(3) VALUE 999.
           05 KEEP-D PIC X(2) VALUE "OK".
        01 REC.
           05 R-NUM  PIC 9(2) VALUE 5.
              88 IS-FIVE VALUE 5.
              88 IS-TOP  VALUE 88 99.
           05 FILLER PIC X(2) VALUE "##".
           05 R-FG.
              10 FG-TXT PIC X(2) VALUE "AB".
           05 R-TXT  PIC X(3) VALUE "OLD".
        01 REC-RAW REDEFINES REC PIC X(9).
        PROCEDURE DIVISION.
           MOVE CORRESPONDING SRC TO DST.
           DISPLAY ID-NUM OF DST "|" NAME OF DST "|" KEEP-D.
           SET IS-TOP TO TRUE.
           DISPLAY "88=" R-NUM.
           INITIALIZE REC.
           DISPLAY "I1=[" REC-RAW "]".
           INITIALIZE REC REPLACING NUMERIC DATA BY 7.
           DISPLAY "I2=[" REC-RAW "]".
           INITIALIZE REC REPLACING ALPHANUMERIC BY "Z".
           DISPLAY "I3=[" REC-RAW "]".
           STOP RUN.
        """;
    // Elementary FILLER "##" is untouched; FILLER group R-FG is traversed; REPLACING updates only
    // the specified category while leaving unmatched categories untouched.
    String expected = "101|ALICE|OK\n88=88\nI1=[00##     ]\nI2=[07##     ]\nI3=[07##Z Z  ]\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }
}
