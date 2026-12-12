package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.DEFAULT_TIMEOUT;
import static dev.cblang.e2e.CblangCliHarness.assertDiagnosticAt;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedError;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedWarning;
import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.runRawCli;
import static dev.cblang.e2e.CblangCliHarness.runRawCliWithEnv;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.e2e.CblangCliHarness.ProcessResult;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E suite for Phase 3 Milestone 3.2: {@code COPY}/{@code REPLACE} preprocessing,
 * 5-tier copybook search (including JAR {@code META-INF/cblang/copybooks/}), include-stack
 * diagnostics, cycle detection, {@code >>SOURCE FORMAT} non-leakage, multi-file {@code build}, and
 * {@code run [-- <program-args>...]}.
 */
@Tag("tier1")
@Tag("phase3")
class Phase3Milestone2E2eTest {

  @Test
  void nestedCopyLibrariesReplacingDiamondAndStandaloneReplace(@TempDir Path tmp) throws Exception {
    Path cliInc = Files.createDirectories(tmp.resolve("cli-inc"));
    Path payLib = Files.createDirectories(tmp.resolve("pay-lib"));
    Path envInc = Files.createDirectories(tmp.resolve("env-inc"));

    // Nested copybook + diamond reuse with ==:TAG:-== BY ==WS-A-== and LEADING/TRAILING.
    Files.writeString(
        cliInc.resolve("LEAF.cpy"),
        """
        05 :TAG:-NUM PIC 9(3) VALUE 10.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        cliInc.resolve("OUTER.cpy"),
        """
        01 :TAG:-REC.
           COPY LEAF.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        payLib.resolve("RATE.cpy"),
        """
        01 WS-RATE-IN PIC 9(2) VALUE 25.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        envInc.resolve("BANNER.cpy"),
        """
        01 WS-BANNER PIC X(8) VALUE "OLD-HEAD".
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [compiler]
        format = "free"

        [copybooks.libraries]
        PAYLIB = "pay-lib"
        """,
        StandardCharsets.UTF_8);

    Path mainSrc = tmp.resolve("main.cbl");
    Files.writeString(
        mainSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COPY-E2E.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY OUTER REPLACING
            ==:TAG:-== BY ==WS-A-==.
        COPY OUTER REPLACING
            LEADING ==:TAG:== BY ==WS-B==.
        COPY RATE OF PAYLIB REPLACING
            TRAILING ==-IN== BY ==-OUT==.
        COPY BANNER REPLACING =="OLD-HEAD"== BY =="NEW-HEAD"==.
        PROCEDURE DIVISION.
            REPLACE ==ADD-TEN== BY ==ADD 10 TO==.
            ADD-TEN WS-A-NUM.
            REPLACE ALSO ==BUMP-FIVE== BY ==ADD 5 TO==.
            BUMP-FIVE WS-B-NUM.
            REPLACE OFF.
            DISPLAY WS-A-NUM "-" WS-B-NUM "-" WS-RATE-OUT "-" WS-BANNER.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    ProcessResult runRes =
        runRawCliWithEnv(
            tmp,
            Map.of("CBLANG_COPYBOOK_PATH", envInc.toString()),
            "run",
            mainSrc.toString(),
            "-I",
            cliInc.toString());
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals("020-015-25-NEW-HEAD\n", runRes.normalizedStdout());
  }

  @Test
  void sourceFormatInsideCopybookDoesNotLeakBackToFixedParent(@TempDir Path tmp) throws Exception {
    Path inc = Files.createDirectories(tmp.resolve("inc"));
    Files.writeString(
        inc.resolve("FREEBOOK.cpy"),
        """
        >>SOURCE FORMAT FREE
        01 WS-FROM-FREE PIC X(4) VALUE "FREE".
        """,
        StandardCharsets.UTF_8);

    Path mainSrc = tmp.resolve("fixed_parent.cbl");
    Files.writeString(
        mainSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. FMT-GUARD.",
                "000300 DATA DIVISION.",
                "000400 WORKING-STORAGE SECTION.",
                "000500     COPY FREEBOOK.",
                "000600 01 WS-AFTER-COPY PIC X(5) VALUE \"FIXED\".",
                "000700 PROCEDURE DIVISION.",
                "000800     DISPLAY WS-FROM-FREE \"-\" WS-AFTER-COPY.",
                "000900     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);

    ProcessResult runRes = runRawCli(tmp, "run", mainSrc.toString(), "-I", inc.toString());
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals("FREE-FIXED\n", runRes.normalizedStdout());
  }

  @Test
  void detectsCircularCopyAndFormatsIncludeStackDiagnostics(@TempDir Path tmp) throws Exception {
    Path inc = Files.createDirectories(tmp.resolve("inc"));
    Files.writeString(inc.resolve("A.cpy"), "COPY B.\n", StandardCharsets.UTF_8);
    Files.writeString(inc.resolve("B.cpy"), "COPY A.\n", StandardCharsets.UTF_8);

    Path cycSrc = tmp.resolve("cycle.cbl");
    Files.writeString(
        cycSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CYC-TEST.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY A.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path outDir = tmp.resolve("cyc-out");
    ProcessResult cycRes =
        runRawCli(
            tmp,
            "build",
            cycSrc.toString(),
            "--free",
            "-I",
            inc.toString(),
            "-o",
            outDir.toString());
    assertEquals(1, cycRes.exitCode());
    assertHasFormattedError(cycRes.stderr());
    assertTrue(cycRes.stderr().contains("Circular COPY detected"), cycRes.stderr());
    assertTrue(cycRes.stderr().contains("(included from "), cycRes.stderr());
    assertFalse(Files.exists(outDir), "Must not emit output on circular COPY error");

    // Nested include-stack diagnostics for both Area B warning and semantic error.
    Files.writeString(
        inc.resolve("INNER_ERR.cpy"),
        String.join("\n", "000100   DISPLAY UNDEFINED-VAR.") + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        inc.resolve("OUTER_ERR.cpy"),
        String.join("\n", "000100     COPY INNER_ERR.") + "\n",
        StandardCharsets.UTF_8);

    Path diagSrc = tmp.resolve("diag_main.cbl");
    Files.writeString(
        diagSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. DIAG-STACK.",
                "000300 PROCEDURE DIVISION.",
                "000400     COPY OUTER_ERR.",
                "000500     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);

    ProcessResult diagRes = runRawCli(tmp, "build", diagSrc.toString(), "-I", inc.toString());
    assertEquals(1, diagRes.exitCode());
    assertHasFormattedWarning(diagRes.stderr());
    assertHasFormattedError(diagRes.stderr());
    assertDiagnosticAt(diagRes.stderr(), "INNER_ERR.cpy", 1, 10, "warning");
    assertDiagnosticAt(diagRes.stderr(), "INNER_ERR.cpy", 1, 18, "error");
    assertTrue(
        diagRes.stderr().contains("included from ")
            && diagRes.stderr().contains("OUTER_ERR.cpy:1:12, included from ")
            && diagRes.stderr().contains("diag_main.cbl:4:12)"),
        diagRes.stderr());
  }

  @Test
  void resolvesBundledCopybooksFromJarViaCblangTomlLibraries(@TempDir Path tmp) throws Exception {
    Path libsDir = Files.createDirectories(tmp.resolve("libs"));
    Path bundleJar = libsDir.resolve("acme-copybooks.jar");
    writeJar(
        bundleJar,
        Map.of(
            "META-INF/cblang/copybooks/JARREC.cpy",
            "01 WS-JAR-VAL PIC X(6) VALUE \"IN-JAR\".\n",
            "META-INF/cblang/copybooks/EXTLIB/JARMSG.cpy",
            "01 WS-JAR-MSG PIC X(7) VALUE \"EXT-LIB\".\n"));

    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["libs"]
        """,
        StandardCharsets.UTF_8);

    Path src = tmp.resolve("jar_user.cbl");
    Files.writeString(
        src,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. JAR-USER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY JARREC.
        COPY JARMSG IN EXTLIB.
        PROCEDURE DIVISION.
            DISPLAY WS-JAR-VAL ":" WS-JAR-MSG.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res = runRawCli(tmp, "run", src.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals("IN-JAR:EXT-LIB\n", res.normalizedStdout());
  }

  @Test
  void multiFileBuildDuplicateFqcnRejectionAndRunProgramArgs(@TempDir Path tmp) throws Exception {
    Path src1 = tmp.resolve("alpha.cbl");
    Path src2 = tmp.resolve("beta.cbl");
    Files.writeString(
        src1,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. ALPHA-PROG.",
                "000300 PROCEDURE DIVISION.",
                "000400     DISPLAY \"ALPHA-OK\".",
                "000500     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        src2,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. BETA-PROG.",
                "000300 PROCEDURE DIVISION.",
                "000400     DISPLAY \"BETA-OK\".",
                "000500     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);

    // 1. Multi-file build emitting .java files
    Path javaOut = tmp.resolve("java-out");
    ProcessResult buildJava =
        runRawCli(tmp, "build", src1.toString(), src2.toString(), "-o", javaOut.toString());
    assertEquals(0, buildJava.exitCode(), buildJava.stderr());
    assertTrue(Files.isRegularFile(javaOut.resolve("AlphaProg.java")));
    assertTrue(Files.isRegularFile(javaOut.resolve("BetaProg.java")));

    // 2. Multi-file build --compile + --copy-runtime
    Path classOut = tmp.resolve("class-out");
    ProcessResult buildCompile =
        runRawCli(
            tmp,
            "build",
            src1.toString(),
            src2.toString(),
            "--compile",
            "--copy-runtime",
            "-o",
            classOut.toString());
    assertEquals(0, buildCompile.exitCode(), buildCompile.stderr());
    assertTrue(Files.isRegularFile(classOut.resolve("AlphaProg.class")));
    assertTrue(Files.isRegularFile(classOut.resolve("BetaProg.class")));
    ProcessResult runBeta =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                classOut + File.pathSeparator + classOut.resolve("cblang-runtime.jar"),
                "BetaProg"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runBeta.exitCode(), runBeta.stderr());
    assertEquals("BETA-OK\n", runBeta.normalizedStdout());

    // 3. Duplicate FQCN collision rejected cleanly before creating output dir
    Path dupSrc = tmp.resolve("alpha_dup.cbl");
    Files.writeString(
        dupSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. ALPHA-PROG.",
                "000300 PROCEDURE DIVISION.",
                "000400     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);
    Path dupOut = tmp.resolve("dup-out");
    ProcessResult dupRes =
        runRawCli(tmp, "build", src1.toString(), dupSrc.toString(), "-o", dupOut.toString());
    assertEquals(1, dupRes.exitCode());
    assertTrue(dupRes.stderr().contains("duplicate generated Java class"), dupRes.stderr());
    assertFalse(Files.exists(dupOut));

    // 4. `run -- --free --unknown -o /bad` on fixed-format source proves `--` stops CLI parsing.
    ProcessResult runArgsRes =
        runRawCli(tmp, "run", src1.toString(), "--", "--free", "--unknown", "-o", "/bad");
    assertEquals(0, runArgsRes.exitCode(), runArgsRes.stderr());
    assertEquals("ALPHA-OK\n", runArgsRes.normalizedStdout());

    // 5. `build a.cbl -- arg` rejected cleanly.
    ProcessResult badBuildDash = runRawCli(tmp, "build", src1.toString(), "--", "arg");
    assertEquals(1, badBuildDash.exitCode());
    assertTrue(
        badBuildDash.stderr().contains("only supported for the 'run' command"),
        badBuildDash.stderr());
  }

  private static void writeJar(Path jarPath, Map<String, String> entries) throws IOException {
    try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
      for (Map.Entry<String, String> e : entries.entrySet()) {
        jos.putNextEntry(new JarEntry(e.getKey()));
        jos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        jos.closeEntry();
      }
    }
  }
}
