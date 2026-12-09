package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 2 Milestone 2.2: per-target {@code ROUNDED}, {@code [NOT] [ON]
 * SIZE ERROR}, explicit scope terminators ({@code END-ADD}, {@code END-SUBTRACT}, {@code
 * END-MULTIPLY}, {@code END-DIVIDE}, {@code END-COMPUTE}, {@code END-DISPLAY}), {@code CONTINUE},
 * and {@code ACCEPT} ({@code stdin} and system date/time).
 */
@Tag("tier1")
@Tag("phase2")
class Phase2Milestone2E2eTest {

  @Test
  void roundedSemanticsAcrossAllFiveArithmeticVerbsAndDivideRemainder(@TempDir Path tmp)
      throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M22-ROUNDED-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 A PIC 9(2) VALUE 0.",
            "01 B PIC 9(2) VALUE 0.",
            "01 C PIC S9(2) VALUE 0.",
            "01 D PIC 9(2)V99 VALUE 0.",
            "01 E PIC 9(2)V99 VALUE 0.",
            "01 Q PIC 9(2) VALUE 0.",
            "01 R PIC 9(2) VALUE 0.",
            "PROCEDURE DIVISION.",
            "ADD 1.5 TO A ROUNDED B END-ADD.",
            "SUBTRACT 1.5 FROM C ROUNDED END-SUBTRACT.",
            "MULTIPLY 2.5 BY 1 GIVING D ROUNDED E END-MULTIPLY.",
            "DIVIDE 2 BY 3 GIVING D ROUNDED E END-DIVIDE.",
            "DIVIDE 11 BY 3 GIVING Q ROUNDED REMAINDER R END-DIVIDE.",
            "DISPLAY A \"|\" B \"|\" C \"|\" D \"|\" E \"|\" Q \"|\" R END-DISPLAY.",
            "COMPUTE A ROUNDED B = 2.5 END-COMPUTE.",
            "COMPUTE C ROUNDED = -1.5 END-COMPUTE.",
            "DISPLAY A \"|\" B \"|\" C.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m22_rounded.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(cbl, workDir, "02|01|-02|00.67|00.66|04|02\n03|02|-02\n");
  }

  @Test
  void sizeErrorSemanticsOverflowDivByZeroTargetPreservationAndMultiTarget(@TempDir Path tmp)
      throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M22-SIZE-ERR-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 S1 PIC 9(2) VALUE 11.",
            "01 S2 PIC 9(4) VALUE 0.",
            "01 Z  PIC 9 VALUE 0.",
            "PROCEDURE DIVISION.",
            "ADD 95 TO S1",
            "    ON SIZE ERROR DISPLAY \"ADD-OVF:\" S1",
            "    NOT ON SIZE ERROR DISPLAY \"BAD\"",
            "END-ADD.",
            "ADD 5 TO S1",
            "    ON SIZE ERROR DISPLAY \"BAD\"",
            "    NOT ON SIZE ERROR DISPLAY \"ADD-OK:\" S1",
            "END-ADD.",
            "COMPUTE S1 S2 = 123",
            "    ON SIZE ERROR DISPLAY \"MULTI:\" S1 \"/\" S2",
            "END-COMPUTE.",
            "DIVIDE 10 BY Z GIVING S1",
            "    ON SIZE ERROR DISPLAY \"DIV0:\" S1",
            "END-DIVIDE.",
            "COMPUTE S1 = 10 / Z",
            "    ON SIZE ERROR DISPLAY \"COMP-DIV0:\" S1",
            "END-COMPUTE.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m22_size_err.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(
        cbl, workDir, "ADD-OVF:11\nADD-OK:16\nMULTI:16/0123\nDIV0:16\nCOMP-DIV0:16\n");
  }

  @Test
  void scopeTerminatorsNestedInsideIfElseAndContinue(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M22-SCOPE-E2E.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 X PIC 9(2) VALUE 10.",
            "PROCEDURE DIVISION.",
            "IF X = 10",
            "    ADD 5 TO X END-ADD",
            "    SUBTRACT 2 FROM X END-SUBTRACT",
            "    MULTIPLY 2 BY X END-MULTIPLY",
            "    DIVIDE 2 INTO X END-DIVIDE",
            "    COMPUTE X = X + 1 END-COMPUTE",
            "    DISPLAY \"THEN:\" X END-DISPLAY",
            "ELSE",
            "    CONTINUE",
            "END-IF.",
            "IF X = 99",
            "    CONTINUE",
            "ELSE",
            "    CONTINUE",
            "    DISPLAY \"ELSE-OK\" END-DISPLAY",
            "END-IF.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m22_scope.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(cbl, workDir, "THEN:14\nELSE-OK\n");
  }

  @Test
  void acceptFromStdinCliAndStandaloneWithUtf8AndEof(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M22-ACCEPT-STDIN.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-NAME PIC X(8).",
            "01 WS-QTY  PIC 9(3).",
            "01 WS-AMT  PIC S9(4)V9(2).",
            "01 WS-EOF  PIC X(4).",
            "PROCEDURE DIVISION.",
            "ACCEPT WS-NAME.",
            "ACCEPT WS-QTY.",
            "ACCEPT WS-AMT.",
            "ACCEPT WS-EOF.",
            "DISPLAY WS-NAME \"|\" WS-QTY \"|\" WS-AMT \"|\" WS-EOF.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m22_accept_stdin.cbl", source);
    Path workDir = tmp.resolve("work");
    Path outDir = tmp.resolve("out");
    Files.createDirectories(workDir);

    String stdin = "Café\n42\n-123.45\n";
    String expected = "Café    |042|-0123.45|    \n";

    // CLI cblang run with CWD + isolated tmp hygiene
    runAndAssertExactStdoutWithStdin(cbl, workDir, stdin, expected);

    // Standalone cblang build + javac + java
    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithStdin(cbl, outDir, workDir, "M22AcceptStdin", stdin);
    assertEquals(0, standalone.javaResult().exitCode());
    assertEquals("", standalone.javaResult().normalizedStderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void acceptSystemDateDayDayOfWeekAndTime(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M22-ACCEPT-TIME.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 D6  PIC 9(6).",
            "01 D8  PIC 9(8).",
            "01 DY5 PIC 9(5).",
            "01 DY7 PIC 9(7).",
            "01 DOW PIC 9(1).",
            "01 TM8 PIC 9(8).",
            "PROCEDURE DIVISION.",
            "ACCEPT D6  FROM DATE.",
            "ACCEPT D8  FROM DATE YYYYMMDD.",
            "ACCEPT DY5 FROM DAY.",
            "ACCEPT DY7 FROM DAY YYYYDDD.",
            "ACCEPT DOW FROM DAY-OF-WEEK.",
            "ACCEPT TM8 FROM TIME.",
            "DISPLAY D6 \"|\" D8 \"|\" DY5 \"|\" DY7 \"|\" DOW \"|\" TM8.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "m22_accept_time.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    ProcessResult res = runClean(cbl, workDir);
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("", res.normalizedStderr());
    String[] parts = res.normalizedStdout().trim().split("\\|");
    assertEquals(6, parts.length, () -> "Unexpected output: " + res.stdout());
    assertTrue(parts[0].matches("\\d{6}"), () -> "DATE: " + parts[0]);
    assertTrue(parts[1].matches("\\d{8}"), () -> "DATE YYYYMMDD: " + parts[1]);
    assertTrue(parts[2].matches("\\d{5}"), () -> "DAY: " + parts[2]);
    assertTrue(parts[3].matches("\\d{7}"), () -> "DAY YYYYDDD: " + parts[3]);
    assertTrue(parts[4].matches("[1-7]"), () -> "DAY-OF-WEEK: " + parts[4]);
    assertTrue(parts[5].matches("\\d{8}"), () -> "TIME: " + parts[5]);
  }

  @Test
  void rejectsInvalidMilestone22Constructs(@TempDir Path tmp) throws Exception {
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    Path strayEnd =
        writeCobol(
            tmp,
            "stray_end.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. STRAY-END.",
                "PROCEDURE DIVISION.",
                "END-ADD.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(strayEnd, workDir);

    Path alphaRounded =
        writeCobol(
            tmp,
            "alpha_rounded.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. ALPHA-ROUND.",
                "DATA DIVISION.",
                "WORKING-STORAGE SECTION.",
                "01 WS-X PIC X(4).",
                "PROCEDURE DIVISION.",
                "ADD 1 TO WS-X ROUNDED.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(alphaRounded, workDir);

    Path badAcceptFrom =
        writeCobol(
            tmp,
            "bad_accept.cbl",
            String.join(
                "\n",
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. BAD-ACCEPT.",
                "DATA DIVISION.",
                "WORKING-STORAGE SECTION.",
                "01 WS-X PIC X(8).",
                "PROCEDURE DIVISION.",
                "ACCEPT WS-X FROM BOGUS.",
                "STOP RUN."));
    assertSourceErrorOnBuildAndRun(badAcceptFrom, workDir);
  }
}
