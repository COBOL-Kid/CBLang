package dev.cblang.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("tier1")
@Tag("phase3")
class Phase3Milestone3E2eTest {

  @Test
  void stopRunReturningAndGobackPropagateExitCodeAndSyserrAndEnv(@TempDir Path workDir)
      throws Exception {
    String exitProg =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-EXIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ENV1 PIC X(10).
        01 WS-ENV2 PIC X(10).
        PROCEDURE DIVISION.
            DISPLAY "CBL_M33_VAR" UPON ENVIRONMENT-NAME.
            ACCEPT WS-ENV1 FROM ENVIRONMENT-VALUE.
            ACCEPT WS-ENV2 FROM ENVIRONMENT "CBL_M33_VAR".
            DISPLAY "OUT:" FUNCTION TRIM(WS-ENV1) ":" FUNCTION TRIM(WS-ENV2).
            DISPLAY "ERR:warn" UPON SYSERR.
            STOP RUN RETURNING 42.
        END PROGRAM M33-EXIT.
        """;

    Path src = Files.writeString(workDir.resolve("m33_exit.cbl"), exitProg, StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult res =
        CblangCliHarness.runRawCliWithEnv(
            workDir, Map.of("CBL_M33_VAR", "ROCKET"), "run", src.toString());
    assertEquals(42, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("OUT:ROCKET:ROCKET\n", res.normalizedStdout());
    assertEquals("ERR:warn\n", res.normalizedStderr());

    String returnCodeProg =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-RC.
        PROCEDURE DIVISION.
            MOVE 7 TO RETURN-CODE.
            DISPLAY "RC=" RETURN-CODE.
            GOBACK.
        """;
    Path rcSrc =
        Files.writeString(workDir.resolve("m33_rc.cbl"), returnCodeProg, StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult rcRes =
        CblangCliHarness.runRawCli(workDir, "run", rcSrc.toString());
    assertEquals(7, rcRes.exitCode(), () -> "stderr: " + rcRes.stderr());
    assertEquals("RC=000000007\n", rcRes.normalizedStdout());
  }

  @Test
  void integratedBusinessReportProgramRunsEndToEnd(@TempDir Path workDir) throws Exception {
    String reportProg =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-REPORT.
        AUTHOR. CBLANG-E2E.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-INPUT    PIC X(30) VALUE "  acme corp , 1250.50 , ok    ".
        01 WS-NAME-RAW PIC X(15).
        01 WS-AMT-RAW  PIC X(15).
        01 WS-STAT-RAW PIC X(10).
        01 WS-AMT      PIC S9(6)V99.
        01 WS-AMT-ED   PIC $ZZ,ZZ9.99CR.
        01 WS-LINE     PIC X(40) VALUE SPACES.
        01 WS-PTR      PIC 9(2) VALUE 1.
        PROCEDURE DIVISION.
            UNSTRING WS-INPUT DELIMITED BY ","
                INTO WS-NAME-RAW WS-AMT-RAW WS-STAT-RAW
            END-UNSTRING.
            COMPUTE WS-AMT = FUNCTION NUMVAL(WS-AMT-RAW).
            MOVE WS-AMT TO WS-AMT-ED.
            STRING FUNCTION UPPER-CASE(FUNCTION TRIM(WS-NAME-RAW)) DELIMITED BY SIZE
                   " | " DELIMITED BY SIZE
                   WS-AMT-ED DELIMITED BY SIZE
                   " | " DELIMITED BY SIZE
                   FUNCTION UPPER-CASE(FUNCTION TRIM(WS-STAT-RAW)) DELIMITED BY SIZE
                INTO WS-LINE
                WITH POINTER WS-PTR
            END-STRING.
            DISPLAY FUNCTION TRIM(WS-LINE).
            STOP RUN.
        END PROGRAM M33-REPORT.
        """;

    Path src =
        Files.writeString(workDir.resolve("m33_report.cbl"), reportProg, StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult res = CblangCliHarness.runRawCli(workDir, "run", src.toString());
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("ACME CORP | $ 1,250.50   | OK\n", res.normalizedStdout());
  }

  @Test
  void iteration2FixesEndToEnd(@TempDir Path workDir) throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-I2.
        AUTHOR. CBLANG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 AUTHOR     PIC X(3) VALUE SPACES.
        01 BLANK      PIC X(2) VALUE "OK".
        01 WS-MOD     PIC S9(3).
        01 WS-MAX     PIC S9(3).
        01 WS-SWAP    PIC X(4) VALUE "ABAB".
        01 WS-A       PIC 9(1) VALUE 1.
        01 WS-FLG     PIC X(1) VALUE "Y".
           88 IS-YES  VALUE "Y".
        PROCEDURE DIVISION.
            MOVE "BOB" TO AUTHOR. DISPLAY AUTHOR "|" BLANK.
            COMPUTE WS-MOD = FUNCTION MOD(7, -3).
            COMPUTE WS-MAX = FUNCTION MAX(10, -5).
            INSPECT WS-SWAP REPLACING ALL "A" BY "B" ALL "B" BY "A".
            IF WS-A = 1 AND IS-YES
                DISPLAY WS-MOD "|" WS-MAX "|" WS-SWAP
            END-IF.
            STOP RUN.
        END PROGRAM M33-I2.
        """;
    Path src = Files.writeString(workDir.resolve("m33_i2.cbl"), prog, StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult res = CblangCliHarness.runRawCli(workDir, "run", src.toString());
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("BOB|OK\n-002|010|BABA\n", res.normalizedStdout());
  }
}
