package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.runExpectingThrowable;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.SourceFormat;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL data representation, hierarchy, byte layout, {@code USAGE} codecs,
 * {@code P}-scaling, {@code REDEFINES}, {@code OCCURS}/{@code DEPENDING ON}, qualification,
 * reference modification, and plain-vs-buffered storage equivalence.
 */
@Tag("spec")
class CobolDataStorageAndLayoutSpecTest {

  @TempDir Path tempDir;

  @Test
  void hierarchyFillerAndUsageBinaryDecimalEncodingsViaRedefines() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LAYOUT-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 EMP-REC.
           05 EMP-NAME PIC X(5) VALUE "ALICE".
           05 FILLER   PIC X(1) VALUE "-".
           05          PIC X(3) VALUE "DEV".
           05 EMP-Z-POS PIC S9(3) VALUE +12.
           05 EMP-Z-NEG PIC S9(3) VALUE -25.
           05 EMP-LS    PIC S9(3) SIGN LEADING SEPARATE VALUE +42.
           05 EMP-TS    PIC S9(3) SIGN TRAILING SEPARATE VALUE -7.
           05 EMP-C3    PIC S9(5)V99 COMP-3 VALUE -123.45.
           05 EMP-BIN2  PIC S9(4) COMP VALUE -15.
           05 EMP-BIN4  PIC 9(9) BINARY VALUE 123456.
           05 EMP-C5U   PIC 9(4) COMP-5 VALUE 65535.
           05 EMP-C5F   PIC S99V99 COMP-5 VALUE -327.68.
           05 EMP-F1    USAGE COMP-1 VALUE 2.5.
           05 EMP-F2    USAGE COMP-2 VALUE -3.75.
        01 EMP-RAW REDEFINES EMP-REC.
           05 RAW-HEAD  PIC X(9).
           05 RAW-Z-POS PIC X(3).
           05 RAW-Z-NEG PIC X(3).
           05 RAW-LS    PIC X(4).
           05 RAW-TS    PIC X(4).
           05 RAW-REST  PIC X(26).
        77 LVL77-BASE   PIC X(4) VALUE "ABCD".
        77 LVL77-OVER REDEFINES LVL77-BASE PIC X(4).
        PROCEDURE DIVISION.
           DISPLAY RAW-HEAD "|" RAW-Z-POS "|" RAW-Z-NEG "|" RAW-LS "|" RAW-TS.
           DISPLAY EMP-Z-POS "|" EMP-Z-NEG "|" EMP-LS "|" EMP-TS.
           DISPLAY EMP-C3 "|" EMP-BIN2 "|" EMP-BIN4 "|" EMP-C5U "|" EMP-C5F.
           DISPLAY EMP-F1 "|" EMP-F2.
           MOVE "WXYZ" TO LVL77-OVER.
           DISPLAY LVL77-BASE "|" LVL77-OVER.
           STOP RUN.
        """;
    // IBM zoned overpunch: +2 -> 'B', -5 -> 'N'.
    String expected =
        "ALICE-DEV|01B|02N|+042|007-\n"
            + "012|-025|042|-007\n"
            + "-00123.45|-0015|000123456|65535|-327.68\n"
            + "2.5|-3.75\n"
            + "WXYZ|WXYZ\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void chainedRedefinesAndPScaling() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REDEF-P-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BASE PIC X(6) VALUE "123456".
        01 WS-VIEW-1 REDEFINES WS-BASE.
           05 V1-HEAD PIC X(3).
           05 V1-TAIL PIC X(3).
        01 WS-VIEW-2 REDEFINES WS-BASE PIC 9(6).
        01 WS-TRAIL-P PIC 99PPP VALUE 42000.
        01 WS-LEAD-P  PIC VPPP99 VALUE 0.00075.
        01 WS-OUT-INT PIC 9(6).
        01 WS-OUT-DEC PIC 9V9(5).
        PROCEDURE DIVISION.
           DISPLAY V1-HEAD "|" V1-TAIL "|" WS-VIEW-2.
           MOVE 987654 TO WS-VIEW-2.
           DISPLAY WS-BASE.
           COMPUTE WS-OUT-INT = WS-TRAIL-P + 500.
           COMPUTE WS-OUT-DEC = WS-LEAD-P * 2.
           DISPLAY WS-OUT-INT "|" WS-OUT-DEC.
           STOP RUN.
        """;
    assertEquals(
        "123|456|123456\n987654\n042500|0.00150\n", runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void occurs2DIndexedByOdoExtentQualificationAndRefMod() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OCCURS-QUAL-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LIMIT PIC 9(2) VALUE 2.
        01 WS-SAVE  PIC 9(2) VALUE 0.
        01 MATRIX.
           05 ROW OCCURS 1 TO 3 TIMES DEPENDING ON WS-LIMIT INDEXED BY R-IX.
              10 CELL PIC 9(3) OCCURS 2 TIMES INDEXED BY C-IX.
        01 ODO-BUF.
           05 ODO-ITEM PIC X(2) OCCURS 0 TO 5 TIMES DEPENDING ON WS-LIMIT.
        01 G1.
           05 SHARED PIC X(3) VALUE "AAA".
        01 G2.
           05 SHARED PIC X(3) VALUE "BBB".
        01 WS-TEXT PIC X(6) VALUE "ABCDEF".
        PROCEDURE DIVISION.
           SET R-IX TO 1.
           SET C-IX TO 1.
           MOVE 11 TO CELL(R-IX, C-IX).
           SET C-IX UP BY 1.
           MOVE 12 TO CELL(R-IX, C-IX).
           SET R-IX UP BY 1.
           SET C-IX DOWN BY 1.
           MOVE 21 TO CELL(R-IX, C-IX).
           SET C-IX UP BY 1.
           MOVE 22 TO CELL(R-IX, C-IX).
           SET WS-SAVE TO R-IX.
           DISPLAY CELL(1, 1) "|" CELL(1, 2) "|" CELL(2, 1) "|" CELL(2, 2) "|" WS-SAVE.
           MOVE "1122" TO ODO-BUF.
           DISPLAY "ODO-LEN=" FUNCTION LENGTH(ODO-BUF) ":" ODO-BUF.
           MOVE 3 TO WS-LIMIT.
           DISPLAY "ODO-LEN3=" FUNCTION LENGTH(ODO-BUF).
           DISPLAY SHARED OF G1 "|" SHARED IN G2.
           DISPLAY WS-TEXT(2:3) "|" WS-TEXT(4:).
           MOVE "ZZ" TO WS-TEXT(3:2).
           DISPLAY WS-TEXT.
           STOP RUN.
        """;
    assertEquals(
        "011|012|021|022|02\nODO-LEN=4:1122\nODO-LEN3=6\nAAA|BBB\nBCD|DEF\nABZZEF\n",
        runFree(cobol, tempDir).normalizedStdout());

    // Runtime OOB checks for ODO subscript and reference modification.
    String odoOob =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-OOB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9(2) VALUE 2.
        01 T.
           05 X PIC 9(2) OCCURS 1 TO 5 TIMES DEPENDING ON WS-N.
        PROCEDURE DIVISION.
           DISPLAY X(3).
           STOP RUN.
        """;
    assertInstanceOf(
        IndexOutOfBoundsException.class,
        runExpectingThrowable(
            odoOob,
            tempDir,
            dev.cblang.support.CobolTestHarness.RunOptions.defaults()
                .withFormat(SourceFormat.FREE)));

    String refModOob =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REFMOD-OOB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S PIC X(4) VALUE "ABCD".
        PROCEDURE DIVISION.
           DISPLAY WS-S(3:4).
           STOP RUN.
        """;
    assertInstanceOf(
        IndexOutOfBoundsException.class,
        runExpectingThrowable(
            refModOob,
            tempDir,
            dev.cblang.support.CobolTestHarness.RunOptions.defaults()
                .withFormat(SourceFormat.FREE)));

    // Unqualified ambiguous reference must fail at compile time.
    DiagnosticBag ambig =
        analyze(
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. AMBIG-REF.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 G1.
               05 X PIC 9 VALUE 1.
            01 G2.
               05 X PIC 9 VALUE 2.
            PROCEDURE DIVISION.
               DISPLAY X.
               STOP RUN.
            """,
            SourceFormat.FREE);
    assertTrue(ambig.hasErrors());
  }

  @Test
  void plainAndBufferBackedStorageProduceIdenticalObservableValues() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PLAIN-VS-BUF.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        77 P-DISP  PIC S9(4)V99 VALUE -123.45.
        77 P-COMP  PIC S9(4) COMP VALUE -42.
        77 P-C3    PIC S9(5)V99 COMP-3 VALUE 789.01.
        77 P-C5    PIC S99V99 COMP-5 VALUE -12.34.
        77 P-F1    USAGE COMP-1 VALUE 1.5.
        77 P-F2    USAGE COMP-2 VALUE -2.25.
        01 BUF-GRP.
           05 B-DISP PIC S9(4)V99 VALUE -123.45.
           05 B-COMP PIC S9(4) COMP VALUE -42.
           05 B-C3   PIC S9(5)V99 COMP-3 VALUE 789.01.
           05 B-C5   PIC S99V99 COMP-5 VALUE -12.34.
           05 B-F1   USAGE COMP-1 VALUE 1.5.
           05 B-F2   USAGE COMP-2 VALUE -2.25.
        01 BUF-ALIAS REDEFINES BUF-GRP PIC X(28).
        PROCEDURE DIVISION.
           DISPLAY P-DISP "|" P-COMP "|" P-C3 "|" P-C5 "|" P-F1 "|" P-F2.
           DISPLAY B-DISP "|" B-COMP "|" B-C3 "|" B-C5 "|" B-F1 "|" B-F2.
           IF P-DISP = B-DISP AND P-COMP = B-COMP AND P-C3 = B-C3
              AND P-C5 = B-C5 AND P-F1 = B-F1 AND P-F2 = B-F2
              DISPLAY "EQUIV-OK"
           END-IF.
           STOP RUN.
        """;
    String line = "-0123.45|-0042|00789.01|-12.34|1.5|-2.25\n";
    assertEquals(line + line + "EQUIV-OK\n", runFree(cobol, tempDir).normalizedStdout());
  }
}
