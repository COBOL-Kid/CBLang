package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.support.CobolTestHarness.RunResult;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL control flow semantics: period vs {@code END-*} scope termination,
 * {@code EVALUATE}, paragraphs/sections and adaptive 3-mode emission, {@code PERFORM} ({@code
 * THRU}, {@code TIMES}, {@code TEST BEFORE|AFTER UNTIL}, ANSI COBOL-85 multi-level {@code VARYING
 * ... AFTER}), {@code GO TO [DEPENDING ON]}, {@code EXIT}, {@code STOP RUN [RETURNING]}, and {@code
 * GOBACK}.
 */
@Tag("spec")
class CobolControlFlowSpecTest {

  @TempDir Path tempDir;

  @Test
  void periodTerminationExplicitEndTerminatorsAndEvaluate() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SCOPE-EVAL-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 A PIC 9 VALUE 1.
        01 B PIC 9 VALUE 2.
        01 CODE-V PIC X VALUE "B".
           88 IS-B VALUE "B".
        PROCEDURE DIVISION.
           *> Single period closes nested IFs; END-IF closes only inner IF.
           IF A = 1
              IF B = 9
                 DISPLAY "SKIP"
              END-IF
              DISPLAY "AFTER-INNER-END-IF".
           DISPLAY "AFTER-PERIOD".
           IF A = 9
              CONTINUE
           ELSE
              IF B = 2
                 DISPLAY "MATCH-ELSE-INNER".
           DISPLAY "AFTER-MULTI-CLOSE".
           EVALUATE CODE-V ALSO B
              WHEN "A" ALSO ANY
                 DISPLAY "BAD-A"
              WHEN "B" THRU "C" ALSO NOT 1 THRU 1
                 DISPLAY "EVAL-MATCH-BC"
              WHEN "B" ALSO 2
                 DISPLAY "BAD-FALLTHROUGH"
              WHEN OTHER
                 DISPLAY "BAD-OTHER"
           END-EVALUATE.
           EVALUATE TRUE
              WHEN IS-B
                 DISPLAY "EVAL-TRUE-88"
              WHEN OTHER
                 DISPLAY "BAD-88"
           END-EVALUATE.
           STOP RUN.
        """;
    String expected =
        "AFTER-INNER-END-IF\nAFTER-PERIOD\nMATCH-ELSE-INNER\nAFTER-MULTI-CLOSE\n"
            + "EVAL-MATCH-BC\nEVAL-TRUE-88\n";
    RunResult res = runFree(cobol, tempDir);
    assertEquals(expected, res.normalizedStdout());
    assertFalse(res.javaSource().contains("_cblExec"));
  }

  @Test
  void performTimesAndAnsiCobol85MultiLevelVaryingBeforeAndAfter() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PERFORM-VARY-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N     PIC S9(2) VALUE 3.
        01 WS-CNT   PIC 9(2) VALUE 0.
        01 WS-I     PIC 9(2) VALUE 0.
        01 WS-J     PIC 9(2) VALUE 0.
        01 WS-ACC   PIC 9(3) VALUE 0.
        PROCEDURE DIVISION.
           *> PERFORM N TIMES snapshots N at entry; 0 and negative counts run 0 times.
           PERFORM WS-N TIMES
              ADD 1 TO WS-CNT
              MOVE 99 TO WS-N
           END-PERFORM.
           MOVE 0 TO WS-N.
           PERFORM WS-N TIMES
              ADD 1 TO WS-CNT
           END-PERFORM.
           MOVE -5 TO WS-N.
           PERFORM WS-N TIMES
              ADD 1 TO WS-CNT
           END-PERFORM.
           DISPLAY "TIMES=" WS-CNT.

           *> TEST BEFORE multi-level VARYING: outer resets inner when UNTIL satisfied.
           MOVE 0 TO WS-ACC.
           PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 2
              AFTER WS-J FROM 1 BY 1 UNTIL WS-J > 3
              ADD 1 TO WS-ACC
           END-PERFORM.
           DISPLAY "BEFORE=" WS-I "|" WS-J "|" WS-ACC.

           *> TEST AFTER multi-level VARYING: body executes before checking UNTIL, leaving
           *> final loop indices at the terminating values (2, 3) after 6 iterations.
           MOVE 0 TO WS-ACC.
           PERFORM WITH TEST AFTER VARYING WS-I FROM 1 BY 1 UNTIL WS-I = 2
              AFTER WS-J FROM 1 BY 1 UNTIL WS-J = 3
              IF WS-J = 2
                 EXIT PERFORM CYCLE
              END-IF
              ADD 1 TO WS-ACC
           END-PERFORM.
           DISPLAY "AFTER=" WS-I "|" WS-J "|" WS-ACC.
           STOP RUN.
        """;
    assertEquals(
        "TIMES=03\nBEFORE=03|01|006\nAFTER=02|03|004\n",
        runFree(cobol, tempDir).normalizedStdout());
  }

  @Test
  void mode1StructuredSectionsExitParagraphAndExitSection() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MODE1-EXIT-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SMALL PIC 9 VALUE 9.
        PROCEDURE DIVISION.
        MAIN-SEC SECTION.
        MAIN-PARA.
           PERFORM SHARED-P OF SEC-TWO.
           PERFORM SEC-ONE.
           PERFORM STEP-A THRU STEP-B.
           PERFORM STOP-IN-ERR.
           DISPLAY "NEVER".
        STEP-A.
           DISPLAY "A".
           EXIT PARAGRAPH.
           DISPLAY "A-SKIP".
        STEP-B.
           DISPLAY "B".
        STOP-IN-ERR.
           ADD 5 TO WS-SMALL
              ON SIZE ERROR
                 DISPLAY "STOP-ERR"
                 STOP RUN RETURNING 13
           END-ADD.
        SEC-ONE SECTION.
        SHARED-P.
           DISPLAY "SEC1".
           EXIT SECTION.
        AFTER-EXIT.
           DISPLAY "SEC1-SKIP".
        SEC-TWO SECTION.
        SHARED-P.
           DISPLAY "SEC2".
        """;
    RunResult res = runFree(cobol, tempDir);
    assertFalse(res.javaSource().contains("_cblExec"));
    assertEquals(13, res.returnCode());
    assertEquals("SEC2\nSEC1\nA\nB\nSTOP-ERR\n", res.normalizedStdout());
  }

  @Test
  void mode2DispatcherGoToDependingOnPerformThruAndGoback() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MODE2-GOTO-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SEL PIC S9(12) VALUE 0.
        01 WS-N   PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
        MAIN-P.
           PERFORM LOOP-START.
           PERFORM THRU-A THRU THRU-EXIT.
           MOVE -1 TO WS-SEL.
           GO TO T1 T2 DEPENDING ON WS-SEL.
           DISPLAY "NEG-FALL".
           MOVE 0 TO WS-SEL.
           GO TO T1 T2 DEPENDING ON WS-SEL.
           DISPLAY "ZERO-FALL".
           MOVE 4294967297 TO WS-SEL.
           GO TO T1 T2 DEPENDING ON WS-SEL.
           DISPLAY "BIG-FALL".
           MOVE 2 TO WS-SEL.
           GO TO T1 T2 DEPENDING ON WS-SEL.
        T1.
           DISPLAY "T1".
        T2.
           DISPLAY "T2".
           MOVE 9 TO RETURN-CODE.
           GOBACK.
        LOOP-START.
           ADD 1 TO WS-N.
           IF WS-N < 3 GO TO LOOP-START END-IF.
           DISPLAY "LOOP=" WS-N.
        THRU-A.
           DISPLAY "THRU-A".
           GO TO DETOUR.
        THRU-MID.
           DISPLAY "THRU-SKIP".
        THRU-EXIT.
           DISPLAY "THRU-END".
           EXIT.
        DETOUR.
           DISPLAY "DETOUR".
           GO TO THRU-EXIT.
        """;
    RunResult res = runFree(cobol, tempDir);
    assertTrue(res.javaSource().contains("_cblExec"));
    assertEquals(9, res.returnCode());
    assertEquals(
        "LOOP=03\nTHRU-A\nDETOUR\nTHRU-END\nNEG-FALL\nZERO-FALL\nBIG-FALL\nT2\n",
        res.normalizedStdout());
  }
}
