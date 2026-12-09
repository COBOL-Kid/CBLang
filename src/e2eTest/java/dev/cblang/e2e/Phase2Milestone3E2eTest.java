package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 2 Milestone 2.3: hierarchical data ({@code 01}–{@code 49},
 * {@code FILLER}, omitted names), hybrid {@code byte[]} record buffers and codecs (IBM zoned
 * overpunch + {@code SIGN}, {@code COMP-3}, big-endian {@code BINARY}, {@code COMP-1}/{@code
 * COMP-2}), {@code REDEFINES}, {@code OCCURS} (1D/2D, ODO, {@code INDEXED BY}), {@code OF}/{@code
 * IN} qualification, level-88 + {@code SET}, and {@code INITIALIZE}.
 */
@Tag("tier1")
@Tag("phase2")
class Phase2Milestone3E2eTest {

  @Test
  void hierarchicalGroupsFillerGroupMoveAndRedefinesCodecs(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-GROUPS-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 EMP-REC.",
            "   05 EMP-NAME PIC X(6) VALUE \"ALICE\".",
            "   05 FILLER   PIC X(1) VALUE \"-\".",
            "   05          PIC X(3) VALUE \"DEV\".",
            "   05 EMP-BAL  PIC S9(4) VALUE -25.",
            "   05 EMP-LS   PIC S9(3) SIGN LEADING SEPARATE VALUE +42.",
            "   05 EMP-TS   PIC S9(3) SIGN TRAILING SEPARATE VALUE -7.",
            "   05 EMP-P3   PIC S9(5)V99 COMP-3 VALUE 123.45.",
            "   05 EMP-BIN  PIC S9(4) COMP VALUE -15.",
            "   05 EMP-F1   USAGE COMP-1 VALUE 2.5.",
            "   05 EMP-F2   USAGE COMP-2 VALUE -3.75.",
            "01 EMP-RAW REDEFINES EMP-REC.",
            "   05 RAW-HEAD PIC X(10).",
            "   05 RAW-BAL  PIC X(4).",
            "   05 RAW-LS   PIC X(4).",
            "   05 RAW-TS   PIC X(4).",
            "   05 FILLER   PIC X(18).",
            "01 COPY-HEAD PIC X(10) VALUE SPACES.",
            "PROCEDURE DIVISION.",
            "MOVE RAW-HEAD TO COPY-HEAD.",
            "DISPLAY COPY-HEAD \"|\" RAW-BAL \"|\" RAW-LS \"|\" RAW-TS.",
            "DISPLAY EMP-BAL \"|\" EMP-LS \"|\" EMP-TS \"|\" EMP-P3 \"|\" EMP-BIN \"|\" EMP-F1 \"|\" EMP-F2.",
            "IF EMP-RAW = EMP-REC THEN",
            "   DISPLAY \"EQ-OK\"",
            "END-IF.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m23_groups.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(
        cbl,
        workDir,
        "ALICE -DEV|002N|+042|007-\n-0025|042|-007|00123.45|-0015|2.5|-3.75\nEQ-OK\n");
  }

  @Test
  void occurs1D2DIndexedByOdoAndRuntimeBoundsFailure(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-OCCURS-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-LIMIT PIC 9(2) VALUE 2.",
            "01 WS-SAVE  PIC 9(2) VALUE 0.",
            "01 MATRIX.",
            "   05 ROW OCCURS 1 TO 3 TIMES DEPENDING ON WS-LIMIT INDEXED BY R-IX.",
            "      10 CELL PIC 9(3) OCCURS 2 TIMES INDEXED BY C-IX.",
            "PROCEDURE DIVISION.",
            "SET R-IX TO 1.",
            "SET C-IX TO 1.",
            "MOVE 11 TO CELL(R-IX, C-IX).",
            "SET C-IX UP BY 1.",
            "MOVE 12 TO CELL(R-IX, C-IX).",
            "SET R-IX UP BY 1.",
            "SET C-IX DOWN BY 1.",
            "MOVE 21 TO CELL(R-IX, C-IX).",
            "SET C-IX UP BY 1.",
            "MOVE 22 TO CELL(R-IX, C-IX).",
            "SET WS-SAVE TO R-IX.",
            "DISPLAY CELL(1, 1) \"|\" CELL(1, 2) \"|\" CELL(2, 1) \"|\" CELL(2, 2) \"|\" WS-SAVE.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m23_occurs.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(cbl, workDir, "011|012|021|022|02\n");

    // Exceeding ODO current limit (WS-LIMIT = 2, accessing slot 3) must fail at runtime.
    String odoOob =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-ODO-OOB.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-N PIC 9(2) VALUE 2.",
            "01 T.",
            "   05 X PIC 9(2) OCCURS 1 TO 5 TIMES DEPENDING ON WS-N.",
            "PROCEDURE DIVISION.",
            "DISPLAY X(3).",
            "STOP RUN.");
    Path oobFile = writeCobol(tmp, "m23_odo_oob.cbl", odoOob);
    ProcessResult res = runWithIsolatedTmp(oobFile, workDir, tmp.resolve("oob-tmp"));
    assertNotEquals(0, res.exitCode(), "Expected non-zero exit on ODO OOB");
    assertTrue(
        res.stderr().contains("IndexOutOfBoundsException"),
        () -> "Expected IndexOutOfBoundsException on stderr, got:\n" + res.stderr());
  }

  @Test
  void qualificationLevel88SetAndInitialize(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-QUAL-88-INIT.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 REC-A.",
            "   05 CODE-V PIC 9(2) VALUE 5.",
            "      88 IS-SMALL VALUES ARE 1 2 3 THRU 6.",
            "      88 IS-BIG   VALUE 99.",
            "   05 FILLER PIC X(2) VALUE \"##\".",
            "   05 LABEL  PIC X(4) VALUE \"ORIG\".",
            "01 REC-A-RAW REDEFINES REC-A PIC X(8).",
            "01 REC-B.",
            "   05 CODE-V PIC 9(2) VALUE 10.",
            "   05 LABEL  PIC X(4) VALUE \"KEEP\".",
            "PROCEDURE DIVISION.",
            "IF IS-SMALL OF REC-A AND NOT IS-BIG IN REC-A THEN",
            "   DISPLAY \"SMALL:\" CODE-V OF REC-A \"|\" CODE-V IN REC-B",
            "END-IF.",
            "SET IS-BIG OF REC-A TO TRUE.",
            "IF IS-BIG OF REC-A THEN",
            "   DISPLAY \"BIG:\" CODE-V OF REC-A",
            "END-IF.",
            "INITIALIZE REC-A.",
            "DISPLAY \"INIT1:\" REC-A-RAW.",
            "INITIALIZE REC-A REPLACING NUMERIC DATA BY 7 ALPHANUMERIC BY \"Z\".",
            "DISPLAY \"INIT2:\" REC-A-RAW.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m23_qual_88_init.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(cbl, workDir, "SMALL:05|10\nBIG:99\nINIT1:00##    \nINIT2:07##Z   \n");

    // Ambiguous unqualified reference must fail compilation with clear diagnostic.
    String ambig =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-AMBIG.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 G1.",
            "   05 X PIC 9 VALUE 1.",
            "01 G2.",
            "   05 X PIC 9 VALUE 2.",
            "PROCEDURE DIVISION.",
            "DISPLAY X.",
            "STOP RUN.");
    Path ambigFile = writeCobol(tmp, "m23_ambig.cbl", ambig);
    ProcessResult ambigRes = build(ambigFile, tmp.resolve("out"), workDir);
    assertEquals(1, ambigRes.exitCode());
    assertTrue(ambigRes.stderr().contains("Ambiguous reference"), () -> ambigRes.stderr());
  }
}
