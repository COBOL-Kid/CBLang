package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 2 Milestone 2.1: free-format source mode, {@code >>SOURCE
 * FORMAT} directives, {@code *>} inline comments, free-format {@code "-}/{@code '-} continuations,
 * and {@code &} string literal concatenation.
 */
@Tag("tier1")
@Tag("phase2")
class Phase2Milestone1E2eTest {

  @Test
  void cliFreeFormatBuildAndRunPreserveZeroHelperMinimalContract(@TempDir Path tmp)
      throws Exception {
    String longGreeting = "FREE-FORMAT-LINE-EXTENDING-BEYOND-COLUMN-SEVENTY-TWO-" + "Z".repeat(40);
    String source =
        String.join(
            "\n",
            "*> Free-format program starting at column 1 with >80-char line",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FREE-HELLO.",
            "PROCEDURE DIVISION.",
            "DISPLAY \"" + longGreeting + "\". *> trailing inline comment",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "free_hello.cbl", source);
    Path outDir = tmp.resolve("out");
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    // cblang build --free <file> -o <out>
    ProcessResult buildRes =
        runRawCli(workDir, "build", "--free", cbl.toString(), "-o", outDir.toString());
    assertEquals(0, buildRes.exitCode(), () -> "stderr: " + buildRes.stderr());
    assertEquals("", buildRes.normalizedStderr());

    Path javaFile = outDir.resolve("FreeHello.java");
    assertTrue(Files.isRegularFile(javaFile));
    String javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    assertStandaloneJavaContract(javaSource, "FreeHello", true);

    ProcessResult javacRes = javacStandalone(javaFile, outDir);
    assertEquals(0, javacRes.exitCode(), () -> "javac stderr: " + javacRes.stderr());
    ProcessResult javaRes = javaStandalone("FreeHello", outDir);
    assertEquals(0, javaRes.exitCode(), () -> "java stderr: " + javaRes.stderr());
    assertEquals(longGreeting + "\n", javaRes.normalizedStdout());

    // cblang run --format free <file> and --format=free
    ProcessResult run1 = runRawCli(workDir, "run", "--format", "free", cbl.toString());
    assertEquals(0, run1.exitCode(), () -> "stderr: " + run1.stderr());
    assertEquals("", run1.normalizedStderr());
    assertEquals(longGreeting + "\n", run1.normalizedStdout());

    ProcessResult run2 = runRawCli(workDir, "run", cbl.toString(), "--format=free");
    assertEquals(0, run2.exitCode(), () -> "stderr: " + run2.stderr());
    assertEquals("", run2.normalizedStderr());
    assertEquals(longGreeting + "\n", run2.normalizedStdout());
  }

  @Test
  void sourceFormatDirectiveMidFileTogglingAndInlineComments(@TempDir Path tmp) throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. MIXED-DIRECTIVE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-MSG PIC X(20) VALUE \"A *> B\" & \" \" & 'OK'.",
            "PROCEDURE DIVISION.",
            "DISPLAY WS-MSG. *> free comment",
            ">>SOURCE FORMAT IS FIXED",
            "001000     DISPLAY \"FIXED-LINE\" *> fixed inline comment                 IGNORED",
            "001100 DISPLAY \"AREA-B-WARN\".",
            "       >>SOURCE FREE",
            "DISPLAY \"BACK-TO-FREE\"-",
            "*> comment between continuation lines",
            "\"-CONT\".",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "mixed.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    // Run with default CLI (FIXED) — directive on line 1 activates FREE mode.
    ProcessResult res = runClean(cbl, workDir);
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals(
        "A *> B OK           \nFIXED-LINE\nAREA-B-WARN\nBACK-TO-FREE-CONT\n",
        res.normalizedStdout());
    // Only line 11 (in FIXED mode) should produce an Area B warning; FREE lines produce zero.
    assertDiagnosticAt(res.normalizedStderr(), "mixed.cbl", 11, 8, "warning");
    assertNoFormattedError(res.normalizedStderr());
  }

  @Test
  void freeFormatStringConcatenationAndContinuationsAcrossStatements(@TempDir Path tmp)
      throws Exception {
    String source =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. STR-OPS.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-VAL PIC X(12) VALUE \"VAL-\" & 'ONE'.",
            "01 WS-MOV PIC X(12) VALUE SPACES.",
            "PROCEDURE DIVISION.",
            "DISPLAY WS-VAL.",
            "MOVE \"MOV-\" &",
            "     'TWO' & \"!\" TO WS-MOV.",
            "IF WS-MOV = \"MOV-TWO!\"",
            "  DISPLAY \"MATCH: \"-",
            "          \"YES\"",
            "END-IF.",
            "STOP RUN.");
    Path cbl = writeCobol(tmp, "str_ops.cbl", source);
    Path workDir = tmp.resolve("work");
    Files.createDirectories(workDir);

    runAndAssertExactStdout(cbl, workDir, "VAL-ONE     \nMATCH: YES\n");
  }

  @Test
  void rejectsInvalidCliFormatFlagsAndMalformedDirectivesOrConcat(@TempDir Path tmp)
      throws Exception {
    Path workDir = tmp.resolve("work");
    Path outDir = tmp.resolve("out");
    Files.createDirectories(workDir);
    Path validCbl =
        writeCobol(
            tmp,
            "ok.cbl",
            ">>SOURCE FORMAT FREE\nIDENTIFICATION DIVISION.\nPROGRAM-ID. OK.\nPROCEDURE DIVISION.\nSTOP RUN.\n");

    // Conflicting / invalid CLI format flags.
    for (String[] args :
        new String[][] {
          {"build", "--free", "--fixed", validCbl.toString(), "-o", outDir.toString()},
          {"run", "--format", "bogus", validCbl.toString()},
          {"run", "--format", validCbl.toString()},
          {"build", "--format=", validCbl.toString(), "-o", outDir.toString()}
        }) {
      ProcessResult res = runRawCli(workDir, args);
      assertNotEquals(0, res.exitCode());
      assertNoUnhandledJavaCrash(res.normalizedStderr());
      assertTrue(res.normalizedStderr().contains("Usage:"), () -> res.stderr());
      assertNoJavaFiles(outDir);
    }

    // Malformed directive and invalid & concatenation fail cleanly on build and run.
    Path badDir =
        writeCobol(
            tmp,
            "bad_dir.cbl",
            ">>SOURCE FORMAT BOGUS\nIDENTIFICATION DIVISION.\nPROGRAM-ID. BAD.\nPROCEDURE DIVISION.\nSTOP RUN.\n");
    assertSourceErrorOnBuildAndRun(badDir, workDir);

    Path badConcat =
        writeCobol(
            tmp,
            "bad_concat.cbl",
            ">>SOURCE FORMAT FREE\nIDENTIFICATION DIVISION.\nPROGRAM-ID. BAD.\nPROCEDURE DIVISION.\nDISPLAY \"A\" & 123.\nSTOP RUN.\n");
    assertSourceErrorOnBuildAndRun(badConcat, workDir);
  }

  @Test
  @Tag("phase3")
  void singleLineFreeFormatIdCommentParagraphDoesNotSwallowProcedure(@TempDir Path tmp)
      throws Exception {
    String source =
        "IDENTIFICATION DIVISION. PROGRAM-ID. SINGLE-FREE. AUTHOR. Alice ' $ 2026- ==."
            + " PROCEDURE DIVISION. DISPLAY \"FREE-SINGLE-OK\". STOP RUN.\n";
    Path cbl = writeCobol(tmp, "single_free.cbl", source);
    Path workDir = Files.createDirectories(tmp.resolve("work"));
    Path outDir = tmp.resolve("out");

    ProcessResult runRes = runRawCli(workDir, "run", "--free", cbl.toString());
    assertEquals(0, runRes.exitCode(), () -> "stderr: " + runRes.stderr());
    assertEquals("", runRes.normalizedStderr());
    assertEquals("FREE-SINGLE-OK\n", runRes.normalizedStdout());

    ProcessResult buildRes =
        runRawCli(workDir, "build", "--free", cbl.toString(), "-o", outDir.toString());
    assertEquals(0, buildRes.exitCode(), () -> "stderr: " + buildRes.stderr());
    assertEquals("", buildRes.normalizedStderr());

    Path javaFile = outDir.resolve("SingleFree.java");
    assertTrue(Files.isRegularFile(javaFile));
    String javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    assertStandaloneJavaContract(javaSource, "SingleFree", true);

    ProcessResult javacRes = javacStandalone(javaFile, outDir);
    assertEquals(0, javacRes.exitCode(), () -> "javac stderr: " + javacRes.stderr());
    ProcessResult javaRes = javaStandalone("SingleFree", outDir);
    assertEquals(0, javaRes.exitCode(), () -> "java stderr: " + javaRes.stderr());
    assertEquals("FREE-SINGLE-OK\n", javaRes.normalizedStdout());

    String secSingleSource =
        "IDENTIFICATION DIVISION. PROGRAM-ID. SECURITY. AUTHOR. Alice ' $ 2026- ==."
            + " PROCEDURE DIVISION. DISPLAY \"SEC-SINGLE-OK\". STOP RUN.\n";
    Path secSingleCbl = writeCobol(tmp, "single_free_sec.cbl", secSingleSource);
    ProcessResult secRunRes = runRawCli(workDir, "run", "--free", secSingleCbl.toString());
    assertEquals(0, secRunRes.exitCode(), () -> "stderr: " + secRunRes.stderr());
    assertEquals("", secRunRes.normalizedStderr());
    assertEquals("SEC-SINGLE-OK\n", secRunRes.normalizedStdout());
  }
}
