package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.support.CobolTestHarness.RunOptions;
import dev.cblang.support.CobolTestHarness.RunResult;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL console, clock, environment, and command-line I/O ({@code ACCEPT},
 * {@code DISPLAY ... UPON SYSERR}, {@code DISPLAY ... WITH NO ADVANCING}, {@code
 * ENVIRONMENT-NAME}/{@code ENVIRONMENT-VALUE}, and {@code COMMAND-LINE}).
 */
@Tag("spec")
class CobolConsoleAndEnvironmentSpecTest {

  @TempDir Path tempDir;

  @Test
  void acceptFromStdinUtf8SignedNumericAndEof() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STDIN-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NAME PIC X(8).
        01 WS-QTY  PIC 9(3).
        01 WS-AMT  PIC S9(4)V9(2).
        01 WS-EOF  PIC X(4).
        PROCEDURE DIVISION.
           ACCEPT WS-NAME.
           ACCEPT WS-QTY.
           ACCEPT WS-AMT.
           ACCEPT WS-EOF.
           DISPLAY WS-NAME "|" WS-QTY "|" WS-AMT "|" WS-EOF.
           STOP RUN.
        """;
    RunResult res =
        runFree(cobol, tempDir, RunOptions.defaults().withStdin("Caf\u00e9\n42\n-123.45\n"));
    assertEquals("Caf\u00e9    |042|-0123.45|    \n", res.normalizedStdout());
    assertEquals("", res.normalizedStderr());
  }

  @Test
  void acceptSystemDateDayTimeAndDayOfWeek() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CLOCK-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 D6  PIC 9(6).
        01 D8  PIC 9(8).
        01 DY5 PIC 9(5).
        01 DY7 PIC 9(7).
        01 DOW PIC 9(1).
        01 TM8 PIC 9(8).
        PROCEDURE DIVISION.
           ACCEPT D6  FROM DATE.
           ACCEPT D8  FROM DATE YYYYMMDD.
           ACCEPT DY5 FROM DAY.
           ACCEPT DY7 FROM DAY YYYYDDD.
           ACCEPT DOW FROM DAY-OF-WEEK.
           ACCEPT TM8 FROM TIME.
           DISPLAY D6 "|" D8 "|" DY5 "|" DY7 "|" DOW "|" TM8.
           STOP RUN.
        """;
    RunResult res = runFree(cobol, tempDir);
    String[] parts = res.normalizedStdout().trim().split("\\|");
    assertEquals(6, parts.length);
    assertTrue(parts[0].matches("\\d{6}"), parts[0]);
    assertTrue(parts[1].matches("\\d{8}"), parts[1]);
    assertTrue(parts[2].matches("\\d{5}"), parts[2]);
    assertTrue(parts[3].matches("\\d{7}"), parts[3]);
    assertTrue(parts[4].matches("[1-7]"), parts[4]);
    assertTrue(parts[5].matches("\\d{8}"), parts[5]);
  }

  @Test
  void environmentCommandLineSyserrAndNoAdvancing() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ENV-CLI-SPEC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ENV1 PIC X(10).
        01 WS-ENV2 PIC X(10).
        01 WS-MISS PIC X(6).
        01 WS-CMD  PIC X(30).
        PROCEDURE DIVISION.
           DISPLAY "SPEC_VAR" UPON ENVIRONMENT-NAME.
           ACCEPT WS-ENV1 FROM ENVIRONMENT-VALUE.
           ACCEPT WS-ENV2 FROM ENVIRONMENT "SPEC_VAR".
           ACCEPT WS-MISS FROM ENVIRONMENT "PATH".
           ACCEPT WS-CMD FROM COMMAND-LINE.
           DISPLAY "A" WITH NO ADVANCING.
           DISPLAY "B|" FUNCTION TRIM(WS-ENV1) "|" FUNCTION TRIM(WS-ENV2)
               "|[" WS-MISS "]|" FUNCTION TRIM(WS-CMD).
           DISPLAY "ERR-LINE" UPON SYSERR.
           STOP RUN.
        """;
    // Empty host-env isolation ensures PATH is absent unless explicitly provided.
    RunResult res =
        runFree(
            cobol,
            tempDir,
            RunOptions.defaults()
                .withEnv(Map.of("SPEC_VAR", "HELLO"))
                .withArgs(List.of("alpha", "--flag=1")));
    assertEquals("AB|HELLO|HELLO|[      ]|alpha --flag=1\n", res.normalizedStdout());
    assertEquals("ERR-LINE\n", res.normalizedStderr());
  }
}
