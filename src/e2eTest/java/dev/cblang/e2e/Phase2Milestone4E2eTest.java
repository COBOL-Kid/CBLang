package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 2 Milestone 2.4: paragraphs, sections, inline and out-of-line
 * {@code PERFORM} ({@code THRU}, {@code TIMES}, {@code TEST BEFORE|AFTER UNTIL}, {@code VARYING} +
 * {@code AFTER}), {@code GO TO} (+ {@code DEPENDING ON}), {@code EXIT} ({@code EXIT}, {@code EXIT
 * PERFORM [CYCLE]}, {@code EXIT PARAGRAPH}, {@code EXIT SECTION}), {@code EVALUATE} ({@code ALSO},
 * {@code TRUE}/{@code FALSE}, {@code ANY}, {@code THRU}, {@code WHEN OTHER}, {@code END-EVALUATE}),
 * and adaptive 3-mode code generation (Mode 0 flat, Mode 1 structured, Mode 2 {@code _cblExec}
 * dispatcher).
 */
@Tag("tier1")
@Tag("phase2")
class Phase2Milestone4E2eTest {

  @Test
  void mode0FlatInlinePerformAndEvaluate(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-MODE0-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-N     PIC 9(2) VALUE 3.",
            "01 WS-CNT   PIC 9(2) VALUE 0.",
            "01 WS-I     PIC 9(2) VALUE 0.",
            "01 WS-J     PIC 9(2) VALUE 0.",
            "01 WS-ACC   PIC 9(4) VALUE 0.",
            "01 WS-CODE  PIC X(1) VALUE \"B\".",
            "   88 IS-B VALUE \"B\".",
            "PROCEDURE DIVISION.",
            "PERFORM WS-N TIMES",
            "   ADD 1 TO WS-CNT",
            "   MOVE 99 TO WS-N",
            "END-PERFORM.",
            "DISPLAY \"TIMES=\" WS-CNT.",
            "PERFORM WITH TEST AFTER VARYING WS-I FROM 1 BY 1 UNTIL WS-I = 2",
            "   AFTER WS-J FROM 1 BY 1 UNTIL WS-J = 3",
            "   IF WS-J = 2 EXIT PERFORM CYCLE END-IF",
            "   ADD 1 TO WS-ACC",
            "END-PERFORM.",
            "DISPLAY \"VARY=\" WS-I \"|\" WS-J \"|\" WS-ACC.",
            "EVALUATE WS-CODE ALSO WS-CNT",
            "   WHEN \"A\" ALSO ANY",
            "      DISPLAY \"BAD-A\"",
            "   WHEN \"B\" THRU \"C\" ALSO NOT 1 THRU 2",
            "      DISPLAY \"MATCH-BC\"",
            "   WHEN OTHER",
            "      DISPLAY \"BAD-OTHER\"",
            "END-EVALUATE.",
            "EVALUATE TRUE",
            "   WHEN IS-B",
            "      DISPLAY \"88-OK\"",
            "   WHEN OTHER",
            "      DISPLAY \"88-BAD\"",
            "END-EVALUATE.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m24_mode0.cbl", source);
    Path outDir = tmp.resolve("out");
    Path workDir = tmp.resolve("work");
    Files.createDirectories(outDir);
    Files.createDirectories(workDir);

    StandaloneResult res =
        buildCompileAndRunStandalone(cbl, outDir, workDir, "M24Mode0E2e", false, false);
    assertFalse(res.javaSource().contains("_cblExec"));
    assertFalse(res.javaSource().contains("_CblStopRun"));
    assertEquals(
        "TIMES=03\nVARY=02|03|0004\nMATCH-BC\n88-OK\n", res.javaResult().normalizedStdout());
    runAndAssertExactStdout(cbl, workDir, "TIMES=03\nVARY=02|03|0004\nMATCH-BC\n88-OK\n");
  }

  @Test
  void mode1StructuredParagraphsSectionsPerformAndExitUnwinding(@TempDir Path tmp)
      throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-MODE1-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-TBL.",
            "   05 WS-ELEM PIC 9(2) OCCURS 3 TIMES INDEXED BY IX.",
            "01 WS-SUM PIC 9(3) VALUE 0.",
            "01 WS-SMALL PIC 9(1) VALUE 9.",
            "PROCEDURE DIVISION.",
            "MAIN-SEC SECTION.",
            "MAIN-PARA.",
            "MOVE 10 TO WS-ELEM(1).",
            "MOVE 20 TO WS-ELEM(2).",
            "MOVE 30 TO WS-ELEM(3).",
            "PERFORM ADD-ELEM VARYING IX FROM 1 BY 1 UNTIL IX > 3.",
            "DISPLAY \"SUM=\" WS-SUM.",
            "PERFORM SHARED-P OF SEC-TWO.",
            "PERFORM SEC-ONE.",
            "PERFORM STEP-A THRU STEP-B.",
            "PERFORM TRIGGER-STOP.",
            "DISPLAY \"NEVER\".",
            "ADD-ELEM.",
            "ADD WS-ELEM(IX) TO WS-SUM.",
            "STEP-A.",
            "DISPLAY \"A\".",
            "EXIT PARAGRAPH.",
            "DISPLAY \"A-SKIP\".",
            "STEP-B.",
            "DISPLAY \"B\".",
            "TRIGGER-STOP.",
            "ADD 5 TO WS-SMALL",
            "   ON SIZE ERROR",
            "      DISPLAY \"STOP-IN-SE\"",
            "      STOP RUN",
            "END-ADD.",
            "SEC-ONE SECTION.",
            "SHARED-P.",
            "DISPLAY \"SEC1\".",
            "EXIT SECTION.",
            "AFTER-EXIT-SEC.",
            "DISPLAY \"SEC1-SKIP\".",
            "SEC-TWO SECTION.",
            "SHARED-P.",
            "DISPLAY \"SEC2\".");
    Path cbl = writeCobol(tmp, "m24_mode1.cbl", source);
    Path outDir = tmp.resolve("out");
    Path workDir = tmp.resolve("work");
    Files.createDirectories(outDir);
    Files.createDirectories(workDir);

    StandaloneResult res =
        buildCompileAndRunStandalone(cbl, outDir, workDir, "M24Mode1E2e", false, false);
    assertFalse(res.javaSource().contains("_cblExec"));
    assertTrue(res.javaSource().contains("_CblStopRun"));
    assertTrue(res.javaSource().contains("_CblExitSection"));
    assertEquals("SUM=060\nSEC2\nSEC1\nA\nB\nSTOP-IN-SE\n", res.javaResult().normalizedStdout());
    runAndAssertExactStdout(cbl, workDir, "SUM=060\nSEC2\nSEC1\nA\nB\nSTOP-IN-SE\n");
  }

  @Test
  void mode2DispatcherGoToDependingOnAndPerformThruJump(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-MODE2-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-SEL PIC 9(12) VALUE 0.",
            "01 WS-N   PIC 9(2) VALUE 0.",
            "PROCEDURE DIVISION.",
            "MAIN-P.",
            "PERFORM LOOP-START.",
            "PERFORM THRU-A THRU THRU-EXIT.",
            "MOVE 0 TO WS-SEL.",
            "GO TO T1 T2 T3 DEPENDING ON WS-SEL.",
            "DISPLAY \"ZERO-FALL\".",
            "MOVE 4294967297 TO WS-SEL.",
            "GO TO T1 T2 T3 DEPENDING ON WS-SEL.",
            "DISPLAY \"BIG-FALL\".",
            "MOVE 2 TO WS-SEL.",
            "GO TO T1 T2 T3 DEPENDING ON WS-SEL.",
            "T1.",
            "DISPLAY \"T1\".",
            "T2.",
            "DISPLAY \"T2\".",
            "STOP RUN.",
            "T3.",
            "DISPLAY \"T3\".",
            "STOP RUN.",
            "LOOP-START.",
            "ADD 1 TO WS-N.",
            "IF WS-N < 3 GO TO LOOP-START END-IF.",
            "DISPLAY \"LOOP=\" WS-N.",
            "THRU-A.",
            "DISPLAY \"THRU-A\".",
            "GO TO DETOUR.",
            "THRU-MID.",
            "DISPLAY \"THRU-MID-SKIP\".",
            "THRU-EXIT.",
            "DISPLAY \"THRU-END\".",
            "EXIT.",
            "DETOUR.",
            "DISPLAY \"DETOUR\".",
            "GO TO THRU-EXIT.");
    Path cbl = writeCobol(tmp, "m24_mode2.cbl", source);
    Path outDir = tmp.resolve("out");
    Path workDir = tmp.resolve("work");
    Files.createDirectories(outDir);
    Files.createDirectories(workDir);

    StandaloneResult res =
        buildCompileAndRunStandalone(cbl, outDir, workDir, "M24Mode2E2e", false, false);
    assertTrue(res.javaSource().contains("_cblExec"));
    assertEquals(
        "LOOP=03\nTHRU-A\nDETOUR\nTHRU-END\nZERO-FALL\nBIG-FALL\nT2\n",
        res.javaResult().normalizedStdout());
    runAndAssertExactStdout(
        cbl, workDir, "LOOP=03\nTHRU-A\nDETOUR\nTHRU-END\nZERO-FALL\nBIG-FALL\nT2\n");
  }

  @Test
  void negativeControlFlowDiagnostics(@TempDir Path tmp) throws Exception {
    Path badTarget =
        writeCobol(
            tmp,
            "m24_bad_target.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. BAD-TGT.",
                "PROCEDURE DIVISION.",
                "PERFORM NO-SUCH-PARA.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(badTarget, tmp.resolve("w1"));

    Path badExit =
        writeCobol(
            tmp,
            "m24_bad_exit.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. BAD-EXIT.",
                "PROCEDURE DIVISION.",
                "EXIT PERFORM.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(badExit, tmp.resolve("w2"));

    Path badArity =
        writeCobol(
            tmp,
            "m24_bad_arity.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. BAD-ARITY.",
                "DATA DIVISION.",
                "WORKING-STORAGE SECTION.",
                "01 WS-A PIC 9 VALUE 1.",
                "PROCEDURE DIVISION.",
                "EVALUATE WS-A",
                "   WHEN 1 ALSO 2 DISPLAY \"BAD\"",
                "END-EVALUATE.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(badArity, tmp.resolve("w3"));
  }
}
