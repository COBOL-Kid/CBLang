package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.buildCompileAndRunStandalone;
import static dev.cblang.e2e.CblangCliHarness.runClean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.e2e.CblangCliHarness.ProcessResult;
import dev.cblang.e2e.CblangCliHarness.StandaloneResult;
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

  @Test
  void afterDecimalFloatingInsertionMasksAndDeeditRoundTrip(@TempDir Path workDir)
      throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-FLOAT-EDIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 ED-D3    PIC .$$$.
        01 ED-D29   PIC .$$9.
        01 ED-P3    PIC .+++.
        01 ED-M3    PIC .---.
        01 ED-VD3   PIC V$$$.
        01 WS-ROUND PIC S9(2)V99.
        PROCEDURE DIVISION.
            MOVE 0.50 TO ED-D3. DISPLAY "D3A[" ED-D3 "]".
            MOVE 0.05 TO ED-D3. DISPLAY "D3B[" ED-D3 "]".
            MOVE -0.05 TO ED-D3. DISPLAY "D3C[" ED-D3 "]".
            MOVE 0.00 TO ED-D3. DISPLAY "D3D[" ED-D3 "]".
            MOVE 1.25 TO ED-D3. DISPLAY "D3E[" ED-D3 "]".

            MOVE 0.05 TO ED-D29. DISPLAY "D29A[" ED-D29 "]".
            MOVE 0.00 TO ED-D29. DISPLAY "D29B[" ED-D29 "]".

            MOVE 0.50 TO ED-P3. DISPLAY "P3A[" ED-P3 "]".
            MOVE 0.05 TO ED-P3. DISPLAY "P3B[" ED-P3 "]".
            MOVE -0.05 TO ED-P3. DISPLAY "P3C[" ED-P3 "]".
            MOVE 0.00 TO ED-P3. DISPLAY "P3D[" ED-P3 "]".
            MOVE 1.25 TO ED-P3. DISPLAY "P3E[" ED-P3 "]".

            MOVE 0.50 TO ED-M3. DISPLAY "M3A[" ED-M3 "]".
            MOVE 0.05 TO ED-M3. DISPLAY "M3B[" ED-M3 "]".
            MOVE -0.05 TO ED-M3. DISPLAY "M3C[" ED-M3 "]".
            MOVE 0.00 TO ED-M3. DISPLAY "M3D[" ED-M3 "]".
            MOVE 1.25 TO ED-M3. DISPLAY "M3E[" ED-M3 "]".

            MOVE 0.50 TO ED-VD3. DISPLAY "VDA[" ED-VD3 "]".
            MOVE 0.05 TO ED-VD3. DISPLAY "VDB[" ED-VD3 "]".
            MOVE 0.00 TO ED-VD3. DISPLAY "VDC[" ED-VD3 "]".

            MOVE 0.50 TO ED-D3. MOVE ED-D3 TO WS-ROUND. DISPLAY "R1=" WS-ROUND.
            MOVE -0.05 TO ED-P3. MOVE ED-P3 TO WS-ROUND. DISPLAY "R2=" WS-ROUND.
            MOVE -0.05 TO ED-M3. MOVE ED-M3 TO WS-ROUND. DISPLAY "R3=" WS-ROUND.
            MOVE 0.05 TO ED-VD3. MOVE ED-VD3 TO WS-ROUND. DISPLAY "R4=" WS-ROUND.
            MOVE 0.00 TO ED-D3. MOVE ED-D3 TO WS-ROUND. DISPLAY "R5=" WS-ROUND.
            STOP RUN.
        """;
    Path src =
        Files.writeString(workDir.resolve("m33_float_edit.cbl"), prog, StandardCharsets.UTF_8);
    String expected =
        String.join(
                "\n",
                "D3A[.$50]",
                "D3B[.$05]",
                "D3C[.$05]",
                "D3D[    ]",
                "D3E[.$25]",
                "D29A[.$05]",
                "D29B[.$00]",
                "P3A[.+50]",
                "P3B[.+05]",
                "P3C[.-05]",
                "P3D[    ]",
                "P3E[.+25]",
                "M3A[. 50]",
                "M3B[. 05]",
                "M3C[.-05]",
                "M3D[    ]",
                "M3E[. 25]",
                "VDA[$50]",
                "VDB[$05]",
                "VDC[   ]",
                "R1=00.50",
                "R2=-00.05",
                "R3=-00.05",
                "R4=00.05",
                "R5=00.00")
            + "\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-edit"), workDir, "M33FloatEdit", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
  }

  @Test
  void figurativeZeroLengthTrimAndFigurativeVsFigurativeComparisons(@TempDir Path workDir)
      throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-FIG-CMP.
        PROCEDURE DIVISION.
            IF FUNCTION TRIM("   ") = ALL " A"
                DISPLAY "1:TRUE" ELSE DISPLAY "1:FALSE" END-IF.
            IF ALL " A" = FUNCTION TRIM("   ")
                DISPLAY "2:TRUE" ELSE DISPLAY "2:FALSE" END-IF.
            IF FUNCTION TRIM("   ") < ALL " A"
                DISPLAY "3:TRUE" ELSE DISPLAY "3:FALSE" END-IF.
            IF FUNCTION TRIM("   ") = ALL "  "
                DISPLAY "4:TRUE" ELSE DISPLAY "4:FALSE" END-IF.
            IF ZEROS = ALL "00"
                DISPLAY "5:TRUE" ELSE DISPLAY "5:FALSE" END-IF.
            IF ZEROS = ALL "01"
                DISPLAY "6:TRUE" ELSE DISPLAY "6:FALSE" END-IF.
            IF ALL "AB" = ALL "ABAB"
                DISPLAY "7:TRUE" ELSE DISPLAY "7:FALSE" END-IF.
            IF ALL "AB" = ALL "ABA"
                DISPLAY "8:TRUE" ELSE DISPLAY "8:FALSE" END-IF.
            IF SPACES = ALL "  "
                DISPLAY "9:TRUE" ELSE DISPLAY "9:FALSE" END-IF.
            STOP RUN.
        """;
    Path src = Files.writeString(workDir.resolve("m33_fig_cmp.cbl"), prog, StandardCharsets.UTF_8);
    String expected =
        String.join(
                "\n", "1:FALSE", "2:FALSE", "3:TRUE", "4:TRUE", "5:TRUE", "6:FALSE", "7:TRUE",
                "8:FALSE", "9:TRUE")
            + "\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-fig"), workDir, "M33FigCmp", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
    assertTrue(st.javaSource().contains("CblData.cmpAlphaToFigurative("), st.javaSource());
    assertTrue(st.javaSource().contains("CblData.cmpAlphaFigurative("), st.javaSource());
    assertTrue(st.javaSource().contains("CblData.cmpFigurativeToFigurative("), st.javaSource());
  }

  @Test
  void arbitraryPrecisionFunctionIntegerOver18Digits(@TempDir Path workDir) throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-BIG-INT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG-POS PIC 9(25)V99 VALUE 1234567890123456789012345.99.
        01 WS-BIG-NEG PIC S9(20)V9 VALUE -12345678901234567890.1.
        01 WS-OUT-POS PIC 9(25).
        01 WS-OUT-NEG PIC S9(20).
        01 WS-SM-POS  PIC S9(4).
        01 WS-SM-NEG  PIC S9(4).
        PROCEDURE DIVISION.
            COMPUTE WS-OUT-POS = FUNCTION INTEGER(WS-BIG-POS).
            COMPUTE WS-OUT-NEG = FUNCTION INTEGER(WS-BIG-NEG).
            COMPUTE WS-SM-POS = FUNCTION INTEGER(1.9).
            COMPUTE WS-SM-NEG = FUNCTION INTEGER(-1.2).
            DISPLAY "CP:" WS-OUT-POS.
            DISPLAY "DP:" FUNCTION INTEGER(WS-BIG-POS).
            DISPLAY "CN:" WS-OUT-NEG.
            DISPLAY "DN:" FUNCTION INTEGER(WS-BIG-NEG).
            DISPLAY "SM:" WS-SM-POS "|" WS-SM-NEG "|" FUNCTION INTEGER(1.9) "|"
                FUNCTION INTEGER(-1.2).
            STOP RUN.
        """;
    Path src = Files.writeString(workDir.resolve("m33_big_int.cbl"), prog, StandardCharsets.UTF_8);
    String expected =
        String.join(
                "\n",
                "CP:1234567890123456789012345",
                "DP:1234567890123456789012345",
                "CN:-12345678901234567891",
                "DN:-12345678901234567891",
                "SM:0001|-0002|1|-2")
            + "\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-bigint"), workDir, "M33BigInt", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
  }

  @Test
  void editedArithmeticReceiversAndDivideScale(@TempDir Path workDir) throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-ED-ARITH.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ED   PIC $$$9.99.
        01 WS-BWZ  PIC 9(4) BLANK WHEN ZERO.
        01 Q       PIC 99PPP.
        01 R       PIC 9(4).
        01 ED-Q    PIC $9.9.
        01 ED-R    PIC $9.99.
        01 WS-SZ   PIC X VALUE "N".
        PROCEDURE DIVISION.
            ADD 10.50 TO 2.25 GIVING WS-ED.
            DISPLAY "A[" WS-ED "]".
            SUBTRACT 2.50 FROM 10 GIVING WS-ED.
            DISPLAY "S[" WS-ED "]".
            MULTIPLY 3 BY 4.25 GIVING WS-ED.
            DISPLAY "M[" WS-ED "]".
            DIVIDE 1 BY 4 GIVING WS-ED.
            DISPLAY "D[" WS-ED "]".
            DIVIDE 2 BY 3 GIVING WS-ED ROUNDED.
            DISPLAY "DR[" WS-ED "]".
            COMPUTE WS-ED = 5 + 7.5.
            DISPLAY "C[" WS-ED "]".
            COMPUTE WS-ED ROUNDED = 2 / 3.
            DISPLAY "CR[" WS-ED "]".
            COMPUTE WS-ED = 1000
                ON SIZE ERROR MOVE "Y" TO WS-SZ
                NOT ON SIZE ERROR MOVE "N" TO WS-SZ
            END-COMPUTE.
            DISPLAY "SZ[" WS-SZ "|" WS-ED "]".

            COMPUTE WS-BWZ = 5 - 5.
            DISPLAY "BZ0[" WS-BWZ "]".
            ADD 12 30 GIVING WS-BWZ.
            DISPLAY "BZA[" WS-BWZ "]".
            SUBTRACT 42 FROM 42 GIVING WS-BWZ.
            DISPLAY "BZS[" WS-BWZ "]".
            MULTIPLY 3 BY 7 GIVING WS-BWZ.
            DISPLAY "BZM[" WS-BWZ "]".
            DIVIDE 84 BY 2 GIVING WS-BWZ.
            DISPLAY "BZD[" WS-BWZ "]".
            ADD 9999 TO 1 GIVING WS-BWZ
                ON SIZE ERROR MOVE "Z" TO WS-SZ
            END-ADD.
            DISPLAY "BZSZ[" WS-SZ "|" WS-BWZ "]".

            DIVIDE 10000 BY 3 GIVING Q REMAINDER R.
            DISPLAY "PPP1[" Q "|" R "]".
            DIVIDE 11000 BY 3 GIVING Q ROUNDED REMAINDER R.
            DISPLAY "PPP2[" Q "|" R "]".
            DIVIDE 10 BY 3 GIVING ED-Q REMAINDER ED-R.
            DISPLAY "EDQR[" ED-Q "|" ED-R "]".
            STOP RUN.
        """;
    Path src = Files.writeString(workDir.resolve("m33_ed_arith.cbl"), prog, StandardCharsets.UTF_8);
    String expected =
        String.join(
                "\n",
                "A[ $12.75]",
                "S[  $7.50]",
                "M[ $12.75]",
                "D[  $0.25]",
                "DR[  $0.67]",
                "C[ $12.50]",
                "CR[  $0.67]",
                "SZ[Y|  $0.67]",
                "BZ0[    ]",
                "BZA[0042]",
                "BZS[    ]",
                "BZM[0021]",
                "BZD[0042]",
                "BZSZ[Z|0042]",
                "PPP1[03000|1000]",
                "PPP2[04000|2000]",
                "EDQR[$3.3|$0.10]")
            + "\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-edarith"), workDir, "M33EdArith", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
  }

  @Test
  void validStringIntegerInitializeAllAlphaAndSetIndex(@TempDir Path workDir) throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-VALID-OPS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-INT  PIC 9(4) VALUE 42.
        01 WS-OUT  PIC X(10) VALUE SPACES.
        01 WS-GRP.
           05 GA   PIC A(5) VALUE "XXXXX".
           05 GX   PIC X(4) VALUE "ZZZZ".
        01 WS-C1   USAGE COMP-1 VALUE 1.5.
        01 WS-UIX  USAGE INDEX.
        01 WS-LEN1 PIC 9(4).
        01 WS-LEN2 PIC 9(4).
        01 WS-TBL.
           05 TBL-EL PIC X(2) OCCURS 10 TIMES INDEXED BY WS-IX.
        PROCEDURE DIVISION.
            STRING WS-INT DELIMITED BY SIZE INTO WS-OUT END-STRING.
            INITIALIZE WS-GRP REPLACING ALPHABETIC BY ALL "AB".
            COMPUTE WS-LEN1 = FUNCTION LENGTH(WS-C1).
            COMPUTE WS-LEN2 = FUNCTION LENGTH(WS-UIX).
            SET WS-IX TO FUNCTION LENGTH("ABCD").
            SET WS-IX UP BY FUNCTION INTEGER(2.8).
            SET WS-UIX TO FUNCTION MAX(1, 3).
            DISPLAY "[" WS-OUT "]|" GA "|" WS-LEN1 "|" WS-LEN2 "|" WS-IX "|" WS-UIX.
            STOP RUN.
        """;
    Path src =
        Files.writeString(workDir.resolve("m33_valid_ops.cbl"), prog, StandardCharsets.UTF_8);
    String expected = "[0042      ]|ABABA|0004|0004|6|3\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-validops"), workDir, "M33ValidOps", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
  }

  @Test
  void comp5MoveUsesSenderPictureOnlyForNonnumericReceiver(@TempDir Path workDir) throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-COMP5-ALPHA.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-COMP5 PIC 9(4) COMP-5 VALUE 65535.
        01 WS-ALPHA PIC X(5).
        01 WS-NUMERIC PIC 9(5).
        PROCEDURE DIVISION.
            MOVE WS-COMP5 TO WS-ALPHA WS-NUMERIC.
            DISPLAY "[" WS-ALPHA "][" WS-NUMERIC "]".
            STOP RUN.
        """;
    Path src =
        Files.writeString(workDir.resolve("m33_comp5_alpha.cbl"), prog, StandardCharsets.UTF_8);
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    // IBM Enterprise COBOL 6.4 Language Reference, p. 239.
    assertEquals("[5535 ][65535]\n", runRes.normalizedStdout());
  }

  @Test
  void level88JustifiedAlphaEditedComp1EvaluateSpaceAndLargeCounters(@TempDir Path workDir)
      throws Exception {
    String prog =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-SEM-CODEGEN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-JR PIC X(6) JUSTIFIED RIGHT VALUE "HI".
           88 JR-HI   VALUE "HI".
           88 JR-LONG VALUE "ABCDEFGH".
           88 JR-RNG  VALUE "AA" THRU "ZZ".
        01 WS-AE PIC XX/XX VALUE "AB/CD".
           88 AE-OK  VALUE "AB/CD".
           88 AE-ALT VALUE "12/34".
        01 WS-F1 USAGE COMP-1 VALUE 0.1.
           88 F1-TENTH VALUE 0.1.
           88 F1-RNG   VALUE 0.05 THRU 0.1.
        01 WS-FTBL.
           05 WS-FROW OCCURS 3 TIMES ASCENDING KEY IS FT-KEY INDEXED BY FT-IX.
              10 FT-KEY USAGE COMP-1.
              10 FT-VAL PIC X(3).
        01 WS-SP4        PIC X(4) VALUE SPACES.
        01 WS-TALLY-DEC  PIC 9(20)V99 VALUE 12345678901234567890.25.
        01 WS-UNSTR-TAL  PIC 9(20) VALUE 12345678901234567890.
        01 WS-VARY-BIG   PIC 9(20) VALUE 12345678901234567890.
        01 WS-U1         PIC X(4).
        01 WS-U2         PIC X(4).
        01 WS-PTR-CLAMP  PIC 9(12) VALUE 4294967297.
        01 WS-STR-BUF    PIC X(8) VALUE "ABCDEFGH".
        01 WS-INSP-SRC   PIC X(5) VALUE "AAABA".
        01 WS-UNSTR-SRC1 PIC X(3) VALUE "X,Y".
        01 WS-UNSTR-SRC2 PIC X(3) VALUE "A,B".
        PROCEDURE DIVISION.
            IF JR-HI DISPLAY "JR1" END-IF.
            SET JR-LONG TO TRUE.
            IF JR-LONG DISPLAY "JR2[" WS-JR "]" END-IF.
            MOVE "BB" TO WS-JR.
            IF JR-RNG DISPLAY "JR3[" WS-JR "]" END-IF.

            IF AE-OK DISPLAY "AE1" END-IF.
            SET AE-ALT TO TRUE.
            IF AE-ALT DISPLAY "AE2[" WS-AE "]" END-IF.
            MOVE "5678" TO WS-AE.
            DISPLAY "AE3[" WS-AE "]".

            MOVE 0.05 TO FT-KEY(1). MOVE "LOW" TO FT-VAL(1).
            MOVE 0.1  TO FT-KEY(2). MOVE "HIT" TO FT-VAL(2).
            MOVE 0.5  TO FT-KEY(3). MOVE "TOP" TO FT-VAL(3).
            IF F1-TENTH AND F1-RNG AND WS-F1 = 0.1
                DISPLAY "F1-IF-OK"
            END-IF.
            EVALUATE WS-F1
                WHEN 0.1 DISPLAY "F1-EV1-OK"
                WHEN OTHER DISPLAY "F1-EV1-BAD"
            END-EVALUATE.
            EVALUATE 0.1
                WHEN WS-F1 DISPLAY "F1-EV2-OK"
                WHEN OTHER DISPLAY "F1-EV2-BAD"
            END-EVALUATE.
            SEARCH ALL WS-FROW
                AT END DISPLAY "SA-MISS"
                WHEN FT-KEY(FT-IX) = 0.1
                    DISPLAY "SA:" FT-VAL(FT-IX)
            END-SEARCH.

            EVALUATE SPACE
                WHEN ALL " A" DISPLAY "EVSP-BAD"
                WHEN WS-SP4   DISPLAY "EVSP1-OK"
                WHEN OTHER    DISPLAY "EVSP1-OTHER"
            END-EVALUATE.
            EVALUATE SPACE
                WHEN ALL " "  DISPLAY "EVSP2-OK"
                WHEN OTHER    DISPLAY "EVSP2-OTHER"
            END-EVALUATE.

            INSPECT WS-INSP-SRC TALLYING WS-TALLY-DEC FOR ALL "A".
            UNSTRING WS-UNSTR-SRC1 DELIMITED BY "," INTO WS-U1 WS-U2 TALLYING IN WS-UNSTR-TAL.
            SET FT-IX TO 1.
            SEARCH WS-FROW VARYING WS-VARY-BIG
                AT END DISPLAY "VARY-MISS"
                WHEN FT-VAL(FT-IX) = "TOP"
                    DISPLAY "CNT:" WS-TALLY-DEC "|" WS-UNSTR-TAL "|" WS-VARY-BIG
            END-SEARCH.

            STRING "Z" DELIMITED BY SIZE INTO WS-STR-BUF WITH POINTER WS-PTR-CLAMP
                ON OVERFLOW DISPLAY "PTR-S-OVF"
                NOT ON OVERFLOW DISPLAY "PTR-S-BAD"
            END-STRING.
            MOVE 4294967297 TO WS-PTR-CLAMP.
            UNSTRING WS-UNSTR-SRC2 DELIMITED BY "," INTO WS-U1 WS-U2 WITH POINTER WS-PTR-CLAMP
                ON OVERFLOW DISPLAY "PTR-U-OVF"
                NOT ON OVERFLOW DISPLAY "PTR-U-BAD"
            END-UNSTRING.
            STOP RUN.
        """;
    Path src =
        Files.writeString(workDir.resolve("m33_sem_codegen.cbl"), prog, StandardCharsets.UTF_8);
    String expected =
        String.join(
                "\n",
                "JR1",
                "JR2[CDEFGH]",
                "JR3[    BB]",
                "AE1",
                "AE2[12/34]",
                "AE3[56/78]",
                "F1-IF-OK",
                "F1-EV1-OK",
                "F1-EV2-OK",
                "SA:HIT",
                "EVSP1-OK",
                "EVSP2-OK",
                "CNT:12345678901234567894.25|12345678901234567892|12345678901234567892",
                "PTR-S-OVF",
                "PTR-U-OVF")
            + "\n";
    ProcessResult runRes = runClean(src, workDir);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());

    StandaloneResult st =
        buildCompileAndRunStandalone(
            src, workDir.resolve("out-semcg"), workDir, "M33SemCodegen", false, false);
    assertEquals(0, st.javaResult().exitCode(), st.javaResult().stderr());
    assertEquals(expected, st.javaResult().normalizedStdout());
  }
}
