package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tier 4: Complete real-world end-user application scenarios (S1-S10), verified via {@code cblang
 * run}, {@code cblang build} + standalone JDK {@code javac}/{@code java}, and packaged {@code
 * --jar} / Java host execution.
 */
@Tag("tier4")
class Tier4RealWorldScenariosTest {

  @Test
  void s1_minimalHelloWorld(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/hello_world.cbl", tmp.resolve("src"));
    String expected = "Hello, World!\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "HelloWorld", true, false);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s2_invoiceAndPayrollCalculator(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/invoice_payroll.cbl", tmp.resolve("src"));
    String expected =
        String.join(
                "\n",
                List.of(
                    "=== ACME INVOICE & PAYROLL SUMMARY REPORT ----------=== END ===",
                    "CUSTOMER=[ACME CORP           ] TIER=[GOLD    ]",
                    "SUB=0001500.00 DISC=0000150.00",
                    "NET=0001350.00 TAX=0000168.75 TOT=0001518.75",
                    "4X=0000379.68 REM=0000000.03"))
            + "\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "InvoicePayroll");
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s3_legacyFixedFormatPeriodTerminatedBatchReport(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/legacy_batch_report.cbl", tmp.resolve("src"));
    String expected =
        String.join("\n", List.of("BATCH-MATCH:0075", "AFTER-MATCH", "AFTER-SKIP", "FINAL=-0025"))
            + "\n";

    ProcessResult runRes = runClean(cbl, tmp);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());
    assertLegacyBatchWarnings(runRes.stderr());

    StandaloneResult standalone =
        buildCompileAndRunStandalone(
            cbl, tmp.resolve("out"), tmp, "LegacyBatchReport", false, true);
    assertLegacyBatchWarnings(standalone.buildResult().stderr());
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  private static void assertLegacyBatchWarnings(String stderr) {
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 5, 12, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 8, 12, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 17, 8, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 31, 10, "warning");
    assertNoFormattedError(stderr);
  }

  @Test
  void s4_highPrecisionFinancialLedger(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/financial_ledger.cbl", tmp.resolve("src"));
    String expected =
        String.join(
                "\n",
                List.of(
                    "ACCTS:999999999999999999|9000000000000000000|000042",
                    "DIV:00003.3333|-00003.3333",
                    "TRUNC:00001.9999|-00001.9999",
                    "OVF:235|SIGN:0042|-0042",
                    "FRAC:.25->.24",
                    "EQ:YES|ALIAS:030|055"))
            + "\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "FinancialLedger");
    assertFieldType(standalone.javaSource(), "wsAcct18", "long");
    assertFieldType(standalone.javaSource(), "wsAcct19", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsLedgerId", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsRatePos", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsRateNeg", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsCents", "(?:java\\.math\\.)?BigDecimal");

    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s5_taxBracketAndDiscountTierEngine(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/tax_tier_engine.cbl", tmp.resolve("src"));
    String expected = "TIER=[GOLD    ] RATE=18 PASS=09\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "TaxTierEngine");
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s6_scientificAndEngineeringFormulaCalculator(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/tier4/sci_formula_calc.cbl", tmp.resolve("src"));
    String expected = "KE=20.0|DIV=05|POW=004,064,0.125|TERM=0132\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "SciFormulaCalc");
    assertFieldType(standalone.javaSource(), "wsMass", "float");
    assertFieldType(standalone.javaSource(), "wsVel", "double");
    assertFieldType(standalone.javaSource(), "wsEnergy", "double");

    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s7_multiErrorDiagnosticsAndCliWorkflowSuite(@TempDir Path tmp) throws Exception {
    // 1. CLI build workflow: default CWD, -o before/after, auto-created nested dir, spaces in path.
    Path hello = copyResource("/e2e/tier4/hello_world.cbl", tmp.resolve("workspace dir"));

    Path cwd = tmp.resolve("cwd_build");
    Files.createDirectories(cwd);
    ProcessResult cwdBuild = buildInCwd(hello, cwd);
    assertEquals(0, cwdBuild.exitCode(), cwdBuild.stderr());
    assertEquals("", cwdBuild.normalizedStderr());
    assertTrue(Files.isRegularFile(cwd.resolve("HelloWorld.java")));
    ProcessResult cwdJavac = javacStandalone(cwd.resolve("HelloWorld.java"), cwd);
    assertEquals(0, cwdJavac.exitCode(), cwdJavac.stderr());
    ProcessResult cwdJava = javaStandalone("HelloWorld", cwd);
    assertEquals(0, cwdJava.exitCode(), cwdJava.stderr());
    assertEquals("Hello, World!\n", cwdJava.normalizedStdout());

    Path outBefore = tmp.resolve("out before/nested");
    ProcessResult beforeBuild = buildWithOutBefore(hello, outBefore, tmp);
    assertEquals(0, beforeBuild.exitCode(), beforeBuild.stderr());
    assertEquals("", beforeBuild.normalizedStderr(), beforeBuild.stderr());
    Path beforeJava = outBefore.resolve("HelloWorld.java");
    assertTrue(Files.isRegularFile(beforeJava));

    Path outAfter = tmp.resolve("out after/deep/nested");
    StandaloneResult afterStandalone =
        buildCompileAndRunStandalone(hello, outAfter, tmp, "HelloWorld", true, false);
    assertEquals(0, afterStandalone.javaResult().exitCode(), afterStandalone.javaResult().stderr());
    assertEquals("Hello, World!\n", afterStandalone.javaResult().normalizedStdout());
    assertEquals(
        Files.readString(beforeJava, StandardCharsets.UTF_8), afterStandalone.javaSource());

    // 2. CLI run lifecycle: success and runtime divide-by-zero both clean CWD and isolated temp
    // dir.
    runAndAssertExactStdout(hello, tmp, "Hello, World!\n");

    Path divZero =
        writeCobol(
            tmp.resolve("err"),
            "runtime_div0.cbl",
            programWithData(
                "RUNTIME-DIV0",
                List.of(areaA("01 WS-Z PIC 9 VALUE 0."), areaA("01 WS-Q PIC 9 VALUE 0.")),
                List.of(areaB("DIVIDE 10 BY WS-Z GIVING WS-Q."), areaB("STOP RUN."))));
    ProcessResult divZeroRes = runClean(divZero, tmp);
    assertNotEquals(0, divZeroRes.exitCode(), "Expected non-zero exit on divide-by-zero");
    assertRuntimeDivideByZeroStderr(divZeroRes.stderr(), "S7 runtime divide-by-zero");

    // 3. CLI usage error.
    ProcessResult cliErr = runRawCli(tmp, "unknown-cmd");
    assertNotEquals(0, cliErr.exitCode());
    assertFalse(cliErr.stderr().isBlank());
    assertNoUnhandledJavaCrash(cliErr.stderr());

    // 4. Preprocessor errors: bad col-7 indicator (4,7) and orphan '-' (1,7).
    Path badInd =
        writeCobol(
            tmp.resolve("err"),
            "wf_bad_ind.cbl",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WF-BAD-IND."),
                areaA("PROCEDURE DIVISION."),
                "      ?    DISPLAY \"NO\".",
                areaB("STOP RUN.")));
    Path wf1 = Files.createDirectories(tmp.resolve("wf1"));
    assertSourceErrorOnBuildAndRun(badInd, wf1);
    assertDiagnosticAt(runClean(badInd, wf1).stderr(), "wf_bad_ind.cbl", 4, 7, "error");

    Path orphanCont =
        writeCobol(
            tmp.resolve("err"),
            "wf_orphan.cbl",
            lines(
                cont("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WF-ORPHAN."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")));
    Path wf2 = Files.createDirectories(tmp.resolve("wf2"));
    assertSourceErrorOnBuildAndRun(orphanCont, wf2);
    assertDiagnosticAt(runClean(orphanCont, wf2).stderr(), "wf_orphan.cbl", 1, 7, "error");

    // 5. Syntax error.
    Path badSyn =
        writeCobol(
            tmp.resolve("err"),
            "wf_syntax.cbl",
            minimalProgram("WF-SYNTAX", areaB("DIVIDE 10 BY 2."), areaB("STOP RUN.")));
    assertSourceErrorOnBuildAndRun(badSyn, Files.createDirectories(tmp.resolve("wf3")));

    // 6. Multi-error semantic file: formatted diagnostics, non-zero exit, zero .java emitted.
    Path multiSem =
        writeCobol(
            tmp.resolve("err"),
            "multi_sem.cbl",
            programWithData(
                "WF-MULTI-SEM",
                List.of(
                    areaA("01 WS-F PIC 9(3) USAGE COMP-1."),
                    areaA("01 WS-N PIC 9(3) VALUE \"BAD\".")),
                List.of(areaB("DISPLAY WS-MISSING."), areaB("STOP RUN."))));
    Path semOut = tmp.resolve("wf4/out");
    ProcessResult semBuild = build(multiSem, semOut, tmp);
    assertNotEquals(0, semBuild.exitCode());
    assertTrue(
        Pattern.compile("(?m)^.*multi_sem\\.cbl:\\d+:\\d+:\\s+error:\\s+.+$")
            .matcher(semBuild.normalizedStderr())
            .find(),
        () -> "Expected formatted multi_sem.cbl diagnostic on stderr, got:\n" + semBuild.stderr());
    assertNoUnhandledJavaCrash(semBuild.stderr());
    assertNoJavaFiles(semOut);

    // 7. Deferred Phase 2/3 non-goals rejected cleanly.
    Path deferredCall =
        writeCobol(
            tmp.resolve("err"),
            "wf_call.cbl",
            minimalProgram("WF-CALL", areaB("CALL \"SUB\"."), areaB("STOP RUN.")));
    assertSourceErrorOnBuildAndRun(deferredCall, tmp.resolve("wf5"));

    Path deferredInspect =
        writeCobol(
            tmp.resolve("err"),
            "wf_inspect.cbl",
            minimalProgram(
                "WF-INSPECT",
                areaB("INSPECT WS-X TALLYING WS-N FOR ALL \"A\"."),
                areaB("STOP RUN.")));
    assertSourceErrorOnBuildAndRun(deferredInspect, tmp.resolve("wf6"));
  }

  @Test
  @Tag("phase2")
  void s8_phase2PayrollLedgerBatchProcessor(@TempDir Path tmp) throws Exception {
    Path cbl = copyResource("/e2e/tier4/payroll_batch.cbl", tmp.resolve("src"));
    Path dataDir = Files.createDirectories(tmp.resolve("data"));
    Path runDir = Files.createDirectories(tmp.resolve("run"));
    Path txnFile = dataDir.resolve("txns.txt");
    Path rptFile = dataDir.resolve("report.txt");

    Files.writeString(
        txnFile,
        lines(
            "D1-101E04005000ALICE          ",
            "D2-201S04504050BOB            ",
            "D1-102E05006000CAROL          ",
            "D3-301C03303033DAVE           ",
            "D2-202S00002500EVE            "),
        java.nio.charset.StandardCharsets.UTF_8);

    java.util.Map<String, String> env =
        java.util.Map.of(
            "DD_TXNFILE", txnFile.toAbsolutePath().toString(),
            "DD_RPTFILE", rptFile.toAbsolutePath().toString());

    String expectedStdout = lines("PROCESSED=0004 SKIPPED=0001 GRAND=0008424.68", "STATUS=00/00");
    String expectedReport =
        lines(
            "=== PAYROLL BATCH LEDGER REPORT ===",
            "EMP: 101 D1 E $00200000",
            "EMP: 201 D2 S $00192375",
            "EMP: 102 D1 E $00345000",
            "EMP: 301 D3 C $00105093",
            "DEPT: D1 COUNT=002 TOTAL=$000545000",
            "DEPT: D2 COUNT=001 TOTAL=$000192375",
            "DEPT: D3 COUNT=001 TOTAL=$000105093");

    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithEnv(cbl, tmp.resolve("out"), runDir, "PayrollBatch", env);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    assertEquals(
        expectedReport, Files.readString(rptFile, java.nio.charset.StandardCharsets.UTF_8));

    Files.delete(rptFile);
    ProcessResult runRes = runCleanWithEnv(cbl, runDir, env);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expectedStdout, runRes.normalizedStdout());
    assertEquals(
        expectedReport, Files.readString(rptFile, java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @Tag("phase3")
  void s9_phase3EnterpriseBatchJob(@TempDir Path tmp) throws Exception {
    Path srcDir = Files.createDirectories(tmp.resolve("src"));
    Path commonCopyDir = Files.createDirectories(tmp.resolve("copybooks/common"));
    Path acctCopyDir = Files.createDirectories(tmp.resolve("copybooks/acct"));
    Path devDataDir = Files.createDirectories(tmp.resolve("data/dev"));
    Path prodDataDir = Files.createDirectories(tmp.resolve("data/prod"));

    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        name = "enterprise-batch"
        entrypoint = "src/BATCHJOB.cbl"
        sources = ["src/SEEDMST.cbl", "src/BATCHJOB.cbl"]

        [compiler]
        format = "free"
        output-dir = "build/gen"

        [copybooks]
        paths = ["copybooks/common"]

        [copybooks.libraries]
        ACCTLIB = "copybooks/acct"

        [runtime]
        file-backend = "local"

        [profile.dev.runtime.files]
        MASTER = "data/dev/master.idx"
        TXNFILE = "data/dev/txns.txt"
        RPTFILE = "data/dev/report.txt"

        [profile.prod.runtime.files]
        MASTER = "data/prod/master.idx"
        TXNFILE = "data/prod/txns.txt"
        RPTFILE = "data/prod/report.txt"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        commonCopyDir.resolve("BATCH_CONSTS.cpy"),
        """
        01 WS-RPT-HDR PIC X(29) VALUE "=== ACME ENTERPRISE BATCH ===".
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        acctCopyDir.resolve("ACCT_REC.cpy"),
        """
        01 :PFX:-REC.
           05 :PFX:-ID     PIC X(4).
           05 :PFX:-NAME   PIC X(6).
           05 :PFX:-REGION PIC X(5).
           05 :PFX:-BAL    PIC S9(5)V99.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("SEEDMST.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEED-MST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MASTER ASSIGN TO MASTER
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS MST-ID
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MASTER.
        COPY ACCT_REC OF ACCTLIB REPLACING ==:PFX:-== BY ==MST-==.
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN OUTPUT MASTER.
            MOVE "A001" TO MST-ID.
            MOVE "ALICE " TO MST-NAME.
            MOVE "NORTH" TO MST-REGION.
            MOVE 1000.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A002" TO MST-ID.
            MOVE "BOB   " TO MST-NAME.
            MOVE "WEST " TO MST-REGION.
            MOVE 500.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A003" TO MST-ID.
            MOVE "CAROL " TO MST-NAME.
            MOVE "EAST " TO MST-REGION.
            MOVE 250.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A004" TO MST-ID.
            MOVE "DAVE  " TO MST-NAME.
            MOVE "EAST " TO MST-REGION.
            MOVE -50.25 TO MST-BAL.
            WRITE MST-REC.
            CLOSE MASTER.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("BATCHJOB.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BATCH-JOB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MASTER ASSIGN TO MASTER
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS MST-ID
                FILE STATUS IS WS-MST-ST.
            SELECT TXNFILE ASSIGN TO TXNFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-TXN-ST.
            SELECT RPTFILE ASSIGN TO RPTFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-RPT-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MASTER.
        COPY ACCT_REC OF ACCTLIB REPLACING ==:PFX:-== BY ==MST-==.
        FD TXNFILE.
        01 TXN-LINE PIC X(40).
        FD RPTFILE.
        01 RPT-LINE PIC X(60).
        WORKING-STORAGE SECTION.
        COPY BATCH_CONSTS.
        01 WS-MST-ST     PIC XX VALUE SPACES.
        01 WS-TXN-ST     PIC XX VALUE SPACES.
        01 WS-RPT-ST     PIC XX VALUE SPACES.
        01 WS-TXN-EOF    PIC 9 VALUE 0.
        01 WS-MST-EOF    PIC 9 VALUE 0.
        01 WS-WARNS      PIC 9(4) VALUE 0.
        01 WS-COMMAS     PIC 9(4) VALUE 0.
        01 WS-ACT        PIC X(3).
        01 WS-TXN-ID     PIC X(4).
        01 WS-TXN-REG    PIC X(5).
        01 WS-AMT-STR    PIC X(10).
        01 WS-AMT        PIC S9(5)V99 VALUE 0.
        01 WS-BONUS      PIC S9(5)V99 VALUE 0.
        01 WS-ED-BAL     PIC $$,$$9.99-.
        01 WS-OUT-BUF    PIC X(60).
        01 WS-PTR        PIC 9(4) VALUE 1.
        01 WS-RATE-TABLE.
           05 WS-RT-INIT PIC X(36) VALUE "EAST 001000NORTH001500WEST 002000".
           05 WS-RT-ROW REDEFINES WS-RT-INIT
              OCCURS 3 TIMES
              ASCENDING KEY IS RT-CODE
              INDEXED BY RT-IDX.
              10 RT-CODE  PIC X(5).
              10 RT-BONUS PIC 9(4)V99.
        PROCEDURE DIVISION.
            OPEN INPUT TXNFILE.
            OPEN I-O MASTER.
            OPEN OUTPUT RPTFILE.

            PERFORM UNTIL WS-TXN-EOF = 1
                READ TXNFILE
                    AT END
                        MOVE 1 TO WS-TXN-EOF
                    NOT AT END
                        MOVE 0 TO WS-COMMAS
                        INSPECT TXN-LINE TALLYING WS-COMMAS FOR ALL ","
                        IF WS-COMMAS >= 3
                            MOVE SPACES TO WS-ACT WS-TXN-ID WS-TXN-REG WS-AMT-STR
                            UNSTRING TXN-LINE DELIMITED BY ","
                                INTO WS-ACT WS-TXN-ID WS-TXN-REG WS-AMT-STR
                            END-UNSTRING
                            INSPECT WS-TXN-REG CONVERTING "abcdefghijklmnopqrstuvwxyz"
                                TO "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
                            MOVE 0 TO WS-BONUS
                            SEARCH ALL WS-RT-ROW
                                AT END MOVE 0 TO WS-BONUS
                                WHEN RT-CODE(RT-IDX) = WS-TXN-REG
                                    MOVE RT-BONUS(RT-IDX) TO WS-BONUS
                            END-SEARCH
                            MOVE WS-TXN-ID TO MST-ID
                            READ MASTER
                                INVALID KEY
                                    ADD 1 TO WS-WARNS
                                    DISPLAY "WARN: MISSING " WS-TXN-ID UPON SYSERR
                                NOT INVALID KEY
                                    IF WS-ACT = "UPD"
                                        COMPUTE WS-AMT = FUNCTION NUMVAL(WS-AMT-STR)
                                        ADD WS-AMT WS-BONUS TO MST-BAL
                                        REWRITE MST-REC
                                    ELSE
                                        IF WS-ACT = "DEL"
                                            DELETE MASTER RECORD
                                        END-IF
                                    END-IF
                            END-READ
                        END-IF
                END-READ
            END-PERFORM.

            WRITE RPT-LINE FROM WS-RPT-HDR.
            MOVE "A001" TO MST-ID.
            START MASTER KEY >= MST-ID
                INVALID KEY MOVE 1 TO WS-MST-EOF
            END-START.
            PERFORM UNTIL WS-MST-EOF = 1
                READ MASTER NEXT RECORD
                    AT END
                        MOVE 1 TO WS-MST-EOF
                    NOT AT END
                        MOVE MST-BAL TO WS-ED-BAL
                        MOVE SPACES TO WS-OUT-BUF
                        MOVE 1 TO WS-PTR
                        STRING
                            MST-ID DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(MST-NAME) DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(MST-REGION) DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(WS-ED-BAL) DELIMITED BY SIZE
                            INTO WS-OUT-BUF WITH POINTER WS-PTR
                        END-STRING
                        WRITE RPT-LINE FROM WS-OUT-BUF
                END-READ
            END-PERFORM.

            CLOSE TXNFILE MASTER RPTFILE.
            IF WS-WARNS > 0
                MOVE 4 TO RETURN-CODE
            ELSE
                MOVE 0 TO RETURN-CODE
            END-IF.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        devDataDir.resolve("txns.txt"),
        lines("UPD,A002,west,125.50", "DEL,A003,east,0.00"),
        StandardCharsets.UTF_8);

    Files.writeString(
        prodDataDir.resolve("txns.txt"),
        lines("UPD,A002,west,125.50", "DEL,A003,east,0.00", "UPD,A999,west,10.00"),
        StandardCharsets.UTF_8);

    // 1. Multi-file build via cblang.toml compiles both SEEDMST.cbl and BATCHJOB.cbl.
    ProcessResult buildRes =
        runRawCli(tmp, "build", "--profile", "dev", "--compile", "-o", "build/classes");
    assertEquals(0, buildRes.exitCode(), () -> "build failed:\n" + buildRes.stderr());
    assertTrue(Files.exists(tmp.resolve("build/classes/SeedMst.class")));
    assertTrue(Files.exists(tmp.resolve("build/classes/BatchJob.class")));

    String expectedReport =
        lines(
            "=== ACME ENTERPRISE BATCH ===",
            "A001 ALICE NORTH $1,000.00",
            "A002 BOB WEST $645.50",
            "A004 DAVE EAST $50.25-");

    // 2. Run SEEDMST + BATCHJOB under --profile dev (clean run, exit 0, empty stderr).
    ProcessResult seedDev = runRawCli(tmp, "run", "src/SEEDMST.cbl", "--profile", "dev");
    assertEquals(0, seedDev.exitCode(), () -> "seed dev stderr:\n" + seedDev.stderr());
    ProcessResult jobDev = runRawCli(tmp, "run", "--profile", "dev");
    assertEquals(0, jobDev.exitCode(), () -> "job dev stderr:\n" + jobDev.stderr());
    assertEquals("", jobDev.stderr());
    assertEquals(
        expectedReport, Files.readString(devDataDir.resolve("report.txt"), StandardCharsets.UTF_8));

    // 3. Run SEEDMST + BATCHJOB under --profile prod (missing A999 -> warning on stderr, RC=4).
    ProcessResult seedProd = runRawCli(tmp, "run", "src/SEEDMST.cbl", "--profile", "prod");
    assertEquals(0, seedProd.exitCode(), () -> "seed prod stderr:\n" + seedProd.stderr());
    ProcessResult jobProd = runRawCli(tmp, "run", "--profile", "prod");
    assertEquals(4, jobProd.exitCode(), () -> "job prod stderr:\n" + jobProd.stderr());
    assertTrue(
        jobProd.stderr().contains("WARN: MISSING A999"),
        () -> "Expected missing warning on stderr, got:\n" + jobProd.stderr());
    assertEquals(
        expectedReport,
        Files.readString(prodDataDir.resolve("report.txt"), StandardCharsets.UTF_8));
  }

  @Test
  @Tag("phase3")
  void s10_phase3ExternalJarPackageEcosystem(@TempDir Path tmp) throws Exception {
    Path libsDir = Files.createDirectories(tmp.resolve("libs"));
    Path srcDir = Files.createDirectories(tmp.resolve("src"));
    Path extSrcDir = Files.createDirectories(tmp.resolve("ext-src"));
    Path extClsDir = Files.createDirectories(tmp.resolve("ext-cls"));
    String runtimeCp = resolveRuntimeClasspath().toString();

    // 1. Build external JAR libs/acme-ext.jar combining all 3 JAR conventions:
    //    (a) Java facade (RecordEnricher), (b) custom ServiceLoader CblFileBackend
    //    (MemoryFileBackend), and (c) bundled copybook META-INF/cblang/copybooks/ACME_EXT.cpy.
    Path enricherJava = extSrcDir.resolve("com/acme/ext/RecordEnricher.java");
    Files.createDirectories(enricherJava.getParent());
    Files.writeString(
        enricherJava,
        """
        package com.acme.ext;

        import java.nio.charset.StandardCharsets;

        public final class RecordEnricher {
          private RecordEnricher() {}

          public static String formatTag(String prefix, int seq) {
            return prefix.trim() + "-" + String.format("%04d", seq);
          }

          public static void stampCommarea(byte[] area) {
            byte[] stamped = "ACME0042".getBytes(StandardCharsets.ISO_8859_1);
            System.arraycopy(stamped, 0, area, 0, Math.min(stamped.length, area.length));
          }
        }
        """,
        StandardCharsets.UTF_8);

    Path backendJava = extSrcDir.resolve("com/acme/ext/MemoryFileBackend.java");
    Files.writeString(
        backendJava,
        """
        package com.acme.ext;

        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileHandle;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        import java.nio.charset.StandardCharsets;
        import java.util.ArrayList;
        import java.util.Arrays;
        import java.util.List;
        import java.util.concurrent.ConcurrentHashMap;

        public final class MemoryFileBackend implements CblFileBackend {
          public static final ConcurrentHashMap<String, List<String>> STORE =
              new ConcurrentHashMap<>();

          @Override
          public String name() {
            return "acme-mem";
          }

          @Override
          public OpenResult open(
              CblFileSpec spec,
              CblOpenMode openMode,
              String resolvedTarget,
              CblRuntimeContext context) {
            if (openMode == CblOpenMode.OUTPUT) {
              List<String> lines = new ArrayList<>();
              STORE.put(resolvedTarget, lines);
              return OpenResult.ok(new MemHandle(lines, false));
            }
            if (openMode == CblOpenMode.INPUT) {
              List<String> lines = STORE.get(resolvedTarget);
              if (lines == null) {
                return OpenResult.error("35");
              }
              return OpenResult.ok(new MemHandle(lines, true));
            }
            return OpenResult.error("30");
          }

          private static final class MemHandle implements CblFileHandle {
            private final List<String> lines;
            private final boolean reading;
            private int idx = 0;

            MemHandle(List<String> lines, boolean reading) {
              this.lines = lines;
              this.reading = reading;
            }

            @Override
            public String read(byte[] buf) {
              if (!reading) {
                return "47";
              }
              if (idx >= lines.size()) {
                return "10";
              }
              String s = lines.get(idx++);
              byte[] bytes = s.getBytes(StandardCharsets.ISO_8859_1);
              int n = Math.min(bytes.length, buf.length);
              System.arraycopy(bytes, 0, buf, 0, n);
              if (n < buf.length) {
                Arrays.fill(buf, n, buf.length, (byte) 0x20);
              }
              return "00";
            }

            @Override
            public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
              if (reading) {
                return "48";
              }
              int end = Math.min(writeLen, buf.length);
              while (end > 0 && buf[end - 1] == (byte) 0x20) {
                end--;
              }
              lines.add(new String(buf, 0, end, StandardCharsets.ISO_8859_1));
              return "00";
            }

            @Override
            public String rewrite(byte[] buf) {
              return "49";
            }

            @Override
            public String close() {
              return "00";
            }

            @Override
            public void closeQuietly() {}
          }
        }
        """,
        StandardCharsets.UTF_8);

    ProcessResult jcExt =
        exec(
            List.of(
                resolveJdkTool("javac").toString(),
                "-encoding",
                "UTF-8",
                "-cp",
                runtimeCp,
                "-d",
                extClsDir.toString(),
                enricherJava.toString(),
                backendJava.toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jcExt.exitCode(), () -> "External JAR javac failed:\n" + jcExt.stderr());

    Path extJar = libsDir.resolve("acme-ext.jar");
    try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(extJar))) {
      try (var stream = Files.walk(extClsDir)) {
        for (Path p : stream.filter(Files::isRegularFile).sorted().toList()) {
          String rel = extClsDir.relativize(p).toString().replace('\\', '/');
          jos.putNextEntry(new JarEntry(rel));
          jos.write(Files.readAllBytes(p));
          jos.closeEntry();
        }
      }
      jos.putNextEntry(new JarEntry("META-INF/services/dev.cblang.runtime.io.CblFileBackend"));
      jos.write("com.acme.ext.MemoryFileBackend\n".getBytes(StandardCharsets.UTF_8));
      jos.closeEntry();

      jos.putNextEntry(new JarEntry("META-INF/cblang/copybooks/ACME_EXT.cpy"));
      jos.write(
          """
          01 WS-COMMAREA.
             05 CA-TAG PIC X(4) VALUE "INIT".
             05 CA-SEQ PIC 9(4) VALUE 0001.
          """
              .getBytes(StandardCharsets.UTF_8));
      jos.closeEntry();
    }

    // 2. Write packaged COBOL program + cblang.toml.
    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "src/EXTBATCH.cbl"
        sources = ["src/EXTBATCH.cbl"]

        [compiler]
        format = "free"
        package = "com.acme.batch"

        [libraries]
        lib-dirs = ["libs"]

        [runtime]
        file-backend = "local"

        [profile.mem.runtime]
        file-backend = "acme-mem"

        [profile.mem.runtime.files]
        MEMOUT = "mem://batch-out"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("EXTBATCH.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-BATCH.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS ENRICHER IS "com.acme.ext.RecordEnricher".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MEM-FILE ASSIGN TO MEMOUT
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MEM-FILE.
        01 MEM-REC PIC X(20).
        WORKING-STORAGE SECTION.
        COPY ACME_EXT.
        01 WS-TAG PIC X(20) VALUE SPACES.
        01 WS-ST  PIC XX    VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE ENRICHER "stampCommarea" USING BY REFERENCE WS-COMMAREA.
            INVOKE ENRICHER "formatTag" USING CA-TAG CA-SEQ RETURNING WS-TAG.
            OPEN OUTPUT MEM-FILE.
            WRITE MEM-REC FROM WS-TAG.
            CLOSE MEM-FILE.
            OPEN INPUT MEM-FILE.
            READ MEM-FILE.
            CLOSE MEM-FILE.
            DISPLAY "COMM=" CA-TAG CA-SEQ "|MEM=" FUNCTION TRIM(MEM-REC) "|ST=" WS-ST.
            MOVE 3 TO RETURN-CODE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 3. Build executable JAR with --copy-runtime.
    ProcessResult jarBuild =
        runRawCli(tmp, "build", "--jar", "dist/ext-batch.jar", "--copy-runtime");
    assertEquals(0, jarBuild.exitCode(), () -> "jar build stderr:\n" + jarBuild.stderr());
    Path appJar = tmp.resolve("dist/ext-batch.jar");
    Path copiedRuntimeJar = tmp.resolve("dist/cblang-runtime.jar");
    assertTrue(Files.exists(appJar));
    assertTrue(Files.exists(copiedRuntimeJar));

    String expectedLine = "COMM=ACME0042|MEM=ACME-0042|ST=00\n";

    // 4a. Execute via `java -Dcblang.profile=mem -jar dist/ext-batch.jar` (CLASSPATH stripped).
    ProcessResult jarRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.profile=mem",
                "-jar",
                "dist/ext-batch.jar"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(3, jarRun.exitCode(), () -> "java -jar stderr:\n" + jarRun.stderr());
    assertEquals(expectedLine, jarRun.normalizedStdout());

    // 4b. Execute via `-Dcblang.file.backend=acme-mem` directly (without profile).
    ProcessResult directBackendRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.file.backend=acme-mem",
                "-jar",
                "dist/ext-batch.jar"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(
        3,
        directBackendRun.exitCode(),
        () -> "direct backend stderr:\n" + directBackendRun.stderr());
    assertEquals(expectedLine, directBackendRun.normalizedStdout());

    // 5. Execute via Java host caller calling `new com.acme.batch.ExtBatch(ctx).run()`.
    Path hostDir = Files.createDirectories(tmp.resolve("host"));
    Path hostJava = hostDir.resolve("HostCaller.java");
    Files.writeString(
        hostJava,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;

        public final class HostCaller {
          public static void main(String[] args) {
            CblRuntimeContext ctx =
                CblRuntimeContext.builder()
                    .fileBackend("acme-mem")
                    .bindFile("MEMOUT", "mem://host-out")
                    .build();
            com.acme.batch.ExtBatch prog = new com.acme.batch.ExtBatch(ctx);
            prog.run();
            System.out.println("HOST-RC=" + prog.getReturnCode());
          }
        }
        """,
        StandardCharsets.UTF_8);

    String sep = File.pathSeparator;
    String hostCp =
        String.join(
            sep,
            appJar.toAbsolutePath().toString(),
            copiedRuntimeJar.toAbsolutePath().toString(),
            extJar.toAbsolutePath().toString());
    ProcessResult jcHost =
        exec(
            List.of(
                resolveJdkTool("javac").toString(),
                "-encoding",
                "UTF-8",
                "-cp",
                hostCp,
                "-d",
                hostDir.toString(),
                hostJava.toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jcHost.exitCode(), () -> "HostCaller javac failed:\n" + jcHost.stderr());

    List<String> javaHostCmd = new ArrayList<>();
    javaHostCmd.add(resolveJdkTool("java").toString());
    javaHostCmd.add("-cp");
    javaHostCmd.add(hostDir.toAbsolutePath() + sep + hostCp);
    javaHostCmd.add("HostCaller");
    ProcessResult hostRun = exec(javaHostCmd, tmp, Map.of(), true, DEFAULT_TIMEOUT);
    assertEquals(0, hostRun.exitCode(), () -> "HostCaller run stderr:\n" + hostRun.stderr());
    assertEquals(expectedLine + "HOST-RC=3\n", hostRun.normalizedStdout());
  }
}
