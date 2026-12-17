package dev.cblang.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JarPackager;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.runtime.config.CblangConfig;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class CliTest {

  @TempDir Path tempDir;

  private record CliResult(int exitCode, String stdout, String stderr) {}

  @Test
  void parsesValidBuildAndRunArguments() throws Exception {
    CliOptions buildDefault = CliOptions.parse(new String[] {"build", "hello.cbl"});
    assertEquals(CliOptions.Command.BUILD, buildDefault.command());
    assertEquals("hello.cbl", buildDefault.sourceFile());
    assertEquals(Path.of("."), buildDefault.outputDir());

    CliOptions buildOptBefore =
        CliOptions.parse(new String[] {"build", "-o", "out/dir", "hello.cbl"});
    assertEquals(CliOptions.Command.BUILD, buildOptBefore.command());
    assertEquals("hello.cbl", buildOptBefore.sourceFile());
    assertEquals(Path.of("out/dir"), buildOptBefore.outputDir());

    CliOptions buildOptAfter =
        CliOptions.parse(new String[] {"build", "hello.cbl", "-o", "out/dir"});
    assertEquals(CliOptions.Command.BUILD, buildOptAfter.command());
    assertEquals("hello.cbl", buildOptAfter.sourceFile());
    assertEquals(Path.of("out/dir"), buildOptAfter.outputDir());

    CliOptions buildDashPath =
        CliOptions.parse(new String[] {"build", "-o", "/tmp/-weird", "hello.cbl"});
    assertEquals(Path.of("/tmp/-weird"), buildDashPath.outputDir());

    CliOptions buildRelativeDash =
        CliOptions.parse(new String[] {"build", "-o", "./-weird", "hello.cbl"});
    assertEquals(Path.of("./-weird"), buildRelativeDash.outputDir());

    CliOptions run = CliOptions.parse(new String[] {"run", "hello.cbl"});
    assertEquals(CliOptions.Command.RUN, run.command());
    assertEquals("hello.cbl", run.sourceFile());
    assertNull(run.outputDir());
    assertEquals(dev.cblang.frontend.SourceFormat.FIXED, run.sourceFormat());

    CliOptions buildFree =
        CliOptions.parse(new String[] {"build", "--free", "hello.cbl", "-o", "out"});
    assertEquals(dev.cblang.frontend.SourceFormat.FREE, buildFree.sourceFormat());
    assertEquals(Path.of("out"), buildFree.outputDir());

    CliOptions buildFormatFree =
        CliOptions.parse(new String[] {"build", "hello.cbl", "--format", "FREE"});
    assertEquals(dev.cblang.frontend.SourceFormat.FREE, buildFormatFree.sourceFormat());

    CliOptions buildFormatEqFixed =
        CliOptions.parse(new String[] {"build", "--format=Fixed", "hello.cbl"});
    assertEquals(dev.cblang.frontend.SourceFormat.FIXED, buildFormatEqFixed.sourceFormat());

    CliOptions runFree = CliOptions.parse(new String[] {"run", "hello.cbl", "--free"});
    assertEquals(dev.cblang.frontend.SourceFormat.FREE, runFree.sourceFormat());

    CliOptions runFixed = CliOptions.parse(new String[] {"run", "--fixed", "hello.cbl"});
    assertEquals(dev.cblang.frontend.SourceFormat.FIXED, runFixed.sourceFormat());

    CliOptions runFormatFree = CliOptions.parse(new String[] {"run", "--format=free", "hello.cbl"});
    assertEquals(dev.cblang.frontend.SourceFormat.FREE, runFormatFree.sourceFormat());

    // Record invariants.
    assertThrows(NullPointerException.class, () -> new CliOptions(null, "a.cbl", Path.of(".")));
    assertThrows(
        NullPointerException.class,
        () -> new CliOptions(CliOptions.Command.BUILD, null, Path.of(".")));
    assertThrows(
        IllegalArgumentException.class,
        () -> new CliOptions(CliOptions.Command.BUILD, "", Path.of(".")));
    assertThrows(
        NullPointerException.class, () -> new CliOptions(CliOptions.Command.BUILD, "a.cbl", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new CliOptions(CliOptions.Command.RUN, "a.cbl", Path.of(".")));
    assertThrows(
        NullPointerException.class,
        () -> new CliOptions(CliOptions.Command.BUILD, "a.cbl", Path.of("."), null));

    // Multi-file build, repeatable -I / --copybook-path, and run -- <program-args>...
    CliOptions multiBuild =
        CliOptions.parse(
            new String[] {
              "build",
              "-I",
              "copy1",
              "a.cbl",
              "--copybook-path",
              "copy2",
              "b.cbl",
              "--copybook-path=copy3",
              "-o",
              "out"
            });
    assertEquals(List.of("a.cbl", "b.cbl"), multiBuild.sourceFiles());
    assertEquals(
        List.of(Path.of("copy1"), Path.of("copy2"), Path.of("copy3")), multiBuild.copybookPaths());
    assertEquals(Path.of("out"), multiBuild.outputDir());

    CliOptions runWithArgs =
        CliOptions.parse(
            new String[] {"run", "a.cbl", "-I", "inc", "--", "--free", "-o", "out", "--", ""});
    assertEquals(List.of("a.cbl"), runWithArgs.sourceFiles());
    assertEquals(List.of(Path.of("inc")), runWithArgs.copybookPaths());
    assertEquals(List.of("--free", "-o", "out", "--", ""), runWithArgs.programArgs());

    CliOptions runEmptyArgs = CliOptions.parse(new String[] {"run", "a.cbl", "--"});
    assertEquals(List.of(), runEmptyArgs.programArgs());

    CliOptions runZeroArgWithArgs = CliOptions.parse(new String[] {"run", "--", "arg1"});
    assertEquals(List.of(), runZeroArgWithArgs.sourceFiles());
    assertEquals(List.of("arg1"), runZeroArgWithArgs.programArgs());
  }

  @Test
  void buildsMultipleFilesAndRejectsDuplicateClassCollisionAtomically() throws Exception {
    Path srcA =
        writeCobol(
            "prog_a.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. MULTI-A.
                   PROCEDURE DIVISION.
                       DISPLAY "A".
                       STOP RUN.
            """);
    Path srcB =
        writeCobol(
            "prog_b.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. MULTI-B.
                   PROCEDURE DIVISION.
                       DISPLAY "B".
                       STOP RUN.
            """);
    Path outDir = tempDir.resolve("multi-out");
    CliResult ok = runCli("build", srcA.toString(), srcB.toString(), "-o", outDir.toString());
    assertEquals(0, ok.exitCode(), ok.stderr());
    assertTrue(Files.isRegularFile(outDir.resolve("MultiA.java")));
    assertTrue(Files.isRegularFile(outDir.resolve("MultiB.java")));

    Path srcDup =
        writeCobol(
            "prog_dup.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. MULTI-A.
                   PROCEDURE DIVISION.
                       DISPLAY "DUP".
                       STOP RUN.
            """);
    Path dupOut = tempDir.resolve("dup-out");
    CliResult dup = runCli("build", srcA.toString(), srcDup.toString(), "-o", dupOut.toString());
    assertEquals(1, dup.exitCode());
    assertTrue(dup.stderr().contains("duplicate generated Java class"), dup.stderr());
    assertFalse(Files.exists(dupOut), "Must not create outputDir on FQCN collision");

    // Case-only FQCN collisions (PayRoll vs Payroll) must also be rejected atomically.
    Path srcPayRoll =
        writeCobol(
            "pay_roll_camel.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. PAY-ROLL.
                   PROCEDURE DIVISION.
                       DISPLAY "PR1".
                       STOP RUN.
            """);
    Path srcPayroll =
        writeCobol(
            "payroll_flat.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. PAYROLL.
                   PROCEDURE DIVISION.
                       DISPLAY "PR2".
                       STOP RUN.
            """);
    Path caseDupOut = tempDir.resolve("case-dup-out");
    CliResult caseDup =
        runCli("build", srcPayRoll.toString(), srcPayroll.toString(), "-o", caseDupOut.toString());
    assertEquals(1, caseDup.exitCode());
    assertTrue(caseDup.stderr().contains("duplicate generated Java class"), caseDup.stderr());
    assertTrue(caseDup.stderr().contains("'PayRoll'"), caseDup.stderr());
    assertTrue(caseDup.stderr().contains("'Payroll'"), caseDup.stderr());
    assertFalse(Files.exists(caseDupOut), "Must not create outputDir on case-only FQCN collision");
  }

  @Test
  void rejectsInvalidCliArgumentsWithClearErrors() {
    List<String[]> invalidCases =
        List.of(
            new String[] {},
            new String[] {null},
            new String[] {"build", null},
            new String[] {"BUILD", "a.cbl"},
            new String[] {"compile", "a.cbl"},
            new String[] {"build"},
            new String[] {"run"},
            new String[] {"build", "-o", "out"},
            new String[] {"run", "a.cbl", "b.cbl"},
            new String[] {"build", "-o", "d1", "-o", "d2", "a.cbl"},
            new String[] {"build", "a.cbl", "-o"},
            new String[] {"build", "-o"},
            new String[] {"build", "-o", "-o", "a.cbl"},
            new String[] {"build", "-o", "-x", "a.cbl"},
            new String[] {"run", "-o", "out", "a.cbl"},
            new String[] {"run", "a.cbl", "-o", "out"},
            new String[] {"build", "--unknown", "a.cbl"},
            new String[] {"build", "-x", "a.cbl"},
            new String[] {"run", "-x", "a.cbl"},
            new String[] {"build", "--free", "--fixed", "a.cbl"},
            new String[] {"build", "--free", "--free", "a.cbl"},
            new String[] {"run", "--free", "--format", "fixed", "a.cbl"},
            new String[] {"build", "--format", "a.cbl"},
            new String[] {"build", "a.cbl", "--format"},
            new String[] {"run", "--format"},
            new String[] {"build", "--format=", "a.cbl"},
            new String[] {"run", "--format=bogus", "a.cbl"},
            new String[] {"--free", "run", "a.cbl"},
            new String[] {""},
            new String[] {"build", ""},
            new String[] {"build", "-o", "", "a.cbl"},
            new String[] {"run", ""},
            new String[] {"build", "-I"},
            new String[] {"build", "-I", "-o", "a.cbl"},
            new String[] {"build", "--copybook-path"},
            new String[] {"build", "--copybook-path=", "a.cbl"},
            new String[] {"build", "a.cbl", "--", "arg1"},
            new String[] {"classpath", "--", "arg1"},
            new String[] {"classpath", "-I", "copybooks"},
            new String[] {"classpath", "extra"},
            new String[] {"build", "--profile", "", "a.cbl"},
            new String[] {"build", "--profile", "   ", "a.cbl"},
            new String[] {"build", "--profile=   ", "a.cbl"},
            new String[] {"build", "--profile", " qa", "a.cbl"},
            new String[] {"build", "--profile", "qa ", "a.cbl"},
            new String[] {"build", "--profile= qa ", "a.cbl"},
            new String[] {"run", "a.cbl", "-I", "--", "arg1"});

    CliResult nullArgsResult = runCli((String[]) null);
    assertCleanCliError(nullArgsResult, "null args");
    assertTrue(
        nullArgsResult.stderr().contains("Usage:"),
        () -> "Expected usage hint: " + nullArgsResult.stderr());

    for (String[] args : invalidCases) {
      CliResult res = runCli(args);
      assertCleanCliError(res, Arrays.toString(args));
      assertTrue(
          res.stderr().contains("Usage:"), () -> "Expected usage hint in stderr: " + res.stderr());
    }

    // NUL bytes in -o output dir (CliOptions InvalidPathException) and source file (Main
    // InvalidPathException).
    CliResult nulOutDir = runCli("build", "-o", "bad\0dir", "a.cbl");
    assertCleanCliError(nulOutDir, "NUL in -o dir");
    assertTrue(
        nulOutDir.stderr().contains("Usage:"), () -> "Expected usage hint: " + nulOutDir.stderr());
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "-o", "bad\0dir", "a.cbl"}));

    CliResult nulSrcFile = runCli("build", "bad\0file.cbl");
    assertCleanCliError(nulSrcFile, "NUL in source file");
  }

  @Test
  void buildsToNestedOutputDirectoryAndDefaultCwdWithoutPollutingRepo() throws Exception {
    Path src =
        writeCobol(
            "prog.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. CLI-BUILD-OK.
                   PROCEDURE DIVISION.
                       DISPLAY "OK".
                       STOP RUN.
            """);

    Path outAfter = tempDir.resolve("nested/a/b");
    CliResult r1 = runCli("build", src.toString(), "-o", outAfter.toString());
    assertEquals(0, r1.exitCode(), r1.stderr());
    assertEquals("", r1.stdout());
    assertEquals("", r1.stderr());
    Path javaAfter = outAfter.resolve("CliBuildOk.java");
    assertTrue(Files.isRegularFile(javaAfter));
    assertTrue(
        Files.readString(javaAfter, StandardCharsets.UTF_8).contains("public class CliBuildOk"));

    Path outBefore = tempDir.resolve("nested2/c");
    CliResult r2 = runCli("build", "-o", outBefore.toString(), src.toString());
    assertEquals(0, r2.exitCode(), r2.stderr());
    assertEquals("", r2.stdout());
    assertEquals("", r2.stderr());
    assertTrue(Files.isRegularFile(outBefore.resolve("CliBuildOk.java")));

    // Verify default output directory (CWD) using an isolated child JVM working directory.
    Path cwdDir = Files.createTempDirectory(tempDir, "cwd-");
    CliResult cwdRun = spawnMainJvm(cwdDir, null, "build", src.toAbsolutePath().toString());
    assertEquals(0, cwdRun.exitCode(), cwdRun.stderr());
    assertEquals("", cwdRun.stdout());
    assertEquals("", cwdRun.stderr());
    assertTrue(Files.isRegularFile(cwdDir.resolve("CliBuildOk.java")));
    assertFalse(Files.exists(Path.of("CliBuildOk.java")), "Must not pollute repository root");
  }

  @Test
  void runsValidProgramAndLeavesZeroTempDirectoriesBehind() throws Exception {
    Path src =
        writeCobol(
            "run_ok.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. CLI-RUN-OK.
                   PROCEDURE DIVISION.
                       DISPLAY "CLI RUN OK".
                       STOP RUN.
            """);

    CliResult inProcess = runCli("run", src.toString());
    assertEquals(0, inProcess.exitCode(), inProcess.stderr());
    assertEquals("CLI RUN OK\n", inProcess.stdout());
    assertEquals("", inProcess.stderr());

    // Race-free leak check using an isolated java.io.tmpdir in a child JVM.
    Path isolatedTmp = Files.createTempDirectory(tempDir, "isolated-tmp-");
    CliResult childRes = spawnMainJvm(tempDir, isolatedTmp, "run", src.toAbsolutePath().toString());
    assertEquals(0, childRes.exitCode(), childRes.stderr());
    assertEquals("CLI RUN OK\n", childRes.stdout());
    assertEquals("", childRes.stderr());
    List<Path> remaining = listEntries(isolatedTmp);
    assertTrue(remaining.isEmpty(), () -> "Leaked temp files: " + remaining);

    // Leading UTF-8 BOM (0xEF 0xBB 0xBF) must not shift Line 1 cols 1-6, Area A (col 11), or col
    // 72.
    String bomLine1 = "000100    IDENTIFICATION" + " ".repeat(39) + "DIVISION.";
    assertEquals(72, bomLine1.length());
    String bomProgram =
        String.join(
            "\n",
            bomLine1,
            "000200 PROGRAM-ID. BOM-OK.",
            "000300 PROCEDURE DIVISION.",
            "000400     DISPLAY \"BOM-OK\".",
            "000500     STOP RUN.");
    Path bomSrc = tempDir.resolve("bom_ok.cbl");
    byte[] bomPrefix = new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    byte[] bodyBytes = bomProgram.getBytes(StandardCharsets.UTF_8);
    byte[] bomBytes = new byte[bomPrefix.length + bodyBytes.length];
    System.arraycopy(bomPrefix, 0, bomBytes, 0, bomPrefix.length);
    System.arraycopy(bodyBytes, 0, bomBytes, bomPrefix.length, bodyBytes.length);
    Files.write(bomSrc, bomBytes);

    CliResult bomRes = runCli("run", bomSrc.toString());
    assertEquals(0, bomRes.exitCode(), bomRes.stderr());
    assertEquals("BOM-OK\n", bomRes.stdout());
    assertEquals("", bomRes.stderr());
  }

  @Test
  void handlesNonFatalAreaABWarningsInBothBuildAndRun() throws Exception {
    Path warnSrc =
        writeCobol(
            "warn.cbl",
            String.join(
                "\n",
                "       IDENTIFICATION DIVISION.",
                "           PROGRAM-ID. WARN-DEMO.",
                "       PROCEDURE DIVISION.",
                "       DISPLAY \"WARN-OK\".",
                "           STOP RUN."));

    Path outDir = tempDir.resolve("warn-build");
    CliResult buildRes = runCli("build", warnSrc.toString(), "-o", outDir.toString());
    assertEquals(0, buildRes.exitCode(), buildRes.stderr());
    assertEquals("", buildRes.stdout());
    assertTrue(buildRes.stderr().contains(":2:12: warning:"), buildRes.stderr());
    assertTrue(buildRes.stderr().contains(":4:8: warning:"), buildRes.stderr());
    assertTrue(Files.isRegularFile(outDir.resolve("WarnDemo.java")));

    CliResult runRes = runCli("run", warnSrc.toString());
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals("WARN-OK\n", runRes.stdout());
    assertTrue(runRes.stderr().contains(":2:12: warning:"), runRes.stderr());
    assertTrue(runRes.stderr().contains(":4:8: warning:"), runRes.stderr());
  }

  @Test
  void abortsOnFatalErrorsWithoutWritingOrOverwritingJavaOrPrintingStackTraces() throws Exception {
    Path badIndicator = writeCobol("bad_ind.cbl", "000100? BAD INDICATOR\n");
    Path parseErr =
        writeCobol(
            "parse_err.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. ERR-PARSE.
            """);
    Path semErr =
        writeCobol(
            "sem_err.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. ERR-SEM.
                   PROCEDURE DIVISION.
                       DISPLAY WS-MISSING.
                       STOP RUN.
            """);
    Path emptyFile = writeCobol("empty.cbl", "");
    Path commentOnly = writeCobol("comment_only.cbl", "000100* ONLY A COMMENT\n");
    Path missingFile = tempDir.resolve("no-such-file.cbl");
    Path dirAsFile = Files.createDirectory(tempDir.resolve("dir-as-file"));
    Path invalidUtf8 = tempDir.resolve("bad_utf8.cbl");
    Files.write(invalidUtf8, new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0x80});

    // Compile/input errors must never create outputDir or write any .java file.
    Path freshOut = tempDir.resolve("fresh-out");
    for (Path failingInput :
        List.of(
            badIndicator,
            parseErr,
            semErr,
            emptyFile,
            commentOnly,
            missingFile,
            dirAsFile,
            invalidUtf8)) {
      CliResult res = runCli("build", failingInput.toString(), "-o", freshOut.toString());
      assertCleanCliError(res, failingInput.getFileName().toString());
    }
    assertFalse(
        Files.exists(freshOut), "Output directory must not be created when transpilation fails");

    // Pre-existing generated file must NOT be overwritten when a subsequent build fails.
    Path existingOut = Files.createDirectory(tempDir.resolve("existing-out"));
    Path sentinel = existingOut.resolve("ErrSem.java");
    Files.writeString(sentinel, "// DO NOT OVERWRITE", StandardCharsets.UTF_8);
    CliResult semBuildRes = runCli("build", semErr.toString(), "-o", existingOut.toString());
    assertCleanCliError(semBuildRes, "semantic error overwrite guard");
    assertEquals("// DO NOT OVERWRITE", Files.readString(sentinel, StandardCharsets.UTF_8));

    // Valid COBOL with -o pointing to an existing regular file fails cleanly without modifying the
    // file.
    Path validSrc =
        writeCobol(
            "valid_io.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. VALID-IO.
                   PROCEDURE DIVISION.
                       DISPLAY "HI".
                       STOP RUN.
            """);
    Path regularOutFile = tempDir.resolve("regular-file-out");
    Files.writeString(regularOutFile, "KEEP-FILE", StandardCharsets.UTF_8);
    CliResult badOutDir = runCli("build", validSrc.toString(), "-o", regularOutFile.toString());
    assertCleanCliError(badOutDir, "-o regular file");
    assertEquals("KEEP-FILE", Files.readString(regularOutFile, StandardCharsets.UTF_8));

    // Pre-existing directory named ValidIo.java inside outputDir fails cleanly.
    Path collidingOutDir = Files.createDirectory(tempDir.resolve("colliding-out"));
    Files.createDirectory(collidingOutDir.resolve("ValidIo.java"));
    CliResult collidingTarget =
        runCli("build", validSrc.toString(), "-o", collidingOutDir.toString());
    assertCleanCliError(collidingTarget, "output target is directory");

    // `run` on semantic error and missing file fails cleanly and leaks zero temp dirs.
    Path isolatedTmp = Files.createTempDirectory(tempDir, "err-tmp-");
    CliResult runSemErr =
        spawnMainJvm(tempDir, isolatedTmp, "run", semErr.toAbsolutePath().toString());
    assertCleanCliError(runSemErr, "run semantic error");
    CliResult runMissing =
        spawnMainJvm(tempDir, isolatedTmp, "run", missingFile.toAbsolutePath().toString());
    assertCleanCliError(runMissing, "run missing file");
    List<Path> remainingErr = listEntries(isolatedTmp);
    assertTrue(remainingErr.isEmpty(), () -> "Leaked temp files: " + remainingErr);

    // `run` with a non-existent java.io.tmpdir fails cleanly (covers Main.executeRun IOException
    // catch).
    // Spawned in a child JVM because JDK TempFileHelper caches java.io.tmpdir at class load time.
    Path missingTmp = tempDir.resolve("nonexistent-tmpdir-parent");
    CliResult badTmpRun =
        spawnMainJvm(tempDir, missingTmp, "run", validSrc.toAbsolutePath().toString());
    assertTrue(badTmpRun.exitCode() != 0, "Expected non-zero exit for nonexistent java.io.tmpdir");
    assertEquals("", badTmpRun.stdout());
    assertTrue(badTmpRun.stderr().contains("error: failed to run program:"), badTmpRun.stderr());
    assertFalse(badTmpRun.stderr().contains("\tat "), badTmpRun.stderr());
    assertFalse(badTmpRun.stderr().contains("Exception"), badTmpRun.stderr());
  }

  @Test
  void propagatesRuntimeFailureAndCleansUpTempDirOnRun() throws Exception {
    Path divZero =
        writeCobol(
            "div_zero.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. DIV-ZERO-RUN.
                   DATA DIVISION.
                   WORKING-STORAGE SECTION.
                   01  WS-A PIC 9(4) VALUE 10.
                   01  WS-Z PIC 9(4) VALUE 0.
                   PROCEDURE DIVISION.
                       DIVIDE WS-Z INTO WS-A.
                       STOP RUN.
            """);

    CliResult inProcess = runCli("run", divZero.toString());
    assertTrue(inProcess.exitCode() != 0);
    assertEquals("", inProcess.stdout());
    assertTrue(inProcess.stderr().contains("ArithmeticException"), inProcess.stderr());

    Path isolatedTmp = Files.createTempDirectory(tempDir, "crash-tmp-");
    CliResult childRes =
        spawnMainJvm(tempDir, isolatedTmp, "run", divZero.toAbsolutePath().toString());
    assertTrue(childRes.exitCode() != 0);
    assertEquals("", childRes.stdout());
    assertTrue(childRes.stderr().contains("ArithmeticException"), childRes.stderr());
    List<Path> remainingCrash = listEntries(isolatedTmp);
    assertTrue(remainingCrash.isEmpty(), () -> "Leaked temp files after crash: " + remainingCrash);

    // Main.execute(args, System.out, System.err) must honor redirected System.out / System.setErr.
    Path okRedirectSrc =
        writeCobol(
            "redirect_ok.cbl",
            """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. REDIRECT-OK.
                   PROCEDURE DIVISION.
                       DISPLAY "REDIRECT-OK".
                       STOP RUN.
            """);
    Path warnDivZero =
        writeCobol(
            "warn_div_zero.cbl",
            String.join(
                "\n",
                "       IDENTIFICATION DIVISION.",
                "       PROGRAM-ID. WARN-DIV-ZERO.",
                "       DATA DIVISION.",
                "       WORKING-STORAGE SECTION.",
                "       01  WS-A PIC 9(4) VALUE 10.",
                "       01  WS-Z PIC 9(4) VALUE 0.",
                "       PROCEDURE DIVISION.",
                "       DIVIDE WS-Z INTO WS-A.",
                "           STOP RUN."));

    PrintStream origOut = System.out;
    PrintStream origErr = System.err;
    try {
      ByteArrayOutputStream capOut = new ByteArrayOutputStream();
      System.setOut(new PrintStream(capOut, true, StandardCharsets.UTF_8));
      int okCode =
          Main.execute(new String[] {"run", okRedirectSrc.toString()}, System.out, System.err);
      assertEquals(0, okCode);
      assertEquals("REDIRECT-OK\n", capOut.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));

      System.setOut(origOut);
      ByteArrayOutputStream capErr = new ByteArrayOutputStream();
      System.setErr(new PrintStream(capErr, true, StandardCharsets.UTF_8));
      int crashCode =
          Main.execute(new String[] {"run", warnDivZero.toString()}, System.out, System.err);
      assertTrue(crashCode != 0);
      String capturedErr = capErr.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
      assertTrue(
          capturedErr.contains(":8:8: warning:"), () -> "Missing COBOL warning: " + capturedErr);
      assertTrue(
          capturedErr.contains("ArithmeticException"),
          () -> "Missing child stderr: " + capturedErr);
    } finally {
      System.setOut(origOut);
      System.setErr(origErr);
    }
  }

  @Test
  void preparesEmbeddedConfigWithCwdRebasingAndPackagesDefaultProfile() throws Exception {
    assertNull(Main.prepareEmbeddedConfig(null, null, tempDir));

    Path projDir = Files.createDirectory(tempDir.resolve("proj"));
    Path cfgDir = Files.createDirectory(projDir.resolve("config"));
    Path subCfgPath = cfgDir.resolve("cblang.toml");
    String subToml =
        """
        [project]
        entrypoint = "src/job.cbl"

        [compiler]
        format = "free"

        [runtime.files]
        INFILE = "data/base.txt"
        SHARED = "../shared/common.txt"
        ABS = "/abs/file.txt"
        DDREF = "//DD:INFILE"
        DDLOW = "dd:outfile"
        URIREF = "file:///tmp/example.txt"

        [profile.qa.runtime.files]
        infile = "data/qa.txt"

        [profile.prod.runtime.files]
        INFILE = "data/prod.txt"
        """;
    Files.writeString(subCfgPath, subToml, StandardCharsets.UTF_8);
    CblangConfig unmerged = CblangConfig.load(subCfgPath);

    byte[] rebasedBytes = Main.prepareEmbeddedConfig(subCfgPath, unmerged, projDir);
    assertNotNull(rebasedBytes);
    String rebasedText = new String(rebasedBytes, StandardCharsets.UTF_8);
    String normProj = projDir.toAbsolutePath().normalize().toString();
    assertFalse(rebasedText.contains(normProj), () -> "Leaked build CWD:\n" + rebasedText);
    assertFalse(
        rebasedText.contains(normProj.replace('\\', '/')),
        () -> "Leaked normalized build CWD:\n" + rebasedText);

    CblangConfig parsed = CblangConfig.parse(rebasedText);
    assertEquals("config/src/job.cbl", parsed.project().entrypoint());
    assertEquals("config/data/base.txt", parsed.runtime().files().get("INFILE"));
    assertEquals("shared/common.txt", parsed.runtime().files().get("SHARED"));
    assertEquals("/abs/file.txt", parsed.runtime().files().get("ABS"));
    assertEquals("//DD:INFILE", parsed.runtime().files().get("DDREF"));
    assertEquals("dd:outfile", parsed.runtime().files().get("DDLOW"));
    assertEquals("file:///tmp/example.txt", parsed.runtime().files().get("URIREF"));
    assertEquals("config/data/qa.txt", parsed.withProfile("qa").runtime().files().get("infile"));
    assertEquals(
        "config/data/prod.txt", parsed.withProfile("prod").runtime().files().get("INFILE"));

    // CWD-root config returns raw bytes verbatim.
    Path rootCfgPath = projDir.resolve("cblang.toml");
    String rawRoot = "# verbatim comment\n[runtime.files]\nINFILE = \"data/root.txt\"\n";
    Files.writeString(rootCfgPath, rawRoot, StandardCharsets.UTF_8);
    assertEquals(
        rawRoot,
        new String(
            Main.prepareEmbeddedConfig(rootCfgPath, CblangConfig.load(rootCfgPath), projDir),
            StandardCharsets.UTF_8));

    // Outside-CWD config returns raw bytes verbatim without rebasing.
    Path extDir = Files.createDirectory(tempDir.resolve("outside"));
    Path extCfgPath = extDir.resolve("cblang.toml");
    String rawExt = "# outside\n[runtime.files]\nINFILE = \"data/ext.txt\"\n";
    Files.writeString(extCfgPath, rawExt, StandardCharsets.UTF_8);
    assertEquals(
        rawExt,
        new String(
            Main.prepareEmbeddedConfig(extCfgPath, CblangConfig.load(extCfgPath), projDir),
            StandardCharsets.UTF_8));

    // End-to-end CLI build with --config config/cblang.toml --profile qa --jar dist/app.jar.
    Path srcDir = Files.createDirectories(cfgDir.resolve("src"));
    Files.writeString(
        srcDir.resolve("job.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-CFG-JOB.
        PROCEDURE DIVISION.
            DISPLAY "OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    CliResult buildRes =
        spawnMainJvm(
            projDir,
            null,
            "build",
            "--config",
            "config/cblang.toml",
            "--profile",
            "qa",
            "--jar",
            "dist/app.jar",
            "--copy-runtime");
    assertEquals(0, buildRes.exitCode(), () -> "stderr:\n" + buildRes.stderr());
    Path jarPath = projDir.resolve("dist/app.jar");
    try (JarFile jf = new JarFile(jarPath.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertEquals("SubCfgJob", attrs.getValue(Attributes.Name.MAIN_CLASS));
      assertEquals("qa", attrs.getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertEquals("qa", readJarEntry(jf, JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY).trim());
      String embeddedToml = readJarEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY);
      assertTrue(embeddedToml.contains("config/data/qa.txt"), embeddedToml);
      assertTrue(embeddedToml.contains("config/data/prod.txt"), embeddedToml);
      assertFalse(embeddedToml.contains(normProj), embeddedToml);
    }
  }

  @Test
  void deduplicatesProjectSourcesWithoutEntrypointAndFormatsMultiFileJarWarnings()
      throws Exception {
    Path projDir = Files.createDirectory(tempDir.resolve("dedup-proj"));
    Path srcDir = Files.createDirectory(projDir.resolve("src"));
    Files.writeString(
        srcDir.resolve("a.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEDUP-A.
        PROCEDURE DIVISION.
            DISPLAY "A".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        srcDir.resolve("b.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEDUP-B.
        PROCEDURE DIVISION.
            DISPLAY "B".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        projDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["src/a.cbl", "./src/a.cbl", "src/b.cbl"]

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);

    // 1. project.sources deduplicates even when project.entrypoint is unset.
    CliResult javaBuild = spawnMainJvm(projDir, null, "build", "-o", "out");
    assertEquals(0, javaBuild.exitCode(), () -> "stderr:\n" + javaBuild.stderr());
    assertEquals("", javaBuild.stderr());
    assertTrue(Files.isRegularFile(projDir.resolve("out/DedupA.java")));
    assertTrue(Files.isRegularFile(projDir.resolve("out/DedupB.java")));

    // 2. Zero-arg multi-file JAR warns with "project.entrypoint" and omits Main-Class.
    CliResult tomlJar = spawnMainJvm(projDir, null, "build", "--jar", "dist/toml.jar");
    assertEquals(0, tomlJar.exitCode(), () -> "stderr:\n" + tomlJar.stderr());
    assertTrue(tomlJar.stderr().contains("without project.entrypoint"), tomlJar.stderr());
    assertTrue(tomlJar.stderr().contains("Main-Class"), tomlJar.stderr());
    try (JarFile jf = new JarFile(projDir.resolve("dist/toml.jar").toFile())) {
      assertNull(jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }

    // 3. Explicit CLI multi-file JAR deduplicates args, ignores CWD project.entrypoint, and omits
    //    "project.entrypoint" from the warning.
    Files.writeString(
        projDir.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "src/a.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    CliResult cliJar =
        spawnMainJvm(
            projDir,
            null,
            "build",
            "src/a.cbl",
            "./src/a.cbl",
            "src/b.cbl",
            "--free",
            "--jar",
            "dist/cli.jar");
    assertEquals(0, cliJar.exitCode(), () -> "stderr:\n" + cliJar.stderr());
    assertTrue(cliJar.stderr().contains("warning:"), cliJar.stderr());
    assertTrue(cliJar.stderr().contains("Main-Class"), cliJar.stderr());
    assertFalse(cliJar.stderr().contains("project.entrypoint"), cliJar.stderr());
    try (JarFile jf = new JarFile(projDir.resolve("dist/cli.jar").toFile())) {
      assertNull(jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }

    // 4. Distinct files producing the same FQCN are still rejected.
    Files.copy(srcDir.resolve("a.cbl"), srcDir.resolve("a_dup.cbl"));
    CliResult dupFqcn =
        spawnMainJvm(
            projDir, null, "build", "src/a.cbl", "src/a_dup.cbl", "--free", "-o", "out-dup");
    assertTrue(dupFqcn.exitCode() != 0);
    assertTrue(dupFqcn.stderr().contains("duplicate generated Java class"), dupFqcn.stderr());
  }

  @Test
  void computesRuntimeClassPathWithRelativeEncodingAndCrossRootUriFallback() throws Exception {
    assertEquals(
        JarPackager.DEFAULT_RUNTIME_CLASS_PATH, Main.computeRuntimeClassPath(tempDir, null));

    Path jarDir = tempDir.resolve("dist");
    Path sameDirTarget = jarDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    assertEquals("cblang-runtime.jar", Main.computeRuntimeClassPath(jarDir, sameDirTarget));

    Path spacedTarget =
        tempDir.resolve("spaced libs").resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    assertEquals(
        "../spaced%20libs/cblang-runtime.jar", Main.computeRuntimeClassPath(jarDir, spacedTarget));

    assertEquals(
        sameDirTarget.toUri().toASCIIString(), Main.computeRuntimeClassPath(null, sameDirTarget));

    // Cross-filesystem relativize triggers real ProviderMismatchException
    // (IllegalArgumentException).
    Path zipPath = tempDir.resolve("other-root.zip");
    URI zipUri = URI.create("jar:" + zipPath.toUri());
    try (FileSystem zipFs = FileSystems.newFileSystem(zipUri, Map.of("create", "true"))) {
      Path foreignJarParent = zipFs.getPath("/dist");
      assertEquals(
          sameDirTarget.toUri().toASCIIString(),
          Main.computeRuntimeClassPath(foreignJarParent, sameDirTarget));
    }
  }

  @Test
  void validatesProfileWhitespaceAndClasspathHelp() throws Exception {
    CliOptions validProfile =
        CliOptions.parse(new String[] {"build", "--profile", "qa", "hello.cbl"});
    assertEquals("qa", validProfile.profile());

    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--profile", "   ", "hello.cbl"}));
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--profile= qa ", "hello.cbl"}));
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--profile", "qa\0bad", "hello.cbl"}));
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--profile", "qa\u0007bad", "hello.cbl"}));
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--profile=qa\u001Fbad", "hello.cbl"}));
    CliResult ctrlProfileRes = runCli("build", "--profile", "qa\0bad", "hello.cbl");
    for (String name : List.of("qa\u007Fbad", "qa\u0085bad")) {
      assertThrows(
          CliOptions.ParseException.class,
          () -> CliOptions.parse(new String[] {"build", "--profile", name, "hello.cbl"}));
    }
    assertCleanCliError(ctrlProfileRes, "NUL in --profile");
    assertTrue(ctrlProfileRes.stderr().contains("Usage:"), ctrlProfileRes.stderr());

    assertEquals(
        CliOptions.Command.HELP, CliOptions.parse(new String[] {"classpath", "--help"}).command());
    assertEquals(
        CliOptions.Command.HELP,
        CliOptions.parse(new String[] {"classpath", "--help", "extra"}).command());
    assertEquals(
        CliOptions.Command.HELP,
        CliOptions.parse(new String[] {"classpath", "-h", "extra"}).command());

    CliResult helpExtra = runCli("classpath", "--help", "extra");
    assertEquals(0, helpExtra.exitCode(), helpExtra.stderr());
    assertTrue(helpExtra.stdout().contains("Usage:"), helpExtra.stdout());
    assertEquals("", helpExtra.stderr());

    CliResult shortHelpExtra = runCli("classpath", "-h", "extra");
    assertEquals(0, shortHelpExtra.exitCode(), shortHelpExtra.stderr());
    assertTrue(shortHelpExtra.stdout().contains("Usage:"), shortHelpExtra.stdout());
    assertEquals("", shortHelpExtra.stderr());
  }

  @Test
  void rejectsCrossFileProgramIdShadowingOfRepositoryClass() throws Exception {
    Path progA =
        writeCobol(
            "ProgA.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. HOLDER-PROG.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS LIST-CLS IS "java.util.ArrayList".
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path progB =
        writeCobol(
            "ProgB.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. ARRAY-LIST.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path outDir = Files.createDirectory(tempDir.resolve("cross-shadow-out"));
    CliResult res =
        runCli(
            "build",
            "--free",
            "--compile",
            "--package",
            "java.util",
            "-o",
            outDir.toString(),
            progA.toString(),
            progB.toString());
    assertTrue(res.exitCode() != 0, () -> "Expected error, stdout=" + res.stdout());
    assertTrue(
        res.stderr().contains("collides with generated program class"),
        () -> "Unexpected stderr: " + res.stderr());
  }

  private static String readJarEntry(JarFile jf, String name) throws IOException {
    JarEntry entry = jf.getJarEntry(name);
    assertNotNull(entry, () -> "Missing JAR entry: " + name);
    try (InputStream in = jf.getInputStream(entry)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private Path writeCobol(String filename, String content) throws IOException {
    Path file = tempDir.resolve(filename);
    Files.writeString(file, content, StandardCharsets.UTF_8);
    return file;
  }

  private static CliResult runCli(String... args) {
    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
    int code = Main.execute(args, out, err);
    return new CliResult(
        code,
        outBytes.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
        errBytes.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  private static void assertCleanCliError(CliResult res, String label) {
    assertTrue(res.exitCode() != 0, () -> label + ": expected non-zero exit code");
    assertEquals("", res.stdout(), () -> label + ": stdout should be empty");
    assertFalse(res.stderr().isBlank(), () -> label + ": stderr should explain error");
    assertFalse(
        res.stderr().contains("\tat "), () -> label + ": leaked stack trace:\n" + res.stderr());
    assertFalse(
        res.stderr().contains("java.nio."),
        () -> label + ": leaked java.nio exception:\n" + res.stderr());
    assertFalse(
        res.stderr().contains("java.io."),
        () -> label + ": leaked java.io exception:\n" + res.stderr());
    assertFalse(
        res.stderr().contains("Exception"),
        () -> label + ": leaked raw Exception:\n" + res.stderr());
  }

  private static CliResult spawnMainJvm(Path workingDir, Path customTmpDir, String... cliArgs)
      throws IOException, InterruptedException {
    return spawnMainJvmWithClasspath(
        workingDir, customTmpDir, System.getProperty("java.class.path"), cliArgs);
  }

  private static CliResult spawnMainJvmWithClasspath(
      Path workingDir, Path customTmpDir, String classpath, String... cliArgs)
      throws IOException, InterruptedException {
    boolean isWindows =
        System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");
    Path javaBin = Path.of(System.getProperty("java.home"), "bin", isWindows ? "java.exe" : "java");
    List<String> cmd = new ArrayList<>();
    cmd.add(javaBin.toString());
    cmd.add("-Dstdout.encoding=UTF-8");
    cmd.add("-Dstderr.encoding=UTF-8");
    if (customTmpDir != null) {
      cmd.add("-Djava.io.tmpdir=" + customTmpDir.toAbsolutePath());
    }
    cmd.add("-cp");
    cmd.add(classpath);
    cmd.add(Main.class.getName());
    cmd.addAll(List.of(cliArgs));

    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.directory(workingDir.toFile());
    Process process = pb.start();
    process.getOutputStream().close();

    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    Thread tOut = drainAsync(process.getInputStream(), outBuf);
    Thread tErr = drainAsync(process.getErrorStream(), errBuf);

    assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Child CLI JVM timed out");
    tOut.join(5_000L);
    tErr.join(5_000L);
    return new CliResult(
        process.exitValue(),
        outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
        errBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  private static Thread drainAsync(InputStream in, ByteArrayOutputStream out) {
    return Thread.ofPlatform()
        .daemon(true)
        .start(() -> {
          try (InputStream src = in) {
            src.transferTo(out);
          } catch (IOException ignored) {
            // Handled by test assertions on output/exit code.
          }
        });
  }

  private static List<Path> listEntries(Path dir) throws IOException {
    try (Stream<Path> entries = Files.list(dir)) {
      return entries.toList();
    }
  }

  @Test
  void rejectsRuntimeCopyToJarOutputBeforeCreatingDirectoryOrReplacingFile() throws Exception {
    Path source = writeJarBuildSource();
    Path outputDir = tempDir.resolve("dist");
    Path outputJar = outputDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    String[] args = {
      "build",
      "--no-config",
      "--free",
      source.toString(),
      "--jar",
      outputDir.resolve("unused/..").resolve(outputJar.getFileName()).toString(),
      "--copy-runtime"
    };

    assertRuntimeCopyCollision(runCli(args));
    assertFalse(Files.exists(outputDir));

    Files.createDirectory(outputDir);
    Files.writeString(outputJar, "keep original");
    assertRuntimeCopyCollision(runCli(args));
    assertEquals("keep original", Files.readString(outputJar));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rejectsRuntimeCopyAliasesWithExplicitOutputDirectory() throws Exception {
    Path source = writeJarBuildSource();
    Path runtimeDir = Files.createDirectory(tempDir.resolve("runtime"));
    Path runtimeTarget = runtimeDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    Path outputLink = Files.createSymbolicLink(tempDir.resolve("app.jar"), runtimeTarget);
    Path dirAlias = Files.createSymbolicLink(tempDir.resolve("dist"), runtimeDir);

    for (Path alias : List.of(outputLink, dirAlias.resolve(runtimeTarget.getFileName()))) {
      assertRuntimeCopyCollision(
          runCli(
              "build",
              "--no-config",
              "--free",
              source.toString(),
              "--jar",
              alias.toString(),
              "--copy-runtime",
              "-o",
              runtimeDir.toString()));
      assertFalse(Files.exists(runtimeTarget));
      assertTrue(Files.isSymbolicLink(outputLink));
    }

    Files.writeString(runtimeTarget, "keep original");
    Path hardLink = Files.createLink(tempDir.resolve("hardlink.jar"), runtimeTarget);
    assertRuntimeCopyCollision(
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            hardLink.toString(),
            "--copy-runtime",
            "-o",
            runtimeDir.toString()));
    assertEquals("keep original", Files.readString(runtimeTarget));
    assertTrue(Files.isSameFile(hardLink, runtimeTarget));
  }

  @Test
  void rejectsJarOutputOverBundledRuntimeEvenWithoutCopyFlag() throws Exception {
    Path source = writeJarBuildSource();
    Path isolatedRuntime =
        Files.copy(RuntimeClasspath.runtimeJar(), tempDir.resolve("isolated-runtime.jar"));
    byte[] originalBytes = Files.readAllBytes(isolatedRuntime);
    String classpath = isolatedRuntime + File.pathSeparator + System.getProperty("java.class.path");

    CliResult res =
        spawnMainJvmWithClasspath(
            tempDir,
            null,
            classpath,
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            isolatedRuntime.toString());

    assertCleanCliError(res, "bundled runtime JAR");
    assertTrue(res.stderr().contains("refers to the bundled runtime JAR"), res.stderr());
    assertArrayEquals(originalBytes, Files.readAllBytes(isolatedRuntime));
  }

  @Test
  void rejectsRuntimeCopyOverCliClasspathDependencyBeforeCreatingJar() throws Exception {
    Path source =
        writeCobol(
            "app.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. APP.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS API IS "q.Api".
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 RESULT-NUMBER PIC 9.
            PROCEDURE DIVISION.
                INVOKE API "plain" RETURNING RESULT-NUMBER.
                STOP RUN.
            """);
    Path dist = tempDir.resolve("dist");
    Path dependency = writeJarDependency(dist);
    byte[] originalBytes = Files.readAllBytes(dependency);

    CliResult res =
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            dist.resolve("app.jar").toString(),
            "--copy-runtime",
            "-cp",
            dist.resolve("unused/..").resolve(dependency.getFileName()).toString());

    assertRuntimeClasspathCollision(res, "-cp/--classpath");
    assertEquals(List.of(dependency), listEntries(dist));
    assertArrayEquals(originalBytes, Files.readAllBytes(dependency));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rejectsRuntimeCopyOverConfigClasspathAliasesWithoutReplacingExistingJar() throws Exception {
    Path source = writeJarBuildSource();
    Path runtimeDir = tempDir.resolve("runtime");
    Path dependency = writeJarDependency(runtimeDir);
    byte[] originalBytes = Files.readAllBytes(dependency);
    Path dirAlias = Files.createSymbolicLink(tempDir.resolve("runtime-alias"), runtimeDir);
    Path symlink = Files.createSymbolicLink(tempDir.resolve("symlink.jar"), dependency);
    Path hardlink = Files.createLink(tempDir.resolve("hardlink.jar"), dependency);
    Path outJar = Files.writeString(tempDir.resolve("app.jar"), "keep original");
    Path config = tempDir.resolve("cblang.toml");

    for (Path alias : List.of(symlink, hardlink)) {
      Files.writeString(
          config,
          """
          [libraries]
          classpath = ["%s"]
          """
              .formatted(alias.getFileName()));
      CliResult res =
          runCli(
              "build",
              "--config",
              config.toString(),
              "--free",
              source.toString(),
              "--jar",
              outJar.toString(),
              "--copy-runtime",
              "-o",
              dirAlias.toString());

      assertRuntimeClasspathCollision(res, "libraries.classpath");
      assertTrue(res.stderr().contains(alias.toString()), res.stderr());
      assertEquals("keep original", Files.readString(outJar));
      assertArrayEquals(originalBytes, Files.readAllBytes(dependency));
      assertTrue(Files.isSameFile(alias, dependency));
    }
  }

  @Test
  void rejectsRuntimeCopyOverLibDirDependencyBeforeWritingSourceOrClasses() throws Exception {
    Path source = writeJarBuildSource();
    Path libs = tempDir.resolve("libs");
    Path dependency = writeJarDependency(libs);
    byte[] originalBytes = Files.readAllBytes(dependency);
    Path config =
        Files.writeString(
            tempDir.resolve("cblang.toml"),
            """
            [compiler]
            output-dir = "libs"

            [libraries]
            lib-dirs = ["libs"]
            """);

    for (boolean compile : List.of(false, true)) {
      List<String> args =
          new ArrayList<>(
              List.of(
                  "build",
                  "--config",
                  config.toString(),
                  "--free",
                  source.toString(),
                  "--copy-runtime"));
      if (compile) {
        args.add("--compile");
      }
      assertRuntimeClasspathCollision(runCli(args.toArray(String[]::new)), "libraries.lib-dirs");
      assertEquals(List.of(dependency), listEntries(libs));
      assertArrayEquals(originalBytes, Files.readAllBytes(dependency));
    }
  }

  private Path writeJarDependency(Path dir) throws IOException {
    Path classes = tempDir.resolve("api-classes");
    CompileResult compile =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "q",
                "Api",
                "package q; public class Api { public static int plain() { return 7; } }"),
            classes);
    assertTrue(compile.success(), () -> "Helper compile failed: " + compile.diagnostics());
    Path dependency = dir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    JarPackager.packageJar(classes, dependency, null, (String) null);
    return dependency;
  }

  private static void assertRuntimeClasspathCollision(CliResult res, String source) {
    assertCleanCliError(res, "runtime classpath collision");
    assertTrue(res.stderr().contains("--copy-runtime destination"), res.stderr());
    assertTrue(res.stderr().contains(source), res.stderr());
  }

  private Path writeJarBuildSource() throws IOException {
    return writeCobol(
        "app.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. APP.
        PROCEDURE DIVISION.
            STOP RUN.
        """);
  }

  private static void assertRuntimeCopyCollision(CliResult res) {
    assertCleanCliError(res, "runtime copy collision");
    assertTrue(res.stderr().contains("--copy-runtime destination"), res.stderr());
    assertTrue(res.stderr().contains("refers to the --jar output"), res.stderr());
  }

  @Test
  void rejectsNormalizedJarOutputFromCliClasspathBeforeCreatingOutputDirectory() {
    Path outputDir = tempDir.resolve("dist");
    CliResult res =
        runCli(
            "build",
            "--no-config",
            tempDir.resolve("missing.cbl").toString(),
            "-cp",
            outputDir.resolve("unused/../app.jar").toString(),
            "--jar",
            outputDir.resolve("app.jar").toString(),
            "--copy-runtime");

    assertJarClasspathCollision(res, "-cp/--classpath");
    assertFalse(Files.exists(outputDir));
  }

  @Test
  void rejectsJarOutputFromConfigClasspathWithoutReplacingExistingJar() throws Exception {
    Path src =
        writeCobol(
            "app.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. APP.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path outJar = tempDir.resolve("app.jar");
    CliResult original =
        runCli("build", "--no-config", "--free", src.toString(), "--jar", outJar.toString());
    assertEquals(0, original.exitCode(), original.stderr());
    byte[] originalBytes = Files.readAllBytes(outJar);

    Path config = Files.createDirectory(tempDir.resolve("config")).resolve("cblang.toml");
    Files.writeString(
        config,
        """
        [libraries]
        classpath = ["../app.jar"]
        """,
        StandardCharsets.UTF_8);
    CliResult res =
        runCli(
            "build",
            "--config",
            config.toString(),
            "--free",
            src.toString(),
            "--jar",
            outJar.toString(),
            "--copy-runtime");

    assertJarClasspathCollision(res, "libraries.classpath");
    assertArrayEquals(originalBytes, Files.readAllBytes(outJar));
    assertFalse(Files.exists(tempDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH)));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rejectsExistingSymlinkAndHardlinkClasspathAliases() throws Exception {
    Path outJar = Files.writeString(tempDir.resolve("app.jar"), "keep original");
    Path symLink = Files.createSymbolicLink(tempDir.resolve("symlink.jar"), outJar.getFileName());
    Path hardLink = Files.createLink(tempDir.resolve("hardlink.jar"), outJar);

    for (Path alias : List.of(symLink, hardLink)) {
      CliResult res =
          runCli(
              "build",
              "--no-config",
              tempDir.resolve("missing.cbl").toString(),
              "--classpath",
              alias.toString(),
              "--jar",
              outJar.toString());
      assertJarClasspathCollision(res, "-cp/--classpath");
      assertTrue(res.stderr().contains(alias.toString()), res.stderr());
    }
    assertEquals("keep original", Files.readString(outJar));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rejectsJarOutputAliasesOfScannedDependenciesWithoutWritingOutput() throws Exception {
    Path source = writeJarBuildSource();
    Path libs = tempDir.resolve("libs");
    Path dependency = Files.move(writeJarDependency(libs), libs.resolve("api.jar"));
    byte[] originalBytes = Files.readAllBytes(dependency);
    Path symLink = Files.createSymbolicLink(tempDir.resolve("app.jar"), dependency);
    Path hardLink = Files.createLink(libs.resolve("app.jar"), dependency);
    Path runtimeDir = tempDir.resolve("runtime");
    Path config =
        Files.writeString(
            tempDir.resolve("cblang.toml"),
            """
            [libraries]
            lib-dirs = ["libs"]
            """);

    for (Path alias : List.of(symLink, hardLink)) {
      CliResult res =
          runCli(
              "build",
              "--config",
              config.toString(),
              "--free",
              source.toString(),
              "--jar",
              alias.toString(),
              "--copy-runtime",
              "-o",
              runtimeDir.toString());

      assertJarClasspathCollision(res, "libraries.lib-dirs");
      assertTrue(res.stderr().contains(dependency.toString()), res.stderr());
      assertTrue(res.stderr().contains(alias.toString()), res.stderr());
      assertArrayEquals(originalBytes, Files.readAllBytes(dependency));
      assertTrue(Files.isSameFile(alias, dependency));
      assertFalse(Files.exists(runtimeDir));
    }
  }

  private static void assertJarClasspathCollision(CliResult res, String source) {
    assertCleanCliError(res, source);
    assertTrue(res.stderr().contains(source), res.stderr());
    assertTrue(res.stderr().contains("refers to the --jar output"), res.stderr());
  }

  private record InputGuardProject(
      Path source, Path outerCopy, Path innerCopy, Path config, Map<Path, byte[]> originals) {
    void assertBytesIntact() throws IOException {
      for (Map.Entry<Path, byte[]> orig : originals.entrySet()) {
        assertArrayEquals(orig.getValue(), Files.readAllBytes(orig.getKey()));
      }
    }
  }

  private static InputGuardProject createInputGuardProject(Path root) throws IOException {
    Path incDir = Files.createDirectories(root.resolve("inc"));
    Path innerCopy =
        Files.writeString(
            incDir.resolve("inner.cpy"), "01 MSG PIC X(2) VALUE \"OK\".\n", StandardCharsets.UTF_8);
    Path outerCopy =
        Files.writeString(incDir.resolve("outer.cpy"), "COPY inner.\n", StandardCharsets.UTF_8);
    Path source =
        Files.writeString(
            root.resolve("app.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. INPUT-GUARD.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            COPY outer.
            PROCEDURE DIVISION.
                DISPLAY MSG.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    Path config =
        Files.writeString(
            root.resolve("cblang.toml"),
            """
            [compiler]
            format = "free"

            [copybooks]
            paths = ["inc"]
            """,
            StandardCharsets.UTF_8);
    Map<Path, byte[]> originals = new LinkedHashMap<>();
    originals.put(source, Files.readAllBytes(source));
    originals.put(outerCopy, Files.readAllBytes(outerCopy));
    originals.put(innerCopy, Files.readAllBytes(innerCopy));
    originals.put(config, Files.readAllBytes(config));
    return new InputGuardProject(source, outerCopy, innerCopy, config, originals);
  }

  @Test
  void rejectsJarOutputOverwritingActiveBuildInputsWithoutMutatingBytes() throws Exception {
    InputGuardProject proj = createInputGuardProject(tempDir);
    Path runtimeDir = tempDir.resolve("runtime-unused");
    for (Map.Entry<Path, String> target :
        List.of(
            Map.entry(proj.source(), "source file"),
            Map.entry(proj.outerCopy(), "copybook"),
            Map.entry(proj.innerCopy(), "copybook"),
            Map.entry(proj.config(), "config file"))) {
      CliResult res =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              proj.source().toString(),
              "--jar",
              target.getKey().toString(),
              "--copy-runtime",
              "-o",
              runtimeDir.toString());
      assertCleanCliError(res, target.getValue());
      assertTrue(res.stderr().contains("--jar output"), res.stderr());
      assertTrue(res.stderr().contains(target.getValue()), res.stderr());
      assertFalse(Files.exists(runtimeDir));
      proj.assertBytesIntact();
    }

    Path outJar = tempDir.resolve("dist").resolve("app.jar");
    for (int build = 1; build <= 2; build++) {
      CliResult ok =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              proj.source().toString(),
              "--jar",
              outJar.toString(),
              "--copy-runtime");
      final int buildNum = build;
      assertEquals(0, ok.exitCode(), () -> "Build " + buildNum + " failed: " + ok.stderr());
      try (JarFile jf = new JarFile(outJar.toFile())) {
        assertNotNull(jf.getJarEntry("InputGuard.class"));
      }
    }
    proj.assertBytesIntact();
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rejectsJarAndRuntimeCopyAliasesOfActiveBuildInputs(@TempDir Path workDir) throws Exception {
    Path projectDir = Files.createDirectory(workDir.resolve("project"));
    InputGuardProject proj = createInputGuardProject(projectDir);
    Path aliases = Files.createDirectory(workDir.resolve("aliases"));
    Path unusedRuntimeDir = workDir.resolve("runtime-unused");

    // Symlink to source and hard link to nested copybook.
    for (Map.Entry<Path, String> alias :
        List.of(
            Map.entry(
                Files.createSymbolicLink(aliases.resolve("src.jar"), proj.source()), "source file"),
            Map.entry(
                Files.createLink(aliases.resolve("inner.jar"), proj.innerCopy()), "copybook"))) {
      CliResult res =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              proj.source().toString(),
              "--jar",
              alias.getKey().toString(),
              "--copy-runtime",
              "-o",
              unusedRuntimeDir.toString());
      assertCleanCliError(res, alias.getValue());
      assertTrue(res.stderr().contains("--jar output"), res.stderr());
      assertTrue(res.stderr().contains(alias.getValue()), res.stderr());
      assertFalse(Files.exists(unusedRuntimeDir));
      proj.assertBytesIntact();
    }

    // Hard link to CWD-discovered cblang.toml.
    Path cfgHardLink = Files.createLink(aliases.resolve("cfg.jar"), proj.config());
    CliResult cwdCfgRes =
        spawnMainJvm(projectDir, null, "build", "app.cbl", "--jar", cfgHardLink.toString());
    assertCleanCliError(cwdCfgRes, "config file");
    assertTrue(cwdCfgRes.stderr().contains("--jar output"), cwdCfgRes.stderr());
    assertTrue(cwdCfgRes.stderr().contains("config file"), cwdCfgRes.stderr());
    proj.assertBytesIntact();

    // --copy-runtime destination aliasing active build inputs (hard link & symlink).
    Path rtHardDir = Files.createDirectory(workDir.resolve("rt-hard"));
    Files.createLink(rtHardDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), proj.source());
    Path rtSymDir = Files.createDirectory(workDir.resolve("rt-sym"));
    Files.createSymbolicLink(
        rtSymDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), proj.config());
    Path uncreatedJar = workDir.resolve("never.jar");
    for (Map.Entry<Path, String> rtCase :
        List.of(Map.entry(rtHardDir, "source file"), Map.entry(rtSymDir, "config file"))) {
      CliResult res =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              proj.source().toString(),
              "--jar",
              uncreatedJar.toString(),
              "--copy-runtime",
              "-o",
              rtCase.getKey().toString());
      assertCleanCliError(res, rtCase.getValue());
      assertTrue(res.stderr().contains("--copy-runtime destination"), res.stderr());
      assertTrue(res.stderr().contains(rtCase.getValue()), res.stderr());
      assertFalse(Files.exists(uncreatedJar));
      proj.assertBytesIntact();
    }

    // Symlink + '..' traversal: caller/link -> ../project/inc, so link/../app.cbl reads
    // project/app.cbl (and link/../cblang.toml reads project/cblang.toml).
    Path callerDir = Files.createDirectory(workDir.resolve("caller"));
    Path dirLink =
        Files.createSymbolicLink(callerDir.resolve("link"), proj.outerCopy().getParent());
    Path dottedSource = dirLink.resolve("../app.cbl");
    Path dottedConfig = dirLink.resolve("../cblang.toml");
    for (Map.Entry<Path, String> target :
        List.of(Map.entry(proj.source(), "source file"), Map.entry(proj.config(), "config file"))) {
      CliResult res =
          runCli(
              "build",
              "--config",
              dottedConfig.toString(),
              "-I",
              proj.outerCopy().getParent().toString(),
              dottedSource.toString(),
              "--jar",
              target.getKey().toString());
      assertCleanCliError(res, target.getValue());
      assertTrue(res.stderr().contains("--jar output"), res.stderr());
      assertTrue(res.stderr().contains(target.getValue()), res.stderr());
      proj.assertBytesIntact();
    }
  }

  @Test
  void rebuildingJarIntoLibDirExcludesOutputJarFromClasspathAndManifest(@TempDir Path tempDir)
      throws Exception {
    Path libsDir = Files.createDirectory(tempDir.resolve("libs"));
    Path src = tempDir.resolve("hello.cbl");
    Files.writeString(
        src,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REBUILD-APP.
        PROCEDURE DIVISION.
            DISPLAY "OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        tempDir.resolve("cblang.toml"),
        """
        [project]
        name = "rebuild-test"
        sources = ["hello.cbl"]
        entrypoint = "hello.cbl"

        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["libs"]
        """,
        StandardCharsets.UTF_8);

    Path outJar = libsDir.resolve("app.jar");
    Path runtimeCopy = libsDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    for (int build = 1; build <= 2; build++) {
      CliResult res =
          spawnMainJvm(tempDir, null, "build", "--jar", outJar.toString(), "--copy-runtime");
      final int buildNum = build;
      assertEquals(0, res.exitCode(), () -> "Build " + buildNum + " failed: " + res.stderr());
      assertEquals(-1, Files.mismatch(RuntimeClasspath.runtimeJar(), runtimeCopy));
      try (JarFile jf = new JarFile(outJar.toFile())) {
        assertEquals(
            JarPackager.DEFAULT_RUNTIME_CLASS_PATH,
            jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
      }
    }
  }

  @Test
  void reportsClearMultiSourceRunEntrypointErrorAndCrossFileInvokeReturnShadowing(
      @TempDir Path workDir) throws Exception {
    // 1. cblang run with multi-source cblang.toml and no project.entrypoint reports clear error.
    Path multiDir = Files.createDirectories(workDir.resolve("multi-run"));
    Files.writeString(
        multiDir.resolve("a.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROG-A.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        multiDir.resolve("b.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROG-B.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        multiDir.resolve("cblang.toml"),
        """
        [project]
        name = "multi-run"
        sources = ["a.cbl", "b.cbl"]

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    CliResult runRes = spawnMainJvm(multiDir, null, "run");
    assertCleanCliError(runRes, "multi-source run without entrypoint");
    assertTrue(
        runRes
            .stderr()
            .contains(
                "project.entrypoint must be set in cblang.toml when project.sources contains"
                    + " multiple files"),
        () -> "Unexpected stderr: " + runRes.stderr());

    // 2. Multi-file build rejects cross-file PROGRAM-ID shadowing of an INVOKE return type.
    Path cpDir = Files.createDirectories(workDir.resolve("ret-cp"));
    dev.cblang.compiler.CompileResult cr =
        dev.cblang.compiler.JavaSourceCompiler.compile(
            List.of(
                new dev.cblang.codegen.GeneratedJava(
                    "com.ret", "Widget", "package com.ret;\npublic class Widget {}\n"),
                new dev.cblang.codegen.GeneratedJava(
                    "com.fac",
                    "Maker",
                    "package com.fac;\npublic class Maker { public static com.ret.Widget make() { return new com.ret.Widget(); } }\n")),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());
    Path caller =
        writeCobol(
            "Caller.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. CALLER-PROG.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS MAKER IS "com.fac.Maker".
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 W OBJECT REFERENCE.
            PROCEDURE DIVISION.
                INVOKE MAKER "make" RETURNING W.
                STOP RUN.
            """);
    Path collider =
        writeCobol(
            "Widget.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. WIDGET.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path outDir = Files.createDirectories(workDir.resolve("cross-ret-out"));
    CliResult buildRes =
        runCli(
            "build",
            "--free",
            "--compile",
            "--package",
            "com.ret",
            "-cp",
            cpDir.toString(),
            "-o",
            outDir.toString(),
            caller.toString(),
            collider.toString());
    assertCleanCliError(buildRes, "cross-file invoke return shadowing");
    assertTrue(
        buildRes.stderr().contains("collides with generated program class"),
        () -> "Unexpected stderr: " + buildRes.stderr());
  }
}
