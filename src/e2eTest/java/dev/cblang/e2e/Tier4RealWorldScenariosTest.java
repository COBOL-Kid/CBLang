package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tier 4: Seven complete real-world end-user application scenarios (S1-S7), verified via both
 * {@code cblang run} and {@code cblang build} + standalone JDK {@code javac}/{@code java}.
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
}
