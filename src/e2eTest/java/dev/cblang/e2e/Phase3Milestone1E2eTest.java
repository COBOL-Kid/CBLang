package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.DEFAULT_TIMEOUT;
import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.javaStandalone;
import static dev.cblang.e2e.CblangCliHarness.javacStandalone;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.resolveRuntimeClasspath;
import static dev.cblang.e2e.CblangCliHarness.runRawCli;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.e2e.CblangCliHarness.ProcessResult;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E suite for Phase 3 Milestone 3.1: {@code cblang classpath}, {@code --compile},
 * {@code --jar}, {@code --copy-runtime}, {@code cblang.toml} discovery & zero-arg {@code build} /
 * {@code run}, {@code --profile}, {@code --no-config}, and runtime-resolved {@code [runtime.files]}
 * / {@code file-backend}.
 */
@Tag("tier1")
@Tag("phase3")
class Phase3Milestone1E2eTest {

  @Test
  void classpathSubcommandPrintsExistingRuntimeJar() {
    ProcessResult res = runRawCli(Path.of("."), "classpath");
    assertEquals(0, res.exitCode(), res.stderr());
    String runtimeJar = res.normalizedStdout().trim();
    assertFalse(runtimeJar.isEmpty());
    Path jarPath = Path.of(runtimeJar);
    assertTrue(Files.isRegularFile(jarPath), () -> "Expected runtime JAR at " + jarPath);
    assertEquals("cblang-runtime.jar", jarPath.getFileName().toString());
  }

  @Test
  void buildCompileJarAndCopyRuntimeWorkflows(@TempDir Path tmp) throws Exception {
    Path src = tmp.resolve("hello.cbl");
    Files.writeString(
        src,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PACK-DEMO.
        PROCEDURE DIVISION.
            DISPLAY "PACKAGED-OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 1. --compile + --copy-runtime
    Path classesOut = tmp.resolve("classes");
    ProcessResult compileRes =
        runRawCli(
            tmp,
            "build",
            src.toString(),
            "--free",
            "--compile",
            "--copy-runtime",
            "-o",
            classesOut.toString());
    assertEquals(0, compileRes.exitCode(), compileRes.stderr());
    assertTrue(Files.isRegularFile(classesOut.resolve("PackDemo.class")));
    assertTrue(Files.isRegularFile(classesOut.resolve("cblang-runtime.jar")));

    ProcessResult runClasses =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                classesOut + File.pathSeparator + classesOut.resolve("cblang-runtime.jar"),
                "PackDemo"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runClasses.exitCode(), runClasses.stderr());
    assertEquals("PACKAGED-OK\n", runClasses.normalizedStdout());

    // 2. --jar + --copy-runtime
    Path distDir = tmp.resolve("dist");
    Path appJar = distDir.resolve("app.jar");
    ProcessResult jarRes =
        runRawCli(
            tmp, "build", src.toString(), "--free", "--jar", appJar.toString(), "--copy-runtime");
    assertEquals(0, jarRes.exitCode(), jarRes.stderr());
    assertTrue(Files.isRegularFile(appJar));
    assertTrue(Files.isRegularFile(distDir.resolve("cblang-runtime.jar")));

    ProcessResult runJar =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                appJar + File.pathSeparator + distDir.resolve("cblang-runtime.jar"),
                "PackDemo"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runJar.exitCode(), runJar.stderr());
    assertEquals("PACKAGED-OK\n", runJar.normalizedStdout());

    // 3. `java -jar app.jar` resolves cblang-runtime.jar via MANIFEST Class-Path without -cp.
    ProcessResult runJavaDashJar =
        exec(
            List.of(resolveJdkTool("java").toString(), "-jar", "app.jar"),
            distDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runJavaDashJar.exitCode(), runJavaDashJar.stderr());
    assertEquals("PACKAGED-OK\n", runJavaDashJar.normalizedStdout());

    // 4. --jar + --copy-runtime -o <otherDir> writes relative POSIX Class-Path in MANIFEST.MF.
    Path altJar = tmp.resolve("alt-dist/app.jar");
    Path libsDir = tmp.resolve("libs");
    ProcessResult altJarRes =
        runRawCli(
            tmp,
            "build",
            src.toString(),
            "--free",
            "--jar",
            altJar.toString(),
            "--copy-runtime",
            "-o",
            libsDir.toString());
    assertEquals(0, altJarRes.exitCode(), altJarRes.stderr());
    assertTrue(Files.isRegularFile(libsDir.resolve("cblang-runtime.jar")));
    ProcessResult runAltDashJar =
        exec(
            List.of(resolveJdkTool("java").toString(), "-jar", altJar.toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runAltDashJar.exitCode(), runAltDashJar.stderr());
    assertEquals("PACKAGED-OK\n", runAltDashJar.normalizedStdout());

    // 5. Multi-source --jar normalizes entrypoint vs sources paths when setting Main-Class.
    Path multiDir = Files.createDirectory(tmp.resolve("multi"));
    Files.writeString(
        multiDir.resolve("a.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ENTRY-MAIN.
        PROCEDURE DIVISION.
            DISPLAY "MULTI-ENTRY-OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        multiDir.resolve("b.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER-PROG.
        PROCEDURE DIVISION.
            DISPLAY "HELPER".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        multiDir.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "a.cbl"
        sources = ["./a.cbl", "b.cbl"]

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    ProcessResult multiJarRes =
        runRawCli(multiDir, "build", "--jar", "out/multi.jar", "--copy-runtime");
    assertEquals(0, multiJarRes.exitCode(), multiJarRes.stderr());
    ProcessResult runMultiJar =
        exec(
            List.of(resolveJdkTool("java").toString(), "-jar", "multi.jar"),
            multiDir.resolve("out"),
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runMultiJar.exitCode(), runMultiJar.stderr());
    assertEquals("MULTI-ENTRY-OK\n", runMultiJar.normalizedStdout());
  }

  @Test
  void cblangTomlDiscoveryZeroArgBuildRunProfilesAndRuntimeFiles(@TempDir Path tmp)
      throws Exception {
    Path srcDir = Files.createDirectory(tmp.resolve("src"));
    Path dataDir = Files.createDirectory(tmp.resolve("data"));
    Files.writeString(dataDir.resolve("base.txt"), "BASE-LINE\n", StandardCharsets.UTF_8);
    Files.writeString(dataDir.resolve("alt.txt"), "ALT-PROFILE-LINE\n", StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("reader.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CONFIG-READER.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO INFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(20).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            DISPLAY WS-ST "|" IN-REC.
            CLOSE IN-FILE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        name = "config-reader"
        entrypoint = "src/reader.cbl"
        sources = ["src/reader.cbl"]

        [compiler]
        format = "free"
        output-dir = "build/gen"

        [runtime]
        file-backend = "local"

        [runtime.files]
        INFILE = "data/base.txt"

        [profile.alt.runtime.files]
        INFILE = "data/alt.txt"

        [profile.badbackend.runtime]
        file-backend = "missing-backend"
        """,
        StandardCharsets.UTF_8);

    // 1. Zero-arg `cblang build` uses project.sources, compiler.format=free, compiler.output-dir.
    ProcessResult zeroBuild = runRawCli(tmp, "build");
    assertEquals(0, zeroBuild.exitCode(), zeroBuild.stderr());
    assertTrue(Files.isRegularFile(tmp.resolve("build/gen/ConfigReader.java")));

    // 2. Zero-arg `cblang run` uses project.entrypoint and runtime [runtime.files] base binding.
    ProcessResult baseRun = runRawCli(tmp, "run");
    assertEquals(0, baseRun.exitCode(), baseRun.stderr());
    assertEquals("00|BASE-LINE           \n", baseRun.normalizedStdout());

    // 3. Zero-arg `cblang run --profile alt` forwards -Dcblang.profile=alt to child JVM.
    ProcessResult altRun = runRawCli(tmp, "run", "--profile", "alt");
    assertEquals(0, altRun.exitCode(), altRun.stderr());
    assertEquals("00|ALT-PROFILE-LINE    \n", altRun.normalizedStdout());

    // 4. Build once (--jar), run anywhere: same JAR switches files via -Dcblang.profile=alt!
    Path appJar = tmp.resolve("reader.jar");
    ProcessResult jarBuild = runRawCli(tmp, "build", "--jar", appJar.toString());
    assertEquals(0, jarBuild.exitCode(), jarBuild.stderr());

    ProcessResult jarBaseRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                appJar + File.pathSeparator + resolveRuntimeClasspath(),
                "ConfigReader"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jarBaseRun.exitCode(), jarBaseRun.stderr());
    assertEquals("00|BASE-LINE           \n", jarBaseRun.normalizedStdout());

    ProcessResult jarAltRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.profile=alt",
                "-cp",
                appJar + File.pathSeparator + resolveRuntimeClasspath(),
                "ConfigReader"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jarAltRun.exitCode(), jarAltRun.stderr());
    assertEquals("00|ALT-PROFILE-LINE    \n", jarAltRun.normalizedStdout());

    // 5. --no-config skips ./cblang.toml so zero-arg run fails with Usage:.
    ProcessResult noCfgRun = runRawCli(tmp, "run", "--no-config");
    assertFalse(noCfgRun.isSuccess());
    assertTrue(noCfgRun.stderr().contains("Usage:"), noCfgRun.stderr());

    // 6. Unknown runtime backend fails cleanly at runtime when selected via --profile.
    ProcessResult badBackendRun = runRawCli(tmp, "run", "--profile", "badbackend");
    assertFalse(badBackendRun.isSuccess());
    assertTrue(
        badBackendRun.stderr().contains("missing-backend"),
        () -> "Expected missing backend error: " + badBackendRun.stderr());
  }

  @Test
  void explicitSubConfigJarRunsOutsideProjectRootWithSystemPropertyProfile(@TempDir Path tmp)
      throws Exception {
    Path projDir = Files.createDirectory(tmp.resolve("proj"));
    Path subCfgDir = Files.createDirectory(projDir.resolve("config"));
    Path srcDir = Files.createDirectory(subCfgDir.resolve("src"));
    Path dataDir = Files.createDirectory(subCfgDir.resolve("data"));
    Path outsideDir = Files.createDirectory(tmp.resolve("outside"));
    Path jarPath = outsideDir.resolve("app.jar");

    Path prodData =
        Files.writeString(tmp.resolve("prod.txt"), "SUB-PROD-PROFILE\n", StandardCharsets.UTF_8);
    Files.writeString(dataDir.resolve("base.txt"), "SUB-BASE\n", StandardCharsets.UTF_8);
    Files.writeString(dataDir.resolve("qa.txt"), "SUB-QA-PROFILE\n", StandardCharsets.UTF_8);
    Files.writeString(
        srcDir.resolve("job.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-JOB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO INFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(20).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            DISPLAY WS-ST "|" IN-REC.
            CLOSE IN-FILE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    String prodPathToml = prodData.toAbsolutePath().toString().replace("\\", "/");
    Files.writeString(
        subCfgDir.resolve("cblang.toml"),
        """
        [project]
        name = "sub-job"
        entrypoint = "src/job.cbl"
        sources = ["src/job.cbl"]

        [compiler]
        format = "free"

        [runtime.files]
        INFILE = "data/base.txt"

        [profile.qa.runtime.files]
        INFILE = "data/qa.txt"

        [profile.prod.runtime.files]
        INFILE = "%s"
        """
            .formatted(prodPathToml),
        StandardCharsets.UTF_8);

    ProcessResult buildRes =
        runRawCli(
            projDir,
            "build",
            "--config",
            "config/cblang.toml",
            "--jar",
            jarPath.toString(),
            "--copy-runtime");
    assertEquals(0, buildRes.exitCode(), buildRes.stderr());

    // 1. Embedded META-INF/cblang/cblang.toml resolves -Dcblang.profile=prod without --config.
    ProcessResult runProd =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.profile=prod",
                "-jar",
                jarPath.getFileName().toString()),
            outsideDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runProd.exitCode(), runProd.stderr());
    assertEquals("00|SUB-PROD-PROFILE    \n", runProd.normalizedStdout());

    // 2. Explicit -Dcblang.config rebases relative [profile.qa.runtime.files] against subCfgDir.
    ProcessResult runQa =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.config=" + subCfgDir.resolve("cblang.toml").toAbsolutePath(),
                "-Dcblang.profile=qa",
                "-jar",
                jarPath.getFileName().toString()),
            outsideDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runQa.exitCode(), runQa.stderr());
    assertEquals("00|SUB-QA-PROFILE      \n", runQa.normalizedStdout());
  }

  @Test
  void caseInsensitiveProfileMapsAndToTomlRoundTrip(@TempDir Path tmp) throws Exception {
    Path basePay = Files.createDirectory(tmp.resolve("copy-base-pay"));
    Path altPay = Files.createDirectory(tmp.resolve("copy-alt-pay"));
    Path baseHdr = Files.createDirectory(tmp.resolve("copy-base-hdr"));
    Path altHdr = Files.createDirectory(tmp.resolve("copy-alt-hdr"));
    Path dataDir = Files.createDirectory(tmp.resolve("data"));

    Files.writeString(
        basePay.resolve("PAYMSG.cpy"),
        "01 WS-PAY-MSG PIC X(8) VALUE \"BASE-PAY\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        altPay.resolve("PAYMSG.cpy"),
        "01 WS-PAY-MSG PIC X(8) VALUE \"ALT-PAY \".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        baseHdr.resolve("HDRMSG.cpy"),
        "01 WS-HDR-MSG PIC X(8) VALUE \"BASE-HDR\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        altHdr.resolve("HDRMSG.cpy"),
        "01 WS-HDR-MSG PIC X(8) VALUE \"ALT-HDR \".\n",
        StandardCharsets.UTF_8);

    Files.writeString(dataDir.resolve("base-in.txt"), "BASE-IN\n", StandardCharsets.UTF_8);
    Files.writeString(dataDir.resolve("alt-in.txt"), "ALT-IN\n", StandardCharsets.UTF_8);

    Files.writeString(
        tmp.resolve("main.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CI-PROFILES.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO INFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-IN-ST.
            SELECT OUT-FILE ASSIGN TO outfile
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-OUT-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(8).
        FD OUT-FILE.
        01 OUT-REC PIC X(6).
        WORKING-STORAGE SECTION.
        COPY PAYMSG OF PAYLIB.
        COPY HDRMSG OF hdrlib.
        01 WS-IN-ST PIC X(2) VALUE "00".
        01 WS-OUT-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            CLOSE IN-FILE.
            OPEN OUTPUT OUT-FILE.
            MOVE "OUT-OK" TO OUT-REC.
            WRITE OUT-REC.
            CLOSE OUT-FILE.
            DISPLAY FUNCTION TRIM(WS-PAY-MSG) "|" FUNCTION TRIM(WS-HDR-MSG) "|"
                FUNCTION TRIM(IN-REC).
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // Exercise both override directions: UPPER->lower (PAYLIB/INFILE) and lower->UPPER
    // (hdrlib/outfile).
    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "main.cbl"

        [compiler]
        format = "free"

        [copybooks.libraries]
        PAYLIB = "copy-base-pay"
        hdrlib = "copy-base-hdr"

        [runtime.files]
        INFILE = "data/base-in.txt"
        outfile = "data/base-out.txt"

        [profile.alt.copybooks.libraries]
        paylib = "copy-alt-pay"
        HDRLIB = "copy-alt-hdr"

        [profile.alt.runtime.files]
        infile = "data/alt-in.txt"
        OUTFILE = "data/alt-out.txt"
        """,
        StandardCharsets.UTF_8);

    ProcessResult baseRes = runRawCli(tmp, "run");
    assertEquals(0, baseRes.exitCode(), baseRes.stderr());
    assertEquals("BASE-PAY|BASE-HDR|BASE-IN\n", baseRes.normalizedStdout());
    assertTrue(Files.isRegularFile(dataDir.resolve("base-out.txt")));
    assertFalse(Files.exists(dataDir.resolve("alt-out.txt")));

    Files.deleteIfExists(dataDir.resolve("base-out.txt"));
    ProcessResult altRes = runRawCli(tmp, "run", "--profile", "alt");
    assertEquals(0, altRes.exitCode(), altRes.stderr());
    assertEquals("ALT-PAY|ALT-HDR|ALT-IN\n", altRes.normalizedStdout());
    assertTrue(Files.isRegularFile(dataDir.resolve("alt-out.txt")));
    assertFalse(Files.exists(dataDir.resolve("base-out.txt")));

    // Out-of-process runtime JAR test verifying CblangConfig.parse(cfg.toToml()).equals(cfg).
    Path apiDir = Files.createDirectory(tmp.resolve("rt-api"));
    Path driver = apiDir.resolve("ConfigRoundTripDriver.java");
    Files.writeString(
        driver,
        """
        import dev.cblang.runtime.config.CblangConfig;
        import java.util.List;
        import java.util.Map;
        import java.util.Objects;

        public class ConfigRoundTripDriver {
          public static void main(String[] args) {
            String raw =
                \"\"\"
                [project]
                name = "round-trip"
                entrypoint = "src/main.cbl"
                sources = ["src/main.cbl", "src/helper.cbl"]

                [compiler]
                format = "free"
                package = "com.acme.cfg"
                output-dir = "build/gen"

                [copybooks]
                paths = ["inc", "inc/sub"]

                [copybooks.libraries]
                PAYLIB = "libs/base"
                "odd.key" = "libs/odd"

                [libraries]
                classpath = ["deps/a.jar"]
                lib-dirs = ["deps/dir"]

                [runtime]
                file-backend = "local"

                [runtime.files]
                INFILE = "data/in.txt"

                [profile.qa.project]
                entrypoint = "src/qa.cbl"

                [profile.qa.copybooks.libraries]
                paylib = "libs/qa"

                [profile.qa.runtime]
                file-backend = "local"

                [profile.qa.runtime.files]
                infile = "data/qa.txt"

                [profile.empty]
                \"\"\";
            CblangConfig cfg = CblangConfig.parse(raw);
            assertDeterministicRoundTrip(cfg);

            CblangConfig qa = CblangConfig.parse(cfg.toToml()).withProfile("qa");
            if (!"libs/qa".equals(qa.copybooks().libraries().get("paylib"))
                || qa.copybooks().libraries().containsKey("PAYLIB")) {
              throw new AssertionError("Case-insensitive copybook lib eviction failed: " + qa);
            }
            if (!"data/qa.txt".equals(qa.runtime().files().get("infile"))
                || qa.runtime().files().containsKey("INFILE")) {
              throw new AssertionError("Case-insensitive runtime files eviction failed: " + qa);
            }

            // Exercise escaping of quotes, backslashes, tabs, and control chars in keys & values.
            String oddVal = "dir\\\\sub\\\"q\\t\\u0001";
            CblangConfig escaped =
                new CblangConfig(
                    new CblangConfig.ProjectConfig("esc", "main.cbl", List.of("a.cbl", oddVal)),
                    new CblangConfig.CompilerConfig("free", "com.acme", "out"),
                    new CblangConfig.CopybooksConfig(List.of(oddVal), Map.of("odd.key", oddVal)),
                    new CblangConfig.LibrariesConfig(List.of("lib/a.jar"), List.of("libs")),
                    new CblangConfig.RuntimeConfig("local", Map.of("DD-1", oddVal)),
                    Map.of(
                        "my.prof",
                        new CblangConfig.ProfileConfig(
                            null, null, null, null, null, Map.of(), null, null, null)));
            assertDeterministicRoundTrip(escaped);
            System.out.println("TOML-ROUNDTRIP-OK");
          }

          private static void assertDeterministicRoundTrip(CblangConfig cfg) {
            String emitted = cfg.toToml();
            CblangConfig roundTripped = CblangConfig.parse(emitted);
            if (!Objects.equals(cfg, roundTripped)) {
              throw new AssertionError("Mismatch after toToml round-trip:\\n" + emitted);
            }
            if (!Objects.equals(emitted, roundTripped.toToml())) {
              throw new AssertionError("Non-deterministic toToml output");
            }
          }
        }
        """,
        StandardCharsets.UTF_8);
    ProcessResult jc = javacStandalone(driver, apiDir);
    assertEquals(0, jc.exitCode(), jc.stderr());
    ProcessResult jr = javaStandalone("ConfigRoundTripDriver", apiDir);
    assertEquals(0, jr.exitCode(), jr.stderr());
    assertEquals("TOML-ROUNDTRIP-OK\n", jr.normalizedStdout());
  }

  @Test
  void jarDefaultProfileBakingPrecedenceAndSubConfigRebasing(@TempDir Path tmp) throws Exception {
    Path projDir = Files.createDirectory(tmp.resolve("proj"));
    Path cfgDir = Files.createDirectory(projDir.resolve("config"));
    Path srcDir = Files.createDirectory(cfgDir.resolve("src"));
    Path copyBase = Files.createDirectory(cfgDir.resolve("copy-base"));
    Path copyQa = Files.createDirectory(cfgDir.resolve("copy-qa"));
    Path cfgData = Files.createDirectory(cfgDir.resolve("data"));

    Files.writeString(
        copyBase.resolve("MSG.cpy"),
        "01 WS-TAG PIC X(4) VALUE \"BASE\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        copyQa.resolve("MSG.cpy"), "01 WS-TAG PIC X(4) VALUE \"QA  \".\n", StandardCharsets.UTF_8);
    Files.writeString(cfgData.resolve("base.txt"), "BASE-SRC\n", StandardCharsets.UTF_8);
    Files.writeString(cfgData.resolve("qa.txt"), "QA-SRC\n", StandardCharsets.UTF_8);
    Files.writeString(cfgData.resolve("prod.txt"), "PROD-SRC\n", StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("job.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROFILE-JAR-JOB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO INFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(12).
        WORKING-STORAGE SECTION.
        COPY MSG OF PAYLIB.
        01 WS-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            CLOSE IN-FILE.
            DISPLAY WS-TAG "|" FUNCTION TRIM(IN-REC).
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        cfgDir.resolve("cblang.toml"),
        """
        [project]
        name = "profile-jar-job"
        entrypoint = "src/job.cbl"
        sources = ["src/job.cbl"]

        [compiler]
        format = "free"

        [copybooks.libraries]
        PAYLIB = "copy-base"

        [runtime.files]
        INFILE = "data/base.txt"

        [profile.qa.copybooks.libraries]
        paylib = "copy-qa"

        [profile.qa.runtime.files]
        infile = "data/qa.txt"

        [profile.prod.runtime.files]
        INFILE = "data/prod.txt"
        """,
        StandardCharsets.UTF_8);

    Path jarPath = projDir.resolve("dist/app.jar");
    ProcessResult buildRes =
        runRawCli(
            projDir,
            "build",
            "--config",
            "config/cblang.toml",
            "--profile",
            "qa",
            "--jar",
            "dist/app.jar",
            "--copy-runtime");
    assertEquals(0, buildRes.exitCode(), buildRes.stderr());
    assertTrue(Files.isRegularFile(jarPath));
    assertTrue(Files.isRegularFile(projDir.resolve("dist/cblang-runtime.jar")));

    // Verify MANIFEST header, default-profile resource, and CWD-rebased TOML without abs build
    // path.
    String absProj = projDir.toAbsolutePath().normalize().toString();
    try (JarFile jf = new JarFile(jarPath.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertEquals("qa", attrs.getValue("CBLang-Default-Profile"));

      JarEntry defProfEntry = jf.getJarEntry("META-INF/cblang/default-profile");
      assertNotNull(defProfEntry, "Missing META-INF/cblang/default-profile");
      try (InputStream in = jf.getInputStream(defProfEntry)) {
        assertEquals("qa", new String(in.readAllBytes(), StandardCharsets.UTF_8).trim());
      }

      JarEntry tomlEntry = jf.getJarEntry("META-INF/cblang/cblang.toml");
      assertNotNull(tomlEntry, "Missing META-INF/cblang/cblang.toml");
      try (InputStream in = jf.getInputStream(tomlEntry)) {
        String embeddedToml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        String normalizedToml = embeddedToml.replace("\\\\", "/").replace("\\", "/");
        String normalizedAbsProj = absProj.replace("\\", "/");
        assertTrue(
            normalizedToml.contains("config/data/qa.txt"),
            () -> "Expected rebased config/data/qa.txt in:\n" + embeddedToml);
        assertTrue(
            normalizedToml.contains("config/data/prod.txt"),
            () -> "Expected rebased config/data/prod.txt in:\n" + embeddedToml);
        assertFalse(
            embeddedToml.contains(absProj) || normalizedToml.contains(normalizedAbsProj),
            () -> "Embedded cblang.toml must not leak absolute build path:\n" + embeddedToml);
      }
    }

    // Relocate JAR + runtime JAR to a totally separate dir mimicking deployment CWD.
    Path relocDir = Files.createDirectory(tmp.resolve("relocated"));
    Path relocCfgData = Files.createDirectories(relocDir.resolve("config/data"));
    Files.copy(jarPath, relocDir.resolve("app.jar"));
    Files.copy(projDir.resolve("dist/cblang-runtime.jar"), relocDir.resolve("cblang-runtime.jar"));
    Files.writeString(relocCfgData.resolve("base.txt"), "BASE-DATA\n", StandardCharsets.UTF_8);
    Files.writeString(relocCfgData.resolve("qa.txt"), "QA-DATA\n", StandardCharsets.UTF_8);
    Files.writeString(relocCfgData.resolve("prod.txt"), "PROD-DATA\n", StandardCharsets.UTF_8);

    // 1. Default run applies baked 'qa' profile.
    ProcessResult defaultRun =
        exec(
            List.of(resolveJdkTool("java").toString(), "-jar", "app.jar"),
            relocDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, defaultRun.exitCode(), defaultRun.stderr());
    assertEquals("QA  |QA-DATA\n", defaultRun.normalizedStdout());

    // 2. -Dcblang.profile=prod overrides baked default profile.
    ProcessResult propOverrideRun =
        exec(
            List.of(resolveJdkTool("java").toString(), "-Dcblang.profile=prod", "-jar", "app.jar"),
            relocDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, propOverrideRun.exitCode(), propOverrideRun.stderr());
    assertEquals("QA  |PROD-DATA\n", propOverrideRun.normalizedStdout());

    // 3. CBLANG_PROFILE=prod overrides baked default profile.
    ProcessResult envOverrideRun =
        exec(
            List.of(resolveJdkTool("java").toString(), "-jar", "app.jar"),
            relocDir,
            Map.of("CBLANG_PROFILE", "prod"),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, envOverrideRun.exitCode(), envOverrideRun.stderr());
    assertEquals("QA  |PROD-DATA\n", envOverrideRun.normalizedStdout());

    // 4. External -Dcblang.config without [profile.qa] must ignore JAR's default-profile.
    Path extDir = Files.createDirectory(tmp.resolve("external"));
    Files.writeString(extDir.resolve("ext.txt"), "EXT-DATA\n", StandardCharsets.UTF_8);
    Path extToml =
        Files.writeString(
            extDir.resolve("ext.toml"),
            """
            [runtime.files]
            INFILE = "ext.txt"
            """,
            StandardCharsets.UTF_8);
    ProcessResult extRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.config=" + extToml.toAbsolutePath(),
                "-jar",
                "app.jar"),
            relocDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, extRun.exitCode(), extRun.stderr());
    assertEquals("QA  |EXT-DATA\n", extRun.normalizedStdout());

    // 5. Local ./cblang.toml without [profile.qa] overrides JAR config and ignores default-profile.
    Path cwdCfgDir = Files.createDirectory(tmp.resolve("cwd-cfg"));
    Files.writeString(cwdCfgDir.resolve("cwd.txt"), "CWD-DATA\n", StandardCharsets.UTF_8);
    Files.writeString(
        cwdCfgDir.resolve("cblang.toml"),
        """
        [runtime.files]
        INFILE = "cwd.txt"
        """,
        StandardCharsets.UTF_8);
    ProcessResult cwdRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-jar",
                relocDir.resolve("app.jar").toAbsolutePath().toString()),
            cwdCfgDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, cwdRun.exitCode(), cwdRun.stderr());
    assertEquals("QA  |CWD-DATA\n", cwdRun.normalizedStdout());

    // 6. -Dcblang.noConfig=true bypasses config & default-profile cleanly, resolving DD_INFILE.
    Path ddFile = Files.writeString(tmp.resolve("dd.txt"), "DD-DATA\n", StandardCharsets.UTF_8);
    ProcessResult noCfgRun =
        exec(
            List.of(resolveJdkTool("java").toString(), "-Dcblang.noConfig=true", "-jar", "app.jar"),
            relocDir,
            Map.of("DD_INFILE", ddFile.toAbsolutePath().toString()),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, noCfgRun.exitCode(), noCfgRun.stderr());
    assertEquals("QA  |DD-DATA\n", noCfgRun.normalizedStdout());
  }

  @Test
  void twoJarClasspathCodeSourceConfigIsolationAndOverloads(@TempDir Path tmp) throws Exception {
    Path dirA = Files.createDirectory(tmp.resolve("proj-a"));
    Path dirB = Files.createDirectory(tmp.resolve("proj-b"));

    Files.writeString(
        dirA.resolve("prog_a.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROG-A.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO DATAIN
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(12).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            CLOSE IN-FILE.
            DISPLAY FUNCTION TRIM(IN-REC).
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        dirA.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "prog_a.cbl"

        [compiler]
        format = "free"

        [runtime.files]
        DATAIN = "base-a.txt"

        [profile.pa.runtime.files]
        DATAIN = "a-prof.txt"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        dirB.resolve("prog_b.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PROG-B.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO DATAIN
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(12).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC X(2) VALUE "00".
        PROCEDURE DIVISION.
            OPEN INPUT IN-FILE.
            READ IN-FILE.
            CLOSE IN-FILE.
            DISPLAY FUNCTION TRIM(IN-REC).
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        dirB.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "prog_b.cbl"

        [compiler]
        format = "free"

        [runtime.files]
        DATAIN = "base-b.txt"

        [profile.pb.runtime.files]
        DATAIN = "b-prof.txt"
        """,
        StandardCharsets.UTF_8);

    Path runDir = Files.createDirectory(tmp.resolve("run-isolated"));
    Files.writeString(runDir.resolve("a-prof.txt"), "A-PROF\n", StandardCharsets.UTF_8);
    Files.writeString(runDir.resolve("b-prof.txt"), "B-PROF\n", StandardCharsets.UTF_8);

    Path jarA = runDir.resolve("ProgA.jar");
    Path jarB = runDir.resolve("ProgB.jar");
    ProcessResult buildA =
        runRawCli(dirA, "build", "--profile", "pa", "--jar", jarA.toAbsolutePath().toString());
    assertEquals(0, buildA.exitCode(), buildA.stderr());
    ProcessResult buildB =
        runRawCli(
            dirB,
            "build",
            "--profile",
            "pb",
            "--jar",
            jarB.toAbsolutePath().toString(),
            "--copy-runtime");
    assertEquals(0, buildB.exitCode(), buildB.stderr());

    // ProgB.jar earlier on classpath must not shadow ProgA's CodeSource config or default-profile.
    String cpBFirst =
        "ProgB.jar" + File.pathSeparator + "ProgA.jar" + File.pathSeparator + "cblang-runtime.jar";
    ProcessResult runA =
        exec(
            List.of(resolveJdkTool("java").toString(), "-cp", cpBFirst, "ProgA"),
            runDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runA.exitCode(), runA.stderr());
    assertEquals("A-PROF\n", runA.normalizedStdout());

    String cpAFirst =
        "ProgA.jar" + File.pathSeparator + "ProgB.jar" + File.pathSeparator + "cblang-runtime.jar";
    ProcessResult runB =
        exec(
            List.of(resolveJdkTool("java").toString(), "-cp", cpAFirst, "ProgB"),
            runDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runB.exitCode(), runB.stderr());
    assertEquals("B-PROF\n", runB.normalizedStdout());

    // Java host exercising new ProgA(), new ProgB(), plus 0-arg resolveDefault() & 1-arg
    // fromMainArgs(String[]) compatibility overloads.
    Path hostDir = Files.createDirectory(tmp.resolve("host-src"));
    Path hostDriver = hostDir.resolve("HostDriver.java");
    Files.writeString(
        hostDriver,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import java.util.List;

        public class HostDriver {
          public static void main(String[] args) {
            new ProgA().run();
            new ProgB().run();
            CblRuntimeContext defCtx = CblRuntimeContext.resolveDefault();
            CblRuntimeContext argCtx = CblRuntimeContext.fromMainArgs(new String[] {"x", "y"});
            if (!"local".equals(defCtx.fileBackend())
                || !List.of("x", "y").equals(argCtx.commandLineArgs())) {
              throw new AssertionError("Compatibility overload mismatch");
            }
            System.out.println("COMPAT-OK");
          }
        }
        """,
        StandardCharsets.UTF_8);

    ProcessResult jc =
        javacStandalone(
            hostDriver, runDir, jarA.toAbsolutePath() + File.pathSeparator + jarB.toAbsolutePath());
    assertEquals(0, jc.exitCode(), jc.stderr());

    ProcessResult jr =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                "." + File.pathSeparator + cpBFirst,
                "HostDriver"),
            runDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jr.exitCode(), jr.stderr());
    assertEquals("A-PROF\nB-PROF\nCOMPAT-OK\n", jr.normalizedStdout());
  }

  @Test
  void sourceDeduplicationWithoutEntrypointCliMultiFileJarWarningAndCopyRuntime(@TempDir Path tmp)
      throws Exception {
    Path dedupDir = Files.createDirectory(tmp.resolve("dedup"));
    Path srcDir = Files.createDirectory(dedupDir.resolve("src"));
    Files.writeString(
        srcDir.resolve("a.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEDUP-A.
        PROCEDURE DIVISION.
            DISPLAY "DEDUP-A-OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        srcDir.resolve("b.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEDUP-B.
        PROCEDURE DIVISION.
            DISPLAY "DEDUP-B-OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        dedupDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["src/a.cbl", "./src/a.cbl", "src/b.cbl"]

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);

    // 1. project.sources deduplicates identical canonical paths even when entrypoint is unset.
    ProcessResult dedupBuild = runRawCli(dedupDir, "build", "-o", "out");
    assertEquals(0, dedupBuild.exitCode(), dedupBuild.stderr());
    assertEquals("", dedupBuild.normalizedStderr());
    assertTrue(Files.isRegularFile(dedupDir.resolve("out/DedupA.java")));
    assertTrue(Files.isRegularFile(dedupDir.resolve("out/DedupB.java")));

    ProcessResult tomlJar =
        runRawCli(dedupDir, "build", "--jar", "dist/toml-multi.jar", "--copy-runtime");
    assertEquals(0, tomlJar.exitCode(), tomlJar.stderr());
    assertTrue(tomlJar.stderr().contains("Main-Class"), tomlJar.stderr());
    try (JarFile jf = new JarFile(dedupDir.resolve("dist/toml-multi.jar").toFile())) {
      assertNull(jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }

    // True duplicate FQCN from two distinct source files must still be rejected cleanly.
    Path dupDir = Files.createDirectory(tmp.resolve("true-dup"));
    Path dupSrcDir = Files.createDirectory(dupDir.resolve("src"));
    Files.copy(srcDir.resolve("a.cbl"), dupSrcDir.resolve("a.cbl"));
    Files.copy(srcDir.resolve("a.cbl"), dupSrcDir.resolve("a_copy.cbl"));
    Files.writeString(
        dupDir.resolve("cblang.toml"),
        """
        [project]
        sources = ["src/a.cbl", "src/a_copy.cbl"]

        [compiler]
        format = "free"
        """,
        StandardCharsets.UTF_8);
    ProcessResult trueDupRes = runRawCli(dupDir, "build");
    assertFalse(trueDupRes.isSuccess());
    assertTrue(
        trueDupRes.stderr().contains("duplicate generated Java class"),
        () -> "Expected duplicate generated Java class error:\n" + trueDupRes.stderr());

    // 2. Explicit CLI multi-file --jar warns about omitting Main-Class without mentioning
    // "project.entrypoint".
    Path cliDir = Files.createDirectory(tmp.resolve("cli-multi"));
    Files.copy(srcDir.resolve("a.cbl"), cliDir.resolve("a.cbl"));
    Files.copy(srcDir.resolve("b.cbl"), cliDir.resolve("b.cbl"));
    ProcessResult cliMultiJar =
        runRawCli(
            cliDir,
            "build",
            "a.cbl",
            "b.cbl",
            "--free",
            "--jar",
            "dist/cli-multi.jar",
            "--copy-runtime");
    assertEquals(0, cliMultiJar.exitCode(), cliMultiJar.stderr());
    assertTrue(cliMultiJar.stderr().contains("warning:"), cliMultiJar.stderr());
    assertTrue(cliMultiJar.stderr().contains("Main-Class"), cliMultiJar.stderr());
    assertFalse(
        cliMultiJar.stderr().contains("project.entrypoint"),
        () ->
            "Explicit CLI multi-file --jar must not mention project.entrypoint:\n"
                + cliMultiJar.stderr());
    Path cliJarPath = cliDir.resolve("dist/cli-multi.jar");
    try (JarFile jf = new JarFile(cliJarPath.toFile())) {
      assertNull(jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }
    ProcessResult runCliMulti =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-cp",
                cliJarPath + File.pathSeparator + cliDir.resolve("dist/cblang-runtime.jar"),
                "DedupB"),
            cliDir,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runCliMulti.exitCode(), runCliMulti.stderr());
    assertEquals("DEDUP-B-OK\n", runCliMulti.normalizedStdout());

    // 3. --copy-runtime -o "spaced libs" URI-encodes %20 in MANIFEST Class-Path and executes.
    Path spacedJar = cliDir.resolve("dist/spaced-app.jar");
    ProcessResult spacedBuild =
        runRawCli(
            cliDir,
            "build",
            "a.cbl",
            "--free",
            "--jar",
            "dist/spaced-app.jar",
            "--copy-runtime",
            "-o",
            "spaced libs");
    assertEquals(0, spacedBuild.exitCode(), spacedBuild.stderr());
    assertTrue(Files.isRegularFile(cliDir.resolve("spaced libs/cblang-runtime.jar")));
    try (JarFile jf = new JarFile(spacedJar.toFile())) {
      String cpAttr = jf.getManifest().getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
      assertNotNull(cpAttr);
      assertTrue(cpAttr.contains("%20"), () -> "Expected URI-encoded %20 in Class-Path: " + cpAttr);
    }
    ProcessResult runSpaced =
        exec(
            List.of(
                resolveJdkTool("java").toString(), "-jar", spacedJar.toAbsolutePath().toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, runSpaced.exitCode(), runSpaced.stderr());
    assertEquals("DEDUP-A-OK\n", runSpaced.normalizedStdout());
  }
}
