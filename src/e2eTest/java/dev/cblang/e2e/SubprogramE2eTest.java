package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.runRawCli;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.e2e.CblangCliHarness.ProcessResult;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Opaque-box CLI E2E tests for Phase 4.2 subprograms, multi-file run, and programs index. */
@Tag("scenarios")
class SubprogramE2eTest {

  @TempDir Path tempDir;

  private static final String MAIN_CBL =
      """
      IDENTIFICATION DIVISION.
      PROGRAM-ID. MAIN-APP.
      DATA DIVISION.
      WORKING-STORAGE SECTION.
      01 WS-MSG PIC X(12) VALUE "START       ".
      01 WS-SUB PIC X(10) VALUE "HELPER-SUB".
      PROCEDURE DIVISION.
          CALL WS-SUB USING BY REFERENCE WS-MSG.
          DISPLAY WS-MSG.
          STOP RUN.
      """;

  private static final String SUB_CBL =
      """
      IDENTIFICATION DIVISION.
      PROGRAM-ID. HELPER-SUB.
      DATA DIVISION.
      LINKAGE SECTION.
      01 LK-MSG PIC X(12).
      PROCEDURE DIVISION USING LK-MSG.
          MOVE "CALLED OK!  " TO LK-MSG.
          EXIT PROGRAM.
      """;

  @Test
  void multiFileRunExecutesDynamicCall() throws Exception {
    Path mainFile = tempDir.resolve("main.cbl");
    Path subFile = tempDir.resolve("sub.cbl");
    Files.writeString(mainFile, MAIN_CBL, StandardCharsets.UTF_8);
    Files.writeString(subFile, SUB_CBL, StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCli(tempDir, "run", "--free", mainFile.toString(), subFile.toString());
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("CALLED OK!  \n", res.stdout());
  }

  @Test
  void buildJarEmitsProgramsIndexAndRunsDynamicCall() throws Exception {
    Path mainFile = tempDir.resolve("main.cbl");
    Path subFile = tempDir.resolve("sub.cbl");
    Path jarFile = tempDir.resolve("app.jar");
    Files.writeString(mainFile, MAIN_CBL, StandardCharsets.UTF_8);
    Files.writeString(subFile, SUB_CBL, StandardCharsets.UTF_8);

    ProcessResult buildRes =
        runRawCli(
            tempDir,
            "build",
            "--free",
            "--package",
            "com.example.sub",
            "--jar",
            jarFile.toString(),
            "--copy-runtime",
            mainFile.toString(),
            subFile.toString());
    assertEquals(0, buildRes.exitCode(), () -> "build stderr: " + buildRes.stderr());
    assertTrue(Files.isRegularFile(jarFile));

    try (JarFile jf = new JarFile(jarFile.toFile())) {
      JarEntry entry = jf.getJarEntry("META-INF/cblang/programs");
      assertNotNull(entry, "JAR must contain META-INF/cblang/programs");
      try (InputStream in = jf.getInputStream(entry)) {
        String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(
            "HELPER-SUB=com.example.sub.HelperSub\nMAIN-APP=com.example.sub.MainApp\n", content);
      }
    }

    Path javaBin = resolveJdkTool("java");
    String cp = jarFile + java.io.File.pathSeparator + tempDir.resolve("cblang-runtime.jar");
    ProcessResult runRes =
        exec(List.of(javaBin.toString(), "-cp", cp, "com.example.sub.MainApp"), tempDir);
    assertEquals(0, runRes.exitCode(), () -> "java stderr: " + runRes.stderr());
    assertEquals("CALLED OK!  \n", runRes.stdout());
  }

  @Test
  void runtimeProgramsConfigAndCompileInPlaceRebuildWithCblSubprogram() throws Exception {
    Path subDir = tempDir.resolve("sublib");
    Files.createDirectories(subDir);
    Path subFile = subDir.resolve("helper.cbl");
    Files.writeString(subFile, SUB_CBL, StandardCharsets.UTF_8);

    // Compile subprogram into sublib using --compile --package com.acme.lib
    ProcessResult subBuild1 =
        runRawCli(
            subDir,
            "build",
            "--free",
            "--package",
            "com.acme.lib",
            "--compile",
            "-o",
            ".",
            subFile.toString());
    assertEquals(0, subBuild1.exitCode(), () -> "subBuild1 stderr: " + subBuild1.stderr());
    assertTrue(Files.isRegularFile(subDir.resolve("META-INF/cblang/programs")));

    // Rebuild in-place with -cp . (verifies ClassFileInspector accepts sole CblSubprogram
    // interface!)
    ProcessResult subBuild2 =
        runRawCli(
            subDir,
            "build",
            "--free",
            "--package",
            "com.acme.lib",
            "--compile",
            "-cp",
            ".",
            "-o",
            ".",
            subFile.toString());
    assertEquals(0, subBuild2.exitCode(), () -> "subBuild2 stderr: " + subBuild2.stderr());

    // Run main with [runtime.programs] pointing to com.acme.lib.HelperSub via cblang.toml
    Path mainDir = tempDir.resolve("app");
    Files.createDirectories(mainDir);
    Path mainFile = mainDir.resolve("main.cbl");
    Files.writeString(mainFile, MAIN_CBL, StandardCharsets.UTF_8);
    Path tomlFile = mainDir.resolve("cblang.toml");
    Files.writeString(
        tomlFile,
        """
        [project]
        entrypoint = "main.cbl"

        [libraries]
        classpath = ["../sublib"]

        [runtime.programs]
        HELPER-SUB = "com.acme.lib.HelperSub"
        """,
        StandardCharsets.UTF_8);

    ProcessResult runRes = runRawCli(mainDir, "run", "--free", "--config", tomlFile.toString());
    assertEquals(0, runRes.exitCode(), () -> "run stderr: " + runRes.stderr());
    assertEquals("CALLED OK!  \n", runRes.stdout());
  }

  @Test
  void stopRunUnwindsAndNumericContentAndBigDecimalByValueWorkEndToEnd() throws Exception {
    Path mainFile = tempDir.resolve("num_main.cbl");
    Path subFile = tempDir.resolve("num_sub.cbl");
    Path stopFile = tempDir.resolve("stop_sub.cbl");
    Files.writeString(
        mainFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NUM-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N   PIC 9(4) VALUE 42.
        01 WS-AMT PIC 9(4)V99 VALUE 123.45.
        PROCEDURE DIVISION.
            CALL "NUM-SUB" USING BY CONTENT WS-N BY VALUE WS-AMT.
            DISPLAY "AFTER-N=" WS-N.
            CALL "STOP-SUB"
                NOT ON EXCEPTION DISPLAY "NOT-EX-BAD"
            END-CALL.
            DISPLAY "AFTER-STOP-BAD".
            STOP RUN RETURNING 1.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        subFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NUM-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N   PIC 9(4).
        01 LK-AMT PIC 9(4)V99.
        PROCEDURE DIVISION USING LK-N BY VALUE LK-AMT.
            ADD 10 TO LK-N.
            DISPLAY "SUB=" LK-N "|" LK-AMT.
            EXIT PROGRAM.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        stopFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STOP-SUB.
        PROCEDURE DIVISION.
            DISPLAY "STOPPING".
            STOP RUN RETURNING 7.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCli(
            tempDir, "run", "--free", mainFile.toString(), subFile.toString(), stopFile.toString());
    assertEquals(7, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals("SUB=0052|0123.45\nAFTER-N=0042\nSTOPPING\n", res.stdout());
  }

  @Test
  void minimalGobackContentRefModAndByValueFunctionsZeroIndexWorkEndToEnd() throws Exception {
    Path mainFile = tempDir.resolve("r3_main.cbl");
    Path gbFile = tempDir.resolve("r3_gb.cbl");
    Path slFile = tempDir.resolve("r3_sl.cbl");
    Path bvFile = tempDir.resolve("r3_bv.cbl");
    Files.writeString(
        mainFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. R3-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-PART PIC X(6) VALUE "ABCDEF".
        01 WS-NUM PIC 9(6) VALUE 123456.
        01 WS-STR PIC X(4) VALUE "WXYZ".
        01 WS-TBL.
           05 WS-E PIC X OCCURS 3 TIMES INDEXED BY IX.
        PROCEDURE DIVISION.
            CALL "R3-GB".
            CALL "R3-SL" USING BY CONTENT WS-REC(2:3).
            CALL "R3-SL" USING BY CONTENT WS-NUM(2:3).
            CALL "R3-BV" USING BY CONTENT 42.
            CALL "R3-BV" USING BY CONTENT ZERO.
            CALL "R3-BV" USING BY VALUE FUNCTION LENGTH(WS-STR).
            CALL "R3-BV" USING BY VALUE ZERO.
            SET IX TO 2.
            CALL "R3-BV" USING BY VALUE IX.
            DISPLAY "OK".
            STOP RUN.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        gbFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. R3-GB.
        PROCEDURE DIVISION.
            DISPLAY "GB".
            GOBACK.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        slFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. R3-SL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-S PIC X(3).
        PROCEDURE DIVISION USING LK-S.
            DISPLAY "SL=" LK-S.
            EXIT PROGRAM.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        bvFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. R3-BV.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-N.
            DISPLAY "BV=" LK-N.
            EXIT PROGRAM.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCli(
            tempDir,
            "run",
            "--free",
            mainFile.toString(),
            gbFile.toString(),
            slFile.toString(),
            bvFile.toString());
    assertEquals(0, res.exitCode(), () -> "stderr: " + res.stderr());
    assertEquals(
        "GB\nSL=BCD\nSL=234\nBV=0042\nBV=0000\nBV=0004\nBV=0000\nBV=0002\nOK\n", res.stdout());
  }

  @Test
  void batchedFileBuildJarRunAndProgramsIndex() throws Exception {
    Path batchedFile = tempDir.resolve("batched.cbl");
    Files.writeString(
        batchedFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAT-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-VAL PIC 9(4) VALUE 10 IS GLOBAL.
        PROCEDURE DIVISION.
            CALL "BAT-NESTED".
            CALL "BAT-HELPER" USING BY REFERENCE G-VAL.
            DISPLAY "BAT=" G-VAL.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAT-NESTED IS COMMON.
        PROCEDURE DIVISION.
            ADD 5 TO G-VAL.
            EXIT PROGRAM.
        END PROGRAM BAT-NESTED.
        END PROGRAM BAT-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAT-HELPER.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-V PIC 9(4).
        PROCEDURE DIVISION USING LK-V.
            ADD 20 TO LK-V.
            EXIT PROGRAM.
        END PROGRAM BAT-HELPER.
        """,
        StandardCharsets.UTF_8);

    Path javaDir = tempDir.resolve("java-out");
    ProcessResult emitRes =
        runRawCli(tempDir, "build", "--free", "-o", javaDir.toString(), batchedFile.toString());
    assertEquals(0, emitRes.exitCode(), () -> "emit stderr: " + emitRes.stderr());
    assertTrue(Files.isRegularFile(javaDir.resolve("BatMain.java")));
    assertTrue(Files.isRegularFile(javaDir.resolve("BatHelper.java")));
    assertTrue(Files.notExists(javaDir.resolve("BatNested.java")));

    Path jarPath = tempDir.resolve("dist/batched.jar");
    ProcessResult jarRes =
        runRawCli(
            tempDir,
            "build",
            "--free",
            "--jar",
            jarPath.toString(),
            "--copy-runtime",
            batchedFile.toString());
    assertEquals(0, jarRes.exitCode(), () -> "jar stderr: " + jarRes.stderr());
    try (JarFile jf = new JarFile(jarPath.toFile())) {
      assertEquals("BatMain", jf.getManifest().getMainAttributes().getValue("Main-Class"));
      JarEntry entry = jf.getJarEntry("META-INF/cblang/programs");
      assertNotNull(entry, "Expected META-INF/cblang/programs");
      try (InputStream in = jf.getInputStream(entry)) {
        String idx = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        assertEquals("BAT-HELPER=BatHelper\nBAT-MAIN=BatMain\n", idx);
      }
    }

    ProcessResult runRes = runRawCli(tempDir, "run", "--free", batchedFile.toString());
    assertEquals(0, runRes.exitCode(), () -> "run stderr: " + runRes.stderr());
    assertEquals("BAT=0035\n", runRes.stdout());
  }

  @Test
  void javaCallerUsesTypedRecordViewAndDualCallOverloads() throws Exception {
    Path cobolFile = tempDir.resolve("order_calc.cbl");
    Files.writeString(
        cobolFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ORDER-CALC.
        DATA DIVISION.
        LINKAGE SECTION.
        01 ORD-REQ.
           05 ORD-QTY   PIC 9(4).
           05 ORD-PRICE PIC 9(4)V99 COMP-3.
           05 ORD-STAT  PIC X(3).
              88 ORD-NEW VALUE "NEW".
        01 ORD-RESP.
           05 ORD-TOTAL PIC 9(7)V99 COMP-3.
        PROCEDURE DIVISION USING ORD-REQ RETURNING ORD-RESP.
            COMPUTE ORD-TOTAL = ORD-QTY * ORD-PRICE.
            IF ORD-NEW
                MOVE "OK " TO ORD-STAT
            END-IF.
            EXIT PROGRAM.
        """,
        StandardCharsets.UTF_8);

    Path jarPath = tempDir.resolve("lib/order-calc.jar");
    ProcessResult jarRes =
        runRawCli(
            tempDir,
            "build",
            "--free",
            "--package",
            "com.acme",
            "--jar",
            jarPath.toString(),
            "--copy-runtime",
            cobolFile.toString());
    assertEquals(0, jarRes.exitCode(), () -> "jar stderr: " + jarRes.stderr());

    Path driverSrc = tempDir.resolve("Driver.java");
    Files.writeString(
        driverSrc,
        """
        import com.acme.OrderCalc;
        import dev.cblang.runtime.call.CblSlice;
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.data.CblEncoding;
        import java.math.BigDecimal;

        public final class Driver {
          public static void main(String[] args) {
            CblEncoding enc = CblEncoding.of(args[0]);
            CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
            OrderCalc calc = new OrderCalc(ctx);
            OrderCalc.OrdReqView req = new OrderCalc.OrdReqView(enc);
            req.setOrdQty(3L);
            req.setOrdPrice(new BigDecimal("19.50"));
            req.setOrdNew();
            OrderCalc.OrdRespView resp = calc.call(req);
            CblSlice raw = calc.call(req.slice());
            OrderCalc.OrdRespView rawResp =
                OrderCalc.OrdRespView.wrap(raw.buf(), raw.offset(), enc);
            System.out.println(
                resp.getOrdTotal().toPlainString()
                    + "|"
                    + req.getOrdStat()
                    + "|"
                    + rawResp.getOrdTotal().toPlainString());
          }
        }
        """,
        StandardCharsets.UTF_8);

    String cp =
        jarPath
            + System.getProperty("path.separator")
            + jarPath.resolveSibling("cblang-runtime.jar");
    Path driverOut = Files.createDirectory(tempDir.resolve("driver-classes"));
    ProcessResult javacRes =
        exec(
            List.of(
                resolveJdkTool("javac").toString(),
                "-cp",
                cp,
                "-d",
                driverOut.toString(),
                driverSrc.toString()),
            tempDir);
    assertEquals(0, javacRes.exitCode(), () -> "javac stderr: " + javacRes.stderr());

    String runCp = driverOut + System.getProperty("path.separator") + cp;
    for (String enc : List.of("ascii", "ibm-1047")) {
      ProcessResult javaRes =
          exec(List.of(resolveJdkTool("java").toString(), "-cp", runCp, "Driver", enc), tempDir);
      assertEquals(0, javaRes.exitCode(), () -> "java stderr: " + javaRes.stderr());
      assertEquals("58.50|OK |58.50\n", javaRes.stdout(), () -> "Encoding " + enc);
    }
  }
}
