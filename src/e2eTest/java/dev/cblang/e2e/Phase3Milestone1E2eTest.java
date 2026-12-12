package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.DEFAULT_TIMEOUT;
import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.resolveRuntimeClasspath;
import static dev.cblang.e2e.CblangCliHarness.runRawCli;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.e2e.CblangCliHarness.ProcessResult;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
}
