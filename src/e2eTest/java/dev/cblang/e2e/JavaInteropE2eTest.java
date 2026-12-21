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

@Tag("interop")
class JavaInteropE2eTest {

  private static Path compileHelpers(Path workDir, String jarName, Map<String, String> sources)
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
    return clsDir;
  }

  private static Path buildHelperJar(Path workDir, String jarName, Map<String, String> sources)
      throws IOException {
    Path clsDir = compileHelpers(workDir, jarName, sources);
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

    Path cliOut = tempDir.resolve("cli-out");
    CblangCliHarness.ProcessResult cliBuild =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--profile",
            "prod",
            "--package",
            "com.cli.pkg",
            "-o",
            cliOut.toString());
    assertEquals(0, cliBuild.exitCode(), () -> cliBuild.stderr());
    assertTrue(Files.exists(cliOut.resolve("com/cli/pkg/HelloPkg.java")));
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

  @Test
  void nestedInvokeExceptionClausesExecuteCleanly(@TempDir Path tempDir) throws IOException {
    Path helperJar =
        buildHelperJar(
            tempDir,
            "libs/nested-ex.jar",
            Map.of(
                "com/acme/ex/ExApi.java",
                """
                package com.acme.ex;

                import java.io.IOException;

                public class ExApi {
                  public static String mayFail(boolean fail) throws IOException {
                    if (fail) {
                      throw new IOException("FAIL-NEST");
                    }
                    return "PASS";
                  }
                }
                """));

    Path cbl = tempDir.resolve("NESTED_INVOKE.cbl");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NESTED-INVOKE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS EXAPI IS "com.acme.ex.ExApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OUT  PIC X(10) VALUE SPACES.
        01 WS-FLAG PIC 9 VALUE 0.
        PROCEDURE DIVISION.
            INVOKE EXAPI "mayFail" USING 1 RETURNING WS-OUT
                ON EXCEPTION
                    DISPLAY "OUTER-EX"
                    IF WS-FLAG = 1
                        DISPLAY "INNER-THEN"
                NOT ON EXCEPTION
                    DISPLAY "BAD-NO-EX"
            END-INVOKE.
            INVOKE EXAPI "mayFail" USING 0 RETURNING WS-OUT
                ON EXCEPTION
                    IF WS-FLAG = 1
                        DISPLAY "INNER-SKIP"
                NOT ON EXCEPTION
                    DISPLAY "NOT-EX:" FUNCTION TRIM(WS-OUT)
            END-INVOKE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    CblangCliHarness.ProcessResult res =
        CblangCliHarness.runRawCli(tempDir, "run", "-cp", helperJar.toString(), cbl.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals("OUTER-EX\nNOT-EX:PASS\n", res.normalizedStdout());
  }

  @Test
  void invokeFloatReturnUsesFloatToDecPrecision(@TempDir Path tempDir) throws IOException {
    Path helperJar =
        buildHelperJar(
            tempDir,
            "libs/float-api.jar",
            Map.of(
                "com/acme/flt/FloatApi.java",
                """
                package com.acme.flt;

                public class FloatApi {
                  public static float primTenth() {
                    return 0.1f;
                  }

                  public static Float boxedTenth() {
                    return Float.valueOf(0.1f);
                  }
                }
                """));

    Path cbl = tempDir.resolve("FLOAT_RET.cbl");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FLOAT-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FAPI IS "com.acme.flt.FloatApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-D1 PIC 9V9(9) VALUE ZERO.
        01 WS-D2 PIC 9V9(9) VALUE ZERO.
        PROCEDURE DIVISION.
            INVOKE FAPI "primTenth" RETURNING WS-D1.
            INVOKE FAPI "boxedTenth" RETURNING WS-D2.
            DISPLAY WS-D1 "|" WS-D2.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    CblangCliHarness.ProcessResult res =
        CblangCliHarness.runRawCli(tempDir, "run", "-cp", helperJar.toString(), cbl.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals("0.100000000|0.100000000\n", res.normalizedStdout());
  }

  @Test
  void invokeChecksSelfBoundsOnTheCliJvm(@TempDir Path tempDir) throws IOException {
    Path jar =
        buildHelperJar(
            tempDir,
            "bounds.jar",
            Map.of(
                "api/Bounds.java",
                """
                package api;
                public class Bounds {
                  public static <T extends Comparable<T>> T max2(T a, T b) { return a; }
                  public static int host() { return Runtime.version().feature(); }
                }
                """));
    String program =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SELF-BOUND.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "api.Bounds"
            CLASS TS IS "java.sql.Timestamp"
            CLASS LD IS "java.time.LocalDate"
            CLASS STR IS "java.lang.String"
            CLASS NUM IS "java.lang.Integer".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-T OBJECT REFERENCE TS.
        01 WS-L OBJECT REFERENCE LD.
        01 WS-S OBJECT REFERENCE STR.
        01 WS-N OBJECT REFERENCE NUM.
        01 WS-R OBJECT REFERENCE.
        01 WS-JDK PIC 99.
        PROCEDURE DIVISION.
            INVOKE API "max2" USING WS-T WS-T RETURNING WS-R.
            INVOKE API "max2" USING WS-L WS-L RETURNING WS-R.
            INVOKE API "host" RETURNING WS-JDK.
            DISPLAY WS-JDK.
            STOP RUN.
        """;
    Path src = Files.writeString(tempDir.resolve("bounds.cbl"), program);
    var run =
        CblangCliHarness.runRawCli(tempDir, "run", "--free", "-cp", jar.toString(), src.toString());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals(Integer.toString(Runtime.version().feature()), run.stdout().trim());

    Files.writeString(src, program.replace("WS-T WS-T", "WS-S WS-N"));
    var invalid =
        CblangCliHarness.runRawCli(
            tempDir, "build", "--free", "-cp", jar.toString(), src.toString());
    assertEquals(1, invalid.exitCode(), invalid.stderr());
    assertTrue(invalid.stderr().contains("No compatible overload"), invalid.stderr());
  }

  @Test
  void invokeOnlyUsesPublicSourceVisibleBridgeTargets(@TempDir Path tempDir) throws IOException {
    Path cp =
        compileHelpers(
            tempDir,
            "bridges",
            Map.of(
                "api/Impl.java",
                    """
                    package api;
                    public class Impl {
                      public void accept(String s) { System.out.println(s); }
                    }
                    """,
                "api/Sub.java",
                    """
                    package api;
                    public class Sub extends Impl implements java.util.function.Consumer<String> {}
                    """,
                "api/Holder.java",
                    """
                    package api;
                    public class Holder implements Comparable<Holder> {
                      private void helper(Missing dependency) {}
                      public int compareTo(Holder other) { return 7; }
                    }
                    class Missing {}
                    """));
    Files.delete(cp.resolve("api/Missing.class"));
    String program =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BRIDGE-TEST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSUB IS "api.Sub"
            CLASS JH IS "api.Holder"
            CLASS JINT IS "java.lang.Integer".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S OBJECT REFERENCE JSUB.
        01 WS-H OBJECT REFERENCE JH.
        01 WS-I OBJECT REFERENCE JINT.
        01 WS-N PIC 9.
        PROCEDURE DIVISION.
            INVOKE JSUB "NEW" RETURNING WS-S.
            INVOKE WS-S "accept" USING "OK".
            INVOKE JH "NEW" RETURNING WS-H.
            INVOKE WS-H "compareTo" USING WS-H RETURNING WS-N.
            DISPLAY WS-N.
            STOP RUN.
        """;
    Path src = Files.writeString(tempDir.resolve("bridge.cbl"), program);
    var run =
        CblangCliHarness.runRawCli(tempDir, "run", "--free", "-cp", cp.toString(), src.toString());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("OK\n7\n", run.normalizedStdout());
    Files.writeString(src, program.replace("USING \"OK\"", "USING WS-I"));
    var invalid =
        CblangCliHarness.runRawCli(
            tempDir, "build", "--free", "-cp", cp.toString(), src.toString());
    assertEquals(1, invalid.exitCode(), invalid.stderr());
    assertTrue(
        invalid.stderr().contains("No compatible overload of method 'accept'"), invalid.stderr());
  }

  @Test
  void invokeVarargsBridgeAndProgramIdShadowingGuards(@TempDir Path tempDir) throws IOException {
    Path guardJar =
        buildHelperJar(
            tempDir,
            "libs/guard-lib.jar",
            Map.of(
                "com/acme/lib/HiddenArg.java",
                """
                package com.acme.lib;

                class HiddenArg {}
                """,
                "com/acme/lib/GuardApi.java",
                """
                package com.acme.lib;

                public class GuardApi {
                  public static String varCall(HiddenArg... xs) {
                    return "BAD";
                  }
                  public static int pick(CharSequence prefix, String... args) { return args.length; }
                  public static int pick(String prefix, Object arg) { return -1; }

                  public static class Nested {
                    public static String ok() {
                      return "NESTED";
                    }
                  }
                }
                """,
                "com/acme/lib/PubItem.java",
                """
                package com.acme.lib;

                public class PubItem {
                  public String label() {
                    return "BRIDGE-OK";
                  }
                }
                """,
                "com/acme/lib/PrivItem.java",
                """
                package com.acme.lib;

                class PrivItem extends PubItem {
                  @Override
                  public String label() {
                    return "BRIDGE-OK";
                  }
                }
                """,
                "com/acme/lib/BaseMaker.java",
                """
                package com.acme.lib;

                public class BaseMaker {
                  public PubItem make() {
                    return new PubItem();
                  }
                }
                """,
                "com/acme/lib/SubMaker.java",
                """
                package com.acme.lib;

                public class SubMaker extends BaseMaker {
                  @Override
                  public PrivItem make() {
                    return new PrivItem();
                  }
                }
                """,
                "Acme/lib/CapHelper.java",
                """
                package Acme.lib;

                public class CapHelper {
                  public static String ping() {
                    return "CAP";
                  }
                }
                """));

    // 1. Positive accessible public bridge method SubMaker.make() -> PubItem.
    Path bridgeSrc =
        Files.writeString(
            tempDir.resolve("bridge_ok.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BRIDGE-USER.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS SUBMAKER IS "com.acme.lib.SubMaker"
                CLASS GUARD IS "com.acme.lib.GuardApi"
                CLASS PUBITEM IS "com.acme.lib.PubItem".
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-MAKER USAGE OBJECT REFERENCE SUBMAKER.
            01 WS-PUB   USAGE OBJECT REFERENCE PUBITEM.
            01 WS-OUT   PIC X(12) VALUE SPACES.
            01 WS-N PIC 9.
            PROCEDURE DIVISION.
                INVOKE SUBMAKER "NEW" RETURNING WS-MAKER.
                INVOKE WS-MAKER "make" RETURNING WS-PUB.
                INVOKE WS-PUB "label" RETURNING WS-OUT.
                DISPLAY FUNCTION TRIM(WS-OUT).
                INVOKE GUARD "pick" USING "A" "B" "C" RETURNING WS-N.
                DISPLAY WS-N.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult bridgeRes =
        CblangCliHarness.runRawCli(
            tempDir, "run", "-cp", guardJar.toString(), bridgeSrc.toString());
    assertEquals(0, bridgeRes.exitCode(), bridgeRes.stderr());
    assertEquals("BRIDGE-OK\n2\n", bridgeRes.normalizedStdout());

    // 2. Negative 0-arg INVOKE to inaccessible varargs GuardApi.varCall(HiddenArg...) rejected at
    // semantic phase.
    Path varDir = Files.createDirectory(tempDir.resolve("neg-varargs"));
    Files.createDirectories(varDir.resolve("libs"));
    Files.copy(guardJar, varDir.resolve("libs/guard-lib.jar"));
    Files.writeString(
        varDir.resolve("cblang.toml"),
        """
        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["libs"]
        """,
        StandardCharsets.UTF_8);
    Path varSrc =
        Files.writeString(
            varDir.resolve("varargs_neg.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. VARARGS-NEG.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS GUARD IS "com.acme.lib.GuardApi".
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-OUT PIC X(10).
            PROCEDURE DIVISION.
                INVOKE GUARD "varCall" RETURNING WS-OUT.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    CblangCliHarness.assertSourceErrorOnBuildAndRun(varSrc, varDir);

    // 3. Negative --package com.acme.lib PROGRAM-ID. GUARD-API. FQCN collision rejected
    // semantically without reaching javac.
    Path fqcnDir = Files.createDirectory(tempDir.resolve("neg-fqcn"));
    Path fqcnOut = fqcnDir.resolve("out");
    Path fqcnSrc =
        Files.writeString(
            fqcnDir.resolve("fqcn_coll.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. GUARD-API.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS GUARD IS "com.acme.lib.GuardApi".
            PROCEDURE DIVISION.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    CblangCliHarness.ProcessResult fqcnBuild =
        CblangCliHarness.runRawCli(
            fqcnDir,
            "build",
            "--package",
            "com.acme.lib",
            "-cp",
            guardJar.toString(),
            "-o",
            fqcnOut.toString(),
            fqcnSrc.toString());
    assertNotEquals(0, fqcnBuild.exitCode());
    CblangCliHarness.assertHasFormattedError(fqcnBuild.stderr());
    CblangCliHarness.assertNoUnhandledJavaCrash(fqcnBuild.stderr());
    CblangCliHarness.assertNoJavaFiles(fqcnOut);

    // 4. Negative PROGRAM-ID. ACME. capitalized package-prefix shadowing against
    // "Acme.lib.CapHelper".
    Path acmeDir = Files.createDirectory(tempDir.resolve("neg-cap-pkg"));
    Files.createDirectories(acmeDir.resolve("libs"));
    Files.copy(guardJar, acmeDir.resolve("libs/guard-lib.jar"));
    Files.writeString(
        acmeDir.resolve("cblang.toml"),
        """
        [compiler]
        format = "free"

        [libraries]
        lib-dirs = ["libs"]
        """,
        StandardCharsets.UTF_8);
    Path acmeSrc =
        Files.writeString(
            acmeDir.resolve("cap_shadow.cbl"),
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. ACME.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            REPOSITORY.
                CLASS CAP IS "Acme.lib.CapHelper".
            PROCEDURE DIVISION.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    CblangCliHarness.assertSourceErrorOnBuildAndRun(acmeSrc, acmeDir);
  }

  @Test
  void multiReleaseJarOverloadValidationMatchesJava21(@TempDir Path tempDir) throws IOException {
    int hostFeature = Runtime.version().feature();
    String javac = CblangCliHarness.resolveJdkTool("javac").toString();
    String jarTool = CblangCliHarness.resolveJdkTool("jar").toString();
    String javaTool = CblangCliHarness.resolveJdkTool("java").toString();

    Path baseCls =
        compileMrSources(
            tempDir,
            javac,
            "base",
            21,
            Map.of(
                "q/Mix.java",
                "package q; public class Mix { public int pick(CharSequence s) { return 1; } int pick(String s) { return 2; } }",
                "q/Harmless.java",
                "package q; public class Harmless { public int ok() { return 42; } }"));

    Path mixJar = tempDir.resolve("mix.jar");
    List<String> jarCmd =
        new java.util.ArrayList<>(
            List.of(
                jarTool, "--create", "--file", mixJar.toString(), "-C", baseCls.toString(), "."));
    if (hostFeature > 21) {
      Path newerCls =
          compileMrSources(
              tempDir,
              javac,
              "newer",
              hostFeature,
              Map.of(
                  "q/Mix.java",
                  "package q; public class Mix { public int pick(CharSequence s) { return 1; } }"));
      jarCmd.addAll(
          List.of("--release", Integer.toString(hostFeature), "-C", newerCls.toString(), "."));
    }
    for (List<String> cmd :
        List.of(jarCmd, List.of(jarTool, "--validate", "--file", mixJar.toString()))) {
      var res =
          CblangCliHarness.exec(cmd, tempDir, Map.of(), true, CblangCliHarness.DEFAULT_TIMEOUT);
      assertEquals(0, res.exitCode(), res.stderr());
    }

    Path pickCbl =
        Files.writeString(
            tempDir.resolve("pick.cbl"),
            mrInvokeCobol("DEMO", "MIX", "q.Mix", "pick", "USING \"ABC\"", "WS-OUT"),
            StandardCharsets.UTF_8);

    Path clsOut = tempDir.resolve("cls-out");
    Path appJar = tempDir.resolve("app.jar");
    String cp = mixJar.toString();
    String src = pickCbl.toString();
    // Compiled modes must all match Java 21 shadowing diagnostics without publishing outputs.
    for (String[] args :
        List.of(
            new String[] {"run", "--free", "-cp", cp, "--package", "q", src},
            new String[] {
              "build",
              "--free",
              "--compile",
              "-o",
              clsOut.toString(),
              "-cp",
              cp,
              "--package",
              "q",
              src
            },
            new String[] {
              "build",
              "--free",
              "--jar",
              appJar.toString(),
              "--copy-runtime",
              "-cp",
              cp,
              "--package",
              "q",
              src
            })) {
      var res = CblangCliHarness.runRawCli(tempDir, args);
      assertNotEquals(0, res.exitCode(), String.join(" ", args));
      assertTrue(res.stderr().contains("shadowed in Java"), res.stderr());
    }
    assertFalse(Files.exists(clsOut.resolve("q/Demo.class")));
    assertFalse(Files.exists(appJar));

    // Source-only build preserves documented host JDK validation behavior.
    var srcOnly =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--free",
            "-o",
            tempDir.resolve("src-out").toString(),
            "-cp",
            cp,
            "--package",
            "q",
            src);
    if (hostFeature > 21) {
      assertEquals(0, srcOnly.exitCode(), srcOnly.stderr());
    } else {
      assertNotEquals(0, srcOnly.exitCode());
      assertTrue(srcOnly.stderr().contains("shadowed in Java"), srcOnly.stderr());
    }

    // Outside package q, package-private pick(String) is inaccessible; prints 01.
    var runOther =
        CblangCliHarness.runRawCli(tempDir, "run", "--free", "-cp", cp, "--package", "other", src);
    assertEquals(0, runOther.exitCode(), runOther.stderr());
    assertEquals("01", runOther.stdout().trim());

    // Non-shadowed class in the same MR JAR compiles to major version 65 and runs cleanly.
    Path harmlessCbl =
        Files.writeString(
            tempDir.resolve("harmless.cbl"),
            mrInvokeCobol("HARMLESS-DEMO", "HARMLESS", "q.Harmless", "ok", "", "WS-OUT"),
            StandardCharsets.UTF_8);
    Path harmlessJar = tempDir.resolve("harmless.jar");
    var harmlessBuild =
        CblangCliHarness.runRawCli(
            tempDir,
            "build",
            "--free",
            "--jar",
            harmlessJar.toString(),
            "--copy-runtime",
            "-cp",
            cp,
            "--package",
            "q",
            harmlessCbl.toString());
    assertEquals(0, harmlessBuild.exitCode(), harmlessBuild.stderr());
    try (var jf = new java.util.jar.JarFile(harmlessJar.toFile());
        var dis =
            new java.io.DataInputStream(
                jf.getInputStream(jf.getJarEntry("q/HarmlessDemo.class")))) {
      dis.skipNBytes(6);
      assertEquals(65, dis.readUnsignedShort());
    }
    var harmlessRun =
        CblangCliHarness.exec(
            List.of(
                javaTool,
                "-cp",
                harmlessJar
                    + java.io.File.pathSeparator
                    + harmlessJar.resolveSibling("cblang-runtime.jar")
                    + java.io.File.pathSeparator
                    + mixJar,
                "q.HarmlessDemo"),
            tempDir,
            Map.of(),
            true,
            CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(0, harmlessRun.exitCode(), harmlessRun.stderr());
    assertEquals("42", harmlessRun.stdout().trim());
  }

  private static Path compileMrSources(
      Path tempDir, String javac, String label, int release, Map<String, String> sources)
      throws IOException {
    Path srcDir = tempDir.resolve("mr-" + label + "-src");
    Path clsDir = Files.createDirectories(tempDir.resolve("mr-" + label + "-cls"));
    List<String> cmd =
        new java.util.ArrayList<>(
            List.of(
                javac,
                "--release",
                Integer.toString(release),
                "-encoding",
                "UTF-8",
                "-d",
                clsDir.toString()));
    for (var entry : sources.entrySet()) {
      Path src = srcDir.resolve(entry.getKey());
      Files.createDirectories(src.getParent());
      Files.writeString(src, entry.getValue(), StandardCharsets.UTF_8);
      cmd.add(src.toString());
    }
    var res = CblangCliHarness.exec(cmd, tempDir, Map.of(), true, CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(0, res.exitCode(), res.stderr());
    return clsDir;
  }

  private static String mrInvokeCobol(
      String programId, String alias, String className, String method, String using, String out) {
    return """
    IDENTIFICATION DIVISION.
    PROGRAM-ID. %s.
    ENVIRONMENT DIVISION.
    CONFIGURATION SECTION.
    REPOSITORY.
        CLASS %s IS "%s".
    DATA DIVISION.
    WORKING-STORAGE SECTION.
    01 WS-OBJ USAGE OBJECT REFERENCE %s.
    01 %s PIC 99.
    PROCEDURE DIVISION.
        INVOKE %s "NEW" RETURNING WS-OBJ.
        INVOKE WS-OBJ "%s" %s RETURNING %s.
        DISPLAY %s.
        STOP RUN.
    """
        .formatted(programId, alias, className, alias, out, alias, method, using, out, out);
  }
}
