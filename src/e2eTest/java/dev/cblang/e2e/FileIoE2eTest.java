package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opaque-box CLI E2E tests for Phase 3 Milestone 3.5: Unified Extended File I/O ({@code RELATIVE},
 * {@code INDEXED} with primary/alternate keys and duplicates, {@code RECORD IS VARYING}, {@code
 * SELECT OPTIONAL}, {@code START}/{@code DELETE}/{@code READ NEXT|PREVIOUS}/{@code INVALID KEY},
 * full 2-char {@code FILE STATUS}, and DD-name resolution order).
 */
@Tag("file-io")
class FileIoE2eTest {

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

  @Test
  void overflowingRelativeReadCannotAuthorizeSequentialDeleteOrRewrite(@TempDir Path tmp)
      throws Exception {
    Path cbl =
        Files.writeString(
            tmp.resolve("REL_READ_OVF.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. REL-READ-OVF.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT WIDE-F ASSIGN TO RELDD
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS DYNAMIC
                    RELATIVE KEY IS WIDE-KEY
                    FILE STATUS IS WIDE-STATUS.
                SELECT SMALL-F ASSIGN TO RELDD
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS SEQUENTIAL
                    RELATIVE KEY IS SMALL-KEY
                    FILE STATUS IS SMALL-STATUS.
            DATA DIVISION.
            FILE SECTION.
            FD WIDE-F.
            01 WIDE-REC PIC X(4).
            FD SMALL-F.
            01 SMALL-REC PIC X(4).
            WORKING-STORAGE SECTION.
            01 WIDE-KEY PIC 9(4) COMP-5.
            01 WIDE-STATUS PIC XX.
            01 SMALL-KEY PIC 9.
            01 SMALL-STATUS PIC XX.
            01 READ-TARGET PIC X(4).
            PROCEDURE DIVISION.
                OPEN OUTPUT WIDE-F.
                MOVE "FILL" TO WIDE-REC.
                PERFORM VARYING WIDE-KEY FROM 1 BY 1 UNTIL WIDE-KEY = 9
                    WRITE WIDE-REC
                END-PERFORM.
                MOVE "NINE" TO WIDE-REC.
                WRITE WIDE-REC.
                MOVE 10 TO WIDE-KEY.
                MOVE "LAST" TO WIDE-REC.
                WRITE WIDE-REC.
                CLOSE WIDE-F.

                OPEN I-O SMALL-F.
                PERFORM 9 TIMES
                    READ SMALL-F NEXT RECORD
                END-PERFORM.
                DISPLAY "NINTH=" SMALL-STATUS ":" SMALL-KEY ":" SMALL-REC.
                MOVE "KEEP" TO READ-TARGET.
                READ SMALL-F NEXT RECORD INTO READ-TARGET
                    AT END DISPLAY "NEXT=" SMALL-STATUS ":" SMALL-KEY ":" READ-TARGET
                    NOT AT END DISPLAY "BAD-NEXT"
                END-READ.
                DISPLAY "BUFFER=" SMALL-REC.
                DELETE SMALL-F RECORD.
                DISPLAY "DELETE=" SMALL-STATUS.
                MOVE "EDIT" TO SMALL-REC.
                REWRITE SMALL-REC.
                DISPLAY "REWRITE=" SMALL-STATUS.

                START SMALL-F KEY > SMALL-KEY.
                READ SMALL-F PREVIOUS RECORD INTO READ-TARGET
                    AT END DISPLAY "PREV=" SMALL-STATUS ":" SMALL-KEY ":" READ-TARGET
                    NOT AT END DISPLAY "BAD-PREV"
                END-READ.
                REWRITE SMALL-REC.
                DISPLAY "PREV-REWRITE=" SMALL-STATUS.
                READ SMALL-F PREVIOUS RECORD.
                REWRITE SMALL-REC.
                DISPLAY "RECOVERED=" SMALL-STATUS ":" SMALL-KEY.
                CLOSE SMALL-F.

                OPEN INPUT WIDE-F.
                MOVE 10 TO WIDE-KEY.
                READ WIDE-F.
                DISPLAY "TENTH=" WIDE-STATUS ":" WIDE-REC.
                CLOSE WIDE-F.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCliWithEnv(
            tmp, Map.of("DD_RELDD", tmp.resolve("rrds.dat").toString()), "run", cbl.toString());
    assertEquals(0, res.exitCode(), () -> "stderr:\n" + res.stderr());
    assertEquals(
        """
        NINTH=00:9:NINE
        NEXT=14:9:KEEP
        BUFFER=NINE
        DELETE=43
        REWRITE=43
        PREV=14:9:KEEP
        PREV-REWRITE=43
        RECOVERED=00:9
        TENTH=00:LAST
        """,
        res.normalizedStdout());
  }

  @Test
  void relativeKey64BitOverflowGuardsAndOneArgVaryingRewrite(@TempDir Path tmp) throws Exception {
    Path relFile = tmp.resolve("rel_ovf.dat");
    Path varFile = tmp.resolve("seq_var_io.dat");
    Path cbl =
        Files.writeString(
            tmp.resolve("REL_OVF.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. REL-OVF.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT REL-F ASSIGN TO RELDD
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS DYNAMIC
                    RELATIVE KEY IS WS-RKEY
                    FILE STATUS IS WS-ST.
                SELECT VAR-F ASSIGN TO VARDD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-VST.
            DATA DIVISION.
            FILE SECTION.
            FD REL-F.
            01 REL-REC PIC X(10).
            FD VAR-F
               RECORD IS VARYING IN SIZE FROM 2 TO 12 CHARACTERS
               DEPENDING ON WS-VLEN.
            01 VAR-REC PIC X(12).
            WORKING-STORAGE SECTION.
            01 WS-RKEY PIC 9(18) VALUE 0.
            01 WS-ST   PIC XX    VALUE SPACES.
            01 WS-VLEN PIC 9(4)  VALUE 0.
            01 WS-VST  PIC XX    VALUE SPACES.
            PROCEDURE DIVISION.
                OPEN OUTPUT REL-F.
                MOVE 1 TO WS-RKEY.
                MOVE "SLOT-00001" TO REL-REC.
                WRITE REL-REC INVALID KEY DISPLAY "BAD-W1" NOT INVALID KEY DISPLAY "W1=" WS-ST END-WRITE.
                MOVE 999999999999999999 TO WS-RKEY.
                MOVE "OVERFLOW01" TO REL-REC.
                WRITE REL-REC INVALID KEY DISPLAY "OVF-W=" WS-ST NOT INVALID KEY DISPLAY "BAD-W=" WS-ST END-WRITE.
                CLOSE REL-F.

                OPEN I-O REL-F.
                MOVE 1 TO WS-RKEY.
                READ REL-F INVALID KEY DISPLAY "BAD-R1=" WS-ST NOT INVALID KEY DISPLAY "R1=" REL-REC "|" WS-ST END-READ.
                MOVE 999999999999999999 TO WS-RKEY.
                READ REL-F INVALID KEY DISPLAY "OVF-R=" WS-ST NOT INVALID KEY DISPLAY "BAD-R=" WS-ST END-READ.
                REWRITE REL-REC INVALID KEY DISPLAY "OVF-RW=" WS-ST NOT INVALID KEY DISPLAY "BAD-RW=" WS-ST END-REWRITE.
                DELETE REL-F RECORD INVALID KEY DISPLAY "OVF-D=" WS-ST NOT INVALID KEY DISPLAY "BAD-D=" WS-ST END-DELETE.
                CLOSE REL-F.

                OPEN OUTPUT VAR-F.
                MOVE 4 TO WS-VLEN.
                MOVE "ABCD" TO VAR-REC.
                WRITE VAR-REC.
                MOVE 6 TO WS-VLEN.
                MOVE "123456" TO VAR-REC.
                WRITE VAR-REC.
                CLOSE VAR-F.

                OPEN I-O VAR-F.
                READ VAR-F.
                MOVE "WXYZ" TO VAR-REC.
                REWRITE VAR-REC.
                DISPLAY "VAR-IO-RW=" WS-VST.
                CLOSE VAR-F.

                OPEN INPUT VAR-F.
                READ VAR-F.
                DISPLAY "VR1=" WS-VLEN ":" VAR-REC(1:WS-VLEN) "|" WS-VST.
                READ VAR-F.
                DISPLAY "VR2=" WS-VLEN ":" VAR-REC(1:WS-VLEN) "|" WS-VST.
                CLOSE VAR-F.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    ProcessResult cobolRes =
        runRawCliWithEnv(
            tmp,
            Map.of(
                "DD_RELDD", relFile.toAbsolutePath().toString(),
                "DD_VARDD", varFile.toAbsolutePath().toString()),
            "run",
            cbl.toString());
    assertEquals(0, cobolRes.exitCode(), cobolRes.stderr());
    String expected =
        String.join(
                "\n",
                "W1=00",
                "OVF-W=24",
                "R1=SLOT-00001|00",
                "OVF-R=23",
                "OVF-RW=23",
                "OVF-D=23",
                "VAR-IO-RW=00",
                "VR1=0004:WXYZ|00",
                "VR2=0006:123456|00")
            + "\n";
    assertEquals(expected, cobolRes.normalizedStdout());

    // Out-of-process Java CblFileBackend check exercising 1-arg CblFileHandle.rewrite(byte[]) on
    // variable-length RELATIVE & INDEXED files against cblang-runtime.jar.
    Path apiDir = Files.createDirectory(tmp.resolve("rt-rewrite-api"));
    Path driver = apiDir.resolve("VaryingRewriteApiDriver.java");
    Files.writeString(
        driver,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileHandle;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        import java.nio.charset.StandardCharsets;
        import java.nio.file.Path;
        import java.util.List;
        import java.util.ServiceLoader;

        public class VaryingRewriteApiDriver {
          public static void main(String[] args) {
            CblFileBackend backend =
                ServiceLoader.load(CblFileBackend.class).stream()
                    .map(ServiceLoader.Provider::get)
                    .filter(b -> "local".equals(b.name()))
                    .findFirst()
                    .orElseThrow();
            CblRuntimeContext ctx = CblRuntimeContext.resolveDefault();

            String relTarget = Path.of("api_rel.dat").toAbsolutePath().toString();
            CblFileSpec relSpec =
                new CblFileSpec(
                    CblFileSpec.Organization.RELATIVE,
                    CblFileSpec.AccessMode.SEQUENTIAL,
                    false,
                    10,
                    2,
                    10,
                    null,
                    List.of());
            CblFileBackend.OpenResult rOut = backend.open(relSpec, CblOpenMode.OUTPUT, relTarget, ctx);
            assertStatus("00", rOut.status(), "rel-out");
            assertStatus(
                "00",
                rOut.handle().write("ABCD".getBytes(StandardCharsets.ISO_8859_1), 4, 0, 1),
                "rel-write");
            assertStatus("00", rOut.handle().close(), "rel-out-close");

            CblFileBackend.OpenResult rIo = backend.open(relSpec, CblOpenMode.IO, relTarget, ctx);
            assertStatus("00", rIo.status(), "rel-io");
            CblFileHandle relIo = rIo.handle();
            byte[] relBuf = new byte[10];
            assertStatus("00", relIo.read(relBuf), "rel-io-read");
            if (relIo.lastReadLength() != 4) {
              throw new AssertionError("rel initial len=" + relIo.lastReadLength());
            }
            System.arraycopy("WXYZ      ".getBytes(StandardCharsets.ISO_8859_1), 0, relBuf, 0, 10);
            assertStatus("00", relIo.rewrite(relBuf), "rel-1arg-rewrite");
            assertStatus("00", relIo.close(), "rel-io-close");

            CblFileBackend.OpenResult rIn = backend.open(relSpec, CblOpenMode.INPUT, relTarget, ctx);
            assertStatus("00", rIn.status(), "rel-in");
            byte[] relVerify = new byte[10];
            assertStatus("00", rIn.handle().read(relVerify), "rel-in-read");
            if (rIn.handle().lastReadLength() != 4
                || !"WXYZ".equals(new String(relVerify, 0, 4, StandardCharsets.ISO_8859_1))) {
              throw new AssertionError("rel post-rewrite len=" + rIn.handle().lastReadLength());
            }
            assertStatus("00", rIn.handle().close(), "rel-in-close");

            String idxTarget = Path.of("api_idx.idx").toAbsolutePath().toString();
            CblFileSpec idxSpec =
                new CblFileSpec(
                    CblFileSpec.Organization.INDEXED,
                    CblFileSpec.AccessMode.SEQUENTIAL,
                    false,
                    10,
                    4,
                    10,
                    new CblFileSpec.KeySpec("PK", 0, 4, false),
                    List.of());
            CblFileBackend.OpenResult iOut = backend.open(idxSpec, CblOpenMode.OUTPUT, idxTarget, ctx);
            assertStatus("00", iOut.status(), "idx-out");
            assertStatus(
                "00",
                iOut.handle().write("K001AB".getBytes(StandardCharsets.ISO_8859_1), 6, 0, 1),
                "idx-write");
            assertStatus("00", iOut.handle().close(), "idx-out-close");

            CblFileBackend.OpenResult iIo = backend.open(idxSpec, CblOpenMode.IO, idxTarget, ctx);
            assertStatus("00", iIo.status(), "idx-io");
            CblFileHandle idxIo = iIo.handle();
            byte[] idxBuf = new byte[10];
            assertStatus("00", idxIo.read(idxBuf), "idx-io-read");
            if (idxIo.lastReadLength() != 6) {
              throw new AssertionError("idx initial len=" + idxIo.lastReadLength());
            }
            System.arraycopy("K001XY    ".getBytes(StandardCharsets.ISO_8859_1), 0, idxBuf, 0, 10);
            assertStatus("00", idxIo.rewrite(idxBuf), "idx-1arg-rewrite");
            assertStatus("00", idxIo.close(), "idx-io-close");

            CblFileBackend.OpenResult iIn = backend.open(idxSpec, CblOpenMode.INPUT, idxTarget, ctx);
            assertStatus("00", iIn.status(), "idx-in");
            byte[] idxVerify = new byte[10];
            assertStatus("00", iIn.handle().read(idxVerify), "idx-in-read");
            if (iIn.handle().lastReadLength() != 6
                || !"K001XY".equals(new String(idxVerify, 0, 6, StandardCharsets.ISO_8859_1))) {
              throw new AssertionError("idx post-rewrite len=" + iIn.handle().lastReadLength());
            }
            assertStatus("00", iIn.handle().close(), "idx-in-close");

            System.out.println("ONE-ARG-REWRITE-OK");
          }

          private static void assertStatus(String expected, String actual, String label) {
            if (!expected.equals(actual)) {
              throw new AssertionError(label + ": expected " + expected + " got " + actual);
            }
          }
        }
        """,
        StandardCharsets.UTF_8);
    ProcessResult jc = javacStandalone(driver, apiDir);
    assertEquals(0, jc.exitCode(), jc.stderr());
    ProcessResult jr = javaStandalone("VaryingRewriteApiDriver", apiDir);
    assertEquals(0, jr.exitCode(), jr.stderr());
    assertEquals("ONE-ARG-REWRITE-OK\n", jr.normalizedStdout());
  }

  private record KsdsTestFixture(byte[] seedBytes, byte[] header42, Path chkOut) {}

  private KsdsTestFixture prepareKsdsTestFixture(Path tmp) throws Exception {
    Path seedCbl =
        Files.writeString(
            tmp.resolve("KSDS_SEED.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. KSDS-SEED.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT IDX-F ASSIGN TO IDXDD
                    ORGANIZATION IS INDEXED
                    ACCESS MODE IS DYNAMIC
                    RECORD KEY IS REC-ID
                    ALTERNATE RECORD KEY IS REC-CODE
                    FILE STATUS IS WS-ST.
            DATA DIVISION.
            FILE SECTION.
            FD IDX-F.
            01 IDX-REC.
               05 REC-ID   PIC X(4).
               05 REC-CODE PIC X(4).
               05 REC-BODY PIC X(4).
            WORKING-STORAGE SECTION.
            01 WS-ST PIC XX VALUE SPACES.
            PROCEDURE DIVISION.
                OPEN OUTPUT IDX-F.
                MOVE "1001C001AAAA" TO IDX-REC.
                WRITE IDX-REC.
                MOVE "1002C002BBBB" TO IDX-REC.
                WRITE IDX-REC.
                CLOSE IDX-F.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    Path seedIdx = tmp.resolve("seed.idx");
    ProcessResult seedRes =
        runRawCliWithEnv(
            tmp,
            Map.of("DD_IDXDD", seedIdx.toAbsolutePath().toString()),
            "run",
            seedCbl.toString());
    assertEquals(0, seedRes.exitCode(), seedRes.stderr());
    byte[] seedBytes = Files.readAllBytes(seedIdx);
    // 42-byte header (magic, ver=2, recLen=12, var=false, min=0, max=0, pk=0..4, altCnt=1,
    // ak=4..4 uniq) + two 29-byte OP_SNAPSHOT frames = 100 bytes.
    assertEquals(100, seedBytes.length);
    byte[] header42 = Arrays.copyOf(seedBytes, 42);

    // Compile reusable checker COBOL program once to test OPEN INPUT and OPEN I-O fast.
    Path chkCbl =
        Files.writeString(
            tmp.resolve("KSDS_CHECK.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. KSDS-CHECK.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT IDX-F ASSIGN TO IDXDD
                    ORGANIZATION IS INDEXED
                    ACCESS MODE IS DYNAMIC
                    RECORD KEY IS REC-ID
                    ALTERNATE RECORD KEY IS REC-CODE
                    FILE STATUS IS WS-ST.
            DATA DIVISION.
            FILE SECTION.
            FD IDX-F.
            01 IDX-REC.
               05 REC-ID   PIC X(4).
               05 REC-CODE PIC X(4).
               05 REC-BODY PIC X(4).
            WORKING-STORAGE SECTION.
            01 WS-ST    PIC XX VALUE SPACES.
            01 WS-IN-ST PIC XX VALUE SPACES.
            01 WS-IO-ST PIC XX VALUE SPACES.
            PROCEDURE DIVISION.
                OPEN INPUT IDX-F.
                MOVE WS-ST TO WS-IN-ST.
                IF WS-ST = "00"
                    CLOSE IDX-F
                END-IF.
                OPEN I-O IDX-F.
                MOVE WS-ST TO WS-IO-ST.
                IF WS-ST = "00"
                    CLOSE IDX-F
                END-IF.
                DISPLAY WS-IN-ST "|" WS-IO-ST.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);
    Path chkOut = Files.createDirectory(tmp.resolve("chk-classes"));
    ProcessResult buildChk =
        runRawCli(tmp, "build", chkCbl.toString(), "--compile", "-o", chkOut.toString());
    assertEquals(0, buildChk.exitCode(), buildChk.stderr());
    return new KsdsTestFixture(seedBytes, header42, chkOut);
  }

  @Test
  void indexedReadOnlyOpenIoReturns30(@TempDir Path tmp) throws Exception {
    KsdsTestFixture fixture = prepareKsdsTestFixture(tmp);

    // Read-only .idx fails OPEN I-O immediately with status "30" while OPEN INPUT succeeds.
    Path roIdx = tmp.resolve("ro.idx");
    Files.write(roIdx, fixture.seedBytes());
    Set<PosixFilePermission> origPerms = null;
    try {
      origPerms = Files.getPosixFilePermissions(roIdx);
      Files.setPosixFilePermissions(roIdx, PosixFilePermissions.fromString("r--r--r--"));
    } catch (UnsupportedOperationException ignored) {
      assertTrue(roIdx.toFile().setReadOnly());
    }
    try {
      Assumptions.assumeFalse(Files.isWritable(roIdx));
      ProcessResult roRes =
          javaStandaloneWithEnv(
              "KsdsCheck",
              fixture.chkOut(),
              tmp,
              Map.of("DD_IDXDD", roIdx.toAbsolutePath().toString()));
      assertEquals(0, roRes.exitCode(), roRes.stderr());
      assertEquals("00|30\n", roRes.normalizedStdout());
    } finally {
      if (origPerms != null) {
        Files.setPosixFilePermissions(roIdx, origPerms);
      } else {
        assertTrue(roIdx.toFile().setWritable(true, false));
      }
    }
  }

  @Test
  void indexedCorruptV2VariantsReturn39(@TempDir Path tmp) throws Exception {
    KsdsTestFixture fixture = prepareKsdsTestFixture(tmp);
    byte[] seedBytes = fixture.seedBytes();
    byte[] header42 = fixture.header42();

    // Corrupted CBLI v2 variants across OP_SNAPSHOT, OP_INSERT, OP_REWRITE, truncated, bad
    // opcode must all return "39" on both OPEN INPUT and OPEN I-O.
    byte opSnap = 1;
    byte opInsert = 2;
    byte opRewrite = 3;
    Map<String, byte[]> corruptVariants = new LinkedHashMap<>();

    corruptVariants.put(
        "snap_bad_len", buildCbliV2(header42, dos -> writeFrame(dos, opSnap, 1, 1L, "1001C")));
    corruptVariants.put(
        "snap_id_zero",
        buildCbliV2(header42, dos -> writeFrame(dos, opSnap, 0, 1L, "1001C001AAAA")));
    corruptVariants.put(
        "snap_id_max",
        buildCbliV2(
            header42, dos -> writeFrame(dos, opSnap, Integer.MAX_VALUE, 1L, "1001C001AAAA")));
    corruptVariants.put(
        "snap_seq_neg",
        buildCbliV2(header42, dos -> writeFrame(dos, opSnap, 1, -1L, "1001C001AAAA")));
    corruptVariants.put(
        "snap_seq_max",
        buildCbliV2(header42, dos -> writeFrame(dos, opSnap, 1, Long.MAX_VALUE, "1001C001AAAA")));
    corruptVariants.put(
        "snap_dup_id",
        buildCbliV2(
            header42,
            dos -> {
              writeFrame(dos, opSnap, 1, 1L, "1001C001AAAA");
              writeFrame(dos, opSnap, 1, 2L, "1002C002BBBB");
            }));
    corruptVariants.put(
        "snap_dup_pk",
        buildCbliV2(
            header42,
            dos -> {
              writeFrame(dos, opSnap, 1, 1L, "1001C001AAAA");
              writeFrame(dos, opSnap, 2, 2L, "1001C002BBBB");
            }));
    corruptVariants.put(
        "snap_dup_ak",
        buildCbliV2(
            header42,
            dos -> {
              writeFrame(dos, opSnap, 1, 1L, "1001C001AAAA");
              writeFrame(dos, opSnap, 2, 2L, "1002C001BBBB");
            }));

    corruptVariants.put(
        "ins_bad_len", buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, 3, 3L, "1003C")));
    corruptVariants.put(
        "ins_id_neg",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, -1, 3L, "1003C003CCCC")));
    corruptVariants.put(
        "ins_id_max",
        buildCbliV2(
            seedBytes, dos -> writeFrame(dos, opInsert, Integer.MAX_VALUE, 3L, "1003C003CCCC")));
    corruptVariants.put(
        "ins_seq_neg",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, 3, -1L, "1003C003CCCC")));
    corruptVariants.put(
        "ins_seq_max",
        buildCbliV2(
            seedBytes, dos -> writeFrame(dos, opInsert, 3, Long.MAX_VALUE, "1003C003CCCC")));
    corruptVariants.put(
        "ins_dup_id",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, 1, 3L, "1003C003CCCC")));
    corruptVariants.put(
        "ins_dup_pk",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, 3, 3L, "1001C003CCCC")));
    corruptVariants.put(
        "ins_dup_ak",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opInsert, 3, 3L, "1003C001CCCC")));

    corruptVariants.put(
        "rew_bad_len", buildCbliV2(seedBytes, dos -> writeFrame(dos, opRewrite, 2, 3L, "1002C")));
    corruptVariants.put(
        "rew_id_zero",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opRewrite, 0, 3L, "1002C009BBBB")));
    corruptVariants.put(
        "rew_seq_neg",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opRewrite, 2, -1L, "1002C009BBBB")));
    corruptVariants.put(
        "rew_seq_max",
        buildCbliV2(
            seedBytes, dos -> writeFrame(dos, opRewrite, 2, Long.MAX_VALUE, "1002C009BBBB")));
    corruptVariants.put(
        "rew_dup_pk",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opRewrite, 2, 3L, "1001C009BBBB")));
    corruptVariants.put(
        "rew_dup_ak",
        buildCbliV2(seedBytes, dos -> writeFrame(dos, opRewrite, 2, 3L, "1002C001BBBB")));

    corruptVariants.put("truncated", Arrays.copyOf(seedBytes, seedBytes.length - 3));
    corruptVariants.put("bad_opcode", buildCbliV2(seedBytes, dos -> dos.writeByte(0x7F)));

    for (Map.Entry<String, byte[]> variant : corruptVariants.entrySet()) {
      Path corruptFile = tmp.resolve("corrupt_" + variant.getKey() + ".idx");
      Files.write(corruptFile, variant.getValue());
      ProcessResult res =
          javaStandaloneWithEnv(
              "KsdsCheck",
              fixture.chkOut(),
              tmp,
              Map.of("DD_IDXDD", corruptFile.toAbsolutePath().toString()));
      assertEquals(0, res.exitCode(), () -> variant.getKey() + ": " + res.stderr());
      assertEquals(
          "39|39\n",
          res.normalizedStdout(),
          () -> "Expected 39|39 for corrupt variant " + variant.getKey());
    }
  }

  @Test
  void writeAndRewriteFromFunctionAndValidOperands(@TempDir Path tmp) throws Exception {
    Path seqFile = tmp.resolve("from_fn.dat");
    Path cbl =
        Files.writeString(
            tmp.resolve("WRITE_FROM_FN.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. WRITE-FROM-FN.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT IO-F ASSIGN TO IODD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-ST.
            DATA DIVISION.
            FILE SECTION.
            FD IO-F.
            01 IO-REC PIC X(8).
            WORKING-STORAGE SECTION.
            01 WS-ST   PIC XX    VALUE SPACES.
            01 WS-IN1  PIC X(8)  VALUE "hello   ".
            01 WS-IN2  PIC X(8)  VALUE "world   ".
            01 WS-PAD1 PIC X(8)  VALUE "  hi    ".
            01 WS-PAD2 PIC X(8)  VALUE "  bye   ".
            PROCEDURE DIVISION.
                OPEN OUTPUT IO-F.
                WRITE IO-REC FROM FUNCTION UPPER-CASE(WS-IN1).
                WRITE IO-REC FROM FUNCTION TRIM(WS-PAD1).
                WRITE IO-REC FROM FUNCTION LENGTH("ABCDE").
                CLOSE IO-F.

                OPEN INPUT IO-F.
                READ IO-F. DISPLAY "W1[" IO-REC "]".
                READ IO-F. DISPLAY "W2[" IO-REC "]".
                READ IO-F. DISPLAY "W3[" IO-REC "]".
                CLOSE IO-F.

                OPEN I-O IO-F.
                READ IO-F.
                REWRITE IO-REC FROM FUNCTION UPPER-CASE(WS-IN2).
                READ IO-F.
                REWRITE IO-REC FROM FUNCTION TRIM(WS-PAD2).
                READ IO-F.
                REWRITE IO-REC FROM FUNCTION LENGTH("XYZ").
                CLOSE IO-F.

                OPEN INPUT IO-F.
                READ IO-F. DISPLAY "1[" IO-REC "]".
                READ IO-F. DISPLAY "2[" IO-REC "]".
                READ IO-F. DISPLAY "3[" IO-REC "]".
                CLOSE IO-F.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    ProcessResult res =
        runRawCliWithEnv(
            tmp, Map.of("DD_IODD", seqFile.toAbsolutePath().toString()), "run", cbl.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    assertEquals(
        "W1[HELLO   ]\nW2[hi      ]\nW3[5       ]\n1[WORLD   ]\n2[bye     ]\n3[3       ]\n",
        res.normalizedStdout());
  }

  @Test
  void readIntoGroupMulti01AndVaryingRawTransfer(@TempDir Path tmp) throws Exception {
    Path grpFile = tmp.resolve("grp.dat");
    Path grp2File = tmp.resolve("grp2.dat");
    Path multiFile = tmp.resolve("multi01.dat");
    Path vnumFile = tmp.resolve("vnum.dat");
    Path cbl =
        Files.writeString(
            tmp.resolve("READ_INTO_FIX.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. READ-INTO-FIX.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT GRP-F ASSIGN TO GRPDD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-ST.
                SELECT GRP2-F ASSIGN TO GRP2DD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-ST.
                SELECT MULTI-F ASSIGN TO MULTIDD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-ST.
                SELECT VNUM-F ASSIGN TO VNUMDD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-ST.
            DATA DIVISION.
            FILE SECTION.
            FD GRP-F.
            01 GRP-REC.
               05 GR-A PIC X(2).
               05 GR-B PIC X(3).
            FD GRP2-F.
            01 GRP2-REC.
               05 G2-S PIC X(1).
               05 G2-V PIC X(6).
            FD MULTI-F.
            01 M-NUM   PIC 9(5).
            01 M-ALPHA PIC X(5).
            FD VNUM-F
               RECORD IS VARYING IN SIZE FROM 2 TO 6 CHARACTERS
               DEPENDING ON WS-VLEN.
            01 VNUM-REC PIC 9(6).
            WORKING-STORAGE SECTION.
            01 WS-ST       PIC XX   VALUE SPACES.
            01 WS-VLEN     PIC 9(4) VALUE 0.
            01 WS-AE-OUT   PIC XX/XX.
            01 WS-NE-OUT   PIC $ZZ9.99.
            01 WS-VNUM-OUT PIC 9(6).
            01 WS-PROBE6.
               05 WS-PROBE6-X PIC X(6).
            01 WS-IS-NUM   PIC X    VALUE SPACE.
            PROCEDURE DIVISION.
                OPEN OUTPUT GRP-F.
                MOVE "AB123" TO GRP-REC.
                WRITE GRP-REC.
                CLOSE GRP-F.
                OPEN INPUT GRP-F.
                READ GRP-F INTO WS-AE-OUT.
                CLOSE GRP-F.
                DISPLAY "GRP-AE[" WS-AE-OUT "]".

                OPEN OUTPUT GRP2-F.
                MOVE "$ 12.34" TO GRP2-REC.
                WRITE GRP2-REC.
                CLOSE GRP2-F.
                OPEN INPUT GRP2-F.
                READ GRP2-F INTO WS-NE-OUT.
                CLOSE GRP2-F.
                DISPLAY "GRP-NE[" WS-NE-OUT "]".

                OPEN OUTPUT MULTI-F.
                MOVE "AB123" TO M-ALPHA.
                WRITE M-ALPHA.
                CLOSE MULTI-F.
                OPEN INPUT MULTI-F.
                READ MULTI-F INTO WS-AE-OUT.
                CLOSE MULTI-F.
                DISPLAY "MUL-AE[" WS-AE-OUT "]".

                OPEN OUTPUT VNUM-F.
                MOVE "123" TO VNUM-REC(1:3).
                MOVE 3 TO WS-VLEN.
                WRITE VNUM-REC.
                MOVE 123456 TO VNUM-REC.
                MOVE 6 TO WS-VLEN.
                WRITE VNUM-REC.
                CLOSE VNUM-F.
                OPEN INPUT VNUM-F.
                READ VNUM-F INTO WS-VNUM-OUT.
                IF WS-VNUM-OUT IS NUMERIC MOVE "Y" TO WS-IS-NUM ELSE MOVE "N" TO WS-IS-NUM END-IF.
                MOVE WS-VNUM-OUT TO WS-PROBE6.
                DISPLAY "VN1[" WS-PROBE6 "]" WS-IS-NUM.
                READ VNUM-F INTO WS-VNUM-OUT.
                IF WS-VNUM-OUT IS NUMERIC MOVE "Y" TO WS-IS-NUM ELSE MOVE "N" TO WS-IS-NUM END-IF.
                DISPLAY "VN2[" WS-VNUM-OUT "]" WS-IS-NUM.
                CLOSE VNUM-F.
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    Map<String, String> env =
        Map.of(
            "DD_GRPDD", grpFile.toAbsolutePath().toString(),
            "DD_GRP2DD", grp2File.toAbsolutePath().toString(),
            "DD_MULTIDD", multiFile.toAbsolutePath().toString(),
            "DD_VNUMDD", vnumFile.toAbsolutePath().toString());
    ProcessResult res = runRawCliWithEnv(tmp, env, "run", cbl.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    String expected =
        String.join(
                "\n",
                "GRP-AE[AB123]",
                "GRP-NE[$ 12.34]",
                "MUL-AE[AB123]",
                "VN1[123   ]N",
                "VN2[123456]Y")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
  }

  @Test
  void sequentialIoFailedRewriteConsumesEligibilityUntilNextRead(@TempDir Path tmp)
      throws Exception {
    Path idxFile = tmp.resolve("idxretry.dat");
    Path seqFile = tmp.resolve("seqretry.dat");
    Path cbl =
        Files.writeString(
            tmp.resolve("SEQ_RETRY.cbl"),
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. SEQ-RETRY.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT IDX-F ASSIGN TO IDXDD
                    ORGANIZATION IS INDEXED
                    ACCESS MODE IS SEQUENTIAL
                    RECORD KEY IS IDX-KY
                    FILE STATUS IS WS-FS.
                SELECT SEQ-F ASSIGN TO SEQDD
                    ORGANIZATION IS SEQUENTIAL
                    FILE STATUS IS WS-FS.
            DATA DIVISION.
            FILE SECTION.
            FD IDX-F.
            01 IDX-REC.
               02 IDX-KY  PIC X.
               02 IDX-TXT PIC X(3).
            FD SEQ-F RECORD IS VARYING IN SIZE FROM 1 TO 4 DEPENDING ON WS-LEN.
            01 SEQ-REC PIC X(4).
            WORKING-STORAGE SECTION.
            01 WS-LEN PIC 9 VALUE 4.
            01 WS-FS  PIC XX VALUE SPACES.
            PROCEDURE DIVISION.
                OPEN OUTPUT IDX-F
                WRITE IDX-REC FROM "ABCD"
                WRITE IDX-REC FROM "EFGH"
                CLOSE IDX-F

                OPEN I-O IDX-F
                READ IDX-F
                DISPLAY "IDX-R1:" WS-FS ":" IDX-REC
                MOVE "B" TO IDX-KY
                REWRITE IDX-REC
                DISPLAY "IDX-RW1:" WS-FS
                DELETE IDX-F RECORD
                DISPLAY "IDX-DEL:" WS-FS
                READ IDX-F
                DISPLAY "IDX-R2:" WS-FS ":" IDX-REC
                REWRITE IDX-REC FROM "EF99"
                DISPLAY "IDX-RW2:" WS-FS
                CLOSE IDX-F

                OPEN INPUT IDX-F
                READ IDX-F
                DISPLAY "IDX-V1:" WS-FS ":" IDX-REC
                READ IDX-F
                DISPLAY "IDX-V2:" WS-FS ":" IDX-REC
                CLOSE IDX-F

                OPEN OUTPUT SEQ-F
                MOVE 4 TO WS-LEN
                WRITE SEQ-REC FROM "ABCD"
                WRITE SEQ-REC FROM "EFGH"
                CLOSE SEQ-F

                OPEN I-O SEQ-F
                READ SEQ-F
                DISPLAY "SEQ-R1:" WS-FS ":" SEQ-REC
                MOVE 3 TO WS-LEN
                REWRITE SEQ-REC FROM "ZYXW"
                DISPLAY "SEQ-RW1:" WS-FS
                MOVE 4 TO WS-LEN
                REWRITE SEQ-REC FROM "WXYZ"
                DISPLAY "SEQ-RW2:" WS-FS
                READ SEQ-F
                DISPLAY "SEQ-R2:" WS-FS ":" SEQ-REC
                MOVE 4 TO WS-LEN
                REWRITE SEQ-REC FROM "EF99"
                DISPLAY "SEQ-RW3:" WS-FS
                CLOSE SEQ-F

                OPEN INPUT SEQ-F
                READ SEQ-F
                DISPLAY "SEQ-V1:" WS-FS ":" SEQ-REC
                READ SEQ-F
                DISPLAY "SEQ-V2:" WS-FS ":" SEQ-REC
                CLOSE SEQ-F
                STOP RUN.
            """,
            StandardCharsets.UTF_8);

    Map<String, String> env =
        Map.of(
            "DD_IDXDD", idxFile.toAbsolutePath().toString(),
            "DD_SEQDD", seqFile.toAbsolutePath().toString());
    ProcessResult res = runRawCliWithEnv(tmp, env, "run", cbl.toString());
    assertEquals(0, res.exitCode(), res.stderr());
    String expected =
        String.join(
                "\n",
                "IDX-R1:00:ABCD",
                "IDX-RW1:21",
                "IDX-DEL:43",
                "IDX-R2:00:EFGH",
                "IDX-RW2:00",
                "IDX-V1:00:ABCD",
                "IDX-V2:00:EF99",
                "SEQ-R1:00:ABCD",
                "SEQ-RW1:44",
                "SEQ-RW2:43",
                "SEQ-R2:00:EFGH",
                "SEQ-RW3:00",
                "SEQ-V1:00:ABCD",
                "SEQ-V2:00:EF99")
            + "\n";
    assertEquals(expected, res.normalizedStdout());
  }

  @FunctionalInterface
  private interface FrameWriter {
    void write(DataOutputStream dos) throws IOException;
  }

  private static byte[] buildCbliV2(byte[] prefix, FrameWriter writer) throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream(prefix.length + 64);
    baos.write(prefix);
    try (DataOutputStream dos = new DataOutputStream(baos)) {
      writer.write(dos);
      dos.flush();
    }
    return baos.toByteArray();
  }

  private static void writeFrame(DataOutputStream dos, byte op, int id, long seq, String rec)
      throws IOException {
    byte[] bytes = rec.getBytes(StandardCharsets.ISO_8859_1);
    dos.writeByte(op);
    dos.writeInt(id);
    dos.writeLong(seq);
    dos.writeInt(bytes.length);
    dos.write(bytes);
  }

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
    assertEquals("ALPHA\n\nBETA\nGAMMA\n", Files.readString(litFile, StandardCharsets.UTF_8));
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
  }
}
