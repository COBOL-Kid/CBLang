package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.DEFAULT_TIMEOUT;
import static dev.cblang.e2e.CblangCliHarness.assertDiagnosticAt;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedError;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedWarning;
import static dev.cblang.e2e.CblangCliHarness.assertSourceErrorOnBuildAndRun;
import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.runClean;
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

  @Test
  void rejectsCopybookPathTraversalAndNormalizesSafeRelativeSubpaths(@TempDir Path tmp)
      throws Exception {
    Path inc = Files.createDirectories(tmp.resolve("inc/sub"));
    Path libs = Files.createDirectories(tmp.resolve("libs"));
    Path negRoot = Files.createDirectories(tmp.resolve("neg"));

    // Place secret copybooks outside inc/ and work/ to ensure traversal never resolves them.
    Path rootSecret =
        Files.writeString(
            tmp.resolve("secret.cpy"),
            "01 WS-SECRET PIC X(6) VALUE \"SECRET\".\n",
            StandardCharsets.UTF_8);
    Files.writeString(
        tmp.resolve("SECRET.cpy"),
        "01 WS-SECRET PIC X(6) VALUE \"SECRET\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        negRoot.resolve("secret.cpy"),
        "01 WS-SECRET PIC X(6) VALUE \"SECRET\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        negRoot.resolve("SECRET.cpy"),
        "01 WS-SECRET PIC X(6) VALUE \"SECRET\".\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("leaf1.cpy"),
        "01 WS-LEAF1 PIC X(6) VALUE \"LEAF-1\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        inc.resolve("leaf2.cpy"),
        "01 WS-LEAF2 PIC X(6) VALUE \"LEAF-2\".\n",
        StandardCharsets.UTF_8);

    Path normJar = libs.resolve("norm-copy.jar");
    writeJar(
        normJar,
        Map.of(
            "META-INF/cblang/secret.cpy",
            "01 WS-JAR-SECRET PIC X(7) VALUE \"JSECRET\".\n",
            "META-INF/cblang/copybooks/SUB/JARLEAF.cpy",
            "01 WS-JARLEAF PIC X(8) VALUE \"JAR-LEAF\".\n",
            "META-INF/cblang/copybooks/SUB/JARLEAF2.cpy",
            "01 WS-JARLEAF2 PIC X(5) VALUE \"JAR-2\".\n"));

    String absSecret = rootSecret.toAbsolutePath().toString().replace('\\', '/');
    List<String> traversalStatements =
        List.of(
            "COPY \"../secret.cpy\".",
            "COPY \"sub/../../secret.cpy\".",
            "COPY \"" + absSecret + "\".",
            "COPY \"C:\\secret.cpy\".",
            "COPY SECRET OF \"..\".",
            "COPY \"/SUB/JARLEAF.cpy\".");

    for (int i = 0; i < traversalStatements.size(); i++) {
      String stmt = traversalStatements.get(i);
      Path caseDir = Files.createDirectories(negRoot.resolve("case-" + i));
      Files.writeString(
          caseDir.resolve("cblang.toml"),
          """
          [compiler]
          format = "free"

          [copybooks]
          paths = ["../../inc"]

          [libraries]
          lib-dirs = ["../../libs"]
          """,
          StandardCharsets.UTF_8);
      Path badSrc =
          Files.writeString(
              caseDir.resolve("trav.cbl"),
              """
              IDENTIFICATION DIVISION.
              PROGRAM-ID. TRAV-NEG.
              DATA DIVISION.
              WORKING-STORAGE SECTION.
              %s
              PROCEDURE DIVISION.
                  STOP RUN.
              """
                  .formatted(stmt),
              StandardCharsets.UTF_8);
      assertSourceErrorOnBuildAndRun(badSrc, caseDir);
      ProcessResult chk = runClean(badSrc, caseDir);
      assertTrue(
          chk.stderr().contains("not found"),
          () -> "Expected copybook not found for '" + stmt + "', got:\n" + chk.stderr());
      assertFalse(chk.stderr().contains("WS-SECRET"), chk.stderr());
    }

    // Positive safe relative normalization (./ and \) across both filesystem and JAR copybooks.
    Path posDir = Files.createDirectories(tmp.resolve("pos"));
    Files.writeString(
        posDir.resolve("cblang.toml"),
        """
        [compiler]
        format = "free"

        [copybooks]
        paths = ["../inc"]

        [libraries]
        lib-dirs = ["../libs"]
        """,
        StandardCharsets.UTF_8);
    Path posSrc =
        Files.writeString(
            posDir.resolve("norm_ok.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. NORM-OK.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            COPY "./sub/leaf1.cpy".
            COPY "sub\\leaf2.cpy".
            COPY "./SUB/JARLEAF.cpy".
            COPY "SUB\\JARLEAF2.cpy".
            PROCEDURE DIVISION.
                DISPLAY WS-LEAF1 "|" WS-LEAF2 "|" WS-JARLEAF "|" WS-JARLEAF2.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    ProcessResult posRes = runClean(posSrc, posDir);
    assertEquals(0, posRes.exitCode(), posRes.stderr());
    assertEquals("LEAF-1|LEAF-2|JAR-LEAF|JAR-2\n", posRes.normalizedStdout());
  }

  @Test
  void expanderPseudoDelimitersSignedNumbersNestedReplaceAndFixedProvenance(@TempDir Path tmp)
      throws Exception {
    Path inc = Files.createDirectories(tmp.resolve("inc"));

    Files.writeString(
        inc.resolve("CALC.cpy"),
        String.join(
                "\n",
                "000100     COMPUTE WS-RES = :TAG:-B.",
                "000200     COMPUTE WS-NEG-RES = :NEG:X.")
            + "\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("NUM_DATA.cpy"),
        String.join("\n", "000100 01 N-NEG PIC S9(3) VALUE -1.") + "\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("NUM_PROC.cpy"),
        String.join(
                "\n",
                "000100     MOVE 1 TO N-ONE.",
                "000200     ADD 10 -1 TO N-ADD.",
                "000300     COMPUTE N-MAX = FUNCTION MAX(-5 -1).",
                "000400     COMPUTE N-BIN1 = (WS-TEN)-1.",
                "000500     COMPUTE N-BIN2 = WS-TEN - 1.")
            + "\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("SIG_DATA.cpy"),
        String.join("\n", "000100 01 S-VAL PIC S9(3) VALUE -1.") + "\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("SIG_PROC.cpy"),
        String.join(
                "\n",
                "000100     COMPUTE S-PAR = (-1).",
                "000200     ADD 10 -1 TO S-ADD.",
                "000300     COMPUTE S-MAX = FUNCTION MAX(2 -1).",
                "000400     COMPUTE S-BIN = (WS-TEN)-1.")
            + "\n",
        StandardCharsets.UTF_8);

    Files.writeString(
        inc.resolve("INNER_REP.cpy"),
        String.join(
                "\n",
                "000100     REPLACE ==INNER-X== BY ==OUTER-X==.",
                "000200     DISPLAY INNER-X.",
                "000300     REPLACE OFF.",
                "000400     DISPLAY INNER-X.")
            + "\n",
        StandardCharsets.UTF_8);

    Path mainSrc = tmp.resolve("exp_p22.cbl");
    Files.writeString(
        mainSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. EXP-P22.",
                "000300 DATA DIVISION.",
                "000400 WORKING-STORAGE SECTION.",
                "000500 01 WS-A       PIC S9(3) VALUE 10.",
                "000600 01 WS-B       PIC S9(3) VALUE 20.",
                "000700 01 WS-C       PIC S9(3) VALUE 30.",
                "000800 01 WSX        PIC S9(3) VALUE 40.",
                "000900 01 WSY        PIC S9(3) VALUE 5.",
                "001000 01 WS-RES     PIC S9(4) VALUE 0.",
                "001100 01 WS-NEG-RES PIC S9(4) VALUE 0.",
                "001200 01 WS-TEN     PIC S9(3) VALUE 10.",
                "001300 01 N-ONE      PIC S9(3) VALUE 0.",
                "001400 01 N-ADD      PIC S9(3) VALUE 0.",
                "001500 01 N-MAX      PIC S9(3) VALUE 0.",
                "001600 01 N-BIN1     PIC S9(3) VALUE 0.",
                "001700 01 N-BIN2     PIC S9(3) VALUE 0.",
                "001800 01 S-PAR      PIC S9(3) VALUE 0.",
                "001900 01 S-ADD      PIC S9(3) VALUE 0.",
                "002000 01 S-MAX      PIC S9(3) VALUE 0.",
                "002100 01 S-BIN      PIC S9(3) VALUE 0.",
                "002200 01 SP-CONTIG  PIC S9(3) VALUE 0.",
                "002300 01 SP-SPACED  PIC S9(3) VALUE 0.",
                "002400 01 A          PIC S9(3) VALUE 5.",
                "002500 01 B          PIC S9(3) VALUE 7.",
                "002600 01 C          PIC S9(3) VALUE 7.",
                "002700 01 Y          PIC S9(3) VALUE 9.",
                "002800 01 OUTER-X    PIC X(5) VALUE \"OUTER\".",
                "002900 01 INNER-X    PIC X(5) VALUE \"INNER\".",
                "003000 01 ALT-X      PIC X(5) VALUE \"ALT  \".",
                "003100     COPY NUM_DATA REPLACING 1 BY 2.",
                "003200     COPY SIG_DATA REPLACING -1 BY 5.",
                "003300 PROCEDURE DIVISION.",
                "003400     REPLACE ==A== BY ==<====B== BY ==C==.",
                "003500     IF 1 A 2 AND B = C",
                "003600         DISPLAY \"ADJ1-OK\"",
                "003700     END-IF.",
                "003800     REPLACE OFF.",
                "003900     REPLACE ==X== BY =======B== BY ==Y==.",
                "004000     IF 9 X B",
                "004100         DISPLAY A \"|\" Y",
                "004200     END-IF.",
                "004300     REPLACE OFF.",
                "004400     REPLACE ==:LT:== BY ==<== ==:LE:== BY ==<===",
                "004500             ==:GT:== BY ==>== ==:GE:== BY ==>===",
                "004600             ==:EQ:== BY =====.",
                "004700     IF 1 :LT: 2 AND 2 :LE: 2 AND 4 :GT: 3 AND 3 :GE: 3",
                "004800             AND 4 :EQ: 4",
                "004900         DISPLAY \"REL-OK\"",
                "005000     END-IF.",
                "005100     REPLACE OFF.",
                "005200     COPY NUM_PROC REPLACING 1 BY 2.",
                "005300     COPY SIG_PROC REPLACING -1 BY 5.",
                "005400     REPLACE == - 1 == BY == - 9 ==.",
                "005500     MOVE -1 TO SP-CONTIG.",
                "005600     COMPUTE SP-SPACED = WS-TEN - 1.",
                "005700     REPLACE OFF.",
                "005800     DISPLAY \"U:\" N-NEG \"|\" N-ONE \"|\" N-ADD \"|\" N-MAX",
                "005900         \"|\" N-BIN1 \"|\" N-BIN2.",
                "006000     DISPLAY \"S:\" S-VAL \"|\" S-PAR \"|\" S-ADD \"|\" S-MAX",
                "006100         \"|\" S-BIN \"|\" SP-CONTIG \"|\" SP-SPACED.",
                "006200     COPY INNER_REP REPLACING ==OUTER-X== BY ==ALT-X==.",
                "006300     REPLACE ==WS-B== BY ==WS-C==",
                "006400             ==WSX==  BY ==WSY==.",
                "006500     COPY CALC REPLACING",
                "006600         ==:TAG:-== BY ==WS-A + WS-==",
                "006700         LEADING ==:NEG:== BY ==-WS==.",
                "006800     REPLACE OFF.",
                "006900     REPLACE ==TAGC== BY ==WS-RES, ==",
                "007000             ==TAGS== BY ==WS-NEG-RES; ==.",
                "007100     DISPLAY TAGC.",
                "007200     DISPLAY TAGS.",
                "007300     REPLACE OFF.",
                "007400     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);

    ProcessResult mainRes = runRawCli(tmp, "run", mainSrc.toString(), "-I", inc.toString());
    assertEquals(0, mainRes.exitCode(), mainRes.stderr());
    String expectedMain =
        String.join(
                "\n",
                "ADJ1-OK",
                "005|009",
                "REL-OK",
                "U:-001|002|009|-001|008|008",
                "S:005|005|015|005|009|-001|001",
                "OUTER",
                "INNER",
                "0040",
                "-0005")
            + "\n";
    assertEquals(expectedMain, mainRes.normalizedStdout());

    // Fixed-format multi-token REPLACE must preserve Area A/B coordinates and emit warning.
    Path areaWarnSrc =
        Files.writeString(
            tmp.resolve("fixed_rep_area.cbl"),
            String.join(
                    "\n",
                    "000100 IDENTIFICATION DIVISION.",
                    "000200 PROGRAM-ID. AREA-REP-WARN.",
                    "000300 PROCEDURE DIVISION.",
                    "000400     REPLACE ==BAD-AREA== BY ==DISPLAY \"WARN-AREA-OK\"==.",
                    "000500 BAD-AREA.",
                    "000600     STOP RUN.")
                + "\n",
            StandardCharsets.UTF_8);
    ProcessResult areaRes = runClean(areaWarnSrc, tmp);
    assertEquals(0, areaRes.exitCode(), areaRes.stderr());
    assertEquals("WARN-AREA-OK\n", areaRes.normalizedStdout());
    assertDiagnosticAt(areaRes.stderr(), "fixed_rep_area.cbl", 5, 8, "warning");

    // Unterminated == inside REPLACE directive must fail cleanly with formatted error.
    Path untermDir = Files.createDirectory(tmp.resolve("unterm-pseudo"));
    Path untermSrc =
        Files.writeString(
            untermDir.resolve("unterm.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. UNTERM-PSEUDO.
            PROCEDURE DIVISION.
                REPLACE ==ABC
            """,
            StandardCharsets.UTF_8);
    assertSourceErrorOnBuildAndRun(untermSrc, untermDir);
    ProcessResult untermChk = runClean(untermSrc, untermDir);
    assertTrue(
        untermChk.stderr().contains("Unterminated pseudo-text"),
        () -> "Expected 'Unterminated pseudo-text' in stderr:\n" + untermChk.stderr());
    assertFalse(untermChk.stderr().contains("Invalid indicator character"), untermChk.stderr());
  }

  @Test
  void idDivCommentParagraphsCopyReplaceAndSecurityProgramId(@TempDir Path tmp) throws Exception {
    Path inc = Files.createDirectories(tmp.resolve("inc"));
    Files.writeString(
        inc.resolve("IDAUTH.cpy"),
        "000100     REPLACE ==AUTH-TAG== BY ==\"AUTH-OK\"==.\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        inc.resolve("IDCOPY.cpy"),
        String.join(
                "\n",
                "000100 REMARKS. Copied remark ' $ 2026- ==",
                "000200     continued remark ' $ 2026- ==.")
            + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        inc.resolve("IDAFTER.cpy"),
        String.join("\n", "000100 01 WS-FROM-ID PIC X(7) VALUE \"ID-COPY\".") + "\n",
        StandardCharsets.UTF_8);

    // 1. PROGRAM-ID. SECURITY., all 6 comment paragraphs with ', $, 2026-, ==, plus COPY & REPLACE
    // inside/after AUTHOR/SECURITY/REMARKS.
    Path secSrc = tmp.resolve("id_sec.cbl");
    Files.writeString(
        secSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. SECURITY.",
                "000300 AUTHOR. Alice's $100 2026- == comment",
                "000400     continued author Area B ' $ 2026- ==.",
                "000450     COPY IDAUTH.",
                "000500 INSTALLATION. Lab 'A' $50",
                "000600     2026- == still installation.",
                "000700 DATE-WRITTEN. 2026-12-12 ' $ ==.",
                "000800 DATE-COMPILED. Today ' $ 2026- ==.",
                "000900 SECURITY. Restricted's $0 2026- ==",
                "001000     COPY IDCOPY.",
                "001100     REPLACE ALSO ==ID-TAG== BY ==\"ID-OK\"==.",
                "001200 DATA DIVISION.",
                "001300 WORKING-STORAGE SECTION.",
                "001400 COPY IDAFTER.",
                "001500 PROCEDURE DIVISION.",
                "001600     DISPLAY WS-FROM-ID \"|\" ID-TAG \"|\" AUTH-TAG.",
                "001700     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);
    ProcessResult secRes = runRawCli(tmp, "run", secSrc.toString(), "-I", inc.toString());
    assertEquals(0, secRes.exitCode(), secRes.stderr());
    assertEquals("", secRes.normalizedStderr());
    assertEquals("ID-COPY|ID-OK|AUTH-OK\n", secRes.normalizedStdout());

    // 2. PROGRAM-ID. AUTHOR. + Area B metadata header emits Area A warning + COPY after AUTHOR.
    Path authSrc = tmp.resolve("id_author.cbl");
    Files.writeString(
        authSrc,
        String.join(
                "\n",
                "000100 IDENTIFICATION DIVISION.",
                "000200 PROGRAM-ID. AUTHOR.",
                "000300     AUTHOR.",
                "000400 DATA DIVISION.",
                "000500 WORKING-STORAGE SECTION.",
                "000600     COPY IDAFTER.",
                "000700 PROCEDURE DIVISION.",
                "000800     DISPLAY \"AUTH:\" WS-FROM-ID.",
                "000900     STOP RUN.")
            + "\n",
        StandardCharsets.UTF_8);
    ProcessResult authRes = runRawCli(tmp, "run", authSrc.toString(), "-I", inc.toString());
    assertEquals(0, authRes.exitCode(), authRes.stderr());
    assertEquals("AUTH:ID-COPY\n", authRes.normalizedStdout());
    assertDiagnosticAt(authRes.stderr(), "id_author.cbl", 3, 12, "warning");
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
