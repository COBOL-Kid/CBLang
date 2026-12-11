package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("tier1")
@Tag("phase2")
class Phase2Milestone5E2eTest {

  @Test
  void lineSequentialOutputExtendInputAndAssignTargets(@TempDir Path tmp) throws Exception {
    Path dataDir = Files.createDirectories(tmp.resolve("data"));
    Path litFile = dataDir.resolve("lit.txt");
    Path ddFile = dataDir.resolve("dd_out.txt");
    Path envFile = dataDir.resolve("env_out.txt");
    Path dynFile = dataDir.resolve("dyn_out.txt");

    String cobol =
        lines(
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. LINE-SEQ-IO.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F-LIT ASSIGN TO \"" + litFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST-LIT.",
            "    SELECT F-DD ASSIGN TO MYDD",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST-DD.",
            "    SELECT F-ENV ASSIGN TO RAWENV",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST-ENV.",
            "    SELECT F-DYN ASSIGN TO WS-DYN-PATH",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST-DYN.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F-LIT.",
            "01 LIT-REC PIC X(20).",
            "FD F-DD.",
            "01 DD-REC PIC X(20).",
            "FD F-ENV.",
            "01 ENV-REC PIC X(20).",
            "FD F-DYN.",
            "01 DYN-REC PIC X(20).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST-LIT PIC X(2).",
            "01 WS-ST-DD PIC X(2).",
            "01 WS-ST-ENV PIC X(2).",
            "01 WS-ST-DYN PIC X(2).",
            "01 WS-DYN-PATH PIC X(200) VALUE \"" + dynFile.toAbsolutePath() + "\".",
            "01 WS-BUF PIC X(20) VALUE \"KEEP-ME\".",
            "01 WS-EOF PIC X(1) VALUE \"N\".",
            "PROCEDURE DIVISION.",
            "    OPEN OUTPUT F-LIT F-DD F-ENV F-DYN.",
            "    WRITE LIT-REC FROM \"ALPHA\".",
            "    WRITE LIT-REC FROM \"BETA\" AFTER ADVANCING 2 LINES.",
            "    WRITE DD-REC FROM \"FROM-DD\".",
            "    WRITE ENV-REC FROM \"FROM-ENV\".",
            "    WRITE DYN-REC FROM \"FROM-DYN\".",
            "    CLOSE F-LIT F-DD F-ENV F-DYN.",
            "    OPEN EXTEND F-LIT.",
            "    WRITE LIT-REC FROM \"GAMMA\".",
            "    CLOSE F-LIT.",
            "    OPEN INPUT F-LIT F-DD F-ENV F-DYN.",
            "    PERFORM UNTIL WS-EOF = \"Y\"",
            "        READ F-LIT INTO WS-BUF",
            "            AT END MOVE \"Y\" TO WS-EOF",
            "            NOT AT END DISPLAY \"L:\" WS-BUF",
            "        END-READ",
            "    END-PERFORM.",
            "    DISPLAY \"AFTER-EOF:\" WS-BUF.",
            "    READ F-DD INTO WS-BUF END-READ.",
            "    DISPLAY \"D:\" WS-BUF.",
            "    READ F-ENV INTO WS-BUF END-READ.",
            "    DISPLAY \"E:\" WS-BUF.",
            "    READ F-DYN INTO WS-BUF END-READ.",
            "    DISPLAY \"W:\" WS-BUF.",
            "    CLOSE F-LIT F-DD F-ENV F-DYN.",
            "    DISPLAY \"ST:\" WS-ST-LIT WS-ST-DD WS-ST-ENV WS-ST-DYN.",
            "    STOP RUN.");

    Path cbl = writeCobol(tmp, "line_seq_io.cbl", cobol);
    Path runDir = Files.createDirectories(tmp.resolve("run"));
    Map<String, String> env =
        Map.of(
            "DD_MYDD", ddFile.toAbsolutePath().toString(),
            "RAWENV", envFile.toAbsolutePath().toString());

    String expectedStdout =
        lines(
            "L:ALPHA               ",
            "L:                    ",
            "L:BETA                ",
            "L:GAMMA               ",
            "AFTER-EOF:GAMMA               ",
            "D:FROM-DD             ",
            "E:FROM-ENV            ",
            "W:FROM-DYN            ",
            "ST:00000000");

    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithEnv(cbl, tmp.resolve("out"), runDir, "LineSeqIo", env);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    assertTrue(standalone.javaSource().contains("private final CblFile "));
    assertTrue(standalone.javaSource().contains("_cblCloseAll()"));
    assertEquals("ALPHA\n\nBETA\nGAMMA\n", Files.readString(litFile, StandardCharsets.UTF_8));

    ProcessResult runRes = runCleanWithEnv(cbl, runDir, env);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expectedStdout, runRes.normalizedStdout());
  }

  @Test
  void sequentialFixedLengthBinaryRecordsIoAndRewrite(@TempDir Path tmp) throws Exception {
    Path dataDir = Files.createDirectories(tmp.resolve("data"));
    Path binFile = dataDir.resolve("records.dat");

    String cobol =
        lines(
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SEQ-BIN-IO.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT DAT-FILE ASSIGN TO DATFILE",
            "        ORGANIZATION IS SEQUENTIAL",
            "        FILE STATUS IS WS-ST.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD DAT-FILE.",
            "01 DAT-REC.",
            "    05 DAT-ID PIC 9(4) USAGE COMP.",
            "    05 DAT-AMT PIC S9(5)V9(2) USAGE COMP-3.",
            "    05 DAT-TAG PIC X(6).",
            "    05 DAT-SIGN PIC S9(3).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST PIC X(2).",
            "01 WS-WORK.",
            "    05 W-ID PIC 9(4) USAGE COMP.",
            "    05 W-AMT PIC S9(5)V9(2) USAGE COMP-3.",
            "    05 W-TAG PIC X(6).",
            "    05 W-SIGN PIC S9(3).",
            "01 WS-EOF PIC X(1) VALUE \"N\".",
            "PROCEDURE DIVISION.",
            "    OPEN OUTPUT DAT-FILE.",
            "    MOVE 1 TO DAT-ID MOVE 123.45 TO DAT-AMT MOVE \"FIRST\" TO DAT-TAG MOVE -12 TO DAT-SIGN.",
            "    WRITE DAT-REC.",
            "    MOVE 2 TO DAT-ID MOVE -50.25 TO DAT-AMT MOVE \"SECOND\" TO DAT-TAG MOVE 34 TO DAT-SIGN.",
            "    WRITE DAT-REC.",
            "    MOVE 3 TO DAT-ID MOVE 999.99 TO DAT-AMT MOVE \"THIRD\" TO DAT-TAG MOVE -99 TO DAT-SIGN.",
            "    WRITE DAT-REC.",
            "    CLOSE DAT-FILE.",
            "    OPEN I-O DAT-FILE.",
            "    READ DAT-FILE END-READ.",
            "    READ DAT-FILE INTO WS-WORK END-READ.",
            "    MOVE 777.77 TO W-AMT.",
            "    MOVE \"UPD2\" TO W-TAG.",
            "    MOVE 88 TO W-SIGN.",
            "    REWRITE DAT-REC FROM WS-WORK END-REWRITE.",
            "    CLOSE DAT-FILE.",
            "    OPEN INPUT DAT-FILE.",
            "    PERFORM UNTIL WS-EOF = \"Y\"",
            "        READ DAT-FILE",
            "            AT END MOVE \"Y\" TO WS-EOF",
            "            NOT AT END DISPLAY DAT-ID \"|\" DAT-AMT \"|\" DAT-TAG \"|\" DAT-SIGN",
            "        END-READ",
            "    END-PERFORM.",
            "    CLOSE DAT-FILE.",
            "    DISPLAY \"ST=\" WS-ST.",
            "    STOP RUN.");

    Path cbl = writeCobol(tmp, "seq_bin_io.cbl", cobol);
    Path runDir = Files.createDirectories(tmp.resolve("run"));
    Map<String, String> env = Map.of("DD_DATFILE", binFile.toAbsolutePath().toString());

    // Record byte size: COMP 9(4) = 2 + COMP-3 S9(5)V9(2) = 4 + X(6) = 6 + S9(3) DISPLAY = 3 => 15
    // bytes.
    String expectedStdout =
        lines(
            "0001|00123.45|FIRST |-012",
            "0002|00777.77|UPD2  |088",
            "0003|00999.99|THIRD |-099",
            "ST=00");

    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithEnv(cbl, tmp.resolve("out"), runDir, "SeqBinIo", env);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    assertEquals(45L, Files.size(binFile), "3 fixed records * 15 bytes = 45 bytes");

    ProcessResult runRes = runCleanWithEnv(cbl, runDir, env);
    assertEquals(0, runRes.exitCode(), runRes.stderr());
    assertEquals(expectedStdout, runRes.normalizedStdout());
  }

  @Test
  void fileStatusCodesMultipleFdRecordsAndExitPerformOnEof(@TempDir Path tmp) throws Exception {
    Path dataDir = Files.createDirectories(tmp.resolve("data"));
    Path missingFile = dataDir.resolve("missing.dat");
    Path multiFile = dataDir.resolve("multi.dat");

    String cobol =
        lines(
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. STATUS-MULTI.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT M-FILE ASSIGN TO MFILE",
            "        ORGANIZATION IS SEQUENTIAL",
            "        FILE STATUS IS WS-ST.",
            "    SELECT MISS-FILE ASSIGN TO MISSFILE",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-MISS-ST.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD M-FILE.",
            "01 REC-A.",
            "    05 A-TAG PIC X(1).",
            "    05 A-VAL PIC X(5).",
            "01 REC-B.",
            "    05 B-TAG PIC X(1).",
            "    05 B-NUM PIC 9(5).",
            "    05 B-EXTRA PIC X(2).",
            "FD MISS-FILE.",
            "01 MISS-REC PIC X(10).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST PIC 9(2).",
            "01 WS-MISS-ST PIC X(2).",
            "01 WS-CNT PIC 9(2) VALUE 0.",
            "PROCEDURE DIVISION.",
            "    OPEN INPUT MISS-FILE.",
            "    DISPLAY \"MISS=\" WS-MISS-ST.",
            "    CLOSE M-FILE.",
            "    DISPLAY \"CLOSE-CLOSED=\" WS-ST.",
            "    READ M-FILE END-READ.",
            "    DISPLAY \"READ-CLOSED=\" WS-ST.",
            "    WRITE REC-A.",
            "    DISPLAY \"WRITE-CLOSED=\" WS-ST.",
            "    REWRITE REC-A.",
            "    DISPLAY \"REWRITE-CLOSED=\" WS-ST.",
            "    OPEN OUTPUT M-FILE.",
            "    DISPLAY \"OPEN-OUT=\" WS-ST.",
            "    OPEN OUTPUT M-FILE.",
            "    DISPLAY \"OPEN-DUP=\" WS-ST.",
            "    MOVE \"B\" TO B-TAG MOVE 12345 TO B-NUM MOVE \"OK\" TO B-EXTRA.",
            "    WRITE REC-B.",
            "    CLOSE M-FILE.",
            "    OPEN I-O M-FILE.",
            "    REWRITE REC-B.",
            "    DISPLAY \"REWRITE-NOREAD=\" WS-ST.",
            "    PERFORM UNTIL 1 = 2",
            "        READ M-FILE",
            "            AT END",
            "                DISPLAY \"EOF=\" WS-ST",
            "                READ M-FILE END-READ",
            "                DISPLAY \"PAST-EOF=\" WS-ST",
            "                EXIT PERFORM",
            "            NOT AT END",
            "                ADD 1 TO WS-CNT",
            "                DISPLAY \"REC=\" A-TAG \"/\" A-VAL \"/\" B-EXTRA",
            "        END-READ",
            "    END-PERFORM.",
            "    CLOSE M-FILE.",
            "    DISPLAY \"CNT=\" WS-CNT \" FINAL=\" WS-ST.",
            "    STOP RUN.");

    Path cbl = writeCobol(tmp, "status_multi.cbl", cobol);
    Path runDir = Files.createDirectories(tmp.resolve("run"));
    Map<String, String> env =
        Map.of(
            "DD_MFILE", multiFile.toAbsolutePath().toString(),
            "DD_MISSFILE", missingFile.toAbsolutePath().toString());

    String expectedStdout =
        lines(
            "MISS=35",
            "CLOSE-CLOSED=42",
            "READ-CLOSED=47",
            "WRITE-CLOSED=48",
            "REWRITE-CLOSED=49",
            "OPEN-OUT=00",
            "OPEN-DUP=41",
            "REWRITE-NOREAD=43",
            "REC=B/12345/OK",
            "EOF=10",
            "PAST-EOF=46",
            "CNT=01 FINAL=00");

    StandaloneResult standalone =
        buildCompileAndRunStandaloneWithEnv(cbl, tmp.resolve("out"), runDir, "StatusMulti", env);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    assertEquals(8L, Files.size(multiFile), "FD buffer sized to max(6, 8) = 8 bytes");
  }

  @Test
  void negativeFileIoDiagnostics(@TempDir Path tmp) {
    // 1. Undeclared file
    Path undef =
        writeCobol(
            tmp,
            "undef_file.cbl",
            lines(
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. UNDEF-F.",
                "PROCEDURE DIVISION.",
                "    OPEN INPUT NO-SUCH-FILE.",
                "    STOP RUN."));
    assertSourceErrorOnBuildAndRun(undef, tmp);

    // 2. SELECT without FD
    Path missingFd =
        writeCobol(
            tmp,
            "missing_fd.cbl",
            lines(
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. MISS-FD.",
                "ENVIRONMENT DIVISION.",
                "INPUT-OUTPUT SECTION.",
                "FILE-CONTROL.",
                "    SELECT F1 ASSIGN TO \"f1.dat\".",
                "PROCEDURE DIVISION.",
                "    STOP RUN."));
    assertSourceErrorOnBuildAndRun(missingFd, tmp);

    // 3. WRITE on WORKING-STORAGE item (non-FD)
    Path writeWs =
        writeCobol(
            tmp,
            "write_ws.cbl",
            lines(
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. WRITE-WS.",
                "DATA DIVISION.",
                "WORKING-STORAGE SECTION.",
                "01 WS-REC PIC X(10).",
                "PROCEDURE DIVISION.",
                "    WRITE WS-REC.",
                "    STOP RUN."));
    assertSourceErrorOnBuildAndRun(writeWs, tmp);

    // 4. Invalid FILE STATUS item (PIC X(3))
    Path badStatus =
        writeCobol(
            tmp,
            "bad_status.cbl",
            lines(
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. BAD-STAT.",
                "ENVIRONMENT DIVISION.",
                "INPUT-OUTPUT SECTION.",
                "FILE-CONTROL.",
                "    SELECT F1 ASSIGN TO \"f1.dat\" FILE STATUS IS WS-BAD.",
                "DATA DIVISION.",
                "FILE SECTION.",
                "FD F1.",
                "01 R1 PIC X(10).",
                "WORKING-STORAGE SECTION.",
                "01 WS-BAD PIC X(3).",
                "PROCEDURE DIVISION.",
                "    STOP RUN."));
    assertSourceErrorOnBuildAndRun(badStatus, tmp);

    // 5. OPEN I-O on LINE SEQUENTIAL
    Path ioLineSeq =
        writeCobol(
            tmp,
            "io_lineseq.cbl",
            lines(
                ">>SOURCE FORMAT FREE",
                "IDENTIFICATION DIVISION.",
                "PROGRAM-ID. IO-LSEQ.",
                "ENVIRONMENT DIVISION.",
                "INPUT-OUTPUT SECTION.",
                "FILE-CONTROL.",
                "    SELECT F1 ASSIGN TO \"f1.txt\" ORGANIZATION IS LINE SEQUENTIAL.",
                "DATA DIVISION.",
                "FILE SECTION.",
                "FD F1.",
                "01 R1 PIC X(10).",
                "PROCEDURE DIVISION.",
                "    OPEN I-O F1.",
                "    STOP RUN."));
    assertSourceErrorOnBuildAndRun(ioLineSeq, tmp);
  }
}
