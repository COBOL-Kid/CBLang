package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 3 Milestone 3.5: Unified Extended File I/O ({@code RELATIVE},
 * {@code INDEXED} with primary/alternate keys and duplicates, {@code RECORD IS VARYING}, {@code
 * SELECT OPTIONAL}, {@code START}/{@code DELETE}/{@code READ NEXT|PREVIOUS}/{@code INVALID KEY},
 * full 2-char {@code FILE STATUS}, and DD-name resolution order).
 */
@Tag("tier1")
@Tag("phase3")
class Phase3Milestone5E2eTest {

  @Test
  void relativeFileRrdsLifecycleAndStatusCodes(@TempDir Path tmp) throws Exception {
    Path cbl = tmp.resolve("RRDS_TEST.cbl");
    Path dataFile = tmp.resolve("rrds.dat");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RRDS-TEST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT REL-F ASSIGN TO RELDD
                ORGANIZATION IS RELATIVE
                ACCESS MODE IS DYNAMIC
                RELATIVE KEY IS WS-RKEY
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD REL-F.
        01 REL-REC PIC X(8).
        WORKING-STORAGE SECTION.
        01 WS-RKEY PIC 9(4) VALUE 0.
        01 WS-ST   PIC XX   VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN OUTPUT REL-F.
            DISPLAY "OPEN-OUT=" WS-ST.
            MOVE 1 TO WS-RKEY.
            MOVE "SLOT-001" TO REL-REC.
            WRITE REL-REC INVALID KEY DISPLAY "BAD-W1" NOT INVALID KEY DISPLAY "W1=" WS-ST END-WRITE.
            MOVE 3 TO WS-RKEY.
            MOVE "SLOT-003" TO REL-REC.
            WRITE REL-REC INVALID KEY DISPLAY "BAD-W3" NOT INVALID KEY DISPLAY "W3=" WS-ST END-WRITE.
            MOVE 3 TO WS-RKEY.
            WRITE REL-REC INVALID KEY DISPLAY "DUP3=" WS-ST NOT INVALID KEY DISPLAY "BAD-DUP" END-WRITE.
            MOVE 5 TO WS-RKEY.
            MOVE "SLOT-005" TO REL-REC.
            WRITE REL-REC INVALID KEY DISPLAY "BAD-W5" NOT INVALID KEY DISPLAY "W5=" WS-ST END-WRITE.
            CLOSE REL-F.

            OPEN I-O REL-F.
            MOVE 3 TO WS-RKEY.
            READ REL-F INVALID KEY DISPLAY "BAD-R3" NOT INVALID KEY DISPLAY "R3=" REL-REC "|" WS-ST END-READ.
            MOVE 2 TO WS-RKEY.
            READ REL-F INVALID KEY DISPLAY "MISS2=" WS-ST NOT INVALID KEY DISPLAY "BAD-R2" END-READ.

            MOVE 2 TO WS-RKEY.
            START REL-F KEY >= WS-RKEY
                INVALID KEY DISPLAY "BAD-ST2"
                NOT INVALID KEY DISPLAY "ST2=" WS-ST
            END-START.
            READ REL-F NEXT RECORD AT END DISPLAY "BAD-N1" NOT AT END DISPLAY "N1=" WS-RKEY ":" REL-REC END-READ.
            READ REL-F NEXT RECORD AT END DISPLAY "BAD-N2" NOT AT END DISPLAY "N2=" WS-RKEY ":" REL-REC END-READ.
            READ REL-F NEXT RECORD AT END DISPLAY "NEOF=" WS-ST END-READ.

            MOVE 99 TO WS-RKEY.
            START REL-F KEY > WS-RKEY INVALID KEY DISPLAY "ST99=" WS-ST END-START.

            MOVE 5 TO WS-RKEY.
            START REL-F KEY <= WS-RKEY NOT INVALID KEY DISPLAY "ST5=" WS-ST END-START.
            READ REL-F PREVIOUS RECORD AT END DISPLAY "BAD-P1" NOT AT END DISPLAY "P1=" WS-RKEY ":" REL-REC END-READ.
            READ REL-F PREVIOUS RECORD AT END DISPLAY "BAD-P2" NOT AT END DISPLAY "P2=" WS-RKEY ":" REL-REC END-READ.
            READ REL-F PREVIOUS RECORD AT END DISPLAY "BAD-P3" NOT AT END DISPLAY "P3=" WS-RKEY ":" REL-REC END-READ.
            READ REL-F PREVIOUS RECORD AT END DISPLAY "PBOF=" WS-ST END-READ.

            MOVE 3 TO WS-RKEY.
            MOVE "UPD-0003" TO REL-REC.
            REWRITE REL-REC INVALID KEY DISPLAY "BAD-RW" NOT INVALID KEY DISPLAY "RW3=" WS-ST END-REWRITE.
            READ REL-F NOT INVALID KEY DISPLAY "CHK3=" REL-REC END-READ.
            DELETE REL-F RECORD INVALID KEY DISPLAY "BAD-DEL" NOT INVALID KEY DISPLAY "DEL3=" WS-ST END-DELETE.
            READ REL-F INVALID KEY DISPLAY "GONE3=" WS-ST END-READ.
            DELETE REL-F RECORD INVALID KEY DISPLAY "DELMISS=" WS-ST END-DELETE.
            CLOSE REL-F.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCliWithEnv(
            tmp, Map.of("DD_RELDD", dataFile.toAbsolutePath().toString()), "run", cbl.toString());
    assertEquals(0, res.exitCode(), () -> "stderr:\n" + res.stderr());
    String expected =
        String.join(
                "\n",
                "OPEN-OUT=00",
                "W1=00",
                "W3=00",
                "DUP3=22",
                "W5=00",
                "R3=SLOT-003|00",
                "MISS2=23",
                "ST2=00",
                "N1=0003:SLOT-003",
                "N2=0005:SLOT-005",
                "NEOF=10",
                "ST99=23",
                "ST5=00",
                "P1=0005:SLOT-005",
                "P2=0003:SLOT-003",
                "P3=0001:SLOT-001",
                "PBOF=10",
                "RW3=00",
                "CHK3=UPD-0003",
                "DEL3=00",
                "GONE3=23",
                "DELMISS=23")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
  }

  @Test
  void indexedFileKsdsPrimaryAndAlternateKeysWithDuplicates(@TempDir Path tmp) throws Exception {
    Path cbl = tmp.resolve("KSDS_TEST.cbl");
    Path idxFile = tmp.resolve("ksds.idx");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. KSDS-TEST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IDX-F ASSIGN TO IDXDD
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS REC-ID
                ALTERNATE RECORD KEY IS REC-DEPT WITH DUPLICATES
                ALTERNATE RECORD KEY IS REC-CODE
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD IDX-F.
        01 IDX-REC.
           05 REC-ID   PIC X(3).
           05 REC-DEPT PIC X(2).
           05 REC-CODE PIC X(4).
           05 REC-NAME PIC X(6).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN OUTPUT IDX-F.
            MOVE "100D1C001ALPHA " TO IDX-REC.
            WRITE IDX-REC NOT INVALID KEY DISPLAY "W1=" WS-ST END-WRITE.
            MOVE "200D2C002BETA  " TO IDX-REC.
            WRITE IDX-REC NOT INVALID KEY DISPLAY "W2=" WS-ST END-WRITE.
            MOVE "200D9C099DUPPK " TO IDX-REC.
            WRITE IDX-REC INVALID KEY DISPLAY "DUPPK=" WS-ST END-WRITE.
            MOVE "250D3C002DUPCD " TO IDX-REC.
            WRITE IDX-REC INVALID KEY DISPLAY "DUPCD=" WS-ST END-WRITE.
            MOVE "300D2C003GAMMA " TO IDX-REC.
            WRITE IDX-REC NOT INVALID KEY DISPLAY "W3=" WS-ST END-WRITE.
            MOVE "400D3C004DELTA " TO IDX-REC.
            WRITE IDX-REC NOT INVALID KEY DISPLAY "W4=" WS-ST END-WRITE.
            CLOSE IDX-F.

            OPEN I-O IDX-F.
            MOVE "200" TO REC-ID.
            READ IDX-F NOT INVALID KEY DISPLAY "PK200=" IDX-REC "|" WS-ST END-READ.
            MOVE "999" TO REC-ID.
            READ IDX-F INVALID KEY DISPLAY "PK999=" WS-ST END-READ.

            MOVE "D2" TO REC-DEPT.
            READ IDX-F KEY IS REC-DEPT NOT INVALID KEY DISPLAY "ALT1=" REC-ID ":" REC-DEPT "|" WS-ST END-READ.
            READ IDX-F NEXT RECORD NOT AT END DISPLAY "ALT2=" REC-ID ":" REC-DEPT "|" WS-ST END-READ.
            READ IDX-F NEXT RECORD NOT AT END DISPLAY "ALT3=" REC-ID ":" REC-DEPT "|" WS-ST END-READ.

            MOVE "200" TO REC-ID.
            START IDX-F KEY NOT < REC-ID NOT INVALID KEY DISPLAY "STPK=" WS-ST END-START.
            READ IDX-F NEXT RECORD NOT AT END DISPLAY "SN1=" REC-ID END-READ.
            READ IDX-F NEXT RECORD NOT AT END DISPLAY "SN2=" REC-ID END-READ.
            READ IDX-F PREVIOUS RECORD NOT AT END DISPLAY "SP1=" REC-ID END-READ.

            MOVE "200D8C002BETA2 " TO IDX-REC.
            REWRITE IDX-REC NOT INVALID KEY DISPLAY "RW200=" WS-ST END-REWRITE.
            MOVE "999D8C099NOPE  " TO IDX-REC.
            REWRITE IDX-REC INVALID KEY DISPLAY "RW999=" WS-ST END-REWRITE.

            MOVE "D8" TO REC-DEPT.
            READ IDX-F KEY IS REC-DEPT NOT INVALID KEY DISPLAY "CHKALT=" REC-ID ":" REC-NAME END-READ.

            MOVE "300" TO REC-ID.
            DELETE IDX-F RECORD NOT INVALID KEY DISPLAY "DEL300=" WS-ST END-DELETE.
            MOVE "300" TO REC-ID.
            READ IDX-F INVALID KEY DISPLAY "GONE300=" WS-ST END-READ.
            CLOSE IDX-F.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCliWithEnv(
            tmp, Map.of("DD_IDXDD", idxFile.toAbsolutePath().toString()), "run", cbl.toString());
    assertEquals(0, res.exitCode(), () -> "stderr:\n" + res.stderr());
    String expected =
        String.join(
                "\n",
                "W1=00",
                "W2=00",
                "DUPPK=22",
                "DUPCD=22",
                "W3=02",
                "W4=00",
                "PK200=200D2C002BETA  |00",
                "PK999=23",
                "ALT1=200:D2|02",
                "ALT2=300:D2|00",
                "ALT3=400:D3|00",
                "STPK=00",
                "SN1=200",
                "SN2=300",
                "SP1=200",
                "RW200=00",
                "RW999=23",
                "CHKALT=200:BETA2 ",
                "DEL300=00",
                "GONE300=23")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
  }

  @Test
  void variableLengthSequentialRecordsDependingOn(@TempDir Path tmp) throws Exception {
    Path cbl = tmp.resolve("VAR_TEST.cbl");
    Path varFile = tmp.resolve("varying.dat");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAR-TEST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT VAR-F ASSIGN TO VARDD
                ORGANIZATION IS SEQUENTIAL
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD VAR-F
           RECORD IS VARYING IN SIZE FROM 4 TO 20 CHARACTERS
           DEPENDING ON WS-REC-LEN.
        01 VAR-REC PIC X(20).
        WORKING-STORAGE SECTION.
        01 WS-REC-LEN PIC 9(4) VALUE 0.
        01 WS-ST      PIC XX   VALUE SPACES.
        01 WS-EOF     PIC 9    VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT VAR-F.
            MOVE 2 TO WS-REC-LEN.
            MOVE "AB" TO VAR-REC.
            WRITE VAR-REC.
            DISPLAY "SHORT=" WS-ST.
            MOVE 25 TO WS-REC-LEN.
            WRITE VAR-REC.
            DISPLAY "LONG=" WS-ST.
            MOVE 4 TO WS-REC-LEN.
            MOVE "FOUR" TO VAR-REC.
            WRITE VAR-REC.
            DISPLAY "W4=" WS-ST.
            MOVE 10 TO WS-REC-LEN.
            MOVE "TENCHARS01" TO VAR-REC.
            WRITE VAR-REC.
            DISPLAY "W10=" WS-ST.
            MOVE 20 TO WS-REC-LEN.
            MOVE "TWENTYCHARACTERS0020" TO VAR-REC.
            WRITE VAR-REC.
            DISPLAY "W20=" WS-ST.
            CLOSE VAR-F.

            OPEN INPUT VAR-F.
            PERFORM UNTIL WS-EOF = 1
                READ VAR-F
                    AT END
                        MOVE 1 TO WS-EOF
                        DISPLAY "EOF=" WS-ST
                    NOT AT END
                        DISPLAY "R=" WS-REC-LEN ":" VAR-REC(1:WS-REC-LEN) "|" WS-ST
                END-READ
            END-PERFORM.
            CLOSE VAR-F.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCliWithEnv(
            tmp, Map.of("DD_VARDD", varFile.toAbsolutePath().toString()), "run", cbl.toString());
    assertEquals(0, res.exitCode(), () -> "stderr:\n" + res.stderr());
    String expected =
        String.join(
                "\n",
                "SHORT=44",
                "LONG=44",
                "W4=00",
                "W10=00",
                "W20=00",
                "R=0004:FOUR|00",
                "R=0010:TENCHARS01|00",
                "R=0020:TWENTYCHARACTERS0020|00",
                "EOF=10")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
  }

  @Test
  void selectOptionalAndFileStatusErrorCodes(@TempDir Path tmp) throws Exception {
    Path cbl = tmp.resolve("OPT_ERR.cbl");
    Path optIn = tmp.resolve("opt-in.dat");
    Path optIo = tmp.resolve("opt-io.dat");
    Path optExt = tmp.resolve("opt-ext.dat");
    Path reqIn = tmp.resolve("req-missing.dat");
    Path protoFile = tmp.resolve("proto.dat");
    Files.writeString(
        cbl,
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OPT-ERR.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OPTIONAL OPT-IN ASSIGN TO OPTINDD ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-ST.
            SELECT OPTIONAL OPT-IO ASSIGN TO OPTIODD ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-ST.
            SELECT OPTIONAL OPT-EXT ASSIGN TO OPTEXTDD ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-ST.
            SELECT REQ-IN ASSIGN TO REQINDD ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-ST.
            SELECT PROTO-F ASSIGN TO PROTODD ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD OPT-IN.
        01 OPT-IN-REC PIC X(8).
        FD OPT-IO.
        01 OPT-IO-REC PIC X(8).
        FD OPT-EXT.
        01 OPT-EXT-REC PIC X(8).
        FD REQ-IN.
        01 REQ-IN-REC PIC X(8).
        FD PROTO-F.
        01 PROTO-REC PIC X(8).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN INPUT OPT-IN.
            DISPLAY "OPT-IN-OPEN=" WS-ST.
            READ OPT-IN.
            DISPLAY "OPT-IN-READ=" WS-ST.
            CLOSE OPT-IN.
            DISPLAY "OPT-IN-CLOSE=" WS-ST.

            OPEN I-O OPT-IO.
            DISPLAY "OPT-IO-OPEN=" WS-ST.
            CLOSE OPT-IO.

            OPEN EXTEND OPT-EXT.
            DISPLAY "OPT-EXT-OPEN=" WS-ST.
            CLOSE OPT-EXT.

            OPEN INPUT REQ-IN.
            DISPLAY "REQ-IN-OPEN=" WS-ST.

            CLOSE PROTO-F.
            DISPLAY "CLOSE-UNOPEN=" WS-ST.
            OPEN OUTPUT PROTO-F.
            OPEN OUTPUT PROTO-F.
            DISPLAY "DBL-OPEN=" WS-ST.
            READ PROTO-F.
            DISPLAY "READ-OUT=" WS-ST.
            MOVE "DATA0001" TO PROTO-REC.
            WRITE PROTO-REC.
            CLOSE PROTO-F.

            OPEN INPUT PROTO-F.
            WRITE PROTO-REC.
            DISPLAY "WRITE-IN=" WS-ST.
            REWRITE PROTO-REC.
            DISPLAY "REWRITE-IN=" WS-ST.
            READ PROTO-F.
            READ PROTO-F.
            DISPLAY "EOF=" WS-ST.
            READ PROTO-F.
            DISPLAY "PAST-EOF=" WS-ST.
            CLOSE PROTO-F.

            OPEN I-O PROTO-F.
            REWRITE PROTO-REC.
            DISPLAY "NO-PRIOR-READ=" WS-ST.
            CLOSE PROTO-F.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    Map<String, String> env =
        Map.of(
            "DD_OPTINDD", optIn.toAbsolutePath().toString(),
            "DD_OPTIODD", optIo.toAbsolutePath().toString(),
            "DD_OPTEXTDD", optExt.toAbsolutePath().toString(),
            "DD_REQINDD", reqIn.toAbsolutePath().toString(),
            "DD_PROTODD", protoFile.toAbsolutePath().toString());
    ProcessResult res = runRawCliWithEnv(tmp, env, "run", cbl.toString());
    assertEquals(0, res.exitCode(), () -> "stderr:\n" + res.stderr());
    String expected =
        String.join(
                "\n",
                "OPT-IN-OPEN=05",
                "OPT-IN-READ=10",
                "OPT-IN-CLOSE=00",
                "OPT-IO-OPEN=05",
                "OPT-EXT-OPEN=05",
                "REQ-IN-OPEN=35",
                "CLOSE-UNOPEN=42",
                "DBL-OPEN=41",
                "READ-OUT=47",
                "WRITE-IN=48",
                "REWRITE-IN=49",
                "EOF=10",
                "PAST-EOF=46",
                "NO-PRIOR-READ=43")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
    assertTrue(Files.notExists(optIn));
    assertTrue(Files.exists(optIo));
    assertTrue(Files.exists(optExt));
  }

  @Test
  void ddNameResolutionOrderForIndexedAndRelativeFiles(@TempDir Path tmp) throws Exception {
    Path cbl = tmp.resolve("DD_IDX.cbl");
    Path tomlPath = tmp.resolve("cblang.toml");
    Path cfgIdx = tmp.resolve("from-toml.idx");
    Path envIdx = tmp.resolve("from-env.idx");

    Files.writeString(
        tomlPath,
        """
        [project]
        entrypoint = "DD_IDX.cbl"

        [compiler]
        format = "free"

        [runtime.files]
        CUSTIDX = "from-toml.idx"
        """,
        StandardCharsets.UTF_8);

    Files.writeString(
        cbl,
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DD-IDX.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT CUST-F ASSIGN TO CUSTIDX
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS CUST-ID
                FILE STATUS IS WS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD CUST-F.
        01 CUST-REC.
           05 CUST-ID   PIC X(4).
           05 CUST-NAME PIC X(8).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC XX VALUE SPACES.
        PROCEDURE DIVISION.
            OPEN OUTPUT CUST-F.
            MOVE "C001ALICE   " TO CUST-REC.
            WRITE CUST-REC.
            CLOSE CUST-F.
            OPEN INPUT CUST-F.
            MOVE "C001" TO CUST-ID.
            READ CUST-F NOT INVALID KEY DISPLAY "GOT=" CUST-REC "|" WS-ST END-READ.
            CLOSE CUST-F.
            STOP RUN.
        """,
        StandardCharsets.UTF_8);

    // 1. Uses cblang.toml [runtime.files] when DD_CUSTIDX env is absent.
    ProcessResult tomlRes = runRawCli(tmp, "run");
    assertEquals(0, tomlRes.exitCode(), () -> "stderr:\n" + tomlRes.stderr());
    assertEquals("GOT=C001ALICE   |00\n", tomlRes.normalizedStdout());
    assertTrue(Files.exists(cfgIdx));

    // 2. DD_CUSTIDX env overrides cblang.toml [runtime.files].
    ProcessResult envRes =
        runRawCliWithEnv(tmp, Map.of("DD_CUSTIDX", envIdx.toAbsolutePath().toString()), "run");
    assertEquals(0, envRes.exitCode(), () -> "stderr:\n" + envRes.stderr());
    assertEquals("GOT=C001ALICE   |00\n", envRes.normalizedStdout());
    assertTrue(Files.exists(envIdx));
  }
}
