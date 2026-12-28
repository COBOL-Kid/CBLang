package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Complete real-world end-user application scenarios, verified via {@code cblang run}, {@code
 * cblang build} + standalone JDK {@code javac}/{@code java}, and packaged {@code --jar} / Java host
 * execution.
 */
@Tag("scenarios")
class RealWorldScenariosE2eTest {

  @Test
  void s2_invoiceAndPayrollCalculator(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/scenarios/invoice_payroll.cbl", tmp.resolve("src"));
    String expected =
        String.join(
                "\n",
                List.of(
                    "=== ACME INVOICE & PAYROLL SUMMARY REPORT ----------=== END ===",
                    "CUSTOMER=[ACME CORP           ] TIER=[GOLD    ]",
                    "SUB=0001500.00 DISC=0000150.00",
                    "NET=0001350.00 TAX=0000168.75 TOT=0001518.75",
                    "4X=0000379.68 REM=0000000.03"))
            + "\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "InvoicePayroll");
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s3_legacyFixedFormatPeriodTerminatedBatchReport(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/scenarios/legacy_batch_report.cbl", tmp.resolve("src"));
    String expected =
        String.join("\n", List.of("BATCH-MATCH:0075", "AFTER-MATCH", "AFTER-SKIP", "FINAL=-0025"))
            + "\n";

    ProcessResult runRes = runClean(cbl, tmp);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expected, runRes.normalizedStdout());
    assertLegacyBatchWarnings(runRes.stderr());

    StandaloneResult standalone =
        buildCompileAndRunStandalone(
            cbl, tmp.resolve("out"), tmp, "LegacyBatchReport", false, true);
    assertLegacyBatchWarnings(standalone.buildResult().stderr());
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  private static void assertLegacyBatchWarnings(String stderr) {
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 5, 12, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 8, 12, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 17, 8, "warning");
    assertDiagnosticAt(stderr, "legacy_batch_report.cbl", 31, 10, "warning");
    assertNoFormattedError(stderr);
  }

  @Test
  void s4_highPrecisionFinancialLedger(@TempDir Path tmp) {
    Path cbl = copyResource("/e2e/scenarios/financial_ledger.cbl", tmp.resolve("src"));
    String expected =
        String.join(
                "\n",
                List.of(
                    "ACCTS:999999999999999999|9000000000000000000|000042",
                    "DIV:00003.3333|-00003.3333",
                    "TRUNC:00001.9999|-00001.9999",
                    "OVF:235|SIGN:0042|-0042",
                    "FRAC:.25->.24",
                    "EQ:YES|ALIAS:030|055"))
            + "\n";

    runAndAssertExactStdout(cbl, tmp, expected);

    StandaloneResult standalone =
        buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "FinancialLedger");
    assertFieldType(standalone.javaSource(), "wsAcct18", "long");
    assertFieldType(standalone.javaSource(), "wsAcct19", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsLedgerId", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsRatePos", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsRateNeg", "(?:java\\.math\\.)?BigDecimal");
    assertFieldType(standalone.javaSource(), "wsCents", "(?:java\\.math\\.)?BigDecimal");

    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expected, standalone.javaResult().normalizedStdout());
  }

  @Test
  void s8_phase2PayrollLedgerBatchProcessor(@TempDir Path tmp) throws Exception {
    Path cbl = copyResource("/e2e/scenarios/payroll_batch.cbl", tmp.resolve("src"));
    Path dataDir = Files.createDirectories(tmp.resolve("data"));
    Path runDir = Files.createDirectories(tmp.resolve("run"));
    Path txnFile = dataDir.resolve("txns.txt");
    Path rptFile = dataDir.resolve("report.txt");

    Files.writeString(
        txnFile,
        lines(
            "D1-101E04005000ALICE          ",
            "D2-201S04504050BOB            ",
            "D1-102E05006000CAROL          ",
            "D3-301C03303033DAVE           ",
            "D2-202S00002500EVE            "),
        java.nio.charset.StandardCharsets.UTF_8);

    java.util.Map<String, String> env =
        java.util.Map.of(
            "DD_TXNFILE", txnFile.toAbsolutePath().toString(),
            "DD_RPTFILE", rptFile.toAbsolutePath().toString());

    String expectedStdout = lines("PROCESSED=0004 SKIPPED=0001 GRAND=0008424.68", "STATUS=00/00");
    String expectedReport =
        lines(
            "=== PAYROLL BATCH LEDGER REPORT ===",
            "EMP: 101 D1 E $00200000",
            "EMP: 201 D2 S $00192375",
            "EMP: 102 D1 E $00345000",
            "EMP: 301 D3 C $00105093",
            "DEPT: D1 COUNT=002 TOTAL=$000545000",
            "DEPT: D2 COUNT=001 TOTAL=$000192375",
            "DEPT: D3 COUNT=001 TOTAL=$000105093");

    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithEnv(cbl, tmp.resolve("out"), runDir, "PayrollBatch", env);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    assertEquals(
        expectedReport, Files.readString(rptFile, java.nio.charset.StandardCharsets.UTF_8));

    Files.delete(rptFile);
    ProcessResult runRes = runCleanWithEnv(cbl, runDir, env);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expectedStdout, runRes.normalizedStdout());
    assertEquals(
        expectedReport, Files.readString(rptFile, java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  void s9_phase3EnterpriseBatchJob(@TempDir Path tmp) throws Exception {
    Path srcDir = Files.createDirectories(tmp.resolve("src"));
    Path commonCopyDir = Files.createDirectories(tmp.resolve("copybooks/common"));
    Path acctCopyDir = Files.createDirectories(tmp.resolve("copybooks/acct"));
    Path devDataDir = Files.createDirectories(tmp.resolve("data/dev"));
    Path prodDataDir = Files.createDirectories(tmp.resolve("data/prod"));

    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        name = "enterprise-batch"
        entrypoint = "src/BATCHJOB.cbl"
        sources = ["src/SEEDMST.cbl", "src/BATCHJOB.cbl"]

        [compiler]
        format = "free"
        output-dir = "build/gen"

        [copybooks]
        paths = ["copybooks/common"]

        [copybooks.libraries]
        ACCTLIB = "copybooks/acct"

        [runtime]
        file-backend = "local"

        [profile.dev.runtime.files]
        MASTER = "data/dev/master.idx"
        TXNFILE = "data/dev/txns.txt"
        RPTFILE = "data/dev/report.txt"

        [profile.prod.runtime.files]
        MASTER = "data/prod/master.idx"
        TXNFILE = "data/prod/txns.txt"
        RPTFILE = "data/prod/report.txt"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        commonCopyDir.resolve("BATCH_CONSTS.cpy"),
        """
        01 WS-RPT-HDR PIC X(29) VALUE "=== ACME ENTERPRISE BATCH ===".
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        acctCopyDir.resolve("ACCT_REC.cpy"),
        """
        01 :PFX:-REC.
           05 :PFX:-ID     PIC X(4).
           05 :PFX:-NAME   PIC X(6).
           05 :PFX:-REGION PIC X(5).
           05 :PFX:-BAL    PIC S9(5)V99.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("SEEDMST.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEED-MST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MASTER ASSIGN TO MASTER
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS MST-ID
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MASTER.
        COPY ACCT_REC OF ACCTLIB REPLACING ==:PFX:-== BY ==MST-==.
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN OUTPUT MASTER.
            MOVE "A001" TO MST-ID.
            MOVE "ALICE " TO MST-NAME.
            MOVE "NORTH" TO MST-REGION.
            MOVE 1000.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A002" TO MST-ID.
            MOVE "BOB   " TO MST-NAME.
            MOVE "WEST " TO MST-REGION.
            MOVE 500.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A003" TO MST-ID.
            MOVE "CAROL " TO MST-NAME.
            MOVE "EAST " TO MST-REGION.
            MOVE 250.00 TO MST-BAL.
            WRITE MST-REC.
            MOVE "A004" TO MST-ID.
            MOVE "DAVE  " TO MST-NAME.
            MOVE "EAST " TO MST-REGION.
            MOVE -50.25 TO MST-BAL.
            WRITE MST-REC.
            CLOSE MASTER.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("BATCHJOB.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BATCH-JOB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MASTER ASSIGN TO MASTER
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS MST-ID
                FILE STATUS IS WS-MST-ST.
            SELECT TXNFILE ASSIGN TO TXNFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-TXN-ST.
            SELECT RPTFILE ASSIGN TO RPTFILE
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-RPT-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MASTER.
        COPY ACCT_REC OF ACCTLIB REPLACING ==:PFX:-== BY ==MST-==.
        FD TXNFILE.
        01 TXN-LINE PIC X(40).
        FD RPTFILE.
        01 RPT-LINE PIC X(60).
        WORKING-STORAGE SECTION.
        COPY BATCH_CONSTS.
        01 WS-MST-ST     PIC XX VALUE SPACES.
        01 WS-TXN-ST     PIC XX VALUE SPACES.
        01 WS-RPT-ST     PIC XX VALUE SPACES.
        01 WS-TXN-EOF    PIC 9 VALUE 0.
        01 WS-MST-EOF    PIC 9 VALUE 0.
        01 WS-WARNS      PIC 9(4) VALUE 0.
        01 WS-COMMAS     PIC 9(4) VALUE 0.
        01 WS-ACT        PIC X(3).
        01 WS-TXN-ID     PIC X(4).
        01 WS-TXN-REG    PIC X(5).
        01 WS-AMT-STR    PIC X(10).
        01 WS-AMT        PIC S9(5)V99 VALUE 0.
        01 WS-BONUS      PIC S9(5)V99 VALUE 0.
        01 WS-ED-BAL     PIC $$,$$9.99-.
        01 WS-OUT-BUF    PIC X(60).
        01 WS-PTR        PIC 9(4) VALUE 1.
        01 WS-RATE-TABLE.
           05 WS-RT-INIT PIC X(36) VALUE "EAST 001000NORTH001500WEST 002000".
           05 WS-RT-ROW REDEFINES WS-RT-INIT
              OCCURS 3 TIMES
              ASCENDING KEY IS RT-CODE
              INDEXED BY RT-IDX.
              10 RT-CODE  PIC X(5).
              10 RT-BONUS PIC 9(4)V99.
        PROCEDURE DIVISION.
            OPEN INPUT TXNFILE.
            OPEN I-O MASTER.
            OPEN OUTPUT RPTFILE.

            PERFORM UNTIL WS-TXN-EOF = 1
                READ TXNFILE
                    AT END
                        MOVE 1 TO WS-TXN-EOF
                    NOT AT END
                        MOVE 0 TO WS-COMMAS
                        INSPECT TXN-LINE TALLYING WS-COMMAS FOR ALL ","
                        IF WS-COMMAS >= 3
                            MOVE SPACES TO WS-ACT WS-TXN-ID WS-TXN-REG WS-AMT-STR
                            UNSTRING TXN-LINE DELIMITED BY ","
                                INTO WS-ACT WS-TXN-ID WS-TXN-REG WS-AMT-STR
                            END-UNSTRING
                            INSPECT WS-TXN-REG CONVERTING "abcdefghijklmnopqrstuvwxyz"
                                TO "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
                            MOVE 0 TO WS-BONUS
                            SEARCH ALL WS-RT-ROW
                                AT END MOVE 0 TO WS-BONUS
                                WHEN RT-CODE(RT-IDX) = WS-TXN-REG
                                    MOVE RT-BONUS(RT-IDX) TO WS-BONUS
                            END-SEARCH
                            MOVE WS-TXN-ID TO MST-ID
                            READ MASTER
                                INVALID KEY
                                    ADD 1 TO WS-WARNS
                                    DISPLAY "WARN: MISSING " WS-TXN-ID UPON SYSERR
                                NOT INVALID KEY
                                    IF WS-ACT = "UPD"
                                        COMPUTE WS-AMT = FUNCTION NUMVAL(WS-AMT-STR)
                                        ADD WS-AMT WS-BONUS TO MST-BAL
                                        REWRITE MST-REC
                                    ELSE
                                        IF WS-ACT = "DEL"
                                            DELETE MASTER RECORD
                                        END-IF
                                    END-IF
                            END-READ
                        END-IF
                END-READ
            END-PERFORM.

            WRITE RPT-LINE FROM WS-RPT-HDR.
            MOVE "A001" TO MST-ID.
            START MASTER KEY >= MST-ID
                INVALID KEY MOVE 1 TO WS-MST-EOF
            END-START.
            PERFORM UNTIL WS-MST-EOF = 1
                READ MASTER NEXT RECORD
                    AT END
                        MOVE 1 TO WS-MST-EOF
                    NOT AT END
                        MOVE MST-BAL TO WS-ED-BAL
                        MOVE SPACES TO WS-OUT-BUF
                        MOVE 1 TO WS-PTR
                        STRING
                            MST-ID DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(MST-NAME) DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(MST-REGION) DELIMITED BY SIZE
                            " " DELIMITED BY SIZE
                            FUNCTION TRIM(WS-ED-BAL) DELIMITED BY SIZE
                            INTO WS-OUT-BUF WITH POINTER WS-PTR
                        END-STRING
                        WRITE RPT-LINE FROM WS-OUT-BUF
                END-READ
            END-PERFORM.

            CLOSE TXNFILE MASTER RPTFILE.
            IF WS-WARNS > 0
                MOVE 4 TO RETURN-CODE
            ELSE
                MOVE 0 TO RETURN-CODE
            END-IF.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        devDataDir.resolve("txns.txt"),
        lines("UPD,A002,west,125.50", "DEL,A003,east,0.00"),
        StandardCharsets.UTF_8);

    Files.writeString(
        prodDataDir.resolve("txns.txt"),
        lines("UPD,A002,west,125.50", "DEL,A003,east,0.00", "UPD,A999,west,10.00"),
        StandardCharsets.UTF_8);

    // 1. Multi-file build via cblang.toml compiles both SEEDMST.cbl and BATCHJOB.cbl.
    ProcessResult buildRes =
        runRawCli(tmp, "build", "--profile", "dev", "--compile", "-o", "build/classes");
    assertEquals(0, buildRes.exitCode(), () -> "build failed:\n" + buildRes.stderr());
    assertTrue(Files.exists(tmp.resolve("build/classes/SeedMst.class")));
    assertTrue(Files.exists(tmp.resolve("build/classes/BatchJob.class")));

    String expectedReport =
        lines(
            "=== ACME ENTERPRISE BATCH ===",
            "A001 ALICE NORTH $1,000.00",
            "A002 BOB WEST $645.50",
            "A004 DAVE EAST $50.25-");

    // 2. Run SEEDMST + BATCHJOB under --profile dev (clean run, exit 0, empty stderr).
    ProcessResult seedDev = runRawCli(tmp, "run", "src/SEEDMST.cbl", "--profile", "dev");
    assertEquals(0, seedDev.exitCode(), () -> "seed dev stderr:\n" + seedDev.stderr());
    ProcessResult jobDev = runRawCli(tmp, "run", "--profile", "dev");
    assertEquals(0, jobDev.exitCode(), () -> "job dev stderr:\n" + jobDev.stderr());
    assertEquals("", jobDev.stderr());
    assertEquals(
        expectedReport, Files.readString(devDataDir.resolve("report.txt"), StandardCharsets.UTF_8));

    // 3. Run SEEDMST + BATCHJOB under --profile prod (missing A999 -> warning on stderr, RC=4).
    ProcessResult seedProd = runRawCli(tmp, "run", "src/SEEDMST.cbl", "--profile", "prod");
    assertEquals(0, seedProd.exitCode(), () -> "seed prod stderr:\n" + seedProd.stderr());
    ProcessResult jobProd = runRawCli(tmp, "run", "--profile", "prod");
    assertEquals(4, jobProd.exitCode(), () -> "job prod stderr:\n" + jobProd.stderr());
    assertTrue(
        jobProd.stderr().contains("WARN: MISSING A999"),
        () -> "Expected missing warning on stderr, got:\n" + jobProd.stderr());
    assertEquals(
        expectedReport,
        Files.readString(prodDataDir.resolve("report.txt"), StandardCharsets.UTF_8));
  }

  @Test
  void s10_phase3ExternalJarPackageEcosystem(@TempDir Path tmp) throws Exception {
    Path libsDir = Files.createDirectories(tmp.resolve("libs"));
    Path srcDir = Files.createDirectories(tmp.resolve("src"));
    Path extSrcDir = Files.createDirectories(tmp.resolve("ext-src"));
    Path extClsDir = Files.createDirectories(tmp.resolve("ext-cls"));
    String runtimeCp = resolveRuntimeClasspath().toString();

    // 1. Build external JAR libs/acme-ext.jar combining all 3 JAR conventions:
    //    (a) Java facade (RecordEnricher), (b) custom ServiceLoader CblFileBackend
    //    (MemoryFileBackend), and (c) bundled copybook META-INF/cblang/copybooks/ACME_EXT.cpy.
    Path enricherJava = extSrcDir.resolve("com/acme/ext/RecordEnricher.java");
    Files.createDirectories(enricherJava.getParent());
    Files.writeString(
        enricherJava,
        """
        package com.acme.ext;

        import java.nio.charset.StandardCharsets;

        public final class RecordEnricher {
          private RecordEnricher() {}

          public static String formatTag(String prefix, int seq) {
            return prefix.trim() + "-" + String.format(java.util.Locale.ROOT, "%04d", seq);
          }

          public static void stampCommarea(byte[] area) {
            byte[] stamped = "ACME0042".getBytes(StandardCharsets.ISO_8859_1);
            System.arraycopy(stamped, 0, area, 0, Math.min(stamped.length, area.length));
          }
        }
        """,
        StandardCharsets.UTF_8);

    Path backendJava = extSrcDir.resolve("com/acme/ext/MemoryFileBackend.java");
    Files.writeString(
        backendJava,
        """
        package com.acme.ext;

        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileHandle;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        import java.nio.charset.StandardCharsets;
        import java.util.ArrayList;
        import java.util.Arrays;
        import java.util.List;
        import java.util.concurrent.ConcurrentHashMap;

        public final class MemoryFileBackend implements CblFileBackend {
          public static final ConcurrentHashMap<String, List<String>> STORE =
              new ConcurrentHashMap<>();

          @Override
          public String name() {
            return "acme-mem";
          }

          @Override
          public OpenResult open(
              CblFileSpec spec,
              CblOpenMode openMode,
              String resolvedTarget,
              CblRuntimeContext context) {
            if (openMode == CblOpenMode.OUTPUT) {
              List<String> lines = new ArrayList<>();
              STORE.put(resolvedTarget, lines);
              return OpenResult.ok(new MemHandle(lines, false));
            }
            if (openMode == CblOpenMode.INPUT) {
              List<String> lines = STORE.get(resolvedTarget);
              if (lines == null) {
                return OpenResult.error("35");
              }
              return OpenResult.ok(new MemHandle(lines, true));
            }
            return OpenResult.error("30");
          }

          private static final class MemHandle implements CblFileHandle {
            private final List<String> lines;
            private final boolean reading;
            private int idx = 0;

            MemHandle(List<String> lines, boolean reading) {
              this.lines = lines;
              this.reading = reading;
            }

            @Override
            public String read(byte[] buf) {
              if (!reading) {
                return "47";
              }
              if (idx >= lines.size()) {
                return "10";
              }
              String s = lines.get(idx++);
              byte[] bytes = s.getBytes(StandardCharsets.ISO_8859_1);
              int n = Math.min(bytes.length, buf.length);
              System.arraycopy(bytes, 0, buf, 0, n);
              if (n < buf.length) {
                Arrays.fill(buf, n, buf.length, (byte) 0x20);
              }
              return "00";
            }

            @Override
            public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
              if (reading) {
                return "48";
              }
              int end = Math.min(writeLen, buf.length);
              while (end > 0 && buf[end - 1] == (byte) 0x20) {
                end--;
              }
              lines.add(new String(buf, 0, end, StandardCharsets.ISO_8859_1));
              return "00";
            }

            @Override
            public String rewrite(byte[] buf) {
              return "49";
            }

            @Override
            public String close() {
              return "00";
            }

            @Override
            public void closeQuietly() {}
          }
        }
        """,
        StandardCharsets.UTF_8);

    ProcessResult jcExt =
        exec(
            List.of(
                resolveJdkTool("javac").toString(),
                "-encoding",
                "UTF-8",
                "-cp",
                runtimeCp,
                "-d",
                extClsDir.toString(),
                enricherJava.toString(),
                backendJava.toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jcExt.exitCode(), () -> "External JAR javac failed:\n" + jcExt.stderr());

    Path extJar = libsDir.resolve("acme-ext.jar");
    try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(extJar))) {
      try (var stream = Files.walk(extClsDir)) {
        for (Path p : stream.filter(Files::isRegularFile).sorted().toList()) {
          String rel = extClsDir.relativize(p).toString().replace('\\', '/');
          jos.putNextEntry(new JarEntry(rel));
          jos.write(Files.readAllBytes(p));
          jos.closeEntry();
        }
      }
      jos.putNextEntry(new JarEntry("META-INF/services/dev.cblang.runtime.io.CblFileBackend"));
      jos.write("com.acme.ext.MemoryFileBackend\n".getBytes(StandardCharsets.UTF_8));
      jos.closeEntry();

      jos.putNextEntry(new JarEntry("META-INF/cblang/copybooks/ACME_EXT.cpy"));
      jos.write(
          """
          01 WS-COMMAREA.
             05 CA-TAG PIC X(4) VALUE "INIT".
             05 CA-SEQ PIC 9(4) VALUE 0001.
          """
              .getBytes(StandardCharsets.UTF_8));
      jos.closeEntry();
    }

    // 2. Write packaged COBOL program + cblang.toml.
    Files.writeString(
        tmp.resolve("cblang.toml"),
        """
        [project]
        entrypoint = "src/EXTBATCH.cbl"
        sources = ["src/EXTBATCH.cbl"]

        [compiler]
        format = "free"
        package = "com.acme.batch"

        [libraries]
        lib-dirs = ["libs"]

        [runtime]
        file-backend = "local"

        [profile.mem.runtime]
        file-backend = "acme-mem"

        [profile.mem.runtime.files]
        MEMOUT = "mem://batch-out"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        srcDir.resolve("EXTBATCH.cbl"),
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-BATCH.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS ENRICHER IS "com.acme.ext.RecordEnricher".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT MEM-FILE ASSIGN TO MEMOUT
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD MEM-FILE.
        01 MEM-REC PIC X(20).
        WORKING-STORAGE SECTION.
        COPY ACME_EXT.
        01 WS-TAG PIC X(20) VALUE SPACES.
        01 WS-ST  PIC XX    VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE ENRICHER "stampCommarea" USING BY REFERENCE WS-COMMAREA.
            INVOKE ENRICHER "formatTag" USING CA-TAG CA-SEQ RETURNING WS-TAG.
            OPEN OUTPUT MEM-FILE.
            WRITE MEM-REC FROM WS-TAG.
            CLOSE MEM-FILE.
            OPEN INPUT MEM-FILE.
            READ MEM-FILE.
            CLOSE MEM-FILE.
            DISPLAY "COMM=" CA-TAG CA-SEQ "|MEM=" FUNCTION TRIM(MEM-REC) "|ST=" WS-ST.
            MOVE 3 TO RETURN-CODE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 3. Build executable JAR with --copy-runtime.
    ProcessResult jarBuild =
        runRawCli(tmp, "build", "--jar", "dist/ext-batch.jar", "--copy-runtime");
    assertEquals(0, jarBuild.exitCode(), () -> "jar build stderr:\n" + jarBuild.stderr());
    Path appJar = tmp.resolve("dist/ext-batch.jar");
    Path copiedRuntimeJar = tmp.resolve("dist/cblang-runtime.jar");
    assertTrue(Files.exists(appJar));
    assertTrue(Files.exists(copiedRuntimeJar));

    String expectedLine = "COMM=ACME0042|MEM=ACME-0042|ST=00\n";

    // 4a. Execute via `java -Dcblang.profile=mem -jar dist/ext-batch.jar` (CLASSPATH stripped).
    ProcessResult jarRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.profile=mem",
                "-jar",
                "dist/ext-batch.jar"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(3, jarRun.exitCode(), () -> "java -jar stderr:\n" + jarRun.stderr());
    assertEquals(expectedLine, jarRun.normalizedStdout());

    // 4b. Execute via `-Dcblang.file.backend=acme-mem` directly (without profile).
    ProcessResult directBackendRun =
        exec(
            List.of(
                resolveJdkTool("java").toString(),
                "-Dcblang.file.backend=acme-mem",
                "-jar",
                "dist/ext-batch.jar"),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(
        3,
        directBackendRun.exitCode(),
        () -> "direct backend stderr:\n" + directBackendRun.stderr());
    assertEquals(expectedLine, directBackendRun.normalizedStdout());

    // 5. Execute via Java host caller calling `new com.acme.batch.ExtBatch(ctx).run()`.
    Path hostDir = Files.createDirectories(tmp.resolve("host"));
    Path hostJava = hostDir.resolve("HostCaller.java");
    Files.writeString(
        hostJava,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;

        public final class HostCaller {
          public static void main(String[] args) {
            CblRuntimeContext ctx =
                CblRuntimeContext.builder()
                    .fileBackend("acme-mem")
                    .bindFile("MEMOUT", "mem://host-out")
                    .build();
            com.acme.batch.ExtBatch prog = new com.acme.batch.ExtBatch(ctx);
            prog.run();
            System.out.println("HOST-RC=" + prog.getReturnCode());
          }
        }
        """,
        StandardCharsets.UTF_8);

    String sep = File.pathSeparator;
    String hostCp =
        String.join(
            sep,
            appJar.toAbsolutePath().toString(),
            copiedRuntimeJar.toAbsolutePath().toString(),
            extJar.toAbsolutePath().toString());
    ProcessResult jcHost =
        exec(
            List.of(
                resolveJdkTool("javac").toString(),
                "-encoding",
                "UTF-8",
                "-cp",
                hostCp,
                "-d",
                hostDir.toString(),
                hostJava.toString()),
            tmp,
            Map.of(),
            true,
            DEFAULT_TIMEOUT);
    assertEquals(0, jcHost.exitCode(), () -> "HostCaller javac failed:\n" + jcHost.stderr());

    List<String> javaHostCmd = new ArrayList<>();
    javaHostCmd.add(resolveJdkTool("java").toString());
    javaHostCmd.add("-cp");
    javaHostCmd.add(hostDir.toAbsolutePath() + sep + hostCp);
    javaHostCmd.add("HostCaller");
    ProcessResult hostRun = exec(javaHostCmd, tmp, Map.of(), true, DEFAULT_TIMEOUT);
    assertEquals(0, hostRun.exitCode(), () -> "HostCaller run stderr:\n" + hostRun.stderr());
    assertEquals(expectedLine + "HOST-RC=3\n", hostRun.normalizedStdout());
  }

  @Test
  void complexOdoVariableRecordScenarioBuildsAndRunsAcrossEncodings(@TempDir Path tmp)
      throws Exception {
    Path cblFile = tmp.resolve("ORDERODO.cbl");
    Path datFile = tmp.resolve("orders.dat");
    Files.writeString(
        cblFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ORDER-ODO.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT ORD-FILE ASSIGN TO ORDDAT
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD ORD-FILE
            RECORD IS VARYING IN SIZE DEPENDING ON WS-RLEN.
        01 ORD-REC.
           05 OR-ID    PIC X(3).
           05 OR-CNT   PIC 9.
           05 OR-ITEM  PIC X(4) OCCURS 1 TO 4 DEPENDING ON OR-CNT.
           05 OR-NOTE  PIC X(3).
        WORKING-STORAGE SECTION.
        01 WS-RLEN PIC 9(3) VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT ORD-FILE.
            MOVE "A01" TO OR-ID.
            MOVE 2 TO OR-CNT.
            MOVE "BOLT" TO OR-ITEM(1).
            MOVE "NUTS" TO OR-ITEM(2).
            MOVE "OK!" TO OR-NOTE.
            MOVE 15 TO WS-RLEN.
            WRITE ORD-REC.
            MOVE "B02" TO OR-ID.
            MOVE 1 TO OR-CNT.
            MOVE "TAPE" TO OR-ITEM(1).
            MOVE "END" TO OR-NOTE.
            MOVE 11 TO WS-RLEN.
            WRITE ORD-REC.
            CLOSE ORD-FILE.

            OPEN INPUT ORD-FILE.
            READ ORD-FILE.
            DISPLAY OR-ID "|" OR-CNT "|" OR-ITEM(1) "," OR-ITEM(2) "|" OR-NOTE "|" WS-RLEN.
            READ ORD-FILE.
            DISPLAY OR-ID "|" OR-CNT "|" OR-ITEM(1) "|" OR-NOTE "|" WS-RLEN.
            CLOSE ORD-FILE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path jarPath = tmp.resolve("orderodo.jar");
    ProcessResult build =
        runRawCli(
            tmp,
            "build",
            "--free",
            cblFile.toString(),
            "--jar",
            jarPath.toString(),
            "--copy-runtime");
    assertEquals(0, build.exitCode(), () -> "build failed:\n" + build.stderr());

    String expected =
        """
        A01|2|BOLT,NUTS|OK!|015
        B02|1|TAPE|END|011
        """;
    for (String enc : List.of("ascii", "ibm-1047")) {
      Files.deleteIfExists(datFile);
      ProcessResult run =
          exec(
              List.of(
                  resolveJdkTool("java").toString(),
                  "-Dcblang.encoding=" + enc,
                  "-jar",
                  jarPath.toString()),
              tmp,
              Map.of("DD_ORDDAT", datFile.toAbsolutePath().toString()),
              true,
              DEFAULT_TIMEOUT);
      assertEquals(0, run.exitCode(), () -> "run (" + enc + ") failed:\n" + run.stderr());
      assertEquals(expected, run.normalizedStdout(), "encoding=" + enc);
    }
  }

  @Test
  void extendedIndexedKeysAndPrefixStartScenarioBuildsAndRunsAcrossEncodings(@TempDir Path tmp)
      throws Exception {
    Path cblFile = tmp.resolve("IDXEXT.cbl");
    Path idxFile = tmp.resolve("idxext.cbli");
    Files.writeString(
        cblFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-EXT-E2E.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT ITEM-FILE ASSIGN TO ITEMDAT
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS IT-PK
                ALTERNATE RECORD KEY IS IT-AMT WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD ITEM-FILE.
        01 ITEM-REC.
           05 IT-PK.
              10 IT-CAT PIC X(2).
              10 IT-SEQ PIC 9(2) COMP.
           05 IT-AMT PIC S9(5) COMP-3.
           05 IT-TAG PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-LEN PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            OPEN OUTPUT ITEM-FILE.
            MOVE "AA" TO IT-CAT.
            MOVE 1 TO IT-SEQ.
            MOVE -10 TO IT-AMT.
            MOVE "ONE " TO IT-TAG.
            WRITE ITEM-REC.
            MOVE "AB" TO IT-CAT.
            MOVE 1 TO IT-SEQ.
            MOVE 25 TO IT-AMT.
            MOVE "TWO " TO IT-TAG.
            WRITE ITEM-REC.
            MOVE "AB" TO IT-CAT.
            MOVE 2 TO IT-SEQ.
            MOVE 50 TO IT-AMT.
            MOVE "THR " TO IT-TAG.
            WRITE ITEM-REC.
            MOVE "AC" TO IT-CAT.
            MOVE 1 TO IT-SEQ.
            MOVE 25 TO IT-AMT.
            MOVE "FOUR" TO IT-TAG.
            WRITE ITEM-REC.
            CLOSE ITEM-FILE.

            OPEN INPUT ITEM-FILE.
            MOVE "AB" TO IT-CAT.
            START ITEM-FILE KEY = IT-CAT END-START.
            READ ITEM-FILE NEXT END-READ.
            DISPLAY "SUB:" IT-CAT "|" IT-TAG.
            READ ITEM-FILE NEXT END-READ.
            DISPLAY "NXT:" IT-CAT "|" IT-TAG.

            MOVE "AC" TO IT-CAT.
            START ITEM-FILE KEY = IT-PK(1:WS-LEN) END-START.
            READ ITEM-FILE NEXT END-READ.
            DISPLAY "DYN:" IT-CAT "|" IT-TAG.

            MOVE -10 TO IT-AMT.
            READ ITEM-FILE KEY IS IT-AMT END-READ.
            DISPLAY "ALT:" IT-CAT "|" IT-TAG.
            CLOSE ITEM-FILE.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path jarPath = tmp.resolve("idxext.jar");
    ProcessResult build =
        runRawCli(
            tmp,
            "build",
            "--free",
            cblFile.toString(),
            "--jar",
            jarPath.toString(),
            "--copy-runtime");
    assertEquals(0, build.exitCode(), () -> "build failed:\n" + build.stderr());

    String expected = "SUB:AB|TWO \nNXT:AB|THR \nDYN:AC|FOUR\nALT:AA|ONE \n";
    for (String enc : List.of("ascii", "ibm-1047")) {
      Files.deleteIfExists(idxFile);
      ProcessResult run =
          exec(
              List.of(
                  resolveJdkTool("java").toString(),
                  "-Dcblang.encoding=" + enc,
                  "-jar",
                  jarPath.toString()),
              tmp,
              Map.of("DD_ITEMDAT", idxFile.toAbsolutePath().toString()),
              true,
              DEFAULT_TIMEOUT);
      assertEquals(0, run.exitCode(), () -> "run (" + enc + ") failed:\n" + run.stderr());
      assertEquals(expected, run.normalizedStdout(), "encoding=" + enc);
    }

    Files.deleteIfExists(idxFile);
    ProcessResult cliRun =
        runRawCliWithEnv(
            tmp,
            Map.of("DD_ITEMDAT", idxFile.toAbsolutePath().toString()),
            "run",
            "--free",
            "--encoding",
            "ibm-1047",
            cblFile.toString());
    assertEquals(0, cliRun.exitCode(), () -> "cblang run failed:\n" + cliRun.stderr());
    assertEquals(expected, cliRun.normalizedStdout(), "cblang run --encoding ibm-1047");
  }

  @Test
  void indexedOpenExtendWithRecordIsVaryingScenarioEndToEnd(@TempDir Path tmp) throws Exception {
    Path cblFile = tmp.resolve("IDXEXTVAR.cbl");
    Path idxFile = tmp.resolve("idxextvar.cbli");
    Files.writeString(
        cblFile,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-EXT-VAR.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT VAR-IDX ASSIGN TO VIDXDAT
                ORGANIZATION IS INDEXED
                ACCESS MODE IS SEQUENTIAL
                RECORD KEY IS VI-KEY
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD VAR-IDX
            RECORD IS VARYING IN SIZE FROM 4 TO 12 DEPENDING ON WS-RLEN.
        01 VI-REC.
           05 VI-KEY PIC X(3).
           05 VI-PAY PIC X(9).
        WORKING-STORAGE SECTION.
        01 WS-ST   PIC XX VALUE SPACES.
        01 WS-RLEN PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT VAR-IDX.
            MOVE "K01AB" TO VI-REC.
            MOVE 5 TO WS-RLEN.
            WRITE VI-REC.
            MOVE "K02CDEFG" TO VI-REC.
            MOVE 8 TO WS-RLEN.
            WRITE VI-REC.
            CLOSE VAR-IDX.

            OPEN EXTEND VAR-IDX.
            DISPLAY "EXT-OPEN=" WS-ST.
            MOVE "K03HIJKLMNO" TO VI-REC.
            MOVE 11 TO WS-RLEN.
            WRITE VI-REC.
            DISPLAY "EXT-WR=" WS-ST.
            CLOSE VAR-IDX.

            OPEN INPUT VAR-IDX.
            READ VAR-IDX END-READ.
            DISPLAY "R1=" WS-ST ":" WS-RLEN ":" VI-KEY ":" VI-PAY(1:2).
            READ VAR-IDX END-READ.
            DISPLAY "R2=" WS-ST ":" WS-RLEN ":" VI-KEY ":" VI-PAY(1:5).
            READ VAR-IDX END-READ.
            DISPLAY "R3=" WS-ST ":" WS-RLEN ":" VI-KEY ":" VI-PAY(1:8).
            CLOSE VAR-IDX.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Path jarPath = tmp.resolve("idxextvar.jar");
    ProcessResult build =
        runRawCli(
            tmp,
            "build",
            "--free",
            cblFile.toString(),
            "--jar",
            jarPath.toString(),
            "--copy-runtime");
    assertEquals(0, build.exitCode(), () -> "build failed:\n" + build.stderr());

    String expected =
        """
        EXT-OPEN=00
        EXT-WR=00
        R1=00:05:K01:AB
        R2=00:08:K02:CDEFG
        R3=00:11:K03:HIJKLMNO
        """;
    for (String enc : List.of("ascii", "ibm-1047")) {
      Files.deleteIfExists(idxFile);
      ProcessResult run =
          exec(
              List.of(
                  resolveJdkTool("java").toString(),
                  "-Dcblang.encoding=" + enc,
                  "-jar",
                  jarPath.toString()),
              tmp,
              Map.of("DD_VIDXDAT", idxFile.toAbsolutePath().toString()),
              true,
              DEFAULT_TIMEOUT);
      assertEquals(0, run.exitCode(), () -> "run (" + enc + ") failed:\n" + run.stderr());
      assertEquals(expected, run.normalizedStdout(), "encoding=" + enc);
    }
  }
}
