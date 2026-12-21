package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.runExpectingThrowable;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.cblang.frontend.SourceFormat;
import dev.cblang.support.CobolTestHarness.RunOptions;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL {@code STRING}, {@code UNSTRING}, {@code INSPECT}, {@code SEARCH} /
 * {@code SEARCH ALL} (ascending &amp; descending keys, compound keys, empty ODO tables), and core
 * intrinsic {@code FUNCTION}s (including floor-modulo {@code MOD} sign semantics).
 */
@Tag("spec")
class CobolStringsTablesAndFunctionsSpecTest {

  @TempDir Path tempDir;

  @Test
  void stringAndUnstringPointerOverflowDelimitersAndNonDelimited() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-UNSTR-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OUT   PIC X(12) VALUE "............".
        01 WS-PTR   PIC 9(2) VALUE 3.
        01 WS-NUM   PIC 9(3) VALUE 42.
        01 WS-SRC   PIC X(20) VALUE "A,,B;C              ".
        01 WS-F1    PIC X(4).
        01 WS-F2    PIC X(4).
        01 WS-F3    PIC X(4).
        01 WS-D1    PIC X(1).
        01 WS-C1    PIC 9(2).
        01 WS-TALLY PIC 9(2) VALUE 0.
        01 WS-UPTR  PIC 9(2) VALUE 1.
        01 WS-FIX   PIC X(5) VALUE "12345".
        01 WS-N1    PIC 9(2).
        01 WS-N2    PIC 9(3).
        PROCEDURE DIVISION.
           STRING "HI" DELIMITED BY SIZE
                  "-" DELIMITED BY SIZE
                  WS-NUM DELIMITED BY SIZE
              INTO WS-OUT
              WITH POINTER WS-PTR
              ON OVERFLOW DISPLAY "STR-BAD-OVF"
              NOT ON OVERFLOW DISPLAY "STR-OK:" WS-OUT ":" WS-PTR
           END-STRING.
           *> Out-of-bounds pointer triggers ON OVERFLOW without mutating target.
           MOVE 13 TO WS-PTR.
           STRING "X" DELIMITED BY SIZE
              INTO WS-OUT
              WITH POINTER WS-PTR
              ON OVERFLOW DISPLAY "STR-OVF:" WS-OUT
           END-STRING.
           UNSTRING WS-SRC DELIMITED BY ALL "," OR ";"
              INTO WS-F1 DELIMITER IN WS-D1 COUNT IN WS-C1
                   WS-F2
                   WS-F3
              WITH POINTER WS-UPTR
              TALLYING IN WS-TALLY
              ON OVERFLOW DISPLAY "UNSTR-OVF"
           END-UNSTRING.
           DISPLAY WS-F1 "|" WS-D1 "|" WS-C1 "|" WS-F2 "|" WS-F3 "|" WS-TALLY.
           *> Non-delimited UNSTRING extracts exact integer digit widths.
           UNSTRING WS-FIX INTO WS-N1 WS-N2 END-UNSTRING.
           DISPLAY "FIX=" WS-N1 "|" WS-N2.
           STOP RUN.
        """;
    String expected =
        "STR-OK:..HI-042....:09\n"
            + "STR-OVF:..HI-042....\n"
            + "A   |,|01|B   |C   |03\n"
            + "FIX=12|345\n";
    assertEquals(expected, runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void inspectTallyingSinglePassReplacingConvertingAndWindows() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INSPECT-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SWAP PIC X(4) VALUE "ABAB".
        01 WS-BOTH PIC X(7) VALUE "0010200".
        01 WS-CNT  PIC 9(2) VALUE 0.
        01 WS-LEAD PIC 9(2) VALUE 0.
        01 WS-CONV PIC X(6) VALUE "a-b-c!".
        01 WS-WIN  PIC X(6) VALUE "XABYXA".
        01 WS-WCNT PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
           *> Single-pass non-cascading swap: ABAB -> BABA (not AAAA or BBBB).
           INSPECT WS-SWAP REPLACING ALL "A" BY "B" ALL "B" BY "A".
           *> Combined TALLYING + REPLACING tallies original before replacement mutates.
           *> In single-pass left-to-right TALLYING, ALL "0" matches before LEADING "0" at pos 1.
           INSPECT WS-BOTH
              TALLYING WS-CNT FOR ALL "0"
                       WS-LEAD FOR LEADING "0"
              REPLACING LEADING "0" BY " ".
           INSPECT WS-CONV CONVERTING "abc-!" TO "ABC_?".
           *> BEFORE occurring prior to AFTER yields an empty window (0 matches).
           INSPECT WS-WIN TALLYING WS-WCNT FOR CHARACTERS AFTER "Y" BEFORE "X".
           DISPLAY WS-SWAP "|[" WS-BOTH "]|" WS-CNT "|" WS-LEAD "|" WS-CONV "|" WS-WCNT.
           STOP RUN.
        """;
    assertEquals("BABA|[  10200]|05|00|A_B_C?|00\n", runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void searchLinearAndSearchAllAscendingDescendingAndEmptyOdo() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LEN PIC 9 VALUE 0.
        01 ASC-TBL.
           05 ASC-ROW OCCURS 4 TIMES ASCENDING KEY IS ASC-K1 ASC-K2 INDEXED BY A-IX.
              10 ASC-K1 PIC X(2).
              10 ASC-K2 PIC 9(2).
              10 ASC-V  PIC X(3).
        01 DESC-TBL.
           05 DESC-ROW OCCURS 3 TIMES DESCENDING KEY IS DESC-K INDEXED BY D-IX.
              10 DESC-K PIC 9(2).
              10 DESC-V PIC X(3).
        01 ODO-TBL.
           05 ODO-ROW OCCURS 0 TO 3 TIMES DEPENDING ON WS-LEN ASCENDING KEY IS O-K
              INDEXED BY O-IX.
              10 O-K PIC 9(2).
        PROCEDURE DIVISION.
           MOVE "AA01ONEAA02TWOBB01THRBB05FOU" TO ASC-TBL.
           MOVE "30HI 20MID10LO " TO DESC-TBL.
           SET A-IX TO 1.
           SEARCH ASC-ROW
              AT END DISPLAY "LIN-MISS"
              WHEN ASC-V(A-IX) = "THR" DISPLAY "LIN=" A-IX
           END-SEARCH.
           SET A-IX TO 9.
           SEARCH ASC-ROW
              AT END DISPLAY "LIN-OOB-END"
              WHEN ASC-K2(A-IX) = 1 DISPLAY "BAD"
           END-SEARCH.
           SEARCH ALL ASC-ROW
              AT END DISPLAY "ASC-MISS"
              WHEN ASC-K1(A-IX) = "BB" AND ASC-K2(A-IX) = 1
                 DISPLAY "ASC=" ASC-V(A-IX)
           END-SEARCH.
           SEARCH ALL DESC-ROW
              AT END DISPLAY "DESC-MISS"
              WHEN DESC-K(D-IX) = 20
                 DISPLAY "DESC=" DESC-V(D-IX)
           END-SEARCH.
           SEARCH ALL ODO-ROW
              AT END DISPLAY "ODO-EMPTY-END"
              WHEN O-K(O-IX) = 10
                 DISPLAY "BAD"
           END-SEARCH.
           STOP RUN.
        """;
    assertEquals(
        "LIN=3\nLIN-OOB-END\nASC=THR\nDESC=MID\nODO-EMPTY-END\n",
        runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void intrinsicFunctionsIncludingCobolFloorModuloAndNumval() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FUNC-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG  PIC S9(20)V99 VALUE -12345678901234567890.01.
        01 WS-INT  PIC S9(22).
        01 WS-NUM  PIC S9(5)V99.
        01 WS-M1   PIC S9(2).
        01 WS-M2   PIC S9(2).
        01 WS-M3   PIC S9(2).
        01 WS-M4   PIC S9(2).
        01 WS-DT   PIC X(21).
        PROCEDURE DIVISION.
           DISPLAY FUNCTION UPPER-CASE(FUNCTION TRIM("  AbCd  ")) "|"
                   FUNCTION LOWER-CASE("XY") "|"
                   FUNCTION REVERSE("1234") "|"
                   FUNCTION LENGTH("HELLO").
           COMPUTE WS-NUM = FUNCTION NUMVAL-C(" $1,234.56CR ").
           COMPUTE WS-INT = FUNCTION INTEGER(WS-BIG).
           *> COBOL MOD(a, b) = a - b * FLOOR(a / b) across all 4 sign combinations.
           COMPUTE WS-M1 = FUNCTION MOD(11, 3).
           COMPUTE WS-M2 = FUNCTION MOD(-11, 3).
           COMPUTE WS-M3 = FUNCTION MOD(11, -3).
           COMPUTE WS-M4 = FUNCTION MOD(-11, -3).
           DISPLAY WS-NUM "|" WS-INT.
           DISPLAY WS-M1 "|" WS-M2 "|" WS-M3 "|" WS-M4.
           DISPLAY FUNCTION MAX(3, 9, 1) "|" FUNCTION MIN(3, 9, 1).
           DISPLAY FUNCTION NUMVAL(" -12.50 ").
           MOVE FUNCTION CURRENT-DATE TO WS-DT.
           DISPLAY WS-DT "|" FUNCTION LENGTH(FUNCTION CURRENT-DATE).
           STOP RUN.
        """;
    String out = runFree(cobol, tempDir).normalizedStdout();
    String[] lines = out.split("\n", -1);
    assertEquals("ABCD|xy|4321|5", lines[0]);
    assertEquals("-01234.56|-0012345678901234567891", lines[1]);
    assertEquals("02|01|-01|-02", lines[2]);
    assertEquals("9|1", lines[3]);
    assertEquals("-12.50", lines[4]);
    String[] dtParts = lines[5].split("\\|");
    assertEquals(2, dtParts.length);
    assertEquals(
        true,
        dtParts[0].matches("\\d{16}[+-]\\d{4}"),
        () -> "Unexpected CURRENT-DATE format: " + dtParts[0]);
    assertEquals("21", dtParts[1]);
    assertEquals("", lines[6]);

    Throwable badNumval =
        runExpectingThrowable(
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-NUMVAL.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-X PIC 9(4).
            PROCEDURE DIVISION.
               COMPUTE WS-X = FUNCTION NUMVAL("12A3").
               STOP RUN.
            """,
            tempDir,
            RunOptions.defaults().withFormat(SourceFormat.FREE));
    assertInstanceOf(ArithmeticException.class, badNumval);
  }

  @Test
  void unclosedIfInsideStringAndUnstringOverflowClosedByNotOnOverflow() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OVF-IF-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-FLAG  PIC 9 VALUE 1.
        01 WS-OUT   PIC X(4) VALUE SPACES.
        01 WS-PTR   PIC 9(2) VALUE 1.
        01 WS-SRC   PIC X(3) VALUE "X,Y".
        01 WS-A     PIC X(4) VALUE SPACES.
        01 WS-B     PIC X(4) VALUE SPACES.
        01 WS-UPTR  PIC 9(2) VALUE 1.
        PROCEDURE DIVISION.
           *> Overflow branch: unclosed IF must be closed by NOT ON OVERFLOW.
           STRING "ABCDEF" DELIMITED BY SIZE INTO WS-OUT
              WITH POINTER WS-PTR
              ON OVERFLOW
                 IF WS-FLAG = 1
                    DISPLAY "STR-OVF-IF"
              NOT ON OVERFLOW
                 DISPLAY "STR-BAD"
           END-STRING.
           *> Non-overflow branch: NOT ON OVERFLOW runs cleanly.
           MOVE 1 TO WS-PTR.
           MOVE SPACES TO WS-OUT.
           STRING "AB" DELIMITED BY SIZE INTO WS-OUT
              WITH POINTER WS-PTR
              ON OVERFLOW
                 IF WS-FLAG = 1
                    DISPLAY "STR-BAD-OVF"
              NOT ON OVERFLOW
                 DISPLAY "STR-NO-OVF:" WS-OUT
           END-STRING.
           *> UNSTRING overflow and non-overflow with unclosed IF.
           MOVE 9 TO WS-UPTR.
           UNSTRING WS-SRC DELIMITED BY "," INTO WS-A WS-B
              WITH POINTER WS-UPTR
              ON OVERFLOW
                 IF WS-FLAG = 1
                    DISPLAY "UNSTR-OVF-IF"
              NOT ON OVERFLOW
                 DISPLAY "UNSTR-BAD"
           END-UNSTRING.
           MOVE 1 TO WS-UPTR.
           UNSTRING WS-SRC DELIMITED BY "," INTO WS-A WS-B
              WITH POINTER WS-UPTR
              ON OVERFLOW
                 IF WS-FLAG = 1
                    DISPLAY "UNSTR-BAD-OVF"
              NOT ON OVERFLOW
                 DISPLAY "UNSTR-NO-OVF:" WS-A ":" WS-B
           END-UNSTRING.
           STOP RUN.
        """;
    assertEquals(
        "STR-OVF-IF\nSTR-NO-OVF:AB  \nUNSTR-OVF-IF\nUNSTR-NO-OVF:X   :Y   \n",
        runFree(cobol, tempDir).normalizedStdout());
  }
}
