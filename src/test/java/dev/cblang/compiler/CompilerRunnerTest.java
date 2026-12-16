package dev.cblang.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.Severity;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class CompilerRunnerTest {

  @TempDir Path tempDir;

  @Test
  void compilesValidSourceWithEmptyClasspathIsolation() throws Exception {
    Path outDir = tempDir.resolve("nested/ok-out");
    GeneratedJava valid =
        new GeneratedJava(
            "HelloComp",
            """
            public class HelloComp {
                public static void main(String[] args) {
                    System.out.println("OK Caf\u00e9 \u03a9");
                }
            }
            """);

    CompileResult result = JavaSourceCompiler.compile(valid, outDir);
    assertTrue(result.success(), () -> "Unexpected diagnostics: " + result.diagnostics());
    assertEquals(outDir, result.outputDir());
    assertTrue(result.diagnostics().stream().noneMatch(d -> d.severity() == Severity.ERROR));
    try (var classFile =
        new DataInputStream(Files.newInputStream(outDir.resolve("HelloComp.class")))) {
      classFile.skipNBytes(6); // Class file magic and minor version precede the major version.
      assertEquals(65, classFile.readUnsignedShort());
    }

    // Output directory with spaces and leading '-' must work safely.
    Path weirdDir = tempDir.resolve("-dir with space");
    CompileResult weirdResult = JavaSourceCompiler.compile(valid, weirdDir);
    assertTrue(weirdResult.success(), () -> "Unexpected diagnostics: " + weirdResult.diagnostics());
    assertTrue(Files.isRegularFile(weirdDir.resolve("HelloComp.class")));

    // Mandatory javac warning must remain non-fatal with accurate 1-based position and clean name.
    GeneratedJava warnSrc =
        new GeneratedJava(
            "WarnProbe",
            """
            public class WarnProbe {
                public static void main(String[] args) {
                    Object sm = System.getSecurityManager();
                    System.out.println(sm);
                }
            }
            """);
    CompileResult warnResult = JavaSourceCompiler.compile(warnSrc, tempDir.resolve("warn-out"));
    assertTrue(warnResult.success());
    assertTrue(warnResult.diagnostics().stream().anyMatch(d -> d.severity() == Severity.WARNING));
    Diagnostic firstWarn =
        warnResult.diagnostics().stream()
            .filter(d -> d.severity() == Severity.WARNING)
            .findFirst()
            .orElseThrow();
    assertEquals("WarnProbe.java", firstWarn.position().sourceName());
    assertEquals(3, firstWarn.position().line());
    assertTrue(firstWarn.position().column() >= 1);

    // Host JVM classpath (dev.cblang.*) must NEVER be visible to javac.
    GeneratedJava leakProbe =
        new GeneratedJava(
            "LeakProbe",
            """
            import dev.cblang.diagnostic.Severity;
            public class LeakProbe {
                public static void main(String[] args) {
                    System.out.println(Severity.ERROR);
                }
            }
            """);
    CompileResult leakResult = JavaSourceCompiler.compile(leakProbe, tempDir.resolve("leak-out"));
    assertFalse(leakResult.success());
    assertTrue(leakResult.diagnostics().stream().anyMatch(d -> d.severity() == Severity.ERROR));

    // Previously compiled classes in the same outputDir must NOT be visible on CLASS_PATH.
    GeneratedJava crossUnitProbe =
        new GeneratedJava(
            "CrossUnitProbe",
            """
            public class CrossUnitProbe {
                public static void main(String[] args) {
                    HelloComp.main(args);
                }
            }
            """);
    CompileResult crossResult = JavaSourceCompiler.compile(crossUnitProbe, outDir);
    assertFalse(crossResult.success());
    assertTrue(crossResult.diagnostics().stream().anyMatch(d -> d.severity() == Severity.ERROR));

    // Defensive record and null-argument checks.
    List<Diagnostic> mutableDiags = new ArrayList<>();
    CompileResult snapshot = new CompileResult(true, outDir, mutableDiags);
    mutableDiags.add(firstWarn);
    assertTrue(snapshot.diagnostics().isEmpty());
    assertThrows(UnsupportedOperationException.class, () -> snapshot.diagnostics().add(firstWarn));
    assertThrows(NullPointerException.class, () -> new CompileResult(true, null, List.of()));
    assertThrows(NullPointerException.class, () -> new CompileResult(true, outDir, null));
    List<Diagnostic> listWithNull = new ArrayList<>();
    listWithNull.add(null);
    assertThrows(NullPointerException.class, () -> new CompileResult(true, outDir, listWithNull));

    RunResult rr = new RunResult(-1, "", "");
    assertEquals(-1, rr.exitCode());
    assertThrows(NullPointerException.class, () -> new RunResult(0, null, ""));
    assertThrows(NullPointerException.class, () -> new RunResult(0, "", null));

    assertThrows(NullPointerException.class, () -> JavaSourceCompiler.compile(null, outDir));
    assertThrows(NullPointerException.class, () -> JavaSourceCompiler.compile(valid, null));
    PrintStream sink = new PrintStream(new ByteArrayOutputStream(), false, StandardCharsets.UTF_8);
    assertThrows(NullPointerException.class, () -> ProgramRunner.run(null, "HelloComp"));
    assertThrows(NullPointerException.class, () -> ProgramRunner.run(outDir, null));
    assertThrows(
        NullPointerException.class, () -> ProgramRunner.run(outDir, "HelloComp", null, sink));
    assertThrows(
        NullPointerException.class, () -> ProgramRunner.run(outDir, "HelloComp", sink, null));
    assertThrows(NullPointerException.class, () -> ProgramRunner.runCapturing(null, "HelloComp"));
    assertThrows(NullPointerException.class, () -> ProgramRunner.runCapturing(outDir, null));

    // ProgramRunner.resolveJavaExecutable rejects missing/blank java.home.
    assertThrows(
        IllegalStateException.class, () -> ProgramRunner.resolveJavaExecutable(null, "Linux"));
    assertThrows(
        IllegalStateException.class, () -> ProgramRunner.resolveJavaExecutable("   ", "Linux"));

    // Non-ASCII valid simple class name compiles cleanly via InMemoryJavaSource URI encoding.
    Path nonAsciiOut = tempDir.resolve("non-ascii-class");
    GeneratedJava cafe =
        new GeneratedJava(
            "Caf\u00e9",
            """
            public class Caf\u00e9 {
                public static void main(String[] args) {
                    System.out.println("CAFE-OK");
                }
            }
            """);
    CompileResult cafeRes = JavaSourceCompiler.compile(cafe, nonAsciiOut);
    assertTrue(
        cafeRes.success(), () -> "Non-ASCII class name compile failed: " + cafeRes.diagnostics());
    assertTrue(Files.isRegularFile(nonAsciiOut.resolve("Caf\u00e9.class")));
  }

  @Test
  void rejectsPlatformApiIntroducedAfterJava21() {
    GeneratedJava newerApi =
        new GeneratedJava(
            "NewerApi",
            """
            public class NewerApi {
                Object gatherer() {
                    return java.util.stream.Gatherers.windowFixed(2);
                }
            }
            """);

    CompileResult result = JavaSourceCompiler.compile(newerApi, tempDir.resolve("newer-api"));
    assertFalse(result.success());
    assertTrue(
        result.diagnostics().stream()
            .anyMatch(d -> d.severity() == Severity.ERROR && d.message().contains("Gatherers")),
        () -> "Unexpected diagnostics: " + result.diagnostics());
  }

  @Test
  void translatesJavacDiagnosticsAndClampsSyntheticPositions() throws Exception {
    GeneratedJava broken =
        new GeneratedJava(
            "Broken",
            """
            public class Broken {
                public static void main(String[] args) {
                    int x = "nope";
                }
            }
            """);
    CompileResult brokenResult = JavaSourceCompiler.compile(broken, tempDir.resolve("broken-out"));
    assertFalse(brokenResult.success());
    Diagnostic err =
        brokenResult.diagnostics().stream()
            .filter(d -> d.severity() == Severity.ERROR)
            .findFirst()
            .orElseThrow();
    assertEquals("Broken.java", err.position().sourceName());
    assertEquals(3, err.position().line());
    assertTrue(err.position().column() >= 1);
    assertFalse(err.message().isBlank());
    assertTrue(
        Pattern.compile("Broken\\.java:3:\\d+: error: .+").matcher(err.format()).find(),
        () -> "Unexpected formatted diagnostic: " + err.format());

    // Missing system compiler (JRE) returns clean error without creating outputDir.
    Path noCompilerDir = tempDir.resolve("no-compiler-out");
    CompileResult noCompiler = JavaSourceCompiler.compile(broken, noCompilerDir, null);
    assertFalse(noCompiler.success());
    assertFalse(Files.exists(noCompilerDir));
    assertEquals(Severity.ERROR, noCompiler.diagnostics().get(0).severity());

    // Invalid class names (including Java keywords, reserved literals, and restricted type names)
    // fail cleanly before URI creation or directory creation.
    int badIdx = 0;
    for (String badName :
        List.of(
            "Bad Name",
            "../Evil",
            "a/b",
            "A\0B",
            "123",
            "-flag",
            "class",
            "int",
            "public",
            "true",
            "false",
            "null",
            "_",
            "var",
            "yield",
            "record",
            "sealed",
            "permits")) {
      Path badDir = tempDir.resolve("bad-" + (badIdx++));
      CompileResult badResult = JavaSourceCompiler.compile(new GeneratedJava(badName, ""), badDir);
      assertFalse(badResult.success(), "Should reject className: " + badName);
      assertFalse(Files.exists(badDir), "Should not create outputDir for badName: " + badName);
      assertEquals(Severity.ERROR, badResult.diagnostics().get(0).severity());
    }
    Path sneakyKeywordDir = tempDir.resolve("sneaky-keyword-out");
    CompileResult sneakyKeyword =
        JavaSourceCompiler.compile(
            new GeneratedJava("class", "class SneakyPayload {}"), sneakyKeywordDir);
    assertFalse(sneakyKeyword.success());
    assertFalse(Files.exists(sneakyKeywordDir));
    assertEquals(Severity.ERROR, sneakyKeyword.diagnostics().get(0).severity());

    Path sneakyRestrictedDir = tempDir.resolve("sneaky-record-out");
    CompileResult sneakyRestricted =
        JavaSourceCompiler.compile(
            new GeneratedJava("record", "class SneakyRecord {}"), sneakyRestrictedDir);
    assertFalse(sneakyRestricted.success());
    assertFalse(Files.exists(sneakyRestrictedDir));
    assertEquals(Severity.ERROR, sneakyRestricted.diagnostics().get(0).severity());

    // Existing regular file as outputDir returns clean error without uncaught exception.
    Path existingFile = tempDir.resolve("not-a-dir");
    Files.writeString(existingFile, "occupied", StandardCharsets.UTF_8);
    CompileResult fileOutResult = JavaSourceCompiler.compile(broken, existingFile);
    assertFalse(fileOutResult.success());
    assertEquals(Severity.ERROR, fileOutResult.diagnostics().get(0).severity());

    // Position clamping, severity mapping, and source name normalization.
    assertEquals(1, JavaSourceCompiler.clampPosition(javax.tools.Diagnostic.NOPOS));
    assertEquals(1, JavaSourceCompiler.clampPosition(0L));
    assertEquals(1, JavaSourceCompiler.clampPosition(Long.MIN_VALUE));
    assertEquals(42, JavaSourceCompiler.clampPosition(42L));
    assertEquals(Integer.MAX_VALUE, JavaSourceCompiler.clampPosition(Integer.MAX_VALUE));
    assertEquals(Integer.MAX_VALUE, JavaSourceCompiler.clampPosition(Integer.MAX_VALUE + 1L));
    assertEquals(Integer.MAX_VALUE, JavaSourceCompiler.clampPosition(Long.MAX_VALUE));

    assertEquals(Severity.ERROR, JavaSourceCompiler.mapSeverity(javax.tools.Diagnostic.Kind.ERROR));
    assertEquals(
        Severity.WARNING, JavaSourceCompiler.mapSeverity(javax.tools.Diagnostic.Kind.WARNING));
    assertEquals(
        Severity.WARNING,
        JavaSourceCompiler.mapSeverity(javax.tools.Diagnostic.Kind.MANDATORY_WARNING));
    assertEquals(
        Severity.WARNING, JavaSourceCompiler.mapSeverity(javax.tools.Diagnostic.Kind.NOTE));
    assertEquals(
        Severity.WARNING, JavaSourceCompiler.mapSeverity(javax.tools.Diagnostic.Kind.OTHER));
    assertEquals(Severity.WARNING, JavaSourceCompiler.mapSeverity(null));

    Diagnostic noposDiag =
        JavaSourceCompiler.toDiagnostic(
            stubJavacDiag(
                javax.tools.Diagnostic.Kind.ERROR,
                null,
                javax.tools.Diagnostic.NOPOS,
                javax.tools.Diagnostic.NOPOS,
                "synthetic failure"),
            "Broken.java");
    assertEquals(Severity.ERROR, noposDiag.severity());
    assertEquals("Broken.java", noposDiag.position().sourceName());
    assertEquals(1, noposDiag.position().line());
    assertEquals(1, noposDiag.position().column());

    Diagnostic zeroPosDiag =
        JavaSourceCompiler.toDiagnostic(
            stubJavacDiag(
                javax.tools.Diagnostic.Kind.WARNING, stubFileObject("/Foo.java"), 0L, 0L, "warn"),
            "Fallback.java");
    assertEquals(Severity.WARNING, zeroPosDiag.severity());
    assertEquals("Foo.java", zeroPosDiag.position().sourceName());
    assertEquals(1, zeroPosDiag.position().line());
    assertEquals(1, zeroPosDiag.position().column());

    Diagnostic absPathDiag =
        JavaSourceCompiler.toDiagnostic(
            stubJavacDiag(
                javax.tools.Diagnostic.Kind.MANDATORY_WARNING,
                stubFileObject("/abs/path/Foo.java"),
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                ""),
            "Fallback.java");
    assertEquals(Severity.WARNING, absPathDiag.severity());
    assertEquals("/abs/path/Foo.java", absPathDiag.position().sourceName());
    assertEquals(Integer.MAX_VALUE, absPathDiag.position().line());
    assertEquals(Integer.MAX_VALUE, absPathDiag.position().column());
    assertFalse(absPathDiag.message().isBlank());

    Diagnostic slashOnlyDiag =
        JavaSourceCompiler.toDiagnostic(
            stubJavacDiag(javax.tools.Diagnostic.Kind.NOTE, stubFileObject("/"), 2L, 3L, "note"),
            "Fallback.java");
    assertEquals("Fallback.java", slashOnlyDiag.position().sourceName());

    // Synthetic CompilationTask returning false with zero diagnostics still yields an ERROR
    // diagnostic.
    JavaCompiler realCompiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(realCompiler);
    CompileResult silentFailure =
        JavaSourceCompiler.compile(
            new GeneratedJava("SilentFail", "public class SilentFail {}"),
            tempDir.resolve("silent-fail"),
            silentFailingCompiler(realCompiler));
    assertFalse(silentFailure.success());
    assertTrue(silentFailure.diagnostics().stream().anyMatch(d -> d.severity() == Severity.ERROR));
  }

  @Test
  void runsCompiledProgramWithExitCodesAndRuntimeIsolation() throws Exception {
    Path normalDir =
        compileClass(
            "NormalExit",
            """
            public class NormalExit {
                public static void main(String[] args) {
                    System.out.println("out-line");
                    System.out.print("no-nl Caf\\u00e9");
                    System.err.println("err-line");
                }
            }
            """);
    RunResult normal = ProgramRunner.runCapturing(normalDir, "NormalExit");
    assertEquals(0, normal.exitCode());
    assertEquals("out-line\nno-nl Caf\u00e9", normalizeNewlines(normal.stdout()));
    assertEquals("err-line\n", normalizeNewlines(normal.stderr()));

    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream outPs = new PrintStream(outBytes, false, StandardCharsets.UTF_8);
    PrintStream errPs = new PrintStream(errBytes, false, StandardCharsets.UTF_8);
    int streamedCode = ProgramRunner.run(normalDir, "NormalExit", outPs, errPs);
    assertEquals(0, streamedCode);
    assertEquals(
        "out-line\nno-nl Caf\u00e9", normalizeNewlines(outBytes.toString(StandardCharsets.UTF_8)));
    assertEquals("err-line\n", normalizeNewlines(errBytes.toString(StandardCharsets.UTF_8)));
    // Caller's PrintStreams must remain open.
    assertFalse(outPs.checkError());
    assertFalse(errPs.checkError());
    outPs.print("!");
    outPs.flush();
    assertTrue(outBytes.toString(StandardCharsets.UTF_8).endsWith("!"));

    // Same PrintStream passed for both out and err works safely.
    ByteArrayOutputStream combinedBytes = new ByteArrayOutputStream();
    PrintStream combinedPs = new PrintStream(combinedBytes, false, StandardCharsets.UTF_8);
    assertEquals(0, ProgramRunner.run(normalDir, "NormalExit", combinedPs, combinedPs));
    String combined = normalizeNewlines(combinedBytes.toString(StandardCharsets.UTF_8));
    assertTrue(combined.contains("out-line"));
    assertTrue(combined.contains("err-line"));

    Path customExitDir =
        compileClass(
            "CustomExit",
            """
            public class CustomExit {
                public static void main(String[] args) {
                    System.exit(42);
                }
            }
            """);
    assertEquals(42, ProgramRunner.runCapturing(customExitDir, "CustomExit").exitCode());
    assertEquals(42, ProgramRunner.run(customExitDir, "CustomExit", outPs, errPs));

    Path boomDir =
        compileClass(
            "RuntimeBoom",
            """
            public class RuntimeBoom {
                public static void main(String[] args) {
                    int x = 1 / 0;
                    System.out.println(x);
                }
            }
            """);
    RunResult boom = ProgramRunner.runCapturing(boomDir, "RuntimeBoom");
    assertTrue(boom.exitCode() != 0);
    assertTrue(boom.stderr().contains("ArithmeticException"), () -> "stderr: " + boom.stderr());

    // Child JVM must NOT see host CBLang/Gradle classpath.
    Path isoDir =
        compileClass(
            "RuntimeIsolationProbe",
            """
            public class RuntimeIsolationProbe {
                public static void main(String[] args) throws Exception {
                    Class.forName("dev.cblang.compiler.ProgramRunner");
                }
            }
            """);
    RunResult iso = ProgramRunner.runCapturing(isoDir, "RuntimeIsolationProbe");
    assertTrue(iso.exitCode() != 0);
    assertTrue(iso.stderr().contains("ClassNotFoundException"), () -> "stderr: " + iso.stderr());

    // Child reading System.in gets immediate EOF rather than blocking.
    Path stdinDir =
        compileClass(
            "StdinEofProbe",
            """
            public class StdinEofProbe {
                public static void main(String[] args) throws Exception {
                    System.out.print(System.in.read());
                }
            }
            """);
    RunResult stdinRes = ProgramRunner.runCapturing(stdinDir, "StdinEofProbe");
    assertEquals(0, stdinRes.exitCode());
    assertEquals("-1", stdinRes.stdout());

    // OS detection and Turkish locale safety (Darwin contains "win"!).
    assertEquals(
        Path.of("/jdk", "bin", "java"), ProgramRunner.resolveJavaExecutable("/jdk", "Linux"));
    assertEquals(
        Path.of("/jdk", "bin", "java"), ProgramRunner.resolveJavaExecutable("/jdk", "Darwin"));
    assertEquals(
        Path.of("/jdk", "bin", "java"), ProgramRunner.resolveJavaExecutable("/jdk", "Mac OS X"));
    assertEquals(
        Path.of("/jdk", "bin", "java.exe"),
        ProgramRunner.resolveJavaExecutable("/jdk", "Windows 11"));
    Locale previousLocale = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      assertEquals(
          Path.of("/jdk", "bin", "java.exe"),
          ProgramRunner.resolveJavaExecutable("/jdk", "WINDOWS"));
    } finally {
      Locale.setDefault(previousLocale);
    }

    // Argument validation rejects unsafe class names, keywords, restricted final type names, and
    // invalid dirs.
    for (String bad :
        List.of(
            " ",
            "-version",
            "@argfile",
            "Foo Bar",
            "../Evil",
            ".Foo",
            "Foo.",
            "Foo..Bar",
            "A\0B",
            "class",
            "a.class",
            "class.Foo",
            "a.true.b",
            "false",
            "null",
            "_",
            "record",
            "a.record",
            "var",
            "yield",
            "sealed",
            "permits")) {
      assertThrows(
          IllegalArgumentException.class,
          () -> ProgramRunner.runCapturing(normalDir, bad),
          "Should reject className: " + bad);
    }
    assertThrows(IllegalArgumentException.class, () -> ProgramRunner.run(normalDir, "class"));
    assertThrows(
        IllegalArgumentException.class, () -> ProgramRunner.run(normalDir, "class", outPs, errPs));
    // Restricted type names are legal as package segments when paired with a valid simple type
    // name.
    ProgramRunner.validateClassName("record.Foo");
    ProgramRunner.validateClassName("var.yield.record.sealed.permits.Foo");

    assertThrows(
        IllegalArgumentException.class,
        () -> ProgramRunner.runCapturing(tempDir.resolve("does-not-exist"), "NormalExit"));
    Path regularFile = tempDir.resolve("plain.txt");
    Files.writeString(regularFile, "x", StandardCharsets.UTF_8);
    assertThrows(
        IllegalArgumentException.class,
        () -> ProgramRunner.runCapturing(regularFile, "NormalExit"));

    // RuntimeException and Error thrown by target stream pumps must propagate instead of returning
    // 0.
    PrintStream throwingOut =
        new PrintStream(
            new OutputStream() {
              @Override
              public void write(int b) {
                throw new RuntimeException("sink-boom");
              }

              @Override
              public void write(byte[] b, int off, int len) {
                throw new RuntimeException("sink-boom");
              }
            },
            false,
            StandardCharsets.UTF_8);
    PrintStream okErr = new PrintStream(new ByteArrayOutputStream(), false, StandardCharsets.UTF_8);
    RuntimeException sinkFailure =
        assertThrows(
            RuntimeException.class,
            () -> ProgramRunner.run(normalDir, "NormalExit", throwingOut, okErr));
    assertEquals("sink-boom", sinkFailure.getMessage());

    PrintStream okOut = new PrintStream(new ByteArrayOutputStream(), false, StandardCharsets.UTF_8);
    PrintStream throwingErr =
        new PrintStream(
            new OutputStream() {
              @Override
              public void write(int b) {
                throw new Error("err-sink-boom");
              }

              @Override
              public void write(byte[] b, int off, int len) {
                throw new Error("err-sink-boom");
              }
            },
            false,
            StandardCharsets.UTF_8);
    Error errSinkFailure =
        assertThrows(
            Error.class, () -> ProgramRunner.run(normalDir, "NormalExit", okOut, throwingErr));
    assertEquals("err-sink-boom", errSinkFailure.getMessage());
  }

  @Test
  @Timeout(value = 20, unit = TimeUnit.SECONDS)
  void streamsConcurrentLargeStdoutAndStderrWithoutDeadlock() throws Exception {
    Path heavyDir =
        compileClass(
            "HeavyIo",
            """
            public class HeavyIo {
                public static void main(String[] args) throws Exception {
                    String errLine = "E".repeat(79) + "\\n";
                    String outLine = "O".repeat(79) + "\\n";
                    // Initial 128 KB burst to stderr deadlocks any sequential stdout-first drain.
                    for (int i = 0; i < 1600; i++) {
                        System.err.print(errLine);
                    }
                    System.err.flush();
                    Thread tOut = new Thread(() -> {
                        for (int i = 0; i < 3750; i++) {
                            System.out.print(outLine);
                        }
                        System.out.flush();
                    });
                    Thread tErr = new Thread(() -> {
                        for (int i = 0; i < 2150; i++) {
                            System.err.print(errLine);
                        }
                        System.err.flush();
                    });
                    tOut.start();
                    tErr.start();
                    tOut.join();
                    tErr.join();
                }
            }
            """);
    int expectedBytes = 3750 * 80;

    RunResult captured = ProgramRunner.runCapturing(heavyDir, "HeavyIo");
    assertEquals(0, captured.exitCode());
    assertEquals(expectedBytes, normalizeNewlines(captured.stdout()).length());
    assertEquals(expectedBytes, normalizeNewlines(captured.stderr()).length());

    ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    PrintStream outPs = new PrintStream(outBytes, false, StandardCharsets.UTF_8);
    PrintStream errPs = new PrintStream(errBytes, false, StandardCharsets.UTF_8);
    int exit = ProgramRunner.run(heavyDir, "HeavyIo", outPs, errPs);
    assertEquals(0, exit);
    assertEquals(
        expectedBytes, normalizeNewlines(outBytes.toString(StandardCharsets.UTF_8)).length());
    assertEquals(
        expectedBytes, normalizeNewlines(errBytes.toString(StandardCharsets.UTF_8)).length());

    // Interruption forcibly terminates child process, restores interrupt flag, and throws
    // InterruptedIOException.
    Path sleepDir =
        compileClass(
            "Sleeper",
            """
            public class Sleeper {
                public static void main(String[] args) throws Exception {
                    System.out.println("READY");
                    System.out.flush();
                    Thread.sleep(30_000L);
                }
            }
            """);
    CountDownLatch readyLatch = new CountDownLatch(1);
    Thread testThread = Thread.currentThread();
    Thread interruptor =
        Thread.ofPlatform()
            .daemon(true)
            .start(() -> {
              try {
                if (readyLatch.await(10, TimeUnit.SECONDS)) {
                  testThread.interrupt();
                }
              } catch (InterruptedException ignored) {
                // Exiting test helper.
              }
            });
    OutputStream signalingOut =
        new OutputStream() {
          @Override
          public void write(int b) {
            readyLatch.countDown();
          }

          @Override
          public void write(byte[] b, int off, int len) {
            if (len > 0) {
              readyLatch.countDown();
            }
          }
        };
    try {
      PrintStream signalPs = new PrintStream(signalingOut, true, StandardCharsets.UTF_8);
      PrintStream errSink =
          new PrintStream(new ByteArrayOutputStream(), false, StandardCharsets.UTF_8);
      assertThrows(
          InterruptedIOException.class,
          () -> ProgramRunner.run(sleepDir, "Sleeper", signalPs, errSink));
      assertTrue(Thread.currentThread().isInterrupted());
    } finally {
      // Clear interrupt status so JUnit teardown proceeds cleanly.
      Thread.interrupted();
      interruptor.interrupt();
    }
  }

  @Test
  void deletesDirectoryRecursivelySafelyWithoutFollowingSymlinks() throws Exception {
    // Nested directory tree with files and empty subdirectories.
    Path tree = tempDir.resolve("tree");
    Files.createDirectories(tree.resolve("a/b"));
    Files.createDirectories(tree.resolve("empty"));
    Files.writeString(tree.resolve("a/b/file.txt"), "hello", StandardCharsets.UTF_8);
    Files.writeString(tree.resolve("Top.class"), "bytes", StandardCharsets.UTF_8);
    TempDirectories.deleteRecursively(tree);
    assertFalse(Files.exists(tree, LinkOption.NOFOLLOW_LINKS));

    // Null and non-existent paths are safe no-ops.
    TempDirectories.deleteRecursively(null);
    TempDirectories.deleteRecursively(tempDir.resolve("does-not-exist"));

    // Symlinks inside deleted tree must be unlinked without touching external targets.
    Path outsideDir = Files.createDirectory(tempDir.resolve("outside-dir"));
    Path precious = outsideDir.resolve("precious.txt");
    Files.writeString(precious, "KEEP-DIR", StandardCharsets.UTF_8);
    Path outsideFile = tempDir.resolve("outside-file.txt");
    Files.writeString(outsideFile, "KEEP-FILE", StandardCharsets.UTF_8);

    Path symlinkRoot = Files.createDirectory(tempDir.resolve("symlink-root"));
    Files.createSymbolicLink(symlinkRoot.resolve("link-to-dir"), outsideDir);
    Files.createSymbolicLink(symlinkRoot.resolve("link-to-file"), outsideFile);
    Files.createSymbolicLink(
        symlinkRoot.resolve("dangling-link"), tempDir.resolve("missing-target"));

    TempDirectories.deleteRecursively(symlinkRoot);
    assertFalse(Files.exists(symlinkRoot, LinkOption.NOFOLLOW_LINKS));
    assertTrue(Files.isDirectory(outsideDir));
    assertEquals("KEEP-DIR", Files.readString(precious, StandardCharsets.UTF_8));
    assertTrue(Files.isRegularFile(outsideFile));
    assertEquals("KEEP-FILE", Files.readString(outsideFile, StandardCharsets.UTF_8));

    // Root symlink to outside dir and root broken symlink must be unlinked without traversing
    // outside.
    Path rootDirLink = Files.createSymbolicLink(tempDir.resolve("root-dir-link"), outsideDir);
    TempDirectories.deleteRecursively(rootDirLink);
    assertFalse(Files.exists(rootDirLink, LinkOption.NOFOLLOW_LINKS));
    assertEquals("KEEP-DIR", Files.readString(precious, StandardCharsets.UTF_8));

    Path rootBrokenLink =
        Files.createSymbolicLink(
            tempDir.resolve("root-broken-link"), tempDir.resolve("missing-root-target"));
    TempDirectories.deleteRecursively(rootBrokenLink);
    assertFalse(Files.exists(rootBrokenLink, LinkOption.NOFOLLOW_LINKS));
  }

  private Path compileClass(String className, String sourceCode) {
    Path outDir = tempDir.resolve("classes-" + className);
    CompileResult res =
        JavaSourceCompiler.compile(new GeneratedJava(className, sourceCode), outDir);
    assertTrue(res.success(), () -> "Failed compiling " + className + ": " + res.diagnostics());
    return outDir;
  }

  private static String normalizeNewlines(String text) {
    return text.replace("\r\n", "\n");
  }

  private static JavaFileObject stubFileObject(String name) {
    return new SimpleJavaFileObject(
        java.net.URI.create("string:///Stub.java"), JavaFileObject.Kind.SOURCE) {
      @Override
      public String getName() {
        return name;
      }
    };
  }

  private static javax.tools.Diagnostic<JavaFileObject> stubJavacDiag(
      javax.tools.Diagnostic.Kind kind,
      JavaFileObject source,
      long line,
      long column,
      String message) {
    return new javax.tools.Diagnostic<>() {
      @Override
      public Kind getKind() {
        return kind;
      }

      @Override
      public JavaFileObject getSource() {
        return source;
      }

      @Override
      public long getPosition() {
        return NOPOS;
      }

      @Override
      public long getStartPosition() {
        return NOPOS;
      }

      @Override
      public long getEndPosition() {
        return NOPOS;
      }

      @Override
      public long getLineNumber() {
        return line;
      }

      @Override
      public long getColumnNumber() {
        return column;
      }

      @Override
      public String getCode() {
        return "compiler.stub";
      }

      @Override
      public String getMessage(Locale locale) {
        return message;
      }
    };
  }

  private static JavaCompiler silentFailingCompiler(JavaCompiler delegate) {
    return new JavaCompiler() {
      @Override
      public CompilationTask getTask(
          Writer out,
          JavaFileManager fileManager,
          DiagnosticListener<? super JavaFileObject> diagnosticListener,
          Iterable<String> options,
          Iterable<String> classes,
          Iterable<? extends JavaFileObject> compilationUnits) {
        return new CompilationTask() {
          @Override
          public void addModules(Iterable<String> moduleNames) {}

          @Override
          public void setProcessors(
              Iterable<? extends javax.annotation.processing.Processor> processors) {}

          @Override
          public void setLocale(Locale locale) {}

          @Override
          public Boolean call() {
            return Boolean.FALSE;
          }
        };
      }

      @Override
      public StandardJavaFileManager getStandardFileManager(
          DiagnosticListener<? super JavaFileObject> diagnosticListener,
          Locale locale,
          Charset charset) {
        return delegate.getStandardFileManager(diagnosticListener, locale, charset);
      }

      @Override
      public int run(InputStream in, OutputStream out, OutputStream err, String... arguments) {
        return 1;
      }

      @Override
      public Set<SourceVersion> getSourceVersions() {
        return delegate.getSourceVersions();
      }

      @Override
      public int isSupportedOption(String option) {
        return delegate.isSupportedOption(option);
      }
    };
  }

  @Test
  void feedsUtf8StdinWithoutDeadlockOrBrokenPipeErrors() throws Exception {
    // 1. Multi-line UTF-8 stdin via runCapturing and run(..., stdin, out, err)
    Path echoDir =
        compileClass(
            "StdinLineEcho",
            """
            import java.io.BufferedReader;
            import java.io.InputStreamReader;
            import java.nio.charset.StandardCharsets;
            public class StdinLineEcho {
                public static void main(String[] args) throws Exception {
                    BufferedReader r = new BufferedReader(
                            new InputStreamReader(System.in, StandardCharsets.UTF_8));
                    String line;
                    int count = 0;
                    while ((line = r.readLine()) != null) {
                        count++;
                        System.out.println(count + ":" + line);
                    }
                    System.out.println("EOF:" + count);
                }
            }
            """);
    RunResult utf8Res = ProgramRunner.runCapturing(echoDir, "StdinLineEcho", "Café\nSecond\n");
    assertEquals(0, utf8Res.exitCode());
    assertEquals("1:Café\n2:Second\nEOF:2\n", utf8Res.stdout().replace("\r\n", "\n"));

    RunResult emptyRes = ProgramRunner.runCapturing(echoDir, "StdinLineEcho", "");
    assertEquals(0, emptyRes.exitCode());
    assertEquals("EOF:0\n", emptyRes.stdout().replace("\r\n", "\n"));

    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    int rc = ProgramRunner.run(echoDir, "StdinLineEcho", "Streamed\n", outBuf, errBuf);
    assertEquals(0, rc);
    assertEquals(
        "1:Streamed\nEOF:1\n", outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    assertEquals("", errBuf.toString(StandardCharsets.UTF_8));

    // 2. Broken-pipe safety: 256 KB stdin fed to a child that exits immediately without reading
    Path fastExitDir =
        compileClass(
            "ImmediateExit",
            """
            public class ImmediateExit {
                public static void main(String[] args) {
                    System.out.print("BYE");
                }
            }
            """);
    String largeStdin = "A".repeat(256 * 1024);
    RunResult brokenPipeRes = ProgramRunner.runCapturing(fastExitDir, "ImmediateExit", largeStdin);
    assertEquals(0, brokenPipeRes.exitCode());
    assertEquals("BYE", brokenPipeRes.stdout());

    // 3. Deadlock-free concurrent 256 KB stdin -> stdout + stderr echo
    Path bigEchoDir =
        compileClass(
            "BigConcurrentEcho",
            """
            import java.io.InputStream;
            public class BigConcurrentEcho {
                public static void main(String[] args) throws Exception {
                    byte[] buf = new byte[4096];
                    int n;
                    int total = 0;
                    InputStream in = System.in;
                    while ((n = in.read(buf)) != -1) {
                        System.out.write(buf, 0, n);
                        total += n;
                    }
                    System.out.flush();
                    System.err.print("LEN=" + total);
                }
            }
            """);
    RunResult bigRes = ProgramRunner.runCapturing(bigEchoDir, "BigConcurrentEcho", largeStdin);
    assertEquals(0, bigRes.exitCode());
    assertEquals(largeStdin.length(), bigRes.stdout().length());
    assertEquals("LEN=" + largeStdin.length(), bigRes.stderr());

    // 4. Null stdin rejected cleanly
    assertThrows(
        NullPointerException.class,
        () -> ProgramRunner.runCapturing(echoDir, "StdinLineEcho", (String) null));
    assertThrows(
        NullPointerException.class,
        () -> ProgramRunner.run(echoDir, "StdinLineEcho", null, outBuf, errBuf));
  }

  @Test
  void runtimeModuleIsVisibleWhileCompilerInternalsStayIsolated() throws Exception {
    Path dir =
        compileClass(
            "RuntimeProbe",
            """
            import dev.cblang.runtime.config.CblRuntimeContext;
            public class RuntimeProbe {
                public static void main(String[] args) {
                    CblRuntimeContext ctx = CblRuntimeContext.fromMainArgs(args);
                    System.out.println("BACKEND=" + ctx.fileBackend());
                    try {
                        Class.forName("dev.cblang.diagnostic.Severity");
                        System.out.println("LEAKED");
                    } catch (ClassNotFoundException e) {
                        System.out.println("ISOLATED");
                    }
                }
            }
            """);
    RunResult res = ProgramRunner.runCapturing(dir, "RuntimeProbe");
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals("BACKEND=local\nISOLATED\n", res.stdout().replace("\r\n", "\n"));
  }

  @Test
  void forwardsProgramArgsVerbatimToRuntimeContext() throws Exception {
    Path dir =
        compileClass(
            "ArgsProbe",
            """
            import dev.cblang.runtime.config.CblRuntimeContext;
            public class ArgsProbe {
                public static void main(String[] args) {
                    CblRuntimeContext ctx = CblRuntimeContext.fromMainArgs(args);
                    System.out.println("COUNT=" + ctx.commandLineArgs().size());
                    for (int i = 0; i < ctx.commandLineArgs().size(); i++) {
                        System.out.println(i + ":" + ctx.commandLineArgs().get(i));
                    }
                }
            }
            """);
    ProgramRunner.RunOptions opts =
        new ProgramRunner.RunOptions(
            List.of(), java.util.Map.of(), List.of("--free", "hello world", "-o", "--", "tail"));
    RunResult res = ProgramRunner.runCapturing(dir, "ArgsProbe", opts);
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals(
        "COUNT=5\n0:--free\n1:hello world\n2:-o\n3:--\n4:tail\n",
        res.stdout().replace("\r\n", "\n"));
  }
}
