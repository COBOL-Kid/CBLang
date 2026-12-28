package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.cblang.support.CobolTestHarness.RunOptions;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for COBOL File I/O semantics across all 4 organizations ({@code LINE
 * SEQUENTIAL}, {@code SEQUENTIAL} fixed &amp; {@code RECORD VARYING}, {@code RELATIVE}, {@code
 * INDEXED} with primary/alternate keys), all 3 access modes, {@code SELECT OPTIONAL}, sequential
 * {@code I-O} mutation eligibility, and the 2-character {@code FILE STATUS} contract.
 */
@Tag("spec")
class CobolFileIoSpecTest {

  @TempDir Path tempDir;

  @Test
  void lineSequentialAndFixedSequentialStatusMatrixAndOptional() throws Exception {
    Path lineFile = tempDir.resolve("lines.txt");
    Path seqFile = tempDir.resolve("fixed.dat");
    Path missFile = tempDir.resolve("missing.dat");
    Path optFile = tempDir.resolve("optional.dat");

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEQ-IO-SPEC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT LF ASSIGN TO LFILE
              ORGANIZATION IS LINE SEQUENTIAL
              FILE STATUS IS WS-ST.
           SELECT SF ASSIGN TO SFILE
              ORGANIZATION IS SEQUENTIAL
              FILE STATUS IS WS-ST.
           SELECT MF ASSIGN TO MFILE
              ORGANIZATION IS SEQUENTIAL
              FILE STATUS IS WS-ST.
           SELECT OPTIONAL OF1 ASSIGN TO OFILE
              ORGANIZATION IS LINE SEQUENTIAL
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD LF.
        01 LREC PIC X(8).
        FD SF.
        01 SREC.
           05 S-ID  PIC 9(2).
           05 S-VAL PIC X(4).
        FD MF.
        01 MREC PIC X(4).
        FD OF1.
        01 OREC PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-ST  PIC XX VALUE SPACES.
        01 WS-BUF PIC X(8) VALUE SPACES.
        PROCEDURE DIVISION.
           *> Missing required vs OPTIONAL files.
           OPEN INPUT MF.
           DISPLAY "MISS=" WS-ST.
           OPEN INPUT OF1.
           DISPLAY "OPT-OPEN=" WS-ST.
           READ OF1 END-READ.
           DISPLAY "OPT-READ=" WS-ST.
           CLOSE OF1.

           *> Closed-file operation statuses: 42, 47, 48, 49.
           CLOSE SF.
           DISPLAY "42=" WS-ST.
           READ SF END-READ.
           DISPLAY "47=" WS-ST.
           WRITE SREC.
           DISPLAY "48=" WS-ST.
           REWRITE SREC.
           DISPLAY "49=" WS-ST.

           *> LINE SEQUENTIAL write, extend, read.
           OPEN OUTPUT LF.
           WRITE LREC FROM "AAA".
           WRITE LREC FROM "BBB" AFTER ADVANCING 1 LINE.
           CLOSE LF.
           OPEN EXTEND LF.
           WRITE LREC FROM "CCC".
           CLOSE LF.
           OPEN INPUT LF.
           READ LF INTO WS-BUF END-READ.
           DISPLAY "L1=" WS-BUF.
           READ LF INTO WS-BUF END-READ.
           DISPLAY "L2=" WS-BUF.
           READ LF INTO WS-BUF END-READ.
           DISPLAY "L3=" WS-BUF.
           READ LF END-READ.
           DISPLAY "LEOF=" WS-ST.
           READ LF END-READ.
           DISPLAY "46=" WS-ST.
           CLOSE LF.

           *> Fixed SEQUENTIAL: 41 on duplicate OPEN, 43 on REWRITE without immediately preceding READ.
           OPEN OUTPUT SF.
           MOVE 1 TO S-ID. MOVE "ONE " TO S-VAL. WRITE SREC.
           MOVE 2 TO S-ID. MOVE "TWO " TO S-VAL. WRITE SREC.
           OPEN OUTPUT SF.
           DISPLAY "41=" WS-ST.
           CLOSE SF.
           OPEN I-O SF.
           REWRITE SREC.
           DISPLAY "43=" WS-ST.
           READ SF END-READ.
           MOVE "ONE!" TO S-VAL.
           REWRITE SREC.
           DISPLAY "RW=" WS-ST.
           READ SF END-READ.
           DISPLAY "R2=" S-ID ":" S-VAL.
           CLOSE SF.
           OPEN INPUT SF.
           READ SF END-READ.
           DISPLAY "CHK=" S-ID ":" S-VAL.
           CLOSE SF.
           STOP RUN.
        """;
    String expected =
        "MISS=35\nOPT-OPEN=05\nOPT-READ=10\n"
            + "42=42\n47=47\n48=48\n49=49\n"
            + "L1=AAA     \nL2=BBB     \nL3=CCC     \nLEOF=10\n46=46\n"
            + "41=41\n43=43\nRW=00\nR2=02:TWO \nCHK=01:ONE!\n";
    Map<String, String> bindings =
        Map.of(
            "LFILE", lineFile.toString(),
            "SFILE", seqFile.toString(),
            "MFILE", missFile.toString(),
            "OFILE", optFile.toString());
    assertEquals(
        expected,
        runFree(cobol, tempDir, RunOptions.defaults().withFileBindings(bindings))
            .normalizedStdout());
  }

  @Test
  void relativeDynamicStartNextPreviousRewriteDeleteAndStatuses() throws Exception {
    Path relFile = tempDir.resolve("rrds.dat");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REL-IO-SPEC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT RF ASSIGN TO RFILE
              ORGANIZATION IS RELATIVE
              ACCESS MODE IS DYNAMIC
              RELATIVE KEY IS WS-KEY
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD RF.
        01 RREC PIC X(6).
        WORKING-STORAGE SECTION.
        01 WS-KEY PIC 9(3) VALUE 0.
        01 WS-ST  PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
           OPEN OUTPUT RF.
           MOVE 1 TO WS-KEY. MOVE "SLOT01" TO RREC. WRITE RREC.
           MOVE 3 TO WS-KEY. MOVE "SLOT03" TO RREC. WRITE RREC.
           MOVE 3 TO WS-KEY. WRITE RREC.
           DISPLAY "DUP=" WS-ST.
           MOVE 5 TO WS-KEY. MOVE "SLOT05" TO RREC. WRITE RREC.
           CLOSE RF.

           OPEN I-O RF.
           MOVE 2 TO WS-KEY. READ RF.
           DISPLAY "MISS=" WS-ST.
           MOVE 2 TO WS-KEY. START RF KEY >= WS-KEY.
           DISPLAY "ST=" WS-ST.
           READ RF NEXT RECORD END-READ.
           DISPLAY "N1=" WS-KEY ":" RREC.
           MOVE 5 TO WS-KEY. START RF KEY <= WS-KEY.
           READ RF PREVIOUS RECORD END-READ.
           DISPLAY "P1=" WS-KEY ":" RREC.
           MOVE 3 TO WS-KEY. MOVE "UPD003" TO RREC. REWRITE RREC.
           DISPLAY "RW=" WS-ST.
           MOVE SPACES TO RREC.
           READ RF.
           DISPLAY "CHK=" WS-KEY ":" RREC ":" WS-ST.
           DELETE RF RECORD.
           DISPLAY "DEL=" WS-ST.
           DELETE RF RECORD.
           DISPLAY "DELMISS=" WS-ST.
           CLOSE RF.
           STOP RUN.
        """;
    String expected =
        "DUP=22\nMISS=23\nST=00\nN1=003:SLOT03\nP1=005:SLOT05\nRW=00\nCHK=003:UPD003:00\nDEL=00\nDELMISS=23\n";
    assertEquals(
        expected,
        runFree(
                cobol,
                tempDir,
                RunOptions.defaults().withFileBindings(Map.of("RFILE", relFile.toString())))
            .normalizedStdout());
  }

  @Test
  void indexedPrimaryAndAlternateKeysWithDuplicatesAndSequentialEligibility() throws Exception {
    Path idxFile = tempDir.resolve("ksds.idx");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-IO-SPEC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT IXF ASSIGN TO IFILE
              ORGANIZATION IS INDEXED
              ACCESS MODE IS DYNAMIC
              RECORD KEY IS IX-ID
              ALTERNATE RECORD KEY IS IX-DEPT WITH DUPLICATES
              FILE STATUS IS WS-ST.
           SELECT SEQIX ASSIGN TO IFILE
              ORGANIZATION IS INDEXED
              ACCESS MODE IS SEQUENTIAL
              RECORD KEY IS S-ID
              ALTERNATE RECORD KEY IS S-DEPT WITH DUPLICATES
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IXF.
        01 IX-REC.
           05 IX-ID   PIC X(3).
           05 IX-DEPT PIC X(2).
           05 IX-NAME PIC X(5).
        FD SEQIX.
        01 S-REC.
           05 S-ID   PIC X(3).
           05 S-DEPT PIC X(2).
           05 S-NAME PIC X(5).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
           OPEN OUTPUT IXF.
           MOVE "001D1ALICE" TO IX-REC. WRITE IX-REC.
           DISPLAY "W1=" WS-ST.
           MOVE "002D1BOB  " TO IX-REC. WRITE IX-REC.
           DISPLAY "W2=" WS-ST.
           MOVE "001D2DUP  " TO IX-REC. WRITE IX-REC.
           DISPLAY "DUP=" WS-ST.
           CLOSE IXF.

           OPEN I-O IXF.
           MOVE "D1" TO IX-DEPT.
           START IXF KEY = IX-DEPT.
           READ IXF NEXT RECORD END-READ.
           DISPLAY "A1=" IX-ID ":" IX-NAME ":" WS-ST.
           READ IXF NEXT RECORD END-READ.
           DISPLAY "A2=" IX-ID ":" IX-NAME ":" WS-ST.
           MOVE "002" TO IX-ID.
           READ IXF KEY IS IX-ID END-READ.
           MOVE "BOBBY" TO IX-NAME.
           REWRITE IX-REC.
           DISPLAY "RW=" WS-ST.
           MOVE SPACES TO IX-REC.
           MOVE "002" TO IX-ID.
           READ IXF KEY IS IX-ID END-READ.
           DISPLAY "CHK=" IX-ID ":" IX-NAME ":" WS-ST.
           CLOSE IXF.

           *> Sequential ACCESS I-O: failed REWRITE (21) revokes eligibility -> next DELETE is 43.
           OPEN I-O SEQIX.
           READ SEQIX END-READ.
           MOVE "999" TO S-ID.
           REWRITE S-REC.
           DISPLAY "SEQ-RW21=" WS-ST.
           DELETE SEQIX RECORD.
           DISPLAY "SEQ-DEL43=" WS-ST.
           CLOSE SEQIX.
           STOP RUN.
        """;
    // Alternate key with duplicates returns status 02 when another duplicate follows or exists.
    String expected =
        "W1=00\nW2=02\nDUP=22\nA1=001:ALICE:02\nA2=002:BOB  :00\nRW=02\nCHK=002:BOBBY:00\n"
            + "SEQ-RW21=21\nSEQ-DEL43=43\n";
    assertEquals(
        expected,
        runFree(
                cobol,
                tempDir,
                RunOptions.defaults().withFileBindings(Map.of("IFILE", idxFile.toString())))
            .normalizedStdout());
  }

  @Test
  void randomAccessModeForRelativeAndIndexedFiles() throws Exception {
    Path relFile = tempDir.resolve("rnd-rel.dat");
    Path idxFile = tempDir.resolve("rnd-idx.dat");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RANDOM-IO-SPEC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT RF ASSIGN TO RFILE
              ORGANIZATION IS RELATIVE
              ACCESS MODE IS RANDOM
              RELATIVE KEY IS WS-RK
              FILE STATUS IS WS-ST.
           SELECT IX ASSIGN TO IFILE
              ORGANIZATION IS INDEXED
              ACCESS MODE IS RANDOM
              RECORD KEY IS IX-ID
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD RF.
        01 RREC PIC X(6).
        FD IX.
        01 IX-REC.
           05 IX-ID  PIC X(3).
           05 IX-VAL PIC X(5).
        WORKING-STORAGE SECTION.
        01 WS-RK PIC 9(3) VALUE 0.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
           *> RELATIVE RANDOM lifecycle.
           OPEN OUTPUT RF.
           MOVE 4 TO WS-RK. MOVE "FOUR  " TO RREC.
           WRITE RREC INVALID KEY DISPLAY "BAD-RW4" NOT INVALID KEY DISPLAY "RW4=" WS-ST END-WRITE.
           MOVE 2 TO WS-RK. MOVE "TWO   " TO RREC.
           WRITE RREC INVALID KEY DISPLAY "BAD-RW2" NOT INVALID KEY DISPLAY "RW2=" WS-ST END-WRITE.
           CLOSE RF.
           OPEN I-O RF.
           MOVE 9 TO WS-RK.
           READ RF INVALID KEY DISPLAY "RMISS=" WS-ST NOT INVALID KEY DISPLAY "BAD-RMISS" END-READ.
           MOVE 4 TO WS-RK.
           READ RF INVALID KEY DISPLAY "BAD-RR4" NOT INVALID KEY DISPLAY "RR4=" RREC END-READ.
           MOVE "FOUR!!" TO RREC.
           REWRITE RREC INVALID KEY DISPLAY "BAD-RRW" NOT INVALID KEY DISPLAY "RRW=" WS-ST END-REWRITE.
           MOVE SPACES TO RREC.
           READ RF INVALID KEY DISPLAY "BAD-RCHK" NOT INVALID KEY DISPLAY "RCHK=" RREC END-READ.
           DELETE RF RECORD INVALID KEY DISPLAY "BAD-RDEL" NOT INVALID KEY DISPLAY "RDEL=" WS-ST END-DELETE.
           READ RF INVALID KEY DISPLAY "RGONE=" WS-ST NOT INVALID KEY DISPLAY "BAD-RGONE" END-READ.
           CLOSE RF.

           *> INDEXED RANDOM lifecycle.
           OPEN OUTPUT IX.
           MOVE "B02BETA " TO IX-REC.
           WRITE IX-REC INVALID KEY DISPLAY "BAD-IW1" NOT INVALID KEY DISPLAY "IW1=" WS-ST END-WRITE.
           MOVE "A01ALPHA" TO IX-REC.
           WRITE IX-REC INVALID KEY DISPLAY "BAD-IW2" NOT INVALID KEY DISPLAY "IW2=" WS-ST END-WRITE.
           CLOSE IX.
           OPEN I-O IX.
           MOVE "Z99" TO IX-ID.
           READ IX INVALID KEY DISPLAY "IMISS=" WS-ST NOT INVALID KEY DISPLAY "BAD-IMISS" END-READ.
           MOVE "A01" TO IX-ID.
           READ IX INVALID KEY DISPLAY "BAD-IR" NOT INVALID KEY DISPLAY "IR=" IX-VAL END-READ.
           MOVE "ALP!!" TO IX-VAL.
           REWRITE IX-REC INVALID KEY DISPLAY "BAD-IRW" NOT INVALID KEY DISPLAY "IRW=" WS-ST END-REWRITE.
           MOVE SPACES TO IX-VAL.
           READ IX INVALID KEY DISPLAY "BAD-ICHK" NOT INVALID KEY DISPLAY "ICHK=" IX-VAL END-READ.
           DELETE IX RECORD INVALID KEY DISPLAY "BAD-IDEL" NOT INVALID KEY DISPLAY "IDEL=" WS-ST END-DELETE.
           READ IX INVALID KEY DISPLAY "IGONE=" WS-ST NOT INVALID KEY DISPLAY "BAD-IGONE" END-READ.
           CLOSE IX.
           STOP RUN.
        """;
    String expected =
        "RW4=00\nRW2=00\nRMISS=23\nRR4=FOUR  \nRRW=00\nRCHK=FOUR!!\nRDEL=00\nRGONE=23\n"
            + "IW1=00\nIW2=00\nIMISS=23\nIR=ALPHA\nIRW=00\nICHK=ALP!!\nIDEL=00\nIGONE=23\n";
    Map<String, String> bindings = Map.of("RFILE", relFile.toString(), "IFILE", idxFile.toString());
    assertEquals(
        expected,
        runFree(cobol, tempDir, RunOptions.defaults().withFileBindings(bindings))
            .normalizedStdout());
  }

  @Test
  void variableLengthSequentialRecordsAndOversizedStatus04() throws Exception {
    Path varFile = tempDir.resolve("var.dat");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAR-IO-SPEC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT VF ASSIGN TO VFILE
              ORGANIZATION IS SEQUENTIAL
              FILE STATUS IS WS-ST.
           SELECT SF ASSIGN TO VFILE
              ORGANIZATION IS SEQUENTIAL
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD VF
           RECORD IS VARYING IN SIZE FROM 2 TO 10 DEPENDING ON WS-LEN.
        01 VREC.
           05 VCH PIC X OCCURS 2 TO 10 TIMES DEPENDING ON WS-LEN.
        FD SF
           RECORD IS VARYING IN SIZE FROM 2 TO 5 DEPENDING ON WS-SLEN.
        01 SREC.
           05 SCH PIC X OCCURS 2 TO 5 TIMES DEPENDING ON WS-SLEN.
        WORKING-STORAGE SECTION.
        01 WS-ST   PIC XX VALUE SPACES.
        01 WS-LEN  PIC 9(2) VALUE 0.
        01 WS-SLEN PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
           OPEN OUTPUT VF.
           MOVE 3 TO WS-LEN. MOVE "ABC" TO VREC. WRITE VREC.
           MOVE 8 TO WS-LEN. MOVE "12345678" TO VREC. WRITE VREC.
           CLOSE VF.

           OPEN INPUT SF.
           READ SF END-READ.
           DISPLAY "R1=" WS-ST ":" WS-SLEN ":" SREC.
           READ SF END-READ.
           DISPLAY "R2=" WS-ST ":" WS-SLEN ":" SREC.
           CLOSE SF.
           STOP RUN.
        """;
    assertEquals(
        "R1=00:03:ABC\nR2=04:05:12345\n",
        runFree(
                cobol,
                tempDir,
                RunOptions.defaults().withFileBindings(Map.of("VFILE", varFile.toString())))
            .normalizedStdout());
  }

  @Test
  void indexedSequentialOpenOutputEqualKeyStatus21AndRelativeOpenExtend() throws Exception {
    Path idxFile = tempDir.resolve("seq_idx.cbli");
    Path relFile = tempDir.resolve("ext_rel.cblr");
    Path missRelFile = tempDir.resolve("miss_rel.cblr");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX21-RELEXT.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
           SELECT IX ASSIGN TO IFILE
              ORGANIZATION IS INDEXED
              ACCESS MODE IS SEQUENTIAL
              RECORD KEY IS IX-K
              FILE STATUS IS WS-ST.
           SELECT RF ASSIGN TO RFILE
              ORGANIZATION IS RELATIVE
              ACCESS MODE IS SEQUENTIAL
              RELATIVE KEY IS WS-RK
              FILE STATUS IS WS-ST.
           SELECT MF ASSIGN TO MFILE
              ORGANIZATION IS RELATIVE
              ACCESS MODE IS SEQUENTIAL
              FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IX.
        01 IX-REC.
           05 IX-K PIC X(3).
           05 IX-V PIC X(4).
        FD RF.
        01 RREC PIC X(4).
        FD MF.
        01 MREC PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        01 WS-RK PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
           OPEN OUTPUT IX.
           MOVE "A01ONE " TO IX-REC.
           WRITE IX-REC INVALID KEY DISPLAY "BAD-W1" NOT INVALID KEY DISPLAY "IW1=" WS-ST END-WRITE.
           MOVE "A01DUP " TO IX-REC.
           WRITE IX-REC INVALID KEY DISPLAY "IEQ=" WS-ST NOT INVALID KEY DISPLAY "BAD-EQ" END-WRITE.
           MOVE "A02TWO " TO IX-REC.
           WRITE IX-REC INVALID KEY DISPLAY "BAD-W2" NOT INVALID KEY DISPLAY "IW2=" WS-ST END-WRITE.
           CLOSE IX.

           OPEN EXTEND MF.
           DISPLAY "MEXT=" WS-ST.

           OPEN OUTPUT RF.
           MOVE "REC1" TO RREC.
           WRITE RREC.
           DISPLAY "RW1=" WS-ST ":" WS-RK.
           MOVE "REC2" TO RREC.
           WRITE RREC.
           DISPLAY "RW2=" WS-ST ":" WS-RK.
           CLOSE RF.

           OPEN EXTEND RF.
           DISPLAY "REXT-OPEN=" WS-ST.
           MOVE "REC3" TO RREC.
           WRITE RREC.
           DISPLAY "RW3=" WS-ST ":" WS-RK.
           CLOSE RF.

           OPEN INPUT RF.
           READ RF END-READ.
           DISPLAY "RR1=" WS-RK ":" RREC.
           READ RF END-READ.
           DISPLAY "RR2=" WS-RK ":" RREC.
           READ RF END-READ.
           DISPLAY "RR3=" WS-RK ":" RREC.
           CLOSE RF.
           STOP RUN.
        """;
    String expected =
        """
        IW1=00
        IEQ=21
        IW2=00
        MEXT=35
        RW1=00:0001
        RW2=00:0002
        REXT-OPEN=00
        RW3=00:0003
        RR1=0001:REC1
        RR2=0002:REC2
        RR3=0003:REC3
        """;
    Map<String, String> bindings =
        Map.of(
            "IFILE", idxFile.toString(),
            "RFILE", relFile.toString(),
            "MFILE", missRelFile.toString());
    assertEquals(
        expected,
        runFree(cobol, tempDir, RunOptions.defaults().withFileBindings(bindings))
            .normalizedStdout());
  }
}
