package dev.cblang.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.compiler.ClassFileInspector;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JarPackager;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.compiler.RunResult;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.runtime.config.CblangConfig;
import dev.cblang.semantic.ClasspathResolver;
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
import java.nio.file.LinkOption;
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
                   PROCEDURE DIVISION.
                       MOVE TO.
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

  private static CliResult spawnJavaJar(Path workingDir, Path jarFile, String... jvmArgs)
      throws IOException, InterruptedException {
    boolean isWindows =
        System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");
    Path javaBin = Path.of(System.getProperty("java.home"), "bin", isWindows ? "java.exe" : "java");
    List<String> cmd = new ArrayList<>();
    cmd.add(javaBin.toString());
    cmd.add("-Dstdout.encoding=UTF-8");
    cmd.add("-Dstderr.encoding=UTF-8");
    cmd.addAll(List.of(jvmArgs));
    cmd.add("-jar");
    cmd.add(jarFile.toString());
    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.directory(workingDir.toFile());
    Process process = pb.start();
    process.getOutputStream().close();

    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    Thread tOut = drainAsync(process.getInputStream(), outBuf);
    Thread tErr = drainAsync(process.getErrorStream(), errBuf);

    assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Packaged JAR JVM timed out");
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
  void handlesCaseOnlyRuntimeCopyCollisionsAccordingToFilesystemCaseSensitivity() throws Exception {
    Path source = writeJarBuildSource();
    boolean caseInsensitive = isDirectoryCaseInsensitive(tempDir);

    // 1. Fresh output directory with case-only filename difference.
    Path freshDist = tempDir.resolve("dist");
    Path casedAppJar = freshDist.resolve("CBLang-Runtime.jar");
    CliResult sameDirResult =
        runCli(
            "build",
            "--free",
            "--no-config",
            "--jar",
            casedAppJar.toString(),
            "--copy-runtime",
            source.toString());
    if (caseInsensitive) {
      assertRuntimeCopyCollision(sameDirResult);
      assertFalse(Files.exists(freshDist));
    } else {
      assertEquals(0, sameDirResult.exitCode(), sameDirResult.stderr());
      Path runtimeJar = freshDist.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
      assertTrue(Files.isRegularFile(casedAppJar));
      assertTrue(Files.isRegularFile(runtimeJar));
      assertFalse(Files.isSameFile(casedAppJar, runtimeJar));
      assertEquals(-1, Files.mismatch(RuntimeClasspath.runtimeJar(), runtimeJar));
      assertNotEquals(-1, Files.mismatch(RuntimeClasspath.runtimeJar(), casedAppJar));
    }

    // 2. Explicit -o with case-only difference in not-yet-created directory names.
    Path explicitParent = Files.createDirectory(tempDir.resolve("explicit-parent"));
    Path lowerDir = explicitParent.resolve("dist");
    Path upperDir = explicitParent.resolve("DIST");
    Path lowerJar = lowerDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
    CliResult dirCaseResult =
        runCli(
            "build",
            "--free",
            "--no-config",
            "--jar",
            lowerJar.toString(),
            "--copy-runtime",
            "-o",
            upperDir.toString(),
            source.toString());
    if (caseInsensitive) {
      assertRuntimeCopyCollision(dirCaseResult);
      assertFalse(Files.exists(lowerDir));
      assertFalse(Files.exists(upperDir));
    } else {
      assertEquals(0, dirCaseResult.exitCode(), dirCaseResult.stderr());
      Path runtimeJar = upperDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
      assertTrue(Files.isRegularFile(lowerJar));
      assertTrue(Files.isRegularFile(runtimeJar));
      assertFalse(Files.isSameFile(lowerJar, runtimeJar));
    }

    // 3. Resolved parent symlink alias with -o and case-only differences in absent directories.
    if (!OS.WINDOWS.isCurrentOs()) {
      Path realParent = Files.createDirectory(tempDir.resolve("real-parent"));
      Path parentAlias = Files.createSymbolicLink(tempDir.resolve("parent-alias"), realParent);
      Path aliasJar = parentAlias.resolve("dist").resolve("CBLang-Runtime.jar");
      Path runtimeOutDir = realParent.resolve("DIST");
      CliResult aliasResult =
          runCli(
              "build",
              "--free",
              "--no-config",
              "--jar",
              aliasJar.toString(),
              "--copy-runtime",
              "-o",
              runtimeOutDir.toString(),
              source.toString());
      if (caseInsensitive) {
        assertRuntimeCopyCollision(aliasResult);
        assertFalse(Files.exists(realParent.resolve("dist")));
        assertFalse(Files.exists(runtimeOutDir));
      } else {
        assertEquals(0, aliasResult.exitCode(), aliasResult.stderr());
        Path expectedAppJar = realParent.resolve("dist").resolve("CBLang-Runtime.jar");
        Path runtimeJar = runtimeOutDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
        assertTrue(Files.isRegularFile(expectedAppJar));
        assertTrue(Files.isRegularFile(runtimeJar));
        assertFalse(Files.isSameFile(expectedAppJar, runtimeJar));
      }
      assertNoCaseProbeFiles(realParent);
    }

    assertNoCaseProbeFiles(tempDir);
    assertNoCaseProbeFiles(explicitParent);
  }

  @Test
  void handlesCaseOnlyPlannedDestinationCollisionsAccordingToFilesystemCaseSensitivity()
      throws Exception {
    Path simple =
        writeCobol(
            "simple.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SIMPLE.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path second =
        writeCobol(
            "secondprg.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SECONDPRG.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    boolean caseInsensitive = isDirectoryCaseInsensitive(tempDir);

    if (!OS.WINDOWS.isCurrentOs()) {
      // 1. Two generated Java outputs symlinked to absent targets differing only by case.
      Path pairOut = Files.createDirectory(tempDir.resolve("pair-out"));
      Path sharedUpper = pairOut.resolve("Shared.java");
      Path sharedLower = pairOut.resolve("shared.java");
      Files.createSymbolicLink(pairOut.resolve("Simple.java"), Path.of("Shared.java"));
      Files.createSymbolicLink(pairOut.resolve("Secondprg.java"), Path.of("shared.java"));
      CliResult pairRes =
          runCli(
              "build",
              "--free",
              "--no-config",
              "-o",
              pairOut.toString(),
              simple.toString(),
              second.toString());
      if (caseInsensitive) {
        assertCleanCliError(pairRes, "case-only generated output collision");
        assertTrue(pairRes.stderr().contains("conflicts with generated output"), pairRes.stderr());
        assertFalse(Files.exists(sharedUpper));
        assertFalse(Files.exists(sharedLower));
      } else {
        assertEquals(0, pairRes.exitCode(), pairRes.stderr());
        assertTrue(Files.readString(sharedUpper).contains("public class Simple"));
        assertTrue(Files.readString(sharedLower).contains("public class Secondprg"));
        assertFalse(Files.isSameFile(sharedUpper, sharedLower));
      }
      assertNoCaseProbeFiles(pairOut);

      // 2. Generated Java output symlinked to absent CBLang-Runtime.jar with --copy-runtime.
      Path rtOut = Files.createDirectory(tempDir.resolve("rt-out"));
      Path casedRuntime = rtOut.resolve("CBLang-Runtime.jar");
      Path runtimeJar = rtOut.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
      Files.createSymbolicLink(rtOut.resolve("Simple.java"), Path.of("CBLang-Runtime.jar"));
      CliResult rtRes =
          runCli(
              "build",
              "--free",
              "--no-config",
              "--copy-runtime",
              "-o",
              rtOut.toString(),
              simple.toString());
      if (caseInsensitive) {
        assertCleanCliError(rtRes, "case-only generated output vs runtime copy");
        assertTrue(
            rtRes.stderr().contains("conflicts with --copy-runtime destination"), rtRes.stderr());
        assertFalse(Files.exists(casedRuntime));
        assertFalse(Files.exists(runtimeJar));
      } else {
        assertEquals(0, rtRes.exitCode(), rtRes.stderr());
        assertTrue(Files.readString(casedRuntime).contains("public class Simple"));
        assertEquals(-1, Files.mismatch(RuntimeClasspath.runtimeJar(), runtimeJar));
        assertFalse(Files.isSameFile(casedRuntime, runtimeJar));
      }
      assertNoCaseProbeFiles(rtOut);
    }

    // 3. --jar dist/App.jar -o dist/app.jar --copy-runtime (absent file vs required directory).
    Path dist = tempDir.resolve("dist");
    Path appUpperJar = dist.resolve("App.jar");
    Path appLowerDir = dist.resolve("app.jar");
    CliResult dirRes =
        runCli(
            "build",
            "--free",
            "--no-config",
            "--jar",
            appUpperJar.toString(),
            "-o",
            appLowerDir.toString(),
            "--copy-runtime",
            simple.toString());
    if (caseInsensitive) {
      assertCleanCliError(dirRes, "case-only jar vs required output directory");
      assertTrue(
          dirRes.stderr().contains("conflicts with a required output directory"), dirRes.stderr());
      assertFalse(Files.exists(dist));
    } else {
      assertEquals(0, dirRes.exitCode(), dirRes.stderr());
      assertTrue(Files.isRegularFile(appUpperJar));
      assertTrue(Files.isDirectory(appLowerDir));
      assertTrue(Files.isRegularFile(appLowerDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH)));
    }

    // 4. --jar dist2/app.jar -cp dist2/App.jar (absent jar vs absent explicit classpath entry).
    Path dist2 = tempDir.resolve("dist2");
    Path appLowerJar = dist2.resolve("app.jar");
    Path depUpperJar = dist2.resolve("App.jar");
    CliResult cpRes =
        runCli(
            "build",
            "--free",
            "--no-config",
            "--jar",
            appLowerJar.toString(),
            "-cp",
            depUpperJar.toString(),
            simple.toString());
    if (caseInsensitive) {
      assertCleanCliError(cpRes, "case-only jar vs explicit classpath");
      assertTrue(cpRes.stderr().contains("refers to the --jar output"), cpRes.stderr());
      assertFalse(Files.exists(dist2));
    } else {
      assertEquals(0, cpRes.exitCode(), cpRes.stderr());
      assertTrue(Files.isRegularFile(appLowerJar));
      assertFalse(Files.exists(depUpperJar));
      try (JarFile jarFile = new JarFile(appLowerJar.toFile())) {
        String classPath =
            jarFile.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
        assertNotNull(classPath);
        assertTrue(classPath.contains("App.jar"), classPath);
      }
    }

    assertNoCaseProbeFiles(tempDir);
  }

  private static boolean isDirectoryCaseInsensitive(Path dir) throws IOException {
    Path probe = Files.createTempFile(dir, "case-check-", ".tmp");
    try {
      Path alt = dir.resolve(probe.getFileName().toString().toUpperCase(Locale.ROOT));
      return Files.exists(alt, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(probe, alt);
    } finally {
      Files.deleteIfExists(probe);
    }
  }

  private static void assertNoCaseProbeFiles(Path dir) throws IOException {
    try (Stream<Path> entries = Files.list(dir)) {
      List<Path> leftover =
          entries
              .filter(p -> p.getFileName().toString().startsWith(".cblang-case-probe-"))
              .toList();
      assertEquals(List.of(), leftover, "temporary case probe files should be cleaned up");
    }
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
  @DisabledOnOs(OS.WINDOWS)
  void rejectsDanglingRuntimeCopySymlinksAndChains() throws Exception {
    Path source =
        writeCobol(
            "simple.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SIMPLE.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    Path outDir = Files.createDirectory(tempDir.resolve("dangling-runtime"));
    Path missing = outDir.resolve("missing");
    Path runtimeLink =
        Files.createSymbolicLink(
            outDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), Path.of("missing"));

    // 1. Direct --jar cblang-runtime.jar -> missing.
    assertRuntimeCopyCollision(
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            runtimeLink.toString(),
            "--copy-runtime"));
    assertTrue(Files.isSymbolicLink(runtimeLink));
    assertEquals(Path.of("missing"), Files.readSymbolicLink(runtimeLink));
    assertFalse(Files.exists(missing, LinkOption.NOFOLLOW_LINKS));

    // 2. --jar app.jar -> cblang-runtime.jar -> missing.
    Path appLink =
        Files.createSymbolicLink(outDir.resolve("app.jar"), Path.of("cblang-runtime.jar"));
    assertRuntimeCopyCollision(
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            appLink.toString(),
            "--copy-runtime"));
    assertTrue(Files.isSymbolicLink(appLink));
    assertEquals(Path.of("cblang-runtime.jar"), Files.readSymbolicLink(appLink));
    assertTrue(Files.isSymbolicLink(runtimeLink));
    assertEquals(Path.of("missing"), Files.readSymbolicLink(runtimeLink));
    assertFalse(Files.exists(missing, LinkOption.NOFOLLOW_LINKS));

    // 3. Generated source Simple.java -> cblang-runtime.jar -> missing.
    Path javaLink =
        Files.createSymbolicLink(outDir.resolve("Simple.java"), Path.of("cblang-runtime.jar"));
    CliResult sourceResult =
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "-o",
            outDir.toString(),
            "--copy-runtime");
    assertCleanCliError(sourceResult, "dangling runtime source symlink chain");
    assertTrue(sourceResult.stderr().contains("--copy-runtime destination"), sourceResult.stderr());
    assertTrue(
        sourceResult.stderr().contains("conflicts with --copy-runtime destination"),
        sourceResult.stderr());
    assertTrue(Files.isSymbolicLink(javaLink));
    assertEquals(Path.of("cblang-runtime.jar"), Files.readSymbolicLink(javaLink));
    assertTrue(Files.isSymbolicLink(runtimeLink));
    assertEquals(Path.of("missing"), Files.readSymbolicLink(runtimeLink));
    assertFalse(Files.exists(missing, LinkOption.NOFOLLOW_LINKS));

    // 4. Non-dangling chain app-existing.jar -> cblang-runtime.jar -> existing.jar.
    Path existingDir = Files.createDirectory(tempDir.resolve("existing-runtime-chain"));
    Path existingTarget = existingDir.resolve("existing.jar");
    Files.writeString(existingTarget, "keep existing");
    Path existingRuntimeLink =
        Files.createSymbolicLink(
            existingDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), Path.of("existing.jar"));
    Path existingAppLink =
        Files.createSymbolicLink(
            existingDir.resolve("app-existing.jar"), Path.of("cblang-runtime.jar"));
    assertRuntimeCopyCollision(
        runCli(
            "build",
            "--no-config",
            "--free",
            source.toString(),
            "--jar",
            existingAppLink.toString(),
            "--copy-runtime"));
    assertTrue(Files.isSymbolicLink(existingAppLink));
    assertEquals(Path.of("cblang-runtime.jar"), Files.readSymbolicLink(existingAppLink));
    assertTrue(Files.isSymbolicLink(existingRuntimeLink));
    assertEquals(Path.of("existing.jar"), Files.readSymbolicLink(existingRuntimeLink));
    assertEquals("keep existing", Files.readString(existingTarget));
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
    List<String> jarArgs = new ArrayList<>(List.of(outJar.toString(), "libs/unused/../app.jar"));
    if (!OS.WINDOWS.isCurrentOs()) {
      Files.createSymbolicLink(tempDir.resolve("libs-alias"), libsDir);
      jarArgs.add("libs-alias/app.jar");
      jarArgs.add("libs-alias/unused/../app.jar");
    }
    for (int i = 0; i < jarArgs.size(); i++) {
      String jarArg = jarArgs.get(i);
      for (int build = 1; build <= (i == 0 ? 2 : 1); build++) {
        CliResult res = spawnMainJvm(tempDir, null, "build", "--jar", jarArg, "--copy-runtime");
        final int buildNum = build;
        assertEquals(
            0,
            res.exitCode(),
            () -> "Build " + buildNum + " (" + jarArg + ") failed: " + res.stderr());
        assertEquals(-1, Files.mismatch(RuntimeClasspath.runtimeJar(), runtimeCopy));
        try (JarFile jf = new JarFile(outJar.toFile())) {
          assertEquals(
              JarPackager.DEFAULT_RUNTIME_CLASS_PATH,
              jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
        }
      }
    }
    if (!OS.WINDOWS.isCurrentOs()) {
      // Distinct leaf aliases in libs/ and explicit -cp aliases must still be rejected.
      Path symAlias =
          Files.createSymbolicLink(libsDir.resolve("other-sym.jar"), Path.of("app.jar"));
      assertJarClasspathCollision(
          spawnMainJvm(tempDir, null, "build", "--jar", "libs-alias/app.jar", "--copy-runtime"),
          "libraries.lib-dirs");
      Files.delete(symAlias);

      Path hardAlias = Files.createLink(libsDir.resolve("other-hard.jar"), outJar);
      assertJarClasspathCollision(
          spawnMainJvm(tempDir, null, "build", "--jar", "libs-alias/app.jar", "--copy-runtime"),
          "libraries.lib-dirs");
      Files.delete(hardAlias);

      assertJarClasspathCollision(
          spawnMainJvm(
              tempDir,
              null,
              "build",
              "-cp",
              "libs/app.jar",
              "--jar",
              "libs-alias/app.jar",
              "--copy-runtime"),
          "-cp/--classpath");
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
                    "package com.fac;\n"
                        + "public class Maker { public static com.ret.Widget make() { return new"
                        + " com.ret.Widget(); } }\n")),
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

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void usesFilesystemIdentityForSourceSelectionEntrypointDeduplicationAndJarInputProtection(
      @TempDir Path workDir) throws Exception {
    Path projDir = Files.createDirectories(workDir.resolve("proj"));
    Files.createDirectories(projDir.resolve("inc"));
    Files.createSymbolicLink(workDir.resolve("link"), Path.of("proj/inc"));

    Path unwantedSrc =
        Files.writeString(
            workDir.resolve("prog.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. UNWANTED.
            PROCEDURE DIVISION.
                DISPLAY "unwanted".
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    Path wantedSrc =
        Files.writeString(
            projDir.resolve("prog.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. WANTED.
            PROCEDURE DIVISION.
                DISPLAY "wanted".
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    byte[] wantedOriginalBytes = Files.readAllBytes(wantedSrc);

    Files.writeString(
        workDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["prog.cbl", "link/../prog.cbl"]
        entrypoint = "link/../prog.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);

    // 1. Project build --jar keeps both distinct files and selects Wanted as Main-Class.
    CliResult goodJarRes = spawnMainJvm(workDir, null, "build", "--jar", "good.jar");
    assertEquals(0, goodJarRes.exitCode(), () -> "stderr:\n" + goodJarRes.stderr());
    try (JarFile jf = new JarFile(workDir.resolve("good.jar").toFile())) {
      assertNotNull(jf.getJarEntry("Unwanted.class"));
      assertNotNull(jf.getJarEntry("Wanted.class"));
      assertEquals(
          "Wanted", jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }

    // 2. Zero-arg run selects Wanted (not Unwanted).
    CliResult runRes = spawnMainJvm(workDir, null, "run");
    assertEquals(0, runRes.exitCode(), () -> "stderr:\n" + runRes.stderr());
    assertEquals("wanted", runRes.stdout().trim());

    // 3. Hard-linking app.jar to proj/prog.cbl is rejected and leaves the source untouched.
    Files.createLink(workDir.resolve("app.jar"), wantedSrc);
    CliResult protectedJarRes = spawnMainJvm(workDir, null, "build", "--jar", "app.jar");
    assertCleanCliError(protectedJarRes, "source file");
    assertTrue(protectedJarRes.stderr().contains("--jar output"), protectedJarRes.stderr());
    assertArrayEquals(wantedOriginalBytes, Files.readAllBytes(wantedSrc));

    // 3b. --jar link/../app.jar writes proj/app.jar (not lexically normalized ./app.jar) and
    // protects proj/app.jar when aliased; unresolvable symlink loops fail without redirecting.
    byte[] unwantedOriginalBytes = Files.readAllBytes(unwantedSrc);
    Files.delete(workDir.resolve("app.jar"));
    Files.createLink(workDir.resolve("app.jar"), unwantedSrc);
    CliResult linkJarOk = spawnMainJvm(workDir, null, "build", "--jar", "link/../app.jar");
    assertEquals(0, linkJarOk.exitCode(), () -> "stderr:\n" + linkJarOk.stderr());
    assertTrue(Files.isRegularFile(projDir.resolve("app.jar")));
    assertArrayEquals(unwantedOriginalBytes, Files.readAllBytes(unwantedSrc));
    Files.delete(projDir.resolve("app.jar"));
    Files.createLink(projDir.resolve("app.jar"), wantedSrc);
    CliResult linkJarProtected = spawnMainJvm(workDir, null, "build", "--jar", "link/../app.jar");
    assertCleanCliError(linkJarProtected, "source file");
    assertTrue(linkJarProtected.stderr().contains("--jar output"), linkJarProtected.stderr());
    assertArrayEquals(wantedOriginalBytes, Files.readAllBytes(wantedSrc));
    Files.createSymbolicLink(workDir.resolve("loop"), Path.of("loop"));
    CliResult loopJarRes = spawnMainJvm(workDir, null, "build", "--jar", "loop/../app.jar");
    assertCleanCliError(loopJarRes, "invalid --jar output");
    assertArrayEquals(unwantedOriginalBytes, Files.readAllBytes(unwantedSrc));

    // 4. Explicit CLI build preserves both prog.cbl and link/../prog.cbl.
    CliResult explicitRes =
        spawnMainJvm(
            workDir, null, "build", "--free", "-o", "explicit-out", "prog.cbl", "link/../prog.cbl");
    assertEquals(0, explicitRes.exitCode(), () -> "stderr:\n" + explicitRes.stderr());
    assertTrue(Files.isRegularFile(workDir.resolve("explicit-out/Unwanted.java")));
    assertTrue(Files.isRegularFile(workDir.resolve("explicit-out/Wanted.java")));

    // 5. Genuine aliases (symlink, hard link, link/../prog.cbl) still deduplicate cleanly.
    Path symWanted = Files.createSymbolicLink(workDir.resolve("wanted-sym.cbl"), wantedSrc);
    Path hardWanted = Files.createLink(workDir.resolve("wanted-hard.cbl"), wantedSrc);
    CliResult aliasDedupRes =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "-o",
            "alias-out",
            "proj/prog.cbl",
            "link/../prog.cbl",
            symWanted.getFileName().toString(),
            hardWanted.getFileName().toString());
    assertEquals(0, aliasDedupRes.exitCode(), () -> "stderr:\n" + aliasDedupRes.stderr());
    assertTrue(Files.isRegularFile(workDir.resolve("alias-out/Wanted.java")));

    // 6. Missing path with '..' is never collapsed onto an existing file.
    CliResult missingRes =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "-o",
            "missing-out",
            unwantedSrc.getFileName().toString(),
            "nonexistent/../prog.cbl");
    assertCleanCliError(missingRes, "source file not found");
    assertTrue(missingRes.stderr().contains("nonexistent/../prog.cbl"), missingRes.stderr());
    assertFalse(Files.exists(workDir.resolve("missing-out")));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void protectsBuildInputsAndDependenciesFromGeneratedJavaAndClassWrites(@TempDir Path workDir)
      throws Exception {
    Path projectDir = Files.createDirectories(workDir.resolve("project"));
    InputGuardProject proj = createInputGuardProject(projectDir);
    Path secondSrc =
        Files.writeString(
            projectDir.resolve("second.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SECOND-PROG.
            PROCEDURE DIVISION.
                DISPLAY "SECOND".
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    byte[] secondOriginal = Files.readAllBytes(secondSrc);
    Path depJar = writeJarDependency(projectDir.resolve("libs"));
    byte[] depOriginal = Files.readAllBytes(depJar);

    List<Map.Entry<Path, String>> protectedTargets =
        List.of(
            Map.entry(proj.source(), "source file"),
            Map.entry(proj.innerCopy(), "copybook"),
            Map.entry(proj.config(), "config file"),
            Map.entry(depJar, "classpath entry"));

    for (boolean compile : List.of(false, true)) {
      String ext = compile ? ".class" : ".java";
      String firstOutputName = "InputGuard" + ext;
      String secondOutputName = "SecondProg" + ext;
      for (boolean symlink : List.of(false, true)) {
        for (int i = 0; i < protectedTargets.size(); i++) {
          Map.Entry<Path, String> target = protectedTargets.get(i);
          Path outDir =
              Files.createDirectories(
                  workDir.resolve(
                      "out-" + (compile ? "cls" : "java") + "-" + (symlink ? "sym" : "hard") + i));
          Path pkgDir = Files.createDirectories(outDir.resolve("com/guard"));
          Path collidingOutput = pkgDir.resolve(secondOutputName);
          if (symlink) {
            Files.createSymbolicLink(collidingOutput, target.getKey());
          } else {
            Files.createLink(collidingOutput, target.getKey());
          }

          List<String> args = new ArrayList<>();
          args.add("build");
          args.add("--config");
          args.add(proj.config().toString());
          args.add("--package");
          args.add("com.guard");
          args.add("-cp");
          args.add(depJar.toString());
          args.add("-o");
          args.add(outDir.toString());
          if (compile) {
            args.add("--compile");
          }
          args.add(proj.source().toString());
          args.add(secondSrc.toString());

          CliResult res = runCli(args.toArray(String[]::new));
          assertCleanCliError(res, target.getValue());
          assertTrue(res.stderr().contains("generated output"), res.stderr());
          assertFalse(
              Files.exists(pkgDir.resolve(firstOutputName)),
              "Must check all units before writing first unit");
          proj.assertBytesIntact();
          assertArrayEquals(secondOriginal, Files.readAllBytes(secondSrc));
          assertArrayEquals(depOriginal, Files.readAllBytes(depJar));
        }
      }
    }

    // Symlinked package directory pointing to a folder with a hard-linked class output.
    Path aliasDir = Files.createDirectories(workDir.resolve("pkg-alias-target"));
    Files.createLink(aliasDir.resolve("SecondProg.class"), proj.source());
    Path symPkgOut = Files.createDirectories(workDir.resolve("sym-pkg-out"));
    Files.createDirectories(symPkgOut.resolve("com"));
    Files.createSymbolicLink(symPkgOut.resolve("com/guard"), aliasDir);
    CliResult symPkgRes =
        runCli(
            "build",
            "--config",
            proj.config().toString(),
            "--package",
            "com.guard",
            "--compile",
            "-o",
            symPkgOut.toString(),
            proj.source().toString(),
            secondSrc.toString());
    assertCleanCliError(symPkgRes, "source file");
    assertTrue(symPkgRes.stderr().contains("generated output"), symPkgRes.stderr());
    assertFalse(Files.exists(aliasDir.resolve("InputGuard.class")));
    proj.assertBytesIntact();

    // Generated outputs aliasing each other (symlink or hard link) are rejected before first write.
    for (boolean compile : List.of(false, true)) {
      String ext = compile ? ".class" : ".java";
      Path selfAliasOut =
          Files.createDirectories(workDir.resolve("self-alias-" + (compile ? "cls" : "java")));
      Path selfPkg = Files.createDirectories(selfAliasOut.resolve("com/guard"));
      Files.createSymbolicLink(selfPkg.resolve("SecondProg" + ext), Path.of("InputGuard" + ext));
      List<String> args = new ArrayList<>();
      args.add("build");
      args.add("--config");
      args.add(proj.config().toString());
      args.add("--package");
      args.add("com.guard");
      args.add("-o");
      args.add(selfAliasOut.toString());
      if (compile) {
        args.add("--compile");
      }
      args.add(proj.source().toString());
      args.add(secondSrc.toString());
      CliResult selfRes = runCli(args.toArray(String[]::new));
      assertCleanCliError(selfRes, "conflicts with generated output");
      assertFalse(Files.exists(selfPkg.resolve("InputGuard" + ext)));
    }

    // Normal rebuild (including overwriting prior generated .java and .class) still succeeds.
    Path cleanOut = workDir.resolve("clean-out");
    for (int build = 1; build <= 2; build++) {
      CliResult javaOk =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              "--package",
              "com.guard",
              "-cp",
              depJar.toString(),
              "-o",
              cleanOut.toString(),
              proj.source().toString(),
              secondSrc.toString());
      assertEquals(0, javaOk.exitCode(), () -> "Java build failed: " + javaOk.stderr());
      CliResult classOk =
          runCli(
              "build",
              "--config",
              proj.config().toString(),
              "--package",
              "com.guard",
              "--compile",
              "-cp",
              depJar.toString(),
              "-o",
              cleanOut.toString(),
              proj.source().toString(),
              secondSrc.toString());
      assertEquals(0, classOk.exitCode(), () -> "Class build failed: " + classOk.stderr());
    }
    assertTrue(Files.isRegularFile(cleanOut.resolve("com/guard/InputGuard.java")));
    assertTrue(Files.isRegularFile(cleanOut.resolve("com/guard/SecondProg.class")));
    proj.assertBytesIntact();
    assertArrayEquals(secondOriginal, Files.readAllBytes(secondSrc));
    assertArrayEquals(depOriginal, Files.readAllBytes(depJar));
  }

  @Test
  void preservesSymlinkParentTraversalAcrossConfigRunPackagedJarAndCopybooks() throws Exception {
    Path workDir = Files.createDirectory(tempDir.resolve("symlink-traversal"));
    Path cfgDir = Files.createDirectory(workDir.resolve("cfg"));
    Path projInc = Files.createDirectories(workDir.resolve("proj/inc"));
    Path projDir = projInc.getParent();
    try {
      Files.createSymbolicLink(workDir.resolve("link"), Path.of("proj/inc"));
      Files.createSymbolicLink(cfgDir.resolve("link"), Path.of("../proj/inc"));
    } catch (UnsupportedOperationException | IOException | SecurityException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Symlinks unavailable: " + e.getMessage());
    }

    String reportProgram =
        """
        identification division.
        program-id. report-demo.
        environment division.
        input-output section.
        file-control.
         select ff assign to RESULTFILE organization is line sequential file status is fs.
        data division.
        file section.
        fd ff.
        01 rr pic x(8).
        working-storage section.
        01 fs pic xx.
        procedure division.
         open output ff display fs write rr from "new" close ff.
        """;
    Files.writeString(workDir.resolve("prog.cbl"), reportProgram, StandardCharsets.UTF_8);

    // 1. Subdirectory config with symlink/.. in base & profile [runtime.files] OUTPUT (run + JAR).
    Files.writeString(
        cfgDir.resolve("cfg.toml"),
        """
        [compiler]
        format = "free"

        [runtime.files]
        RESULTFILE = "link/../report.txt"

        [profile.qa.runtime.files]
        RESULTFILE = "link/../qa-report.txt"
        """,
        StandardCharsets.UTF_8);
    for (Path dir : List.of(projDir, cfgDir, workDir)) {
      Files.writeString(dir.resolve("report.txt"), "KEEP", StandardCharsets.UTF_8);
      Files.writeString(dir.resolve("qa-report.txt"), "KEEP", StandardCharsets.UTF_8);
    }

    CliResult subRun = spawnMainJvm(workDir, null, "run", "--config", "cfg/cfg.toml", "prog.cbl");
    assertEquals(0, subRun.exitCode(), subRun.stderr());
    assertEquals("00", subRun.stdout().trim());
    assertEquals("new", Files.readString(projDir.resolve("report.txt")).trim());
    assertEquals("KEEP", Files.readString(cfgDir.resolve("report.txt")));
    assertEquals("KEEP", Files.readString(workDir.resolve("report.txt")));

    Files.writeString(projDir.resolve("report.txt"), "KEEP", StandardCharsets.UTF_8);
    CliResult jarBuild =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--config",
            "cfg/cfg.toml",
            "--profile",
            "qa",
            "--jar",
            "report.jar",
            "--copy-runtime",
            "prog.cbl");
    assertEquals(0, jarBuild.exitCode(), jarBuild.stderr());
    try (JarFile jf = new JarFile(workDir.resolve("report.jar").toFile())) {
      String embedded =
          new String(
              jf.getInputStream(jf.getEntry("META-INF/cblang/cblang.toml")).readAllBytes(),
              StandardCharsets.UTF_8);
      assertFalse(embedded.contains(workDir.toAbsolutePath().normalize().toString()), embedded);
      assertTrue(embedded.contains("cfg/link/../report.txt"), embedded);
      assertTrue(embedded.contains("cfg/link/../qa-report.txt"), embedded);
    }
    CliResult jarRun = spawnJavaJar(workDir, workDir.resolve("report.jar"));
    assertEquals(0, jarRun.exitCode(), jarRun.stderr());
    assertEquals("00", jarRun.stdout().trim());
    assertEquals("new", Files.readString(projDir.resolve("qa-report.txt")).trim());
    assertEquals("KEEP", Files.readString(cfgDir.resolve("qa-report.txt")));
    assertEquals("KEEP", Files.readString(workDir.resolve("qa-report.txt")));

    // 2. --config traversed through symlink/.. stays consistent across compiler, child JVM, and
    // JAR.
    Files.writeString(
        projDir.resolve("cfg.toml"),
        """
        [compiler]
        format = "free"

        [runtime.files]
        RESULTFILE = "ok.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        workDir.resolve("cfg.toml"),
        """
        [compiler]
        format = "free"

        [runtime.files]
        RESULTFILE = "wrong.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(projDir.resolve("ok.txt"), "KEEP", StandardCharsets.UTF_8);
    Files.writeString(workDir.resolve("ok.txt"), "root", StandardCharsets.UTF_8);
    Files.writeString(workDir.resolve("wrong.txt"), "KEEP", StandardCharsets.UTF_8);

    CliResult linkCfgRun =
        spawnMainJvm(workDir, null, "run", "--config", "link/../cfg.toml", "prog.cbl");
    assertEquals(0, linkCfgRun.exitCode(), linkCfgRun.stderr());
    assertEquals("00", linkCfgRun.stdout().trim());
    assertEquals("new", Files.readString(projDir.resolve("ok.txt")).trim());
    assertEquals("root", Files.readString(workDir.resolve("ok.txt")));
    assertEquals("KEEP", Files.readString(workDir.resolve("wrong.txt")));

    Files.writeString(projDir.resolve("ok.txt"), "KEEP", StandardCharsets.UTF_8);
    CliResult linkCfgJar =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--config",
            "link/../cfg.toml",
            "--jar",
            "conf.jar",
            "--copy-runtime",
            "prog.cbl");
    assertEquals(0, linkCfgJar.exitCode(), linkCfgJar.stderr());
    CliResult linkCfgJarRun = spawnJavaJar(workDir, workDir.resolve("conf.jar"));
    assertEquals(0, linkCfgJarRun.exitCode(), linkCfgJarRun.stderr());
    assertEquals("00", linkCfgJarRun.stdout().trim());
    assertEquals("new", Files.readString(projDir.resolve("ok.txt")).trim());
    assertEquals("root", Files.readString(workDir.resolve("ok.txt")));
    assertEquals("KEEP", Files.readString(workDir.resolve("wrong.txt")));

    // 3. Single explicit source via symlink/.. resolves sibling and nested COPY from actual dir.
    String copyProg =
        """
        identification division.
        program-id. %s.
        data division.
        working-storage section.
        copy fields.
        procedure division.
         display "%s:" result-txt ":" nested-txt.
        """;
    Files.writeString(
        projDir.resolve("copy-prog.cbl"),
        copyProg.formatted("wanted", "wanted"),
        StandardCharsets.UTF_8);
    Files.writeString(
        workDir.resolve("copy-prog.cbl"),
        copyProg.formatted("unwanted", "unwanted"),
        StandardCharsets.UTF_8);
    Files.writeString(
        projDir.resolve("fields.cpy"),
        "01 result-txt pic x(8) value \"wanted\".\ncopy nested.\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        projDir.resolve("nested.cpy"),
        "01 nested-txt pic x(8) value \"nest-ok\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        workDir.resolve("fields.cpy"),
        "01 result-txt pic x(8) value \"unwanted\".\ncopy nested.\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        workDir.resolve("nested.cpy"),
        "01 nested-txt pic x(8) value \"nest-bad\".\n",
        StandardCharsets.UTF_8);

    CliResult copyRun =
        spawnMainJvm(workDir, null, "run", "--no-config", "--free", "link/../copy-prog.cbl");
    assertEquals(0, copyRun.exitCode(), copyRun.stderr());
    assertEquals("wanted:wanted  :nest-ok", copyRun.stdout().trim());

    // 4. In-project symlinked config directory pointing outside CWD keeps its lexical prefix
    // without collapsing leading '..' over the symlink, while outside absolute config stays raw.
    Path outsideParent = Files.createDirectory(tempDir.resolve("outside-parent"));
    Path outsideCfgDir = Files.createDirectory(outsideParent.resolve("ext-target"));
    Files.createSymbolicLink(workDir.resolve("ext-cfg"), outsideCfgDir);
    String extToml =
        """
        [compiler]
        format = "free"

        [runtime.files]
        RESULTFILE = "report.txt"

        [profile.parent.runtime.files]
        RESULTFILE = "../shared.txt"
        """;
    Path outsideCfgFile = outsideCfgDir.resolve("cfg.toml");
    Files.writeString(outsideCfgFile, extToml, StandardCharsets.UTF_8);
    Files.writeString(outsideCfgDir.resolve("report.txt"), "KEEP", StandardCharsets.UTF_8);
    Files.writeString(workDir.resolve("report.txt"), "KEEP", StandardCharsets.UTF_8);
    Files.writeString(outsideParent.resolve("shared.txt"), "KEEP", StandardCharsets.UTF_8);
    Files.writeString(workDir.resolve("shared.txt"), "KEEP", StandardCharsets.UTF_8);

    CliResult extJarBuild =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--config",
            "ext-cfg/cfg.toml",
            "--jar",
            "ext.jar",
            "--copy-runtime",
            "prog.cbl");
    assertEquals(0, extJarBuild.exitCode(), extJarBuild.stderr());
    try (JarFile jf = new JarFile(workDir.resolve("ext.jar").toFile())) {
      String embedded =
          new String(
              jf.getInputStream(jf.getEntry("META-INF/cblang/cblang.toml")).readAllBytes(),
              StandardCharsets.UTF_8);
      assertFalse(embedded.contains(workDir.toAbsolutePath().normalize().toString()), embedded);
      assertFalse(
          embedded.contains(outsideCfgDir.toAbsolutePath().normalize().toString()), embedded);
      assertTrue(embedded.contains("RESULTFILE = \"ext-cfg/report.txt\""), embedded);
      assertTrue(embedded.contains("RESULTFILE = \"ext-cfg/../shared.txt\""), embedded);
    }
    CliResult extJarRun = spawnJavaJar(workDir, workDir.resolve("ext.jar"));
    assertEquals(0, extJarRun.exitCode(), extJarRun.stderr());
    assertEquals("00", extJarRun.stdout().trim());
    assertEquals("new", Files.readString(outsideCfgDir.resolve("report.txt")).trim());
    assertEquals("KEEP", Files.readString(workDir.resolve("report.txt")));

    CliResult extParentRun =
        spawnJavaJar(workDir, workDir.resolve("ext.jar"), "-Dcblang.profile=parent");
    assertEquals(0, extParentRun.exitCode(), extParentRun.stderr());
    assertEquals("00", extParentRun.stdout().trim());
    assertEquals("new", Files.readString(outsideParent.resolve("shared.txt")).trim());
    assertEquals("KEEP", Files.readString(workDir.resolve("shared.txt")));

    // Outside absolute config still embeds raw bytes verbatim.
    assertEquals(
        extToml,
        new String(
            Main.prepareEmbeddedConfig(outsideCfgFile, CblangConfig.load(outsideCfgFile), workDir),
            StandardCharsets.UTF_8));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void protectsManifestClasspathArchivesAndLoadedDirectoryClassesFromAllBuildOutputs(
      @TempDir Path workDir) throws Exception {
    Path libDir = Files.createDirectories(workDir.resolve("lib"));
    CompileResult apiCompile =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "q",
                "Api",
                "package q; public class Api { public static String text() { return \"OK\"; } }"),
            libDir);
    assertTrue(apiCompile.success(), () -> "Api compile failed: " + apiCompile.diagnostics());
    Path apiClass = libDir.resolve("q/Api.class");
    byte[] apiClassOriginal = Files.readAllBytes(apiClass);

    // Transitive manifest chain through a symlinked intermediate archive:
    // bundle.jar -> links/mid.jar (symlink to elsewhere/mid.jar) -> links/bridge.jar ->
    // links/dep.jar
    Path emptyDir = Files.createDirectories(workDir.resolve("empty"));
    Path linksDir = Files.createDirectories(workDir.resolve("links"));
    Path elsewhereDir = Files.createDirectories(workDir.resolve("elsewhere"));

    Path depJar = linksDir.resolve("dep.jar");
    JarPackager.packageJar(libDir, depJar, null, (String) null);
    byte[] depOriginal = Files.readAllBytes(depJar);

    Path bridgeJar = linksDir.resolve("bridge.jar");
    JarPackager.packageJar(emptyDir, bridgeJar, null, "dep.jar");
    byte[] bridgeOriginal = Files.readAllBytes(bridgeJar);

    Path realMidJar = elsewhereDir.resolve("mid.jar");
    JarPackager.packageJar(emptyDir, realMidJar, null, "bridge.jar");
    Files.createSymbolicLink(linksDir.resolve("mid.jar"), realMidJar);

    Path bundleJar = workDir.resolve("bundle.jar");
    JarPackager.packageJar(emptyDir, bundleJar, null, "links/mid.jar");

    Path progSrc =
        Files.writeString(
            workDir.resolve("prog.cbl"),
            """
            identification division.
            program-id. prog.
            environment division.
            configuration section.
            repository.
             class api-cls is "q.Api".
            data division.
            working-storage section.
            01 res pic xx.
            procedure division.
             invoke api-cls "text" returning res
             display res.
            """,
            StandardCharsets.UTF_8);
    Path secondSrc =
        Files.writeString(
            workDir.resolve("second.cbl"),
            """
            identification division.
            program-id. second-prog.
            procedure division.
             display "SECOND".
            """,
            StandardCharsets.UTF_8);

    // 1. Transitive manifest chain runs cleanly, and --jar collisions against intermediate
    // (links/bridge.jar) or leaf (links/dep.jar) archives are rejected before publishing.
    CliResult initialRun =
        spawnMainJvm(workDir, null, "run", "--free", "-cp", "bundle.jar", "prog.cbl");
    assertEquals(0, initialRun.exitCode(), initialRun.stderr());
    assertEquals("OK", initialRun.stdout().trim());

    CliResult bridgeJarBuild =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "-cp",
            "bundle.jar",
            "--jar",
            "links/bridge.jar",
            "prog.cbl");
    assertCleanCliError(bridgeJarBuild, "classpath dependency");
    assertArrayEquals(bridgeOriginal, Files.readAllBytes(bridgeJar));

    CliResult depJarBuild =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "-cp",
            "bundle.jar",
            "--jar",
            "links/dep.jar",
            "prog.cbl");
    assertCleanCliError(depJarBuild, "classpath dependency");
    assertArrayEquals(depOriginal, Files.readAllBytes(depJar));

    CliResult afterJarRun =
        spawnMainJvm(workDir, null, "run", "--free", "-cp", "bundle.jar", "prog.cbl");
    assertEquals(0, afterJarRun.exitCode(), afterJarRun.stderr());
    assertEquals("OK", afterJarRun.stdout().trim());

    // 2. Link collisions against transitive manifest archives across multi-unit --compile and
    // --copy-runtime are rejected before writing the first unit.
    Path clsOut = Files.createDirectories(workDir.resolve("manifest-cls-out"));
    Files.createSymbolicLink(clsOut.resolve("SecondProg.class"), depJar);
    CliResult clsRes =
        runCli(
            "build",
            "--free",
            "-cp",
            bundleJar.toString(),
            "--compile",
            "-o",
            clsOut.toString(),
            progSrc.toString(),
            secondSrc.toString());
    assertCleanCliError(clsRes, "classpath dependency");
    assertFalse(Files.exists(clsOut.resolve("Prog.class")));
    assertArrayEquals(depOriginal, Files.readAllBytes(depJar));

    Path rtOut = Files.createDirectories(workDir.resolve("manifest-rt-out"));
    Files.createLink(rtOut.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), bridgeJar);
    CliResult rtRes =
        runCli(
            "build",
            "--free",
            "-cp",
            bundleJar.toString(),
            "-o",
            rtOut.toString(),
            "--copy-runtime",
            progSrc.toString());
    assertCleanCliError(rtRes, "classpath dependency");
    assertFalse(Files.exists(rtOut.resolve("Prog.java")));
    assertArrayEquals(bridgeOriginal, Files.readAllBytes(bridgeJar));

    // 3. Directory-root loaded class file (lib/q/Api.class) is protected across .java, --compile,
    // and --jar, leaving the class file intact for subsequent runs.
    Path javaHardLink = Files.createLink(workDir.resolve("Prog.java"), apiClass);
    CliResult dirJavaRes = spawnMainJvm(workDir, null, "build", "--free", "-cp", "lib", "prog.cbl");
    assertCleanCliError(dirJavaRes, "classpath dependency");
    assertArrayEquals(apiClassOriginal, Files.readAllBytes(apiClass));
    Files.delete(javaHardLink);

    Path dirClsOut = Files.createDirectories(workDir.resolve("dir-cls-out"));
    Files.createLink(dirClsOut.resolve("SecondProg.class"), apiClass);
    CliResult dirClsRes =
        runCli(
            "build",
            "--free",
            "-cp",
            libDir.toString(),
            "--compile",
            "-o",
            dirClsOut.toString(),
            progSrc.toString(),
            secondSrc.toString());
    assertCleanCliError(dirClsRes, "classpath dependency");
    assertFalse(Files.exists(dirClsOut.resolve("Prog.class")));
    assertArrayEquals(apiClassOriginal, Files.readAllBytes(apiClass));

    Path dirJarLink = Files.createSymbolicLink(workDir.resolve("api-link.jar"), apiClass);
    CliResult dirJarRes =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "-cp",
            "lib",
            "--jar",
            dirJarLink.getFileName().toString(),
            "prog.cbl");
    assertCleanCliError(dirJarRes, "classpath dependency");
    assertArrayEquals(apiClassOriginal, Files.readAllBytes(apiClass));

    CliResult dirRunAfter = spawnMainJvm(workDir, null, "run", "--free", "-cp", "lib", "prog.cbl");
    assertEquals(0, dirRunAfter.exitCode(), dirRunAfter.stderr());
    assertEquals("OK", dirRunAfter.stdout().trim());

    // 4. Control: -cp . and unrelated outputs under a classpath root remain allowed.
    Path dotWork = Files.createDirectories(workDir.resolve("dot-cp"));
    Files.createDirectories(dotWork.resolve("q"));
    Files.copy(apiClass, dotWork.resolve("q/Api.class"));
    Files.copy(progSrc, dotWork.resolve("prog.cbl"));
    for (String[] extra : new String[][] {{}, {"--compile"}, {"--jar", "app.jar"}}) {
      List<String> args = new ArrayList<>(List.of("build", "--free", "-cp", "."));
      args.addAll(List.of(extra));
      args.add("prog.cbl");
      CliResult dotRes = spawnMainJvm(dotWork, null, args.toArray(String[]::new));
      assertEquals(0, dotRes.exitCode(), dotRes.stderr());
    }
    assertTrue(Files.isRegularFile(dotWork.resolve("Prog.java")));
    assertTrue(Files.isRegularFile(dotWork.resolve("Prog.class")));
    assertTrue(Files.isRegularFile(dotWork.resolve("app.jar")));
    assertArrayEquals(apiClassOriginal, Files.readAllBytes(dotWork.resolve("q/Api.class")));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void prefersConfiguredEntrypointSpellingForDeduplicatedSourceAliases(@TempDir Path workDir)
      throws Exception {
    Path wantedDir = Files.createDirectories(workDir.resolve("wanted"));
    Path otherDir = Files.createDirectories(workDir.resolve("other"));
    Path symDir = Files.createDirectories(workDir.resolve("sym"));
    Files.writeString(
        wantedDir.resolve("fields.cpy"),
        "01 result-txt pic x(6) value \"wanted\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        otherDir.resolve("fields.cpy"),
        "01 result-txt pic x(6) value \"other\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        symDir.resolve("fields.cpy"),
        "01 result-txt pic x(6) value \"sym\".\n",
        StandardCharsets.UTF_8);

    Path wantedSrc =
        Files.writeString(
            wantedDir.resolve("prog.cbl"),
            """
            identification division.
            program-id. test-alias.
            data division.
            working-storage section.
            copy fields.
            procedure division.
             display ":" result-txt.
            """,
            StandardCharsets.UTF_8);
    Files.createLink(otherDir.resolve("prog.cbl"), wantedSrc);
    Files.createSymbolicLink(symDir.resolve("prog.cbl"), Path.of("../other/prog.cbl"));

    Files.writeString(
        workDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["other/prog.cbl"]
        entrypoint = "wanted/prog.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);

    // Explicit source paths keep their own parent directory context.
    CliResult explicitWanted = spawnMainJvm(workDir, null, "run", "wanted/prog.cbl");
    assertEquals(0, explicitWanted.exitCode(), explicitWanted.stderr());
    assertEquals(":wanted", explicitWanted.stdout().trim());

    CliResult explicitOther = spawnMainJvm(workDir, null, "run", "other/prog.cbl");
    assertEquals(0, explicitOther.exitCode(), explicitOther.stderr());
    assertEquals(":other", explicitOther.stdout().trim());

    // Zero-arg run and build --jar prefer the configured entrypoint spelling for the deduped alias.
    CliResult configuredRun = spawnMainJvm(workDir, null, "run");
    assertEquals(0, configuredRun.exitCode(), configuredRun.stderr());
    assertEquals(":wanted", configuredRun.stdout().trim());

    CliResult configuredJar =
        spawnMainJvm(workDir, null, "build", "--jar", "app.jar", "--copy-runtime");
    assertEquals(0, configuredJar.exitCode(), configuredJar.stderr());
    CliResult jarRun = spawnJavaJar(workDir, workDir.resolve("app.jar"));
    assertEquals(0, jarRun.exitCode(), jarRun.stderr());
    assertEquals(":wanted", jarRun.stdout().trim());

    // Symlinked configured entrypoint also picks its own sibling copybook.
    Files.writeString(
        workDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["other/prog.cbl"]
        entrypoint = "sym/prog.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    CliResult symRun = spawnMainJvm(workDir, null, "run");
    assertEquals(0, symRun.exitCode(), symRun.stderr());
    assertEquals(":sym", symRun.stdout().trim());

    CliResult symJar = spawnMainJvm(workDir, null, "build", "--jar", "sym.jar", "--copy-runtime");
    assertEquals(0, symJar.exitCode(), symJar.stderr());
    CliResult symJarRun = spawnJavaJar(workDir, workDir.resolve("sym.jar"));
    assertEquals(0, symJarRun.exitCode(), symJarRun.stderr());
    assertEquals(":sym", symJarRun.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void protectsRuntimeOnlyManifestDependenciesAcrossJdkUrlFormsSymlinkContextsAndCycles(
      @TempDir Path workDir) throws Exception {
    Path classesDir = Files.createDirectories(workDir.resolve("classes"));
    CompileResult compiled =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "q",
                    "Api",
                    "package q; public class Api { public static String text() { return"
                        + " Helper.text(); } }"),
                new GeneratedJava(
                    "q",
                    "Helper",
                    "package q; public class Helper { public static String text() { return"
                        + " \"OK\"; } }")),
            classesDir,
            List.of());
    assertTrue(compiled.success(), () -> "Compile failed: " + compiled.diagnostics());
    Path apiDir = Files.createDirectories(workDir.resolve("api-only"));
    Files.createDirectories(apiDir.resolve("q"));
    Files.copy(classesDir.resolve("q/Api.class"), apiDir.resolve("q/Api.class"));
    Path helperDir = Files.createDirectories(workDir.resolve("helper-only"));
    Files.createDirectories(helperDir.resolve("q"));
    Files.copy(classesDir.resolve("q/Helper.class"), helperDir.resolve("q/Helper.class"));
    Path emptyDir = Files.createDirectories(workDir.resolve("empty"));
    String cobolSrc =
        """
        identification division.
        program-id. prog.
        environment division.
        configuration section.
        repository.
         class api-cls is "q.Api".
        data division.
        working-storage section.
        01 res pic xx.
        procedure division.
         invoke api-cls "text" returning res
         display res.
        """;

    // 1. Relative file: URL, distinct sibling symlink contexts, encoded parent traversal, and
    // repeated physical archive at a new URL context along a single chain (a/s -> ..).
    Path relCase = Files.createDirectories(workDir.resolve("rel-file-url"));
    JarPackager.packageJar(helperDir, relCase.resolve("dep.jar"), null, (String) null);
    JarPackager.packageJar(apiDir, relCase.resolve("bundle.jar"), null, "file:dep.jar");
    assertProtectedManifestDep(relCase, cobolSrc, "bundle.jar", "dep.jar", "file:dep.jar");

    Path aliasCase = Files.createDirectories(workDir.resolve("symlink-contexts"));
    Files.createDirectories(aliasCase.resolve("a"));
    Files.createDirectories(aliasCase.resolve("b"));
    Files.createDirectories(aliasCase.resolve("real"));
    Files.createSymbolicLink(aliasCase.resolve("a/s"), Path.of("../real"));
    Files.createSymbolicLink(aliasCase.resolve("b/s"), Path.of("../real"));
    JarPackager.packageJar(emptyDir, aliasCase.resolve("real/mid.jar"), null, "../dep.jar");
    JarPackager.packageJar(helperDir, aliasCase.resolve("b/dep.jar"), null, (String) null);
    JarPackager.packageJar(
        apiDir, aliasCase.resolve("bundle.jar"), null, "a/s/mid.jar b/s/mid.jar");
    assertProtectedManifestDep(
        aliasCase, cobolSrc, "bundle.jar", "b/dep.jar", "distinct symlink contexts");

    Path encCase = Files.createDirectories(workDir.resolve("encoded-parent"));
    Files.createDirectories(encCase.resolve("real/sub"));
    Files.createSymbolicLink(encCase.resolve("s"), Path.of("real/sub"));
    JarPackager.packageJar(helperDir, encCase.resolve("real/dep.jar"), null, (String) null);
    JarPackager.packageJar(apiDir, encCase.resolve("bundle.jar"), null, "s/%2e%2e/dep.jar");
    assertProtectedManifestDep(
        encCase, cobolSrc, "bundle.jar", "real/dep.jar", "encoded parent traversal");

    Path chainCase = Files.createDirectories(workDir.resolve("repeated-archive-chain"));
    Files.createDirectories(chainCase.resolve("a"));
    Files.createSymbolicLink(chainCase.resolve("a/s"), Path.of(".."));
    JarPackager.packageJar(helperDir, chainCase.resolve("a/dep.jar"), null, (String) null);
    JarPackager.packageJar(apiDir, chainCase.resolve("mid.jar"), null, "a/s/mid.jar ../dep.jar");
    assertProtectedManifestDep(
        chainCase, cobolSrc, "mid.jar", "a/dep.jar", "repeated archive along single chain");

    // 2. Ordinary manifest cycle succeeds for unrelated outputs while protecting cycle archives.
    Path cycleCase = Files.createDirectories(workDir.resolve("ordinary-cycle"));
    Path cycleProg = Files.writeString(cycleCase.resolve("prog.cbl"), cobolSrc);
    Path cycleB = cycleCase.resolve("b.jar");
    JarPackager.packageJar(helperDir, cycleB, null, "a.jar");
    JarPackager.packageJar(apiDir, cycleCase.resolve("a.jar"), null, "b.jar");
    CliResult cycleOk =
        runCli(
            "build",
            "--free",
            "-cp",
            cycleCase.resolve("a.jar").toString(),
            "--jar",
            cycleCase.resolve("out.jar").toString(),
            cycleProg.toString());
    assertEquals(0, cycleOk.exitCode(), cycleOk.stderr());
    CliResult cycleCollide =
        runCli(
            "build",
            "--free",
            "-cp",
            cycleCase.resolve("a.jar").toString(),
            "--jar",
            cycleB.toString(),
            cycleProg.toString());
    assertCleanCliError(cycleCollide, "ordinary cycle collision");
    assertTrue(cycleCollide.stderr().contains("classpath dependency"), cycleCollide.stderr());

    // 3. Branching symlink loop exhausts the expansion budget and fails closed before publishing.
    Path budgetCase = Files.createDirectories(workDir.resolve("budget-loop"));
    Path budgetProg = Files.writeString(budgetCase.resolve("prog.cbl"), cobolSrc);
    Files.createSymbolicLink(budgetCase.resolve("l1"), Path.of("."));
    Files.createSymbolicLink(budgetCase.resolve("l2"), Path.of("."));
    Path budgetJar = budgetCase.resolve("mid.jar");
    JarPackager.packageJar(apiDir, budgetJar, null, "l1/mid.jar l2/mid.jar");
    Path untouchedJar = Files.writeString(budgetCase.resolve("app.jar"), "keep-app");
    CliResult budgetRes =
        runCli(
            "build",
            "--free",
            "-cp",
            budgetJar.toString(),
            "--jar",
            untouchedJar.toString(),
            budgetProg.toString());
    assertCleanCliError(budgetRes, "manifest expansion budget exhausted");
    assertTrue(budgetRes.stderr().contains("manifest Class-Path"), budgetRes.stderr());
    assertEquals("keep-app", Files.readString(untouchedJar));

    // 4. Fragment (dep.jar#more) and localhost (file://localhost/...) URLs protect hard-linked
    // source-only outputs and fail cleanly in compiled modes; with a port and a no-slash directory
    // token forcing ordered compilation, compiled modes also run and protect dep.jar.
    for (String kind : List.of("fragment", "localhost", "localhost-port")) {
      Path urlCase = Files.createDirectories(workDir.resolve("url-" + kind));
      Path urlProg = Files.writeString(urlCase.resolve("prog.cbl"), cobolSrc);
      Path urlDep = urlCase.resolve("dep.jar");
      JarPackager.packageJar(classesDir, urlDep, null, (String) null);
      byte[] urlDepOriginal = Files.readAllBytes(urlDep);
      String rawPath = urlDep.toAbsolutePath().toUri().getRawPath();
      String manifestCp =
          switch (kind) {
            case "fragment" -> "dep.jar#more";
            case "localhost" -> "file://localhost" + rawPath;
            default -> {
              Files.createDirectories(urlCase.resolve("classes"));
              yield "file://localhost:8080" + rawPath + " classes";
            }
          };
      Path bundle = urlCase.resolve("bundle.jar");
      JarPackager.packageJar(emptyDir, bundle, null, manifestCp);

      Path hardLinkedJava = Files.createLink(urlCase.resolve("Prog.java"), urlDep);
      CliResult srcBuild =
          runCli(
              "build",
              "--free",
              "-cp",
              bundle.toString(),
              "-o",
              urlCase.toString(),
              urlProg.toString());
      assertCleanCliError(srcBuild, kind + " source-only hardlink");
      assertTrue(srcBuild.stderr().contains("classpath dependency"), srcBuild.stderr());
      assertArrayEquals(urlDepOriginal, Files.readAllBytes(urlDep));
      Files.delete(hardLinkedJava);

      if (kind.equals("localhost-port")) {
        assertProtectedManifestDep(urlCase, cobolSrc, "bundle.jar", "dep.jar", kind);
        continue;
      }

      Path compileOut = urlCase.resolve("cls-out");
      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "--compile",
              "-cp",
              bundle.toString(),
              "-o",
              compileOut.toString(),
              urlProg.toString()),
          kind + " --compile");
      assertFalse(Files.exists(compileOut));

      Path outJar = urlCase.resolve("out.jar");
      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "-cp",
              bundle.toString(),
              "--jar",
              outJar.toString(),
              urlProg.toString()),
          kind + " --jar");
      assertFalse(Files.exists(outJar));

      assertCleanCliError(
          runCli("run", "--free", "-cp", bundle.toString(), urlProg.toString()), kind + " run");
      assertArrayEquals(urlDepOriginal, Files.readAllBytes(urlDep));
    }
  }

  private void assertProtectedManifestDep(
      Path caseDir, String cobolSrc, String cpJar, String depRel, String label) throws Exception {
    Path prog = Files.writeString(caseDir.resolve("prog.cbl"), cobolSrc, StandardCharsets.UTF_8);
    Path dep = caseDir.resolve(depRel);
    byte[] depOriginal = Files.readAllBytes(dep);
    String cpArg = caseDir.resolve(cpJar).toString();
    CliResult run1 = runCli("run", "--free", "-cp", cpArg, prog.toString());
    assertEquals(0, run1.exitCode(), () -> label + " initial run failed: " + run1.stderr());
    assertEquals("OK", run1.stdout().trim());
    CliResult build =
        runCli("build", "--free", "-cp", cpArg, "--jar", dep.toString(), prog.toString());
    assertCleanCliError(build, label);
    assertTrue(build.stderr().contains("classpath dependency"), build.stderr());
    assertArrayEquals(depOriginal, Files.readAllBytes(dep));
    CliResult run2 = runCli("run", "--free", "-cp", cpArg, prog.toString());
    assertEquals(0, run2.exitCode(), () -> label + " follow-up run failed: " + run2.stderr());
    assertEquals("OK", run2.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void validatesOutputDestinationsAncestorsAndRequiredDirConflictsBeforePublishing(
      @TempDir Path workDir) throws Exception {
    Path src =
        Files.writeString(
            workDir.resolve("prog.cbl"),
            """
            identification division.
            program-id. prog.
            procedure division.
             display "OK".
            """);
    Path secondSrc =
        Files.writeString(
            workDir.resolve("second.cbl"),
            """
            identification division.
            program-id. second-prog.
            procedure division.
             display "TWO".
            """);

    // 1. File-vs-required-directory conflicts: preexisting archive, fresh paths, and reversed
    // runtime-target-as-jar-parent.
    Path existingJar = Files.writeString(workDir.resolve("app.jar"), "important-archive");
    assertCleanCliError(
        runCli(
            "build",
            "--free",
            "--jar",
            existingJar.toString(),
            "--copy-runtime",
            "-o",
            existingJar.toString(),
            src.toString()),
        "--jar app.jar --copy-runtime -o app.jar (existing)");
    assertEquals("important-archive", Files.readString(existingJar));

    Path freshJar = workDir.resolve("fresh.jar");
    for (Path outOpt : List.of(freshJar, freshJar.resolve("sub"))) {
      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "--jar",
              freshJar.toString(),
              "--copy-runtime",
              "-o",
              outOpt.toString(),
              src.toString()),
          "fresh conflict " + outOpt.getFileName());
      assertFalse(Files.exists(freshJar));
    }
    Path revOut = workDir.resolve("rev-out");
    assertCleanCliError(
        runCli(
            "build",
            "--free",
            "--jar",
            revOut.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH).resolve("app.jar").toString(),
            "--copy-runtime",
            "-o",
            revOut.toString(),
            src.toString()),
        "runtime file as jar parent");
    assertFalse(Files.exists(revOut));

    // 2. Empty dir, nonempty dir, and symlink-to-dir at out/cblang-runtime.jar rejected before
    // publishing across --jar, --compile, and source-only builds.
    for (String dirKind : List.of("empty", "nonempty", "symlink")) {
      Path caseDir = Files.createDirectories(workDir.resolve("rt-dir-" + dirKind));
      Path outDir = Files.createDirectories(caseDir.resolve("out"));
      Path rtTarget = outDir.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
      if (dirKind.equals("empty")) {
        Files.createDirectory(rtTarget);
      } else if (dirKind.equals("nonempty")) {
        Files.createDirectory(rtTarget);
        Files.writeString(rtTarget.resolve("marker"), "keep");
      } else {
        Files.createSymbolicLink(rtTarget, Files.createDirectory(caseDir.resolve("real-dir")));
      }
      Path jarTarget = Files.writeString(caseDir.resolve("app.jar"), "old-app");

      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "--jar",
              jarTarget.toString(),
              "--copy-runtime",
              "-o",
              outDir.toString(),
              src.toString()),
          "jar + rt " + dirKind + " dir");
      assertEquals("old-app", Files.readString(jarTarget));
      assertTrue(Files.isDirectory(rtTarget));
      if (dirKind.equals("nonempty")) {
        assertEquals("keep", Files.readString(rtTarget.resolve("marker")));
      }

      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "--compile",
              "--copy-runtime",
              "-o",
              outDir.toString(),
              src.toString()),
          "compile + rt " + dirKind + " dir");
      assertFalse(Files.exists(outDir.resolve("Prog.class")));
      assertTrue(Files.isDirectory(rtTarget));

      assertCleanCliError(
          runCli("build", "--free", "--copy-runtime", "-o", outDir.toString(), src.toString()),
          "source + rt " + dirKind + " dir");
      assertFalse(Files.exists(outDir.resolve("Prog.java")));
      assertTrue(Files.isDirectory(rtTarget));
    }

    // 3. Directory target at --jar (empty & nonempty) and non-directory ancestors (file & dangling
    // symlink) rejected before write.
    Path emptyJarDir = Files.createDirectory(workDir.resolve("empty.jar"));
    Path fullJarDir = Files.createDirectory(workDir.resolve("full.jar"));
    Files.writeString(fullJarDir.resolve("keep.txt"), "stay");
    for (Path dirJar : List.of(emptyJarDir, fullJarDir)) {
      assertCleanCliError(
          runCli("build", "--free", "--jar", dirJar.toString(), src.toString()),
          "--jar directory " + dirJar.getFileName());
      assertTrue(Files.isDirectory(dirJar));
    }
    assertEquals("stay", Files.readString(fullJarDir.resolve("keep.txt")));

    Path blockerFile = Files.writeString(workDir.resolve("blocker"), "file");
    Path danglingLink = Files.createSymbolicLink(workDir.resolve("dangling"), Path.of("missing"));
    for (Path badOut : List.of(blockerFile, danglingLink)) {
      assertCleanCliError(
          runCli(
              "build",
              "--free",
              "--jar",
              existingJar.toString(),
              "--copy-runtime",
              "-o",
              badOut.toString(),
              src.toString()),
          "--jar --copy-runtime bad -o " + badOut.getFileName());
      assertEquals("important-archive", Files.readString(existingJar));
    }
    Path pkgOut = Files.createDirectories(workDir.resolve("pkg-out"));
    Files.createSymbolicLink(pkgOut.resolve("com"), Path.of("missing-com"));
    for (boolean compile : List.of(false, true)) {
      List<String> args = new ArrayList<>(List.of("build", "--free", "--package", "com.demo"));
      if (compile) {
        args.add("--compile");
      }
      args.addAll(List.of("-o", pkgOut.toString(), src.toString(), secondSrc.toString()));
      assertCleanCliError(
          runCli(args.toArray(String[]::new)), "dangling package ancestor compile=" + compile);
      assertFalse(Files.exists(workDir.resolve("missing-com")));
    }

    // 4. Legitimate replacement control: rebuilding over regular files succeeds and runs.
    Path legitDir = Files.createDirectories(workDir.resolve("legit-replace"));
    Path legitOut = Files.createDirectories(legitDir.resolve("out"));
    Path legitJar = Files.writeString(legitDir.resolve("app.jar"), "stale-jar");
    Files.writeString(legitOut.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH), "stale-rt");
    CliResult legitRes =
        runCli(
            "build",
            "--free",
            "--jar",
            legitJar.toString(),
            "--copy-runtime",
            "-o",
            legitOut.toString(),
            src.toString());
    assertEquals(0, legitRes.exitCode(), legitRes.stderr());
    CliResult legitRun = spawnJavaJar(legitDir, legitJar);
    assertEquals(0, legitRun.exitCode(), legitRun.stderr());
    assertEquals("OK", legitRun.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void protectsDecomposedUnicodeAndRuntimeOnlyDirectoryClasses(@TempDir Path workDir)
      throws Exception {
    // 1. URL-to-Path preserves NFD/NFC spelling and unnormalized '..' without NFC normalization.
    String nfdJarName = "de\u0301p.jar";
    String nfcJarName = "d\u00e9p.jar";
    String nfdDirName = "de\u0301p";
    boolean fsPreservesNfd = Path.of(nfdJarName).toString().equals(nfdJarName);

    Path decodedPercentNfd =
        ClasspathResolver.toLocalFilePath(URI.create("file:/tmp/de%CC%81p.jar").toURL());
    Path decodedRawNfd =
        ClasspathResolver.toLocalFilePath(new URI("file", "", "/tmp/" + nfdJarName, null).toURL());
    Path decodedNfc =
        ClasspathResolver.toLocalFilePath(URI.create("file:/tmp/d%C3%A9p.jar").toURL());
    Path decodedParent =
        ClasspathResolver.toLocalFilePath(URI.create("file:/tmp/s/%2e%2e/de%CC%81p.jar").toURL());
    Path decodedLocalhost =
        ClasspathResolver.toLocalFilePath(
            URI.create("file://localhost/tmp/de%CC%81p.jar#frag").toURL());
    assertNotNull(decodedPercentNfd);
    assertNotNull(decodedRawNfd);
    assertNotNull(decodedNfc);
    assertEquals(Path.of("/tmp/s/../" + nfdJarName), decodedParent);
    assertEquals(decodedPercentNfd, decodedLocalhost);
    if (fsPreservesNfd) {
      assertEquals("/tmp/" + nfdJarName, decodedPercentNfd.toString());
      assertEquals("/tmp/" + nfdJarName, decodedRawNfd.toString());
      assertEquals("/tmp/" + nfcJarName, decodedNfc.toString());
    }
    assertEquals(
        Path.of("/tmp/a"),
        ClasspathResolver.toLocalFilePath(URI.create("file://localhost:123/tmp/a").toURL()));
    assertEquals(
        Path.of("/tmp/a"),
        ClasspathResolver.toLocalFilePath(URI.create("file://abc@localhost/tmp/a").toURL()));
    assertEquals(
        Path.of("/tmp/a"),
        ClasspathResolver.toLocalFilePath(URI.create("file://:123/tmp/a").toURL()));
    assertEquals(
        Path.of("/tmp/a"),
        ClasspathResolver.toLocalFilePath(URI.create("file://abc@/tmp/a").toURL()));
    assertNull(ClasspathResolver.toLocalFilePath(URI.create("file://other:123/tmp/a").toURL()));
    assertNull(ClasspathResolver.toLocalFilePath(URI.create("file://abc@other/tmp/a").toURL()));

    // Shared fixture: q.Api calls runtime-only q.Helper.text().
    Path libDir = Files.createDirectories(workDir.resolve("lib"));
    CompileResult compiled =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "q",
                    "Api",
                    "package q; public class Api { public static String text() { return"
                        + " Helper.text(); } }"),
                new GeneratedJava(
                    "q",
                    "Helper",
                    "package q; public class Helper { public static String text() { return"
                        + " \"OK\"; } }")),
            libDir,
            List.of());
    assertTrue(compiled.success(), () -> "Compile failed: " + compiled.diagnostics());
    Path apiClass = libDir.resolve("q/Api.class");
    Path helperClass = libDir.resolve("q/Helper.class");
    byte[] apiOriginal = Files.readAllBytes(apiClass);
    byte[] helperOriginal = Files.readAllBytes(helperClass);
    Path apiOnly = Files.createDirectories(workDir.resolve("api-only"));
    Files.createDirectories(apiOnly.resolve("q"));
    Files.copy(apiClass, apiOnly.resolve("q/Api.class"));
    Path helperOnly = Files.createDirectories(workDir.resolve("helper-only"));
    Files.createDirectories(helperOnly.resolve("q"));
    Files.copy(helperClass, helperOnly.resolve("q/Helper.class"));

    String progTemplate =
        """
        identification division.
        program-id. %s.
        environment division.
        configuration section.
        repository.
         class api-cls is "q.Api".
        data division.
        working-storage section.
        01 res pic xx.
        procedure division.
         invoke api-cls "text" returning res
         display res.
        """;
    String progCobol = progTemplate.formatted("prog");
    Path progSrc = Files.writeString(workDir.resolve("prog.cbl"), progCobol);
    Path helperProg =
        Files.writeString(workDir.resolve("helper.cbl"), progTemplate.formatted("helper"));
    Path secondSrc =
        Files.writeString(
            workDir.resolve("second.cbl"),
            """
            identification division.
            program-id. second-prog.
            procedure division.
             display "SECOND".
            """);

    // 2. Manifest NFD archives (percent-encoded & raw NFD) and manifest NFD directory root.
    for (String token : List.of("de%CC%81p.jar", nfdJarName)) {
      Path caseDir =
          Files.createDirectories(workDir.resolve(token.contains("%") ? "pct-nfd" : "raw-nfd"));
      JarPackager.packageJar(helperOnly, caseDir.resolve(nfdJarName), null, (String) null);
      JarPackager.packageJar(apiOnly, caseDir.resolve("bundle.jar"), null, token);
      assertProtectedManifestDep(caseDir, progCobol, "bundle.jar", nfdJarName, token);
      Path nfcSibling = caseDir.resolve(nfcJarName);
      if (fsPreservesNfd && !Files.exists(nfcSibling)) {
        CliResult nfcBuild =
            runCli(
                "build",
                "--free",
                "-cp",
                caseDir.resolve("bundle.jar").toString(),
                "--jar",
                nfcSibling.toString(),
                caseDir.resolve("prog.cbl").toString());
        assertEquals(0, nfcBuild.exitCode(), nfcBuild.stderr());
      }
    }

    Path nfdDirCase = Files.createDirectories(workDir.resolve("nfd-dir"));
    Path nfdRoot = Files.createDirectories(nfdDirCase.resolve(nfdDirName));
    Files.createDirectories(nfdRoot.resolve("q"));
    Path nfdApi = Files.copy(apiClass, nfdRoot.resolve("q/Api.class"));
    Path nfdHelper = Files.copy(helperClass, nfdRoot.resolve("q/Helper.class"));
    JarPackager.packageJar(apiOnly, nfdDirCase.resolve("bundle.jar"), null, "de%CC%81p/");
    assertProtectedManifestDep(
        nfdDirCase, progCobol, "bundle.jar", nfdDirName + "/q/Helper.class", "manifest NFD dir");
    for (Path target : List.of(nfdApi, nfdHelper)) {
      Path link = Files.createLink(nfdDirCase.resolve("Prog.java"), target);
      CliResult res =
          runCli(
              "build",
              "--free",
              "-cp",
              nfdRoot.toString(),
              "-o",
              nfdDirCase.toString(),
              progSrc.toString());
      assertCleanCliError(res, "direct NFD dir hardlink " + target.getFileName());
      assertTrue(res.stderr().contains("classpath dependency"), res.stderr());
      Files.delete(link);
    }
    assertArrayEquals(apiOriginal, Files.readAllBytes(nfdApi));
    assertArrayEquals(helperOriginal, Files.readAllBytes(nfdHelper));

    // 3. Explicit & manifest directory roots protect runtime-only Helper.class across all outputs.
    CliResult runBefore = runCli("run", "--free", "-cp", libDir.toString(), helperProg.toString());
    assertEquals(0, runBefore.exitCode(), runBefore.stderr());
    assertEquals("OK", runBefore.stdout().trim());

    CliResult compileDirect =
        runCli(
            "build",
            "--free",
            "-cp",
            libDir.toString(),
            "--compile",
            "--package",
            "q",
            "-o",
            libDir.toString(),
            secondSrc.toString(),
            helperProg.toString());
    assertCleanCliError(compileDirect, "direct --compile over runtime-only class");
    assertTrue(compileDirect.stderr().contains("classpath dependency"), compileDirect.stderr());
    assertFalse(Files.exists(libDir.resolve("q/SecondProg.class")));

    Path jarSym = Files.createSymbolicLink(workDir.resolve("sym.jar"), helperClass);
    Path jarHard = Files.createLink(workDir.resolve("hard.jar"), helperClass);
    for (Path jarOut : List.of(helperClass, jarSym, jarHard)) {
      CliResult jarRes =
          runCli(
              "build",
              "--free",
              "-cp",
              libDir.toString(),
              "--jar",
              jarOut.toString(),
              progSrc.toString());
      assertCleanCliError(jarRes, "--jar " + jarOut.getFileName());
      assertTrue(jarRes.stderr().contains("classpath dependency"), jarRes.stderr());
    }

    for (boolean hard : List.of(false, true)) {
      String tag = hard ? "hard" : "sym";
      Path out = Files.createDirectories(workDir.resolve("alias-" + tag));
      Path javaAlias = out.resolve("Prog.java");
      Path clsAlias = out.resolve("Prog.class");
      Path rtAlias = out.resolve(JarPackager.DEFAULT_RUNTIME_CLASS_PATH);
      if (hard) {
        Files.createLink(javaAlias, helperClass);
        Files.createLink(clsAlias, helperClass);
        Files.createLink(rtAlias, helperClass);
      } else {
        Files.createSymbolicLink(javaAlias, helperClass);
        Files.createSymbolicLink(clsAlias, helperClass);
        Files.createSymbolicLink(rtAlias, helperClass);
      }
      for (String[] extra : new String[][] {{}, {"--compile"}, {"--copy-runtime"}}) {
        List<String> args = new ArrayList<>(List.of("build", "--free", "-cp", libDir.toString()));
        args.addAll(List.of(extra));
        args.addAll(List.of("-o", out.toString(), secondSrc.toString(), progSrc.toString()));
        CliResult res = runCli(args.toArray(String[]::new));
        assertCleanCliError(res, tag + " " + Arrays.toString(extra));
        assertTrue(res.stderr().contains("classpath dependency"), res.stderr());
      }
      assertFalse(Files.exists(out.resolve("SecondProg.java")));
      assertFalse(Files.exists(out.resolve("SecondProg.class")));
    }

    // Manifest Class-Path directory via encoded parent traversal over symlink.
    Path travCase = Files.createDirectories(workDir.resolve("manifest-dir-trav"));
    Files.createDirectories(travCase.resolve("real/sub"));
    Files.createSymbolicLink(travCase.resolve("s"), Path.of("real/sub"));
    Path travLib = Files.createDirectories(travCase.resolve("real/lib"));
    Files.createDirectories(travLib.resolve("q"));
    Path travHelper = Files.copy(helperClass, travLib.resolve("q/Helper.class"));
    Path travBundle = travCase.resolve("bundle.jar");
    JarPackager.packageJar(apiOnly, travBundle, null, "s/%2e%2e/lib/");
    CliResult travCompile =
        runCli(
            "build",
            "--free",
            "-cp",
            travBundle.toString(),
            "--compile",
            "--package",
            "q",
            "-o",
            travLib.toString(),
            helperProg.toString());
    assertCleanCliError(travCompile, "manifest traversal dir --compile");
    assertTrue(travCompile.stderr().contains("classpath dependency"), travCompile.stderr());
    assertArrayEquals(helperOriginal, Files.readAllBytes(travHelper));

    // Bounded fail-closed check: oversized/uninspectable 0xCAFEBABE output cannot be overwritten.
    Path hugeClassLike = workDir.resolve("huge.jar");
    byte[] badClassBytes = new byte[12 + 200 * (3 + 3000)];
    badClassBytes[0] = (byte) 0xCA;
    badClassBytes[1] = (byte) 0xFE;
    badClassBytes[2] = (byte) 0xBA;
    badClassBytes[3] = (byte) 0xBE;
    badClassBytes[7] = 65; // major version 65
    badClassBytes[8] = (byte) (201 >>> 8);
    badClassBytes[9] = (byte) 201;
    int off = 10;
    for (int i = 0; i < 200; i++) {
      badClassBytes[off++] = 1; // CONSTANT_Utf8
      badClassBytes[off++] = (byte) (3000 >>> 8);
      badClassBytes[off++] = (byte) 3000;
      Arrays.fill(badClassBytes, off, off + 3000, (byte) 'a');
      off += 3000;
    }
    Files.write(hugeClassLike, badClassBytes);
    assertEquals(
        ClassFileInspector.Uninspectable.INSTANCE, ClassFileInspector.inspect(hugeClassLike));
    CliResult hugeJarRes =
        runCli(
            "build",
            "--free",
            "-cp",
            libDir.toString(),
            "--jar",
            hugeClassLike.toString(),
            progSrc.toString());
    assertCleanCliError(hugeJarRes, "bounded fail-closed on uninspectable class-like output");
    assertTrue(hugeJarRes.stderr().contains("classpath dependency"), hugeJarRes.stderr());
    assertEquals(badClassBytes.length, Files.size(hugeClassLike));

    CliResult runAfter = runCli("run", "--free", "-cp", libDir.toString(), helperProg.toString());
    assertEquals(0, runAfter.exitCode(), runAfter.stderr());
    assertEquals("OK", runAfter.stdout().trim());
    assertArrayEquals(helperOriginal, Files.readAllBytes(helperClass));

    // 4. Positive/negative -cp . controls: generated rebuilds pass; aliases & plain classes fail.
    Path dotWork = Files.createDirectories(workDir.resolve("dot-rebuild"));
    Files.createDirectories(dotWork.resolve("q"));
    Files.copy(apiClass, dotWork.resolve("q/Api.class"));
    Files.copy(helperClass, dotWork.resolve("q/Helper.class"));
    Files.copy(progSrc, dotWork.resolve("prog.cbl"));
    for (int round = 1; round <= 2; round++) {
      for (String[] extra : new String[][] {{"--compile"}, {}, {"--jar", "app.jar"}}) {
        List<String> args = new ArrayList<>(List.of("build", "--free", "-cp", "."));
        args.addAll(List.of(extra));
        args.add("prog.cbl");
        CliResult res = spawnMainJvm(dotWork, null, args.toArray(String[]::new));
        assertEquals(0, res.exitCode(), "round " + round + ": " + res.stderr());
      }
    }

    Path aliasOut = Files.createDirectories(workDir.resolve("cbl-alias-out"));
    Files.createLink(aliasOut.resolve("Prog.class"), dotWork.resolve("Prog.class"));
    CliResult aliasRes =
        runCli(
            "build",
            "--free",
            "-cp",
            dotWork.toString(),
            "--compile",
            "-o",
            aliasOut.toString(),
            dotWork.resolve("prog.cbl").toString());
    assertCleanCliError(aliasRes, "hardlink alias to prior generated class");
    assertTrue(aliasRes.stderr().contains("classpath dependency"), aliasRes.stderr());

    CompileResult plainUtil =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "", "PlainUtil", "public class PlainUtil { public static int v() { return 1; } }"),
            dotWork);
    assertTrue(plainUtil.success(), () -> "PlainUtil compile failed: " + plainUtil.diagnostics());
    byte[] plainOriginal = Files.readAllBytes(dotWork.resolve("PlainUtil.class"));
    Files.writeString(
        dotWork.resolve("plain-util.cbl"),
        """
        identification division.
        program-id. plain-util.
        procedure division.
         display "PLAIN".
        """);
    CliResult overwritePlain =
        spawnMainJvm(dotWork, null, "build", "--free", "-cp", ".", "--compile", "plain-util.cbl");
    assertCleanCliError(overwritePlain, "overwrite plain Java class under -cp .");
    assertTrue(overwritePlain.stderr().contains("classpath dependency"), overwritePlain.stderr());
    assertArrayEquals(plainOriginal, Files.readAllBytes(dotWork.resolve("PlainUtil.class")));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rebuildsLargeGeneratedClassWithDirectoryClasspaths(@TempDir Path workDir) throws Exception {
    Path libDir = Files.createDirectories(workDir.resolve("lib"));
    Path outDir = Files.createDirectories(workDir.resolve("out"));
    Path src = workDir.resolve("demo.cbl");

    StringBuilder cbl =
        new StringBuilder(
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. DEMO.
            PROCEDURE DIVISION.
                DISPLAY "Demo".
                DISPLAY "java/lang/Object".
                DISPLAY "run".
                DISPLAY "()V".
            """);
    String padding = "x".repeat(3500);
    for (int i = 0; i < 160; i++) {
      cbl.append("    DISPLAY \"").append(i).append(padding).append("\".\n");
    }
    cbl.append("    STOP RUN.\n");
    Files.writeString(src, cbl.toString(), StandardCharsets.UTF_8);

    Path demoClass = outDir.resolve("Demo.class");
    for (Path cpDir : List.of(libDir, libDir, outDir)) {
      CliResult res =
          runCli(
              "build",
              "--free",
              "--compile",
              "-cp",
              cpDir.toString(),
              "-o",
              outDir.toString(),
              src.toString());
      assertEquals(0, res.exitCode(), res.stderr());
      assertTrue(Files.size(demoClass) > 512 * 1024, "expected >512 KiB class file");
      assertEquals(
          new ClassFileInspector.Parsed("Demo", true), ClassFileInspector.inspect(demoClass));
    }

    Path aliasOut = Files.createDirectories(workDir.resolve("alias-out"));
    Files.createLink(aliasOut.resolve("Demo.class"), demoClass);
    CliResult aliasRes =
        runCli(
            "build",
            "--free",
            "--compile",
            "-cp",
            outDir.toString(),
            "-o",
            aliasOut.toString(),
            src.toString());
    assertCleanCliError(aliasRes, "hardlink alias to large generated class");
    assertTrue(aliasRes.stderr().contains("classpath dependency"), aliasRes.stderr());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void preservesSymlinkedClasspathUrlContextAcrossPackagingPreflightAndLibDirs(
      @TempDir Path workDir) throws Exception {
    Path realDir = Files.createDirectories(workDir.resolve("real"));
    Path libDir = Files.createDirectories(workDir.resolve("lib"));
    Path projIncDir = Files.createDirectories(workDir.resolve("proj/inc"));
    Path projLibDir = Files.createDirectories(workDir.resolve("proj/lib"));

    Path emptyClasses = Files.createDirectories(workDir.resolve("empty-classes"));
    JarPackager.packageJar(emptyClasses, realDir.resolve("base.jar"), null, "sub/dep.jar");

    Path realDepJar = Files.createDirectories(realDir.resolve("sub")).resolve("dep.jar");
    Path libDepJar = Files.createDirectories(libDir.resolve("sub")).resolve("dep.jar");
    Path projDepJar = Files.createDirectories(projLibDir.resolve("sub")).resolve("dep.jar");
    packageApiValJar(workDir.resolve("build-77"), realDepJar, 77);
    packageApiValJar(workDir.resolve("build-42"), libDepJar, 42);
    packageApiValJar(workDir.resolve("build-99"), projDepJar, 99);

    Files.createSymbolicLink(libDir.resolve("base.jar"), Path.of("../real/base.jar"));
    Files.createSymbolicLink(projLibDir.resolve("base.jar"), Path.of("../../real/base.jar"));
    Files.createSymbolicLink(workDir.resolve("link"), projIncDir);

    Files.writeString(
        workDir.resolve("prog.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SYM-CP-PROG.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "p.Api".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-V PIC 99.
        PROCEDURE DIVISION.
            INVOKE API "val" RETURNING WS-V.
            DISPLAY WS-V.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 1. Explicit -cp preserves symlink URL context in manifest and executes 42 (not 77).
    assertSymlinkedJarBuildAndRun(
        workDir,
        "dist/explicit.jar",
        "../lib/base.jar",
        "42",
        "build",
        "--free",
        "--no-config",
        "-cp",
        "lib/base.jar",
        "--jar",
        "dist/explicit.jar",
        "--copy-runtime",
        "prog.cbl");
    CliResult directRunDual =
        spawnMainJvm(
            workDir, null, "run", "--free", "--no-config", "-cp", "lib/base.jar", "prog.cbl");
    assertEquals(0, directRunDual.exitCode(), () -> "direct run failed: " + directRunDual.stderr());
    assertEquals("42", directRunDual.stdout().trim());

    // Preflight protects lib/sub/dep.jar reached via lib/base.jar's relative manifest Class-Path.
    byte[] libDepBytes = Files.readAllBytes(libDepJar);
    CliResult depCollision =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "-cp",
            "lib/base.jar",
            "--jar",
            "lib/sub/dep.jar",
            "prog.cbl");
    assertCleanCliError(depCollision, "symlinked manifest dep collision");
    assertTrue(depCollision.stderr().contains("classpath dependency"), depCollision.stderr());
    assertArrayEquals(libDepBytes, Files.readAllBytes(libDepJar));

    // 2. Scanned libraries.lib-dirs preserves symlink URL context for packaging and execution.
    Files.writeString(
        workDir.resolve("cblang.toml"),
        """
        [project]
        name = "sym-libdirs"
        sources = ["prog.cbl"]
        entrypoint = "prog.cbl"

        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["lib"]
        """,
        StandardCharsets.UTF_8);
    assertSymlinkedJarBuildAndRun(
        workDir,
        "dist/libdirs.jar",
        "../lib/base.jar",
        "42",
        "build",
        "--jar",
        "dist/libdirs.jar",
        "--copy-runtime");

    // 3. Symlink/.. (including a missing canceled component) resolves link/.. physically to proj/
    // without dereferencing proj/lib/base.jar to real/base.jar (99 vs 42 vs 77).
    assertSymlinkedJarBuildAndRun(
        workDir,
        "dist/link.jar",
        "../proj/lib/base.jar",
        "99",
        "build",
        "--free",
        "--no-config",
        "-cp",
        "link/../unused/../lib/base.jar",
        "--jar",
        "dist/link.jar",
        "--copy-runtime",
        "prog.cbl");

    // 4. Removing real/sub/dep.jar still builds and runs cleanly via lib/base.jar ->
    // lib/sub/dep.jar.
    Files.delete(realDepJar);
    assertSymlinkedJarBuildAndRun(
        workDir,
        "dist/only-lib.jar",
        "../lib/base.jar",
        "42",
        "build",
        "--free",
        "--no-config",
        "-cp",
        "lib/base.jar",
        "--jar",
        "dist/only-lib.jar",
        "--copy-runtime",
        "prog.cbl");
    CliResult directRunOnlyLib =
        spawnMainJvm(
            workDir, null, "run", "--free", "--no-config", "-cp", "lib/base.jar", "prog.cbl");
    assertEquals(
        0, directRunOnlyLib.exitCode(), () -> "direct run failed: " + directRunOnlyLib.stderr());
    assertEquals("42", directRunOnlyLib.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rebasesSharedOutputDirectoryAliasesInJarManifestWithoutLosingSuffixOrOutputSymlinks(
      @TempDir Path workDir) throws Exception {
    Path prog =
        Files.writeString(
            workDir.resolve("prog.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. ALIAS-DIST-PROG.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS API IS "p.Api".
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-V PIC 99.
            PROCEDURE DIVISION.
                INVOKE API "val" RETURNING WS-V.
                DISPLAY WS-V.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    // 1. Shared output-directory alias: alias -> real; manifest encodes lib/dep.jar, not
    // ../alias/lib/dep.jar, so retargeting alias and moving real/ as a unit both run 42.
    Path realDir = Files.createDirectories(workDir.resolve("real"));
    Path otherDir = Files.createDirectories(workDir.resolve("other"));
    packageApiValJar(workDir.resolve("cls-42"), realDir.resolve("lib/dep.jar"), 42);
    packageApiValJar(workDir.resolve("cls-77"), otherDir.resolve("lib/dep.jar"), 77);
    Path alias = Files.createSymbolicLink(workDir.resolve("alias"), realDir);

    CliResult buildShared =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/app.jar",
            "--copy-runtime",
            "-cp",
            "alias/lib/dep.jar",
            prog.getFileName().toString());
    assertEquals(0, buildShared.exitCode(), buildShared.stderr());
    try (JarFile jf = new JarFile(realDir.resolve("app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " lib/dep.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    CliResult runInitial = spawnJavaJar(workDir, alias.resolve("app.jar"));
    assertEquals(0, runInitial.exitCode(), runInitial.stderr());
    assertEquals("42", runInitial.stdout().trim());

    Files.delete(alias);
    Files.createSymbolicLink(alias, otherDir);
    CliResult runAfterRetarget = spawnJavaJar(workDir, realDir.resolve("app.jar"));
    assertEquals(0, runAfterRetarget.exitCode(), runAfterRetarget.stderr());
    assertEquals("42", runAfterRetarget.stdout().trim());

    Files.delete(alias);
    Path deployedDir = Files.move(realDir, workDir.resolve("deployed"));
    CliResult runAfterMove = spawnJavaJar(workDir, deployedDir.resolve("app.jar"));
    assertEquals(0, runAfterMove.exitCode(), runAfterMove.stderr());
    assertEquals("42", runAfterMove.stdout().trim());

    // 2. Shared parent alias with sibling subdirs preserves a symlinked suffix (base.jar's own
    // relative Class-Path: sub/dep.jar) while dropping the shared build-time alias.
    Path extDir = Files.createDirectories(workDir.resolve("ext"));
    Path emptyClasses = Files.createDirectories(workDir.resolve("empty-classes"));
    Path extBaseJar = extDir.resolve("base.jar");
    JarPackager.packageJar(emptyClasses, extBaseJar, null, "sub/dep.jar");
    packageApiValJar(workDir.resolve("cls-ext-77"), extDir.resolve("sub/dep.jar"), 77);

    Path treeReal = Files.createDirectories(workDir.resolve("tree-real"));
    Files.createDirectories(treeReal.resolve("dist"));
    Path treeLib = Files.createDirectories(treeReal.resolve("lib"));
    packageApiValJar(workDir.resolve("cls-tree-42"), treeLib.resolve("sub/dep.jar"), 42);
    Files.createSymbolicLink(treeLib.resolve("base.jar"), extBaseJar);
    Path treeAlias = Files.createSymbolicLink(workDir.resolve("tree-alias"), treeReal);

    CliResult buildSibling =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "tree-alias/dist/app.jar",
            "--copy-runtime",
            "-cp",
            "tree-alias/lib/base.jar",
            prog.getFileName().toString());
    assertEquals(0, buildSibling.exitCode(), buildSibling.stderr());
    try (JarFile jf = new JarFile(treeReal.resolve("dist/app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../lib/base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    Files.delete(treeAlias);
    Path treeDeployed = Files.move(treeReal, workDir.resolve("tree-deployed"));
    CliResult runTreeDeployed = spawnJavaJar(workDir, treeDeployed.resolve("dist/app.jar"));
    assertEquals(0, runTreeDeployed.exitCode(), runTreeDeployed.stderr());
    assertEquals("42", runTreeDeployed.stdout().trim());

    // 3. Output file symlink to a different directory must keep manifest relativity anchored at
    // the physical JAR parent rather than collapsing through rawJarParent.
    Path linkCase = Files.createDirectories(workDir.resolve("link-out"));
    Path linkReal = Files.createDirectories(linkCase.resolve("real"));
    Path linkElsewhere = Files.createDirectories(linkCase.resolve("elsewhere"));
    packageApiValJar(workDir.resolve("cls-link-42"), linkReal.resolve("lib/dep.jar"), 42);
    Files.createSymbolicLink(linkReal.resolve("app.jar"), Path.of("../elsewhere/app.jar"));
    Files.createSymbolicLink(linkCase.resolve("alias"), linkReal);

    CliResult buildOutputLink =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "link-out/alias/app.jar",
            "--copy-runtime",
            "-cp",
            "link-out/alias/lib/dep.jar",
            prog.getFileName().toString());
    assertEquals(0, buildOutputLink.exitCode(), buildOutputLink.stderr());
    try (JarFile jf = new JarFile(linkElsewhere.resolve("app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../alias/lib/dep.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    CliResult runOutputLink = spawnJavaJar(workDir, linkElsewhere.resolve("app.jar"));
    assertEquals(0, runOutputLink.exitCode(), runOutputLink.stderr());
    assertEquals("42", runOutputLink.stdout().trim());

    // 4. Nested manifest Class-Path traversal above a shared output alias keeps the original
    // lookup path so run and java -jar (via alias and real path) resolve the same dependency.
    Path nested = Files.createDirectories(workDir.resolve("nested-alias"));
    Path nestedReal = Files.createDirectories(nested.resolve("real"));
    Path nestedLib = Files.createDirectories(nestedReal.resolve("lib"));
    Path nestedAlias = Files.createSymbolicLink(nested.resolve("alias"), Path.of("real/lib"));
    Path nestedBase = nestedLib.resolve("base.jar");
    JarPackager.packageJar(emptyClasses, nestedBase, null, "../dep.jar");
    packageApiValJar(workDir.resolve("cls-nested-42"), nested.resolve("dep.jar"), 42);
    packageApiValJar(workDir.resolve("cls-nested-77"), nestedReal.resolve("dep.jar"), 77);

    CliResult nestedRun =
        spawnMainJvm(
            nested, null, "run", "--free", "--no-config", "-cp", "alias/base.jar", prog.toString());
    assertEquals(0, nestedRun.exitCode(), nestedRun.stderr());
    assertEquals("42", nestedRun.stdout().trim());

    CliResult nestedBuild =
        spawnMainJvm(
            nested,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/app.jar",
            "--copy-runtime",
            "-cp",
            "alias/base.jar",
            prog.toString());
    assertEquals(0, nestedBuild.exitCode(), nestedBuild.stderr());
    try (JarFile jf = new JarFile(nestedLib.resolve("app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../../alias/base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    for (Path jarPath : List.of(nestedAlias.resolve("app.jar"), nestedLib.resolve("app.jar"))) {
      CliResult runNested = spawnJavaJar(nested, jarPath);
      assertEquals(0, runNested.exitCode(), runNested.stderr());
      assertEquals("42", runNested.stdout().trim());
    }

    // 4b. Multi-hop child and encoded-traversal child diverging above the alias keep alias/.
    Path multiBase = nestedLib.resolve("multi-base.jar");
    JarPackager.packageJar(emptyClasses, multiBase, null, "child.jar");
    JarPackager.packageJar(emptyClasses, nestedLib.resolve("child.jar"), null, "../dep.jar");
    CliResult multiBuild =
        spawnMainJvm(
            nested,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/multi-app.jar",
            "--copy-runtime",
            "-cp",
            "alias/multi-base.jar",
            prog.toString());
    assertEquals(0, multiBuild.exitCode(), multiBuild.stderr());
    try (JarFile jf = new JarFile(nestedLib.resolve("multi-app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../../alias/multi-base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    for (Path jarPath :
        List.of(nestedAlias.resolve("multi-app.jar"), nestedLib.resolve("multi-app.jar"))) {
      CliResult runMulti = spawnJavaJar(nested, jarPath);
      assertEquals(0, runMulti.exitCode(), runMulti.stderr());
      assertEquals("42", runMulti.stdout().trim());
    }

    Path simpleProg =
        Files.writeString(
            nested.resolve("simple.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SIMPLE-PROG.
            PROCEDURE DIVISION.
                DISPLAY "OK".
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    Path encBase = nestedLib.resolve("enc-base.jar");
    JarPackager.packageJar(emptyClasses, encBase, null, "%2e%2e/mid.jar");
    JarPackager.packageJar(emptyClasses, nestedReal.resolve("mid.jar"), null, "../../leaf.jar");
    packageApiValJar(workDir.resolve("cls-leaf-42"), nested.resolve("leaf.jar"), 42);
    packageApiValJar(workDir.resolve("cls-leaf-77"), nestedReal.resolve("leaf.jar"), 77);
    // Use simpleProg because javac normalizes Class-Path JAR paths differently from URLClassLoader.
    CliResult encBuild =
        spawnMainJvm(
            nested,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/enc-app.jar",
            "--copy-runtime",
            "-cp",
            "alias/enc-base.jar",
            simpleProg.toString());
    assertEquals(0, encBuild.exitCode(), encBuild.stderr());
    try (JarFile jf = new JarFile(nestedLib.resolve("enc-app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../../alias/enc-base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    CliResult runEnc = spawnJavaJar(nested, nestedAlias.resolve("enc-app.jar"));
    assertEquals(0, runEnc.exitCode(), runEnc.stderr());
    assertEquals("OK", runEnc.stdout().trim());

    // 4c. Runtime-copy variant: ../cblang-runtime.jar with -o real must not collide with the
    // copied runtime JAR or switch dependencies.
    Path rtCase = Files.createDirectories(workDir.resolve("nested-rt"));
    Path rtReal = Files.createDirectories(rtCase.resolve("real"));
    Path rtLib = Files.createDirectories(rtReal.resolve("lib"));
    Path rtAlias = Files.createSymbolicLink(rtCase.resolve("alias"), Path.of("real/lib"));
    JarPackager.packageJar(emptyClasses, rtLib.resolve("base.jar"), null, "../cblang-runtime.jar");
    packageApiValJar(workDir.resolve("cls-rt-42"), rtCase.resolve("cblang-runtime.jar"), 42);
    CliResult rtBuild =
        spawnMainJvm(
            rtCase,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/app.jar",
            "--copy-runtime",
            "-o",
            "real",
            "-cp",
            "alias/base.jar",
            prog.toString());
    assertEquals(0, rtBuild.exitCode(), rtBuild.stderr());
    try (JarFile jf = new JarFile(rtLib.resolve("app.jar").toFile())) {
      assertEquals(
          "../cblang-runtime.jar ../../alias/base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    for (Path jarPath : List.of(rtAlias.resolve("app.jar"), rtLib.resolve("app.jar"))) {
      CliResult runRt = spawnJavaJar(rtCase, jarPath);
      assertEquals(0, runRt.exitCode(), runRt.stderr());
      assertEquals("42", runRt.stdout().trim());
    }

    // 4d. Nonexisting diverging nested target preserves alias/ lookup path.
    Path missingBase = nestedLib.resolve("missing-base.jar");
    JarPackager.packageJar(emptyClasses, missingBase, null, "../later-dep.jar");
    CliResult missingBuild =
        spawnMainJvm(
            nested,
            null,
            "build",
            "--free",
            "--no-config",
            "--jar",
            "alias/missing-app.jar",
            "--copy-runtime",
            "-cp",
            "alias/missing-base.jar",
            simpleProg.toString());
    assertEquals(0, missingBuild.exitCode(), missingBuild.stderr());
    try (JarFile jf = new JarFile(nestedLib.resolve("missing-app.jar").toFile())) {
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH + " ../../alias/missing-base.jar",
          jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH));
    }
    CliResult runMissing = spawnJavaJar(nested, nestedAlias.resolve("missing-app.jar"));
    assertEquals(0, runMissing.exitCode(), runMissing.stderr());
    assertEquals("OK", runMissing.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void rebasesEmbeddedConfigLoadedThroughProjectRootAlias(@TempDir Path workDir) throws Exception {
    Path projDir = Files.createDirectory(workDir.resolve("proj")).toRealPath();
    Path cfgDir = Files.createDirectory(projDir.resolve("cfg"));
    Path projectLink = Files.createSymbolicLink(workDir.resolve("project-link"), projDir);

    Files.writeString(
        cfgDir.resolve("project.toml"),
        """
        [compiler]
        format = "free"

        [runtime.files]
        INPUTDD = "input.dat"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(cfgDir.resolve("input.dat"), "CORRECT\n", StandardCharsets.UTF_8);
    Files.writeString(projDir.resolve("input.dat"), "WRONG\n", StandardCharsets.UTF_8);
    Files.writeString(
        projDir.resolve("prog.cbl"),
        """
        identification division.
        program-id. alias-cfg.
        environment division.
        input-output section.
        file-control.
         select inp assign to INPUTDD organization is line sequential.
        data division.
        file section.
        fd inp.
        01 rec pic x(16).
        procedure division.
         open input inp read inp display rec close inp stop run.
        """,
        StandardCharsets.UTF_8);

    String aliasedCfg = projectLink.resolve("cfg/project.toml").toAbsolutePath().toString();
    CliResult runRes = spawnMainJvm(projDir, null, "run", "--config", aliasedCfg, "prog.cbl");
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals("CORRECT", runRes.stdout().trim());

    CliResult jarBuild =
        spawnMainJvm(
            projDir,
            null,
            "build",
            "--config",
            aliasedCfg,
            "--jar",
            "app.jar",
            "--copy-runtime",
            "prog.cbl");
    assertEquals(0, jarBuild.exitCode(), jarBuild.stderr());
    try (JarFile jf = new JarFile(projDir.resolve("app.jar").toFile())) {
      String embedded =
          new String(
              jf.getInputStream(jf.getEntry("META-INF/cblang/cblang.toml")).readAllBytes(),
              StandardCharsets.UTF_8);
      assertTrue(embedded.contains("INPUTDD = \"cfg/input.dat\""), embedded);
      assertFalse(embedded.contains("project-link"), embedded);
      assertFalse(embedded.contains(projDir.toString()), embedded);
    }

    CliResult jarRun = spawnJavaJar(projDir, projDir.resolve("app.jar"));
    assertEquals(0, jarRun.exitCode(), jarRun.stderr());
    assertEquals(runRes.stdout().trim(), jarRun.stdout().trim());
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void preservesSecondSymlinkAliasManifestContextDuringCompileRunAndJar(@TempDir Path workDir)
      throws Exception {
    Path emptyClasses = Files.createDirectories(workDir.resolve("empty-classes"));
    Path dirA = Files.createDirectories(workDir.resolve("a"));
    Path dirB = Files.createDirectories(workDir.resolve("b"));
    JarPackager.packageJar(emptyClasses, workDir.resolve("base.jar"), null, "dep.jar");
    Files.createSymbolicLink(dirA.resolve("base.jar"), Path.of("../base.jar"));
    Files.createSymbolicLink(dirB.resolve("base.jar"), Path.of("../base.jar"));
    packageApiValJar(workDir.resolve("build-42"), dirB.resolve("dep.jar"), 42);

    // Distinct return descriptor (short vs int) catches compile/runtime linkage mismatches.
    CompileResult fallbackCompile =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "p",
                "Api",
                "package p;\npublic class Api { public static short val() { return 99; } }\n"),
            workDir.resolve("build-99"));
    assertTrue(
        fallbackCompile.success(),
        () -> "fallback compile failed: " + fallbackCompile.diagnostics());
    JarPackager.packageJar(
        workDir.resolve("build-99"), workDir.resolve("fallback.jar"), null, null);

    JarPackager.packageJar(
        emptyClasses, workDir.resolve("root-ab.jar"), null, "a/base.jar b/base.jar fallback.jar");
    JarPackager.packageJar(
        emptyClasses, workDir.resolve("root-ba.jar"), null, "b/base.jar a/base.jar fallback.jar");

    Files.writeString(
        workDir.resolve("prog.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-REPLAY.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "p.Api".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-V PIC 99.
        PROCEDURE DIVISION.
            INVOKE API "val" RETURNING WS-V.
            DISPLAY WS-V.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    String ab = "a/base.jar" + File.pathSeparator + "b/base.jar";
    String ba = "b/base.jar" + File.pathSeparator + "a/base.jar";
    List<String[]> cases =
        List.of(
            new String[] {"ab-fallback", ab + File.pathSeparator + "fallback.jar"},
            new String[] {"ba-fallback", ba + File.pathSeparator + "fallback.jar"},
            new String[] {"ab-no-fallback", ab},
            new String[] {"ba-no-fallback", ba},
            new String[] {"manifest-ab-nested", "root-ab.jar"},
            new String[] {"manifest-ba-nested", "root-ba.jar"});

    for (String[] tc : cases) {
      String label = tc[0];
      String cp = tc[1];

      CliResult runRes =
          spawnMainJvm(workDir, null, "run", "--free", "--no-config", "-cp", cp, "prog.cbl");
      assertEquals(0, runRes.exitCode(), () -> label + " run failed: " + runRes.stderr());
      assertEquals("42", runRes.stdout().trim(), label + " run stdout");

      String outJarRel = "dist/" + label + ".jar";
      CliResult jarBuild =
          spawnMainJvm(
              workDir,
              null,
              "build",
              "--free",
              "--no-config",
              "-cp",
              cp,
              "--jar",
              outJarRel,
              "--copy-runtime",
              "prog.cbl");
      assertEquals(0, jarBuild.exitCode(), () -> label + " jar build failed: " + jarBuild.stderr());
      CliResult jarRun = spawnJavaJar(workDir, workDir.resolve(outJarRel));
      assertEquals(0, jarRun.exitCode(), () -> label + " java -jar failed: " + jarRun.stderr());
      assertEquals("42", jarRun.stdout().trim(), label + " java -jar stdout");
    }

    for (String[] tc :
        List.of(
            new String[] {"ab-fallback", ab + File.pathSeparator + "fallback.jar"},
            new String[] {"ab-no-fallback", ab})) {
      CliResult compileRes =
          spawnMainJvm(
              workDir,
              null,
              "build",
              "--free",
              "--no-config",
              "--compile",
              "-cp",
              tc[1],
              "-o",
              "classes/" + tc[0],
              "prog.cbl");
      assertEquals(
          0, compileRes.exitCode(), () -> tc[0] + " --compile failed: " + compileRes.stderr());
      assertTrue(Files.isRegularFile(workDir.resolve("classes/" + tc[0] + "/AliasReplay.class")));
    }
  }

  @Test
  void alignsManifestClasspathTrailingSlashInterpretationWithJvm(@TempDir Path workDir)
      throws Exception {
    Path emptyClasses = Files.createDirectories(workDir.resolve("empty-classes"));
    Path goodClasses = Files.createDirectories(workDir.resolve("good-classes"));
    Path badDir = Files.createDirectories(workDir.resolve("bad"));

    // Competing return descriptors (int vs short) fail with NoSuchMethodError on compiler/runtime
    // manifest interpretation mismatch.
    CompileResult goodCompile =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "q",
                "Api",
                "package q;\npublic class Api { public static int val() { return 42; } }\n"),
            goodClasses);
    assertTrue(
        goodCompile.success(), () -> "good Api compile failed: " + goodCompile.diagnostics());
    Path goodJar = workDir.resolve("good.jar");
    JarPackager.packageJar(goodClasses, goodJar, null, null);

    CompileResult badCompile =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "q",
                "Api",
                "package q;\npublic class Api { public static short val() { return 99; } }\n"),
            badDir);
    assertTrue(badCompile.success(), () -> "bad Api compile failed: " + badCompile.diagnostics());
    JarPackager.packageJar(badDir, workDir.resolve("bad.jar"), null, null);

    Files.writeString(
        workDir.resolve("test.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MANIFEST-URL-TEST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "q.Api".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-V PIC 99.
        PROCEDURE DIVISION.
            INVOKE API "val" RETURNING WS-V.
            DISPLAY WS-V.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path topJar = workDir.resolve("top.jar");
    String cp = "top.jar" + File.pathSeparator + "good.jar";
    List<String[]> cases =
        List.of(
            new String[] {"bad", "42"},
            new String[] {"bad%2F", "42"},
            new String[] {"bad.jar/", "42"},
            new String[] {"bad/", "99"},
            new String[] {"bad.jar", "99"});

    for (String[] tc : cases) {
      String token = tc[0];
      String expected = tc[1];
      JarPackager.packageJar(emptyClasses, topJar, null, token);

      CliResult runRes =
          spawnMainJvm(workDir, null, "run", "--free", "--no-config", "-cp", cp, "test.cbl");
      assertEquals(0, runRes.exitCode(), () -> token + " run failed: " + runRes.stderr());
      assertEquals(expected, runRes.stdout().trim(), token + " run stdout");
    }

    // Also verify build --compile and build --jar share the same manifest URL handling.
    JarPackager.packageJar(emptyClasses, topJar, null, "bad");
    Path outDir = workDir.resolve("classes-dir-no-slash");
    CliResult compileRes =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "--compile",
            "-cp",
            cp,
            "-o",
            outDir.getFileName().toString(),
            "test.cbl");
    assertEquals(0, compileRes.exitCode(), () -> "bad --compile failed: " + compileRes.stderr());
    RunResult compiledRun =
        ProgramRunner.runCapturing(
            outDir,
            "ManifestUrlTest",
            new ProgramRunner.RunOptions(List.of(topJar, goodJar), Map.of(), List.of()));
    assertEquals(
        0, compiledRun.exitCode(), () -> "bad compiled exec failed: " + compiledRun.stderr());
    assertEquals("42", compiledRun.stdout().trim(), "bad compiled stdout");

    JarPackager.packageJar(emptyClasses, topJar, null, "bad.jar/");
    String outJarRel = "dist-jar-with-slash.jar";
    CliResult jarBuild =
        spawnMainJvm(
            workDir,
            null,
            "build",
            "--free",
            "--no-config",
            "-cp",
            cp,
            "--jar",
            outJarRel,
            "--copy-runtime",
            "test.cbl");
    assertEquals(0, jarBuild.exitCode(), () -> "bad.jar/ jar build failed: " + jarBuild.stderr());
    CliResult jarRun = spawnJavaJar(workDir, workDir.resolve(outJarRel));
    assertEquals(0, jarRun.exitCode(), () -> "bad.jar/ java -jar failed: " + jarRun.stderr());
    assertEquals("42", jarRun.stdout().trim(), "bad.jar/ java -jar stdout");
  }

  private static void assertSymlinkedJarBuildAndRun(
      Path workDir,
      String outJarRel,
      String expectedCpEntry,
      String expectedStdout,
      String... buildArgs)
      throws Exception {
    CliResult build = spawnMainJvm(workDir, null, buildArgs);
    assertEquals(0, build.exitCode(), () -> outJarRel + " build failed: " + build.stderr());
    Path outJar = workDir.resolve(outJarRel);
    try (JarFile jf = new JarFile(outJar.toFile())) {
      String cp = jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
      assertTrue(
          cp != null && cp.contains(expectedCpEntry),
          () -> outJarRel + " unexpected Class-Path: " + cp);
      assertFalse(
          cp.contains("../real/base.jar"),
          () -> outJarRel + " unexpected real path in Class-Path: " + cp);
    }
    CliResult exec = spawnJavaJar(workDir, outJar);
    assertEquals(0, exec.exitCode(), () -> outJarRel + " java -jar failed: " + exec.stderr());
    assertEquals(expectedStdout, exec.stdout().trim());
  }

  private static void packageApiValJar(Path classesDir, Path jarPath, int value) throws Exception {
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava(
                "p",
                "Api",
                "package p;\npublic class Api { public static int val() { return "
                    + value
                    + "; } }\n"),
            classesDir);
    assertTrue(cr.success(), () -> "Api compile failed: " + cr.diagnostics());
    JarPackager.packageJar(classesDir, jarPath, null, null);
  }

  @Test
  void supportsEncodingFlagOnRunAndRejectsInvalidOrBuildUsage() throws Exception {
    CliOptions parsed = CliOptions.parse(new String[] {"run", "--encoding", "CP1047", "a.cbl"});
    assertEquals("ibm-1047", parsed.encoding());
    CliOptions parsedEq = CliOptions.parse(new String[] {"run", "--encoding=cp037", "a.cbl"});
    assertEquals("ibm-037", parsedEq.encoding());

    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"run", "--encoding", "bad-enc", "a.cbl"}));
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "--encoding", "ibm-1047", "a.cbl"}));

    // Build once, run under ASCII vs IBM-1047 via --encoding.
    Path workDir = tempDir.resolve("encoding-cli");
    Files.createDirectories(workDir);
    Path src = workDir.resolve("ENCORDER.cbl");
    Files.writeString(
        src,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ENCORDER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X VALUE "A".
        01 WS-1 PIC X VALUE "1".
        PROCEDURE DIVISION.
            IF WS-A < WS-1
                DISPLAY "EBCDIC"
            ELSE
                DISPLAY "ASCII"
            END-IF.
            STOP RUN.
        """);

    CliResult asciiRun =
        spawnMainJvm(workDir, null, "run", "--free", "--encoding", "ascii", "ENCORDER.cbl");
    assertEquals(0, asciiRun.exitCode(), () -> asciiRun.stderr());
    assertEquals("ASCII", asciiRun.stdout().trim());

    CliResult ebcdicRun =
        spawnMainJvm(workDir, null, "run", "--free", "--encoding=ibm-1047", "ENCORDER.cbl");
    assertEquals(0, ebcdicRun.exitCode(), () -> ebcdicRun.stderr());
    assertEquals("EBCDIC", ebcdicRun.stdout().trim());
  }

  @Test
  void sequentialCompileBuildsMergeProgramsIndex() throws Exception {
    Path workDir = tempDir.resolve("merge-idx");
    Path outDir = workDir.resolve("classes");
    Files.createDirectories(workDir);
    Path progA = workDir.resolve("a.cbl");
    Path progB = workDir.resolve("b.cbl");
    Files.writeString(
        progA,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROGA.
        PROCEDURE DIVISION.
            STOP RUN.
        """);
    Files.writeString(
        progB,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROGB.
        PROCEDURE DIVISION.
            STOP RUN.
        """);

    CliResult r1 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), progA.toString());
    assertEquals(0, r1.exitCode(), () -> r1.stderr());
    CliResult r2 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), progB.toString());
    assertEquals(0, r2.exitCode(), () -> r2.stderr());

    Path index = outDir.resolve("META-INF/cblang/programs");
    assertTrue(Files.isRegularFile(index));
    String content = Files.readString(index, StandardCharsets.UTF_8);
    assertEquals("PROGA=Proga\nPROGB=Progb\n", content);

    // Rebuilding PROGA into a package updates PROGA while retaining PROGB.
    CliResult r3 =
        runCli(
            "build",
            "--compile",
            "--free",
            "--package",
            "com.example",
            "-o",
            outDir.toString(),
            progA.toString());
    assertEquals(0, r3.exitCode(), () -> r3.stderr());
    assertEquals(
        "PROGA=com.example.Proga\nPROGB=Progb\n", Files.readString(index, StandardCharsets.UTF_8));
  }

  @Test
  void inPlaceCompileRebuildAllowsCblangNestedClassesAndRejectsUserNestedClasses()
      throws Exception {
    Path workDir = tempDir.resolve("nested-rebuild");
    Path outDir = workDir.resolve("out");
    Files.createDirectories(outDir);

    // 1. Subprogram with RecordView (+ sub-view), nested program, and IS RECURSIVE _Frame.
    Path subSrc = workDir.resolve("sub.cbl");
    Files.writeString(
        subSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REBUILD-SUB IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-TMP PIC 9(4) VALUE 1.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-HDR.
              10 LK-CODE PIC X(4).
        PROCEDURE DIVISION USING LK-REC.
            CALL "REBUILD-CHILD".
            GOBACK.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REBUILD-CHILD.
        PROCEDURE DIVISION.
            GOBACK.
        END PROGRAM REBUILD-CHILD.
        END PROGRAM REBUILD-SUB.
        """,
        StandardCharsets.UTF_8);

    CliResult first =
        runCli(
            "build",
            "--free",
            "--compile",
            "-cp",
            outDir.toString(),
            "-o",
            outDir.toString(),
            subSrc.toString());
    assertEquals(0, first.exitCode(), () -> first.stderr());
    assertTrue(Files.isRegularFile(outDir.resolve("RebuildSub$LkRecView.class")));
    assertTrue(Files.isRegularFile(outDir.resolve("RebuildSub$LkRecView$LkHdrView.class")));
    assertTrue(Files.isRegularFile(outDir.resolve("RebuildSub$RebuildChild.class")));
    assertTrue(Files.isRegularFile(outDir.resolve("RebuildSub$_Frame.class")));
    assertEquals(
        "RebuildSub",
        ClassFileInspector.inspectNestHost(outDir.resolve("RebuildSub$LkRecView$LkHdrView.class")));

    // Second in-place compile with -cp outDir -o outDir must succeed.
    CliResult second =
        runCli(
            "build",
            "--free",
            "--compile",
            "-cp",
            outDir.toString(),
            "-o",
            outDir.toString(),
            subSrc.toString());
    assertEquals(0, second.exitCode(), () -> second.stderr());

    // 2. Non-CBLang user class with a nested class on -cp must still be rejected.
    Path userOut = workDir.resolve("user-out");
    Files.createDirectories(userOut);
    CompileResult userCompiled =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "",
                    "UserHost",
                    """
                    public class UserHost {
                      public static final class InnerView {}
                    }
                    """)),
            userOut,
            List.of());
    assertTrue(userCompiled.success());
    Path collisionSrc = workDir.resolve("user_host.cbl");
    Files.writeString(
        collisionSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. USER-HOST.
        DATA DIVISION.
        LINKAGE SECTION.
        01 INNER.
           05 VAL PIC X(4).
        PROCEDURE DIVISION USING INNER.
            GOBACK.
        """,
        StandardCharsets.UTF_8);
    CliResult collision =
        runCli(
            "build",
            "--free",
            "--compile",
            "-cp",
            userOut.toString(),
            "-o",
            userOut.toString(),
            collisionSrc.toString());
    assertNotEquals(0, collision.exitCode());
    assertTrue(collision.stderr().contains("conflicts with classpath dependency"));
  }

  @Test
  void programsIndexPreservesEqualsInQuotedProgramIdAcrossMerges() throws Exception {
    Path workDir = tempDir.resolve("eq-idx");
    Path outDir = workDir.resolve("classes");
    Files.createDirectories(workDir);
    Path eqProg = workDir.resolve("eq.cbl");
    Path otherProg = workDir.resolve("other.cbl");
    Files.writeString(
        eqProg,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "A=B".
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        otherProg,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OTHER-PROG.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    CliResult r1 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), eqProg.toString());
    assertEquals(0, r1.exitCode(), () -> r1.stderr());
    CliResult r2 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), otherProg.toString());
    assertEquals(0, r2.exitCode(), () -> r2.stderr());

    Path index = outDir.resolve("META-INF/cblang/programs");
    assertEquals("A=B=AB\nOTHER-PROG=OtherProg\n", Files.readString(index, StandardCharsets.UTF_8));
  }

  @Test
  void programsIndexEscapesHashAndBackslashProgramIdsAcrossMerges() throws Exception {
    Path workDir = tempDir.resolve("hash-idx");
    Path outDir = workDir.resolve("classes");
    Files.createDirectories(workDir);
    Path hashProg = workDir.resolve("hash.cbl");
    Path slashProg = workDir.resolve("slash.cbl");
    Path otherProg = workDir.resolve("other.cbl");
    Files.writeString(
        hashProg,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "#PAYROLL".
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        slashProg,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "\\BACK".
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        otherProg,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OTHER-P.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    CliResult r1 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), hashProg.toString());
    assertEquals(0, r1.exitCode(), () -> r1.stderr());
    CliResult r2 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), slashProg.toString());
    assertEquals(0, r2.exitCode(), () -> r2.stderr());
    CliResult r3 =
        runCli("build", "--compile", "--free", "-o", outDir.toString(), otherProg.toString());
    assertEquals(0, r3.exitCode(), () -> r3.stderr());

    Path index = outDir.resolve("META-INF/cblang/programs");
    assertEquals(
        "\\#PAYROLL=Payroll\nOTHER-P=OtherP\n\\\\BACK=Back\n",
        Files.readString(index, StandardCharsets.UTF_8));
  }

  @Test
  void multiUnitBuildDetectsNestedProgramInteropShadowing() throws Exception {
    Path workDir = tempDir.resolve("nested-shadow-cli");
    Path helperCp = Files.createDirectories(workDir.resolve("helper-cp"));
    CompileResult compiled =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "",
                    "Helper",
                    """
                    public class Helper {
                      public static int val() { return 5; }
                    }
                    """)),
            helperCp,
            List.of());
    assertTrue(compiled.success());

    Path outerSrc = workDir.resolve("outer.cbl");
    Path helperSrc = workDir.resolve("helper.cbl");
    Files.writeString(
        outerSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-CLI.
        PROCEDURE DIVISION.
            CALL "INNER-CLI".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER-CLI.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS H-CLS IS "Helper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9.
        PROCEDURE DIVISION.
            INVOKE H-CLS "val" RETURNING WS-N.
            EXIT PROGRAM.
        END PROGRAM INNER-CLI.
        END PROGRAM OUTER-CLI.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        helperSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    CliResult res =
        runCli(
            "build",
            "--free",
            "--no-config",
            "-cp",
            helperCp.toString(),
            "-o",
            workDir.resolve("out").toString(),
            outerSrc.toString(),
            helperSrc.toString());
    assertNotEquals(0, res.exitCode());
    assertTrue(
        res.stderr().contains("referenced Java class 'Helper'")
            && res.stderr().contains("collides with generated program class 'Helper'"),
        () -> res.stderr());
  }

  @Test
  void cliOptionsConstructorCanonicalizesEncoding() {
    CliOptions ibm037 =
        new CliOptions(
            CliOptions.Command.RUN,
            List.of("app.cbl"),
            null,
            dev.cblang.frontend.SourceFormat.FREE,
            false,
            true,
            null,
            true,
            null,
            false,
            null,
            false,
            List.of(),
            List.of(),
            null,
            List.of(),
            "CP037");
    assertEquals("ibm-037", ibm037.encoding());

    CliOptions ibm1047 =
        new CliOptions(
            CliOptions.Command.RUN,
            List.of("app.cbl"),
            null,
            dev.cblang.frontend.SourceFormat.FREE,
            false,
            true,
            null,
            true,
            null,
            false,
            null,
            false,
            List.of(),
            List.of(),
            null,
            List.of(),
            " IBM1047 ");
    assertEquals("ibm-1047", ibm1047.encoding());

    CliOptions ascii =
        new CliOptions(
            CliOptions.Command.RUN,
            List.of("app.cbl"),
            null,
            dev.cblang.frontend.SourceFormat.FREE,
            false,
            true,
            null,
            true,
            null,
            false,
            null,
            false,
            List.of(),
            List.of(),
            null,
            List.of(),
            "latin1");
    assertEquals("ascii", ascii.encoding());
  }

  @Test
  void buildJarSingleMultiProgramFileWarnsFirstProgramSelectedAsMainClass() throws Exception {
    Path workDir = Files.createDirectories(tempDir.resolve("multi-prog-jar-warn"));
    Path src = workDir.resolve("multi.cbl");
    Path jarOut = workDir.resolve("multi.jar");
    Files.writeString(
        src,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIRST-MAIN.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM FIRST-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SECOND-SUB.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM SECOND-SUB.
        """,
        StandardCharsets.UTF_8);

    CliResult res =
        runCli("build", "--free", "--no-config", "--jar", jarOut.toString(), src.toString());
    assertEquals(0, res.exitCode(), () -> res.stderr());
    assertTrue(
        res.stderr().contains("warning:")
            && res.stderr().contains("FirstMain")
            && res.stderr().contains("Main-Class"),
        () -> res.stderr());
    try (JarFile jf = new JarFile(jarOut.toFile())) {
      assertEquals("FirstMain", jf.getManifest().getMainAttributes().getValue("Main-Class"));
    }
  }

  @Test
  void buildJarMultiFileProjectWarnsWhenEntrypointSourceDefinesMultiplePrograms() throws Exception {
    Path projDir = Files.createDirectories(tempDir.resolve("multi-file-entry-jar-warn"));
    Path libSrc = projDir.resolve("lib.cbl");
    Path entrySrc = projDir.resolve("entry.cbl");
    Path cfgWarn = projDir.resolve("cblang-warn.toml");
    Path cfgQuiet = projDir.resolve("cblang-quiet.toml");
    Path jarWarn = projDir.resolve("warn.jar");
    Path jarQuiet = projDir.resolve("quiet.jar");

    Files.writeString(
        libSrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LIB-SUB.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM LIB-SUB.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        entrySrc,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ENTRY-MAIN.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM ENTRY-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. ENTRY-HELPER.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM ENTRY-HELPER.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        cfgWarn,
        """
        [project]
        sources = ["lib.cbl", "entry.cbl"]
        entrypoint = "entry.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        cfgQuiet,
        """
        [project]
        sources = ["lib.cbl", "entry.cbl"]
        entrypoint = "lib.cbl"

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);

    // 1. Entrypoint source file defines 2 programs in a multi-file project: must warn and report
    //    the entrypoint file and its 2 programs (not total project count 3).
    CliResult warnRes =
        runCli("build", "--config", cfgWarn.toString(), "--jar", jarWarn.toString());
    assertEquals(0, warnRes.exitCode(), () -> warnRes.stderr());
    assertTrue(
        warnRes.stderr().contains("warning:")
            && warnRes.stderr().contains("entry.cbl")
            && warnRes.stderr().contains("defines 2 programs")
            && warnRes.stderr().contains("EntryMain")
            && warnRes.stderr().contains("Main-Class"),
        () -> warnRes.stderr());
    try (JarFile jf = new JarFile(jarWarn.toFile())) {
      assertEquals("EntryMain", jf.getManifest().getMainAttributes().getValue("Main-Class"));
    }

    // 2. Entrypoint source file defines 1 program while another source defines 2: no warning.
    CliResult quietRes =
        runCli("build", "--config", cfgQuiet.toString(), "--jar", jarQuiet.toString());
    assertEquals(0, quietRes.exitCode(), () -> quietRes.stderr());
    assertFalse(quietRes.stderr().contains("Main-Class"), () -> quietRes.stderr());
    try (JarFile jf = new JarFile(jarQuiet.toFile())) {
      assertEquals("LibSub", jf.getManifest().getMainAttributes().getValue("Main-Class"));
    }
  }
}
