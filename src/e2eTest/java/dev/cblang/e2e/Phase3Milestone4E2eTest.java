package dev.cblang.e2e;

import static org.junit.jupiter.api.Assertions.*;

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

@Tag("tier1")
@Tag("phase3")
class Phase3Milestone4E2eTest {

  private static Path buildHelperJar(Path workDir, String jarName, Map<String, String> sources)
      throws IOException {
    Path srcDir = workDir.resolve("helper-src-" + jarName);
    Path clsDir = workDir.resolve("helper-cls-" + jarName);
    Files.createDirectories(srcDir);
    Files.createDirectories(clsDir);
    List<String> javacCmd = new java.util.ArrayList<>();
    javacCmd.add(CblangCliHarness.resolveJdkTool("javac").toString());
    javacCmd.add("-encoding");
    javacCmd.add("UTF-8");
    javacCmd.add("-d");
    javacCmd.add(clsDir.toString());
    for (var entry : sources.entrySet()) {
      Path f = srcDir.resolve(entry.getKey());
      Files.createDirectories(f.getParent());
      Files.writeString(f, entry.getValue(), StandardCharsets.UTF_8);
      javacCmd.add(f.toString());
    }
    CblangCliHarness.ProcessResult jc =
        CblangCliHarness.exec(javacCmd, workDir, Map.of(), true, CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(0, jc.exitCode(), () -> "Helper javac failed:\n" + jc.stderr());

    Path jarPath = workDir.resolve(jarName);
    Files.createDirectories(jarPath.getParent());
    try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
      try (var stream = Files.walk(clsDir)) {
        for (Path p : stream.filter(Files::isRegularFile).sorted().toList()) {
          String rel = clsDir.relativize(p).toString().replace('\\', '/');
          jos.putNextEntry(new JarEntry(rel));
          jos.write(Files.readAllBytes(p));
          jos.closeEntry();
        }
      }
    }
    return jarPath;
  }

  @Test
  void packagedBuildJarRunAndConfigPrecedence(@TempDir Path tempDir) throws IOException {
    Path cbl = tempDir.resolve("HELLO.cbl");
    Files.writeString(
        cbl,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELLO-PKG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        PROCEDURE DIVISION.
        DISPLAY "HELLO-FROM-PKG".
        MOVE 0 TO RETURN-CODE.
        STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 1. cblang build --package emits out/com/acme/app/HelloPkg.java and compiles/runs standalone
    Path outDir = tempDir.resolve("out");
    CblangCliHarness.ProcessResult buildRes =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--free",
            "--package",
            "com.acme.app",
            "-o",
            outDir.toString(),
            cbl.toString());
    assertEquals(0, buildRes.exitCode(), () -> buildRes.stderr());
    Path javaFile = outDir.resolve("com/acme/app/HelloPkg.java");
    assertTrue(Files.exists(javaFile));
    String src = Files.readString(javaFile, StandardCharsets.UTF_8);
    CblangCliHarness.assertStandaloneJavaContract(src, "com.acme.app", "HelloPkg", true);

    CblangCliHarness.ProcessResult jc = CblangCliHarness.javacStandalone(javaFile, outDir);
    assertEquals(0, jc.exitCode(), () -> jc.stderr());
    CblangCliHarness.ProcessResult jr =
        CblangCliHarness.javaStandalone("com.acme.app.HelloPkg", outDir);
    assertEquals(0, jr.exitCode(), () -> jr.stderr());
    assertEquals("HELLO-FROM-PKG", jr.stdout().trim());

    // 2. cblang build --package --jar --copy-runtime runs via java -jar
    Path jarOut = tempDir.resolve("dist/app.jar");
    CblangCliHarness.ProcessResult jarBuild =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--free",
            "--package",
            "com.acme.jarapp",
            "--jar",
            jarOut.toString(),
            "--copy-runtime",
            cbl.toString());
    assertEquals(0, jarBuild.exitCode(), () -> jarBuild.stderr());
    CblangCliHarness.ProcessResult jarRun =
        CblangCliHarness.exec(
            List.of(CblangCliHarness.resolveJdkTool("java").toString(), "-jar", jarOut.toString()),
            tempDir,
            Map.of(),
            true,
            CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(0, jarRun.exitCode(), () -> jarRun.stderr());
    assertEquals("HELLO-FROM-PKG", jarRun.stdout().trim());

    // 3. cblang.toml [compiler].package with profile override & CLI override
    Files.writeString(
        tempDir.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "HELLO.cbl"
        sources = ["HELLO.cbl"]

        [compiler]
        format = "free"
        package = "com.base.pkg"

        [profile.prod.compiler]
        package = "com.prod.pkg"
        """,
        StandardCharsets.UTF_8);

    Path prodOut = tempDir.resolve("prod-out");
    CblangCliHarness.ProcessResult prodBuild =
        CblangCliHarness.runRawCli(tempDir, "build", "--profile", "prod", "-o", prodOut.toString());
    assertEquals(0, prodBuild.exitCode(), () -> prodBuild.stderr());
    assertTrue(Files.exists(prodOut.resolve("com/prod/pkg/HelloPkg.java")));

    CblangCliHarness.ProcessResult runRes =
        CblangCliHarness.runRawCli(tempDir, "run", "--profile", "prod");
    assertEquals(0, runRes.exitCode(), () -> runRes.stderr());
    assertEquals("HELLO-FROM-PKG", runRes.stdout().trim());
  }

  @Test
  void javaCallsPackagedCblangProgramWithContextAndReturnCode(@TempDir Path tempDir)
      throws IOException {
    Path cbl = tempDir.resolve("PAYCALC.cbl");
    Files.writeString(
        cbl,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PAY-CALC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-VAL PIC X(20) VALUE SPACES.
        PROCEDURE DIVISION.
        ACCEPT WS-VAL FROM ENVIRONMENT "PAY_MODE".
        DISPLAY "MODE=" WS-VAL.
        MOVE 7 TO RETURN-CODE.
        STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path classesDir = tempDir.resolve("classes");
    CblangCliHarness.ProcessResult build =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--free",
            "--package",
            "com.acme.payroll",
            "--compile",
            "-o",
            classesDir.toString(),
            cbl.toString());
    assertEquals(0, build.exitCode(), () -> build.stderr());

    Path driver = tempDir.resolve("Driver.java");
    Files.writeString(
        driver,
        """
        import com.acme.payroll.PayCalc;
        import dev.cblang.runtime.config.CblRuntimeContext;

        public class Driver {
          public static void main(String[] args) {
            CblRuntimeContext ctx =
                CblRuntimeContext.builder().env(java.util.Map.of("PAY_MODE", "BATCH")).build();
            PayCalc prog = new PayCalc(ctx);
            prog.run();
            System.out.println("RC=" + prog.getReturnCode());
          }
        }
        """,
        StandardCharsets.UTF_8);

    CblangCliHarness.ProcessResult jc =
        CblangCliHarness.javacStandalone(driver, tempDir, classesDir.toString());
    assertEquals(0, jc.exitCode(), () -> jc.stderr());

    CblangCliHarness.ProcessResult jr =
        CblangCliHarness.javaStandalone("Driver", tempDir, classesDir.toString());
    assertEquals(0, jr.exitCode(), () -> jr.stderr());
    String[] lines = jr.stdout().trim().split("\\R");
    assertEquals("MODE=BATCH", lines[0].trim());
    assertEquals("RC=7", lines[1].trim());
  }

  @Test
  void cblangCallsJavaViaClasspathAndLibDirsWithFullMarshalingAndExceptions(@TempDir Path tempDir)
      throws IOException {
    Path libDir = tempDir.resolve("libs");
    Files.createDirectories(libDir);
    Path helperJar =
        buildHelperJar(
            tempDir,
            "libs/acme-interop.jar",
            Map.of(
                "com/acme/lib/InteropHelper.java",
                """
                package com.acme.lib;

                import java.io.IOException;
                import java.nio.charset.StandardCharsets;

                public class InteropHelper {
                  private final String prefix;

                  public InteropHelper(String prefix) {
                    this.prefix = prefix;
                  }

                  public String greet(String name) {
                    return prefix + ":" + name.trim();
                  }

                  public static boolean isPositive(int n) {
                    return n > 0;
                  }

                  public static void mutateCommarea(byte[] area) {
                    byte[] updated = "OK  9999".getBytes(StandardCharsets.ISO_8859_1);
                    System.arraycopy(updated, 0, area, 0, Math.min(updated.length, area.length));
                  }

                  public static String mayFail(boolean fail) throws IOException {
                    if (fail) {
                      throw new IOException("BOOM-IO");
                    }
                    return "CLEAN";
                  }

                  public static class Nested {
                    public static int add(int a, int b) {
                      return a + b;
                    }
                  }
                }
                """));
    assertTrue(Files.exists(helperJar));

    Path probeFile = tempDir.resolve("probe.txt");
    Files.writeString(probeFile, "hi", StandardCharsets.UTF_8);

    Path cbl = tempDir.resolve("INTEROP.cbl");
    Files.writeString(
        cbl,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INTEROP-E2E.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "com.acme.lib.InteropHelper"
            CLASS NESTED IS "com.acme.lib.InteropHelper.Nested"
            CLASS JPATH IS "java.nio.file.Path"
            CLASS JFILES IS "java.nio.file.Files".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-HELPER USAGE OBJECT REFERENCE HELPER VALUE NULL.
        01 WS-PATH USAGE OBJECT REFERENCE JPATH VALUE NULL.
        01 WS-GREET PIC X(20) VALUE SPACES.
        01 WS-BOOL PIC 9(1) VALUE 0.
        01 WS-SUM PIC 9(4) VALUE 0.
        01 WS-OUT PIC X(10) VALUE SPACES.
        01 WS-ERR-MSG PIC X(20) VALUE SPACES.
        01 WS-COMMAREA.
           05 CA-STATUS PIC X(4) VALUE "INIT".
           05 CA-CODE PIC 9(4) VALUE 1234.
        PROCEDURE DIVISION.
        INVOKE HELPER "NEW" USING "HI" RETURNING WS-HELPER.
        INVOKE WS-HELPER "greet" USING "COBOL" RETURNING WS-GREET.
        DISPLAY "GREET=" WS-GREET.

        INVOKE HELPER "isPositive" USING 5 RETURNING WS-BOOL.
        DISPLAY "POS=" WS-BOOL.

        INVOKE NESTED "add" USING 17 25 RETURNING WS-SUM.
        DISPLAY "SUM=" WS-SUM.

        INVOKE JPATH "of" USING "%s" RETURNING WS-PATH.
        INVOKE JFILES "exists" USING WS-PATH RETURNING WS-BOOL.
        DISPLAY "EXISTS=" WS-BOOL.

        INVOKE HELPER "mutateCommarea" USING BY VALUE WS-COMMAREA.
        DISPLAY "BYVAL=" CA-STATUS CA-CODE.

        INVOKE HELPER "mutateCommarea" USING BY REFERENCE WS-COMMAREA.
        DISPLAY "BYREF=" CA-STATUS CA-CODE.

        INVOKE HELPER "mayFail" USING 0 RETURNING WS-OUT
            ON EXCEPTION
                DISPLAY "UNEXPECTED-EX"
            NOT ON EXCEPTION
                DISPLAY "NOEX=" WS-OUT
        END-INVOKE.

        INVOKE HELPER "mayFail" USING 1 RETURNING WS-OUT
            ON EXCEPTION
                INVOKE EXCEPTION-OBJECT "getMessage" RETURNING WS-ERR-MSG
                DISPLAY "CAUGHT=" WS-ERR-MSG
                MOVE 0 TO RETURN-CODE
                STOP RUN
            NOT ON EXCEPTION
                DISPLAY "UNEXPECTED-OK"
        END-INVOKE.
        DISPLAY "AFTER-STOP-MUST-NOT-PRINT".
        STOP RUN.
        """
            .formatted(probeFile.toAbsolutePath().toString().replace("\\", "/")),
        StandardCharsets.UTF_8);

    // Run via -cp
    CblangCliHarness.ProcessResult runCp =
        CblangCliHarness.runRawCli(
            tempDir, "run", "--free", "-cp", helperJar.toString(), cbl.toString());
    assertEquals(0, runCp.exitCode(), () -> runCp.stderr());
    List<String> lines =
        runCp.stdout().lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
    assertEquals(
        List.of(
            "GREET=HI:COBOL",
            "POS=1",
            "SUM=0042",
            "EXISTS=1",
            "BYVAL=INIT1234",
            "BYREF=OK  9999",
            "NOEX=CLEAN",
            "CAUGHT=BOOM-IO"),
        lines);

    // Run via cblang.toml [libraries].lib-dirs (no -cp flag)
    Files.writeString(
        tempDir.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "INTEROP.cbl"

        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["libs"]
        """,
        StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult runToml = CblangCliHarness.runRawCli(tempDir, "run");
    assertEquals(0, runToml.exitCode(), () -> runToml.stderr());
    assertEquals(
        lines, runToml.stdout().lines().map(String::trim).filter(s -> !s.isEmpty()).toList());
  }
}
