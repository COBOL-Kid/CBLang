package dev.cblang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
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
            new String[] {"-h"},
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
    cmd.add(System.getProperty("java.class.path"));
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
}
