package dev.cblang.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.ast.CompilationUnit;
import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.runtime.io.CblConsole;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("spec")
final class IndexedKeyPrefixStartSpecTest {
  @TempDir Path tempDir;

  @Test
  void extendedIndexedKeysCollateByRawUnsignedBytesIgnoringProgramCollatingSequence()
      throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-KEYS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            IBM-MAINFRAME PROGRAM COLLATING SEQUENCE IS REV-ALPHA.
        SPECIAL-NAMES.
            ALPHABET REV-ALPHA IS "Z" THRU "A".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT COMP-FILE ASSIGN TO COMPF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS CF-PK
                ALTERNATE RECORD KEY IS CF-C3 WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-C5 WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-SGN WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-DEC WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-ED WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-AE WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-F1 WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-F2 WITH DUPLICATES
                ALTERNATE RECORD KEY IS CF-TXT WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD COMP-FILE.
        01 COMP-REC.
           05 CF-PK  PIC S9(4) COMP.
           05 CF-C3  PIC S9(5) COMP-3.
           05 CF-C5  PIC S9(9) COMP-5.
           05 CF-SGN PIC S9(4) DISPLAY.
           05 CF-DEC PIC 9(3)V9(2) DISPLAY.
           05 CF-ED  PIC ZZ9.99.
           05 CF-AE  PIC XX/XX.
           05 CF-F1  COMP-1.
           05 CF-F2  COMP-2.
           05 CF-TXT PIC X(2).
           05 CF-TAG PIC X(2).
        WORKING-STORAGE SECTION.
        01 WS-ST PIC X(2).
        01 WS-DONE PIC 9 VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT COMP-FILE.
            MOVE -1 TO CF-PK.
            MOVE -12 TO CF-C3.
            MOVE -5 TO CF-C5.
            MOVE -7 TO CF-SGN.
            MOVE 12.34 TO CF-DEC.
            MOVE 12.34 TO CF-ED.
            MOVE "AB/C" TO CF-AE.
            MOVE 1.5 TO CF-F1.
            MOVE 2.5 TO CF-F2.
            MOVE "AB" TO CF-TXT.
            MOVE "N1" TO CF-TAG.
            WRITE COMP-REC.

            MOVE 1 TO CF-PK.
            MOVE 12 TO CF-C3.
            MOVE 5 TO CF-C5.
            MOVE 7 TO CF-SGN.
            MOVE 5.00 TO CF-DEC.
            MOVE 5.00 TO CF-ED.
            MOVE "ZZ/Z" TO CF-AE.
            MOVE 3.5 TO CF-F1.
            MOVE 4.5 TO CF-F2.
            MOVE "ZZ" TO CF-TXT.
            MOVE "P1" TO CF-TAG.
            WRITE COMP-REC.

            MOVE 300 TO CF-PK.
            MOVE 100 TO CF-C3.
            MOVE 100 TO CF-C5.
            MOVE 100 TO CF-SGN.
            MOVE 99.99 TO CF-DEC.
            MOVE 99.99 TO CF-ED.
            MOVE "AA/A" TO CF-AE.
            MOVE 0.5 TO CF-F1.
            MOVE 1.5 TO CF-F2.
            MOVE "AA" TO CF-TXT.
            MOVE "P2" TO CF-TAG.
            WRITE COMP-REC.
            CLOSE COMP-FILE.

            IF "ZZ" < "AA"
                DISPLAY "PROG-REV:Y"
            END-IF.
            OPEN INPUT COMP-FILE.
            MOVE 0 TO WS-DONE.
            PERFORM UNTIL WS-DONE = 1
              READ COMP-FILE NEXT
                AT END MOVE 1 TO WS-DONE
                NOT AT END DISPLAY "PK:" CF-TAG
              END-READ
            END-PERFORM.

            MOVE "  " TO CF-TXT.
            START COMP-FILE KEY >= CF-TXT END-START.
            MOVE 0 TO WS-DONE.
            PERFORM UNTIL WS-DONE = 1
              READ COMP-FILE NEXT
                AT END MOVE 1 TO WS-DONE
                NOT AT END DISPLAY "TXT:" CF-TXT "-" CF-TAG
              END-READ
            END-PERFORM.

            MOVE 12 TO CF-C3.
            READ COMP-FILE KEY IS CF-C3 END-READ.
            DISPLAY "C3:" CF-TAG.
            MOVE 100 TO CF-C5.
            READ COMP-FILE KEY IS CF-C5 END-READ.
            DISPLAY "C5:" CF-TAG.
            MOVE -7 TO CF-SGN.
            READ COMP-FILE KEY IS CF-SGN END-READ.
            DISPLAY "SG:" CF-TAG.
            MOVE 5.00 TO CF-DEC.
            READ COMP-FILE KEY IS CF-DEC END-READ.
            DISPLAY "DC:" CF-TAG.
            MOVE 12.34 TO CF-ED.
            READ COMP-FILE KEY IS CF-ED END-READ.
            DISPLAY "ED:" CF-TAG.
            MOVE "AA/A" TO CF-AE.
            READ COMP-FILE KEY IS CF-AE END-READ.
            DISPLAY "AE:" CF-TAG.
            MOVE 3.5 TO CF-F1.
            READ COMP-FILE KEY IS CF-F1 END-READ.
            DISPLAY "F1:" CF-TAG.
            MOVE 4.5 TO CF-F2.
            READ COMP-FILE KEY IS CF-F2 END-READ.
            DISPLAY "F2:" CF-TAG.
            CLOSE COMP-FILE.
            STOP RUN.
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Path subDir =
          Files.createDirectories(tempDir.resolve("ext-" + enc.name().toLowerCase(Locale.ROOT)));
      String out = compileAndRunStrict(src, subDir, enc, "EXT-KEYS");
      // Raw unsigned order of PIC S9(4) COMP: 1 (0x0001) < 300 (0x012C) < -1 (0xFFFF), and
      // alphanumeric CF-TXT orders AA < AB < ZZ despite PROGRAM COLLATING SEQUENCE IS REV-ALPHA.
      String expected =
          """
          PROG-REV:Y
          PK:P1
          PK:P2
          PK:N1
          TXT:AA-P2
          TXT:AB-N1
          TXT:ZZ-P1
          C3:P1
          C5:P2
          SG:N1
          DC:P1
          ED:N1
          AE:P2
          F1:P1
          F2:P1
          """;
      assertEquals(expected, out, "encoding=" + enc.name());
    }
  }

  @Test
  void prefixStartSubkeyAndRefModStaticDynamicAndBounds() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PFX-START.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT ORD-F ASSIGN TO ORDF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS OK-KEY
                ALTERNATE RECORD KEY IS OK-ALT WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD ORD-F.
        01 ORD-REC.
           05 OK-KEY.
              10 OK-PFX PIC X(2).
              10 OK-SEQ PIC X(2).
           05 OK-ALT.
              10 OA-GRP PIC X(2).
              10 OA-SUB PIC X(2).
           05 OK-VAL PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-LEN PIC 9(2) VALUE 2.
        01 WS-POS PIC 9(2) VALUE 1.
        01 WS-ST  PIC X(2).
        PROCEDURE DIVISION.
            OPEN OUTPUT ORD-F.
            MOVE "AA01X101ONE " TO ORD-REC.
            WRITE ORD-REC.
            MOVE "AB01X201TWO " TO ORD-REC.
            WRITE ORD-REC.
            MOVE "AB09X202THR " TO ORD-REC.
            WRITE ORD-REC.
            MOVE "AC01X301FOUR" TO ORD-REC.
            WRITE ORD-REC.
            CLOSE ORD-F.

            OPEN I-O ORD-F.
            MOVE "AB" TO OK-PFX.
            MOVE "ZZ" TO OK-SEQ.
            START ORD-F KEY = OK-PFX END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "SUB-EQ:" OK-KEY.

            MOVE "AB" TO OK-PFX.
            START ORD-F KEY > OK-PFX END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "SUB-GT:" OK-KEY.

            MOVE "AB" TO OK-PFX.
            START ORD-F KEY NOT < OK-PFX END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "SUB-GE:" OK-KEY.

            MOVE "AB" TO OK-PFX.
            START ORD-F KEY < OK-PFX END-START.
            READ ORD-F PREVIOUS END-READ.
            DISPLAY "SUB-LT:" OK-KEY.

            MOVE "AB" TO OK-PFX.
            START ORD-F KEY <= OK-PFX END-START.
            READ ORD-F PREVIOUS END-READ.
            DISPLAY "SUB-LE:" OK-KEY.

            MOVE "AB00" TO OK-KEY.
            START ORD-F KEY = OK-KEY(1:2) END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "RM-LIT:" OK-KEY.

            MOVE "AC" TO OK-PFX.
            START ORD-F KEY = OK-PFX(1:) END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "RM-OMIT:" OK-KEY.

            MOVE "AA00" TO OK-KEY.
            MOVE 2 TO WS-LEN.
            START ORD-F KEY = OK-KEY(WS-POS:WS-LEN) END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "RM-DYN:" OK-KEY.

            MOVE "X2" TO OA-GRP.
            START ORD-F KEY = OA-GRP END-START.
            READ ORD-F NEXT END-READ.
            DISPLAY "ALT1:" OK-KEY.
            READ ORD-F NEXT END-READ.
            DISPLAY "ALT2:" OK-KEY.

            MOVE "ZZ" TO OK-PFX.
            START ORD-F KEY = OK-PFX
              INVALID KEY DISPLAY "MISS:23"
            END-START.
            CLOSE ORD-F.
            STOP RUN.
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Path subDir =
          Files.createDirectories(tempDir.resolve("pfx-" + enc.name().toLowerCase(Locale.ROOT)));
      String out = compileAndRunStrict(src, subDir, enc, "PFX-START");
      String expected =
          """
          SUB-EQ:AB01
          SUB-GT:AC01
          SUB-GE:AB01
          SUB-LT:AA01
          SUB-LE:AB09
          RM-LIT:AB01
          RM-OMIT:AC01
          RM-DYN:AA01
          ALT1:AB01
          ALT2:AB09
          MISS:23
          """;
      assertEquals(expected, out, "encoding=" + enc.name());
    }

    // Dynamic out-of-bounds ref-mod length & start != 1 fail loudly at runtime.
    String badDynSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PFX-DYN-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F ASSIGN TO DYNF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS PK.
        DATA DIVISION.
        FILE SECTION.
        FD F.
        01 REC.
           05 PK PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-START PIC 9 VALUE 2.
        01 WS-LEN   PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            OPEN OUTPUT F.
            MOVE "ABCD" TO PK.
            WRITE REC.
            CLOSE F.
            OPEN INPUT F.
            START F KEY = PK(WS-START:WS-LEN) END-START.
            CLOSE F.
            STOP RUN.
        """;
    assertThrows(
        IllegalArgumentException.class,
        () ->
            compileAndRunStrict(
                badDynSrc, tempDir.resolve("dyn-bad-start"), CblEncoding.ASCII, "PFX-DYN-BAD"));

    String badDynLenSrc =
        badDynSrc
            .replace("WS-START PIC 9 VALUE 2.", "WS-START PIC 9 VALUE 1.")
            .replace("WS-LEN   PIC 9 VALUE 2.", "WS-LEN   PIC 9 VALUE 5.");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            compileAndRunStrict(
                badDynLenSrc, tempDir.resolve("dyn-bad-len"), CblEncoding.ASCII, "PFX-DYN-BAD"));
  }

  @Test
  void crossFeaturePhase4EbcdicNestedGlobalTypedViewComplexOdoAndExtendedKeys() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-MAIN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            IBM-MAINFRAME PROGRAM COLLATING SEQUENCE IS CUST-ALPHA.
        SPECIAL-NAMES.
            ALPHABET CUST-ALPHA IS NATIVE.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT LEDGER ASSIGN TO LEDGERF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS L-PK
                ALTERNATE RECORD KEY IS L-GRP-CODE WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD LEDGER IS GLOBAL.
        01 L-REC.
           05 L-PK.
              10 L-DEPT PIC X(2).
              10 L-ID   PIC 9(2) COMP.
           05 L-GRP-CODE PIC S9(5) COMP-3.
           05 L-NAME PIC X(6).
        WORKING-STORAGE SECTION.
        01 G-TAG PIC X(4) IS GLOBAL VALUE "INIT".
        01 WS-ODO-REC.
           05 WO-CNT PIC 9 VALUE 2.
           05 WO-ITEM PIC X(3) OCCURS 1 TO 4 DEPENDING ON WO-CNT.
           05 WO-TRL PIC X(2) VALUE "OK".
        PROCEDURE DIVISION.
            OPEN OUTPUT LEDGER.
            MOVE "HR" TO L-DEPT.
            MOVE 10 TO L-ID.
            MOVE 100 TO L-GRP-CODE.
            MOVE "ALICE " TO L-NAME.
            WRITE L-REC.
            MOVE "HR" TO L-DEPT.
            MOVE 20 TO L-ID.
            MOVE 100 TO L-GRP-CODE.
            MOVE "BOB   " TO L-NAME.
            WRITE L-REC.
            MOVE "IT" TO L-DEPT.
            MOVE 1 TO L-ID.
            MOVE 200 TO L-GRP-CODE.
            MOVE "CAROL " TO L-NAME.
            WRITE L-REC.
            CLOSE LEDGER.

            MOVE "ONE" TO WO-ITEM(1).
            MOVE "TWO" TO WO-ITEM(2).
            CALL "P4-CHILD" USING WS-ODO-REC.
            DISPLAY "AFTER:" G-TAG "|" WO-ITEM(1) "|" WO-ITEM(2) "|" WO-TRL.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-CHILD IS COMMON.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-ODO.
           05 LO-CNT PIC 9.
           05 LO-ITEM PIC X(3) OCCURS 1 TO 4 DEPENDING ON LO-CNT.
           05 LO-TRL PIC X(2).
        PROCEDURE DIVISION USING LK-ODO.
            OPEN INPUT LEDGER.
            MOVE "HR" TO L-DEPT.
            START LEDGER KEY = L-DEPT END-START.
            READ LEDGER NEXT END-READ.
            DISPLAY "FIRST:" L-DEPT "|" L-NAME.
            MOVE 200 TO L-GRP-CODE.
            READ LEDGER KEY IS L-GRP-CODE END-READ.
            DISPLAY "ALT:" L-DEPT "|" L-NAME.
            CLOSE LEDGER.
            MOVE "DONE" TO G-TAG.
            MOVE "Z9" TO LO-TRL.
            GOBACK.
        END PROGRAM P4-CHILD.
        END PROGRAM P4-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-VIEW-SUB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT LEDGER ASSIGN TO LEDGERF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS VL-PK
                ALTERNATE RECORD KEY IS VL-GRP-CODE WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD LEDGER.
        01 VL-REC.
           05 VL-PK.
              10 VL-DEPT PIC X(2).
              10 VL-ID   PIC 9(2) COMP.
           05 VL-GRP-CODE PIC S9(5) COMP-3.
           05 VL-NAME PIC X(6).
        LINKAGE SECTION.
        01 PV-REQ.
           05 PV-CNT PIC 9.
           05 PV-TAG PIC X(2) OCCURS 1 TO 3 DEPENDING ON PV-CNT.
           05 PV-DEPT PIC X(2).
        01 PV-RESP.
           05 PV-FOUND PIC X(6).
           05 PV-ECHO  PIC X(2).
        PROCEDURE DIVISION USING PV-REQ RETURNING PV-RESP.
            OPEN INPUT LEDGER.
            MOVE PV-DEPT TO VL-DEPT.
            START LEDGER KEY = VL-DEPT END-START.
            READ LEDGER NEXT END-READ.
            MOVE VL-NAME TO PV-FOUND.
            MOVE PV-TAG(PV-CNT) TO PV-ECHO.
            CLOSE LEDGER.
            GOBACK.
        END PROGRAM P4-VIEW-SUB.
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
      Path subDir =
          Files.createDirectories(tempDir.resolve("cross-" + enc.name().toLowerCase(Locale.ROOT)));
      String out = compileAndRunStrict(src, subDir, enc, "P4-MAIN");
      String expected = "FIRST:HR|ALICE \nALT:IT|CAROL \nAFTER:DONE|ONE|TWO|Z9\n";
      assertEquals(expected, out, "encoding=" + enc.name());

      // Exercise the generated typed RecordView + call(PvReqView) directly against the ledger file.
      Path classesDir = subDir.resolve("classes");
      try (URLClassLoader cl =
          new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
        Class<?> subCls = cl.loadClass("P4ViewSub");
        Class<?> reqViewCls = cl.loadClass("P4ViewSub$PvReqView");
        Class<?> respViewCls = cl.loadClass("P4ViewSub$PvRespView");
        CblRuntimeContext ctx =
            CblRuntimeContext.builder()
                .encoding(enc)
                .bindFile("LEDGERF", subDir.resolve("LEDGERF.cbli").toAbsolutePath().toString())
                .build();
        Object subInst = subCls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        Object req = reqViewCls.getConstructor(CblEncoding.class).newInstance(enc);
        reqViewCls.getMethod("setPvCnt", long.class).invoke(req, 2L);
        reqViewCls.getMethod("setPvTag", int.class, String.class).invoke(req, 1, "T1");
        reqViewCls.getMethod("setPvTag", int.class, String.class).invoke(req, 2, "T2");
        reqViewCls.getMethod("setPvDept", String.class).invoke(req, "IT");
        Object resp = subCls.getMethod("call", reqViewCls).invoke(subInst, req);
        assertEquals("CAROL ", respViewCls.getMethod("getPvFound").invoke(resp), enc.name());
        assertEquals("T2", respViewCls.getMethod("getPvEcho").invoke(resp), enc.name());
      }
    }
  }

  @Test
  void alternateKeySharingPrimaryLeftmostOffsetRejectedAndDistinctOffsetPrefixStartWorks()
      throws Exception {
    // IBM Enterprise COBOL 6.4 forbids ALTERNATE RECORD KEY sharing the leftmost byte offset
    // with RECORD KEY (even via REDEFINES).
    String invalidSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OVLP-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OVLF ASSIGN TO OVLF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS PK-KEY
                ALTERNATE RECORD KEY IS AK-KEY WITH DUPLICATES
                FILE STATUS IS WS-FS.
        DATA DIVISION.
        FILE SECTION.
        FD OVLF.
        01 OVREC.
           05 PK-KEY PIC X(8).
           05 AK-KEY REDEFINES PK-KEY.
              10 AK-SUB PIC X(2).
              10 AK-END PIC X(2).
           05 PAYLOAD PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-FS PIC X(2).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    PreprocessedSource badPre =
        SourcePreprocessor.preprocess("ovlp_bad.cbl", invalidSrc, SourceFormat.FREE, badBag);
    List<Token> badTokens = Lexer.tokenize(badPre, badBag);
    CompilationUnit badUnit = Parser.parseCompilationUnit(badTokens, badBag);
    assertFalse(badBag.hasErrors(), () -> "Unexpected parse errors: " + badBag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(
        badUnit, badBag, List.of(), "", null, JavaSourceCompiler.TARGET_RELEASE);
    assertTrue(
        badBag.errors().stream().anyMatch(d -> d.message().contains("share leftmost byte offset")),
        () -> "Expected duplicate leftmost byte offset error, got: " + badBag.errors());

    // Prefix START on a subordinate of an ALTERNATE RECORD KEY at a distinct leftmost offset.
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OVLP-START.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OVLF ASSIGN TO OVLF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS PK-KEY
                ALTERNATE RECORD KEY IS AK-KEY WITH DUPLICATES
                FILE STATUS IS WS-FS.
        DATA DIVISION.
        FILE SECTION.
        FD OVLF.
        01 OVREC.
           05 PK-KEY PIC X(4).
           05 AK-KEY.
              10 AK-SUB PIC X(2).
              10 AK-END PIC X(2).
           05 PAYLOAD PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-FS PIC X(2).
        PROCEDURE DIVISION.
            OPEN OUTPUT OVLF.
            MOVE "0001" TO PK-KEY.
            MOVE "AB11" TO AK-KEY.
            MOVE "REC1" TO PAYLOAD.
            WRITE OVREC.
            MOVE "0002" TO PK-KEY.
            MOVE "AB22" TO AK-KEY.
            MOVE "REC2" TO PAYLOAD.
            WRITE OVREC.
            CLOSE OVLF.

            OPEN INPUT OVLF.
            MOVE "AB" TO AK-SUB.
            MOVE "ZZ" TO AK-END.
            START OVLF KEY = AK-SUB END-START.
            READ OVLF NEXT END-READ.
            DISPLAY "1:" PAYLOAD ":" WS-FS.
            READ OVLF NEXT END-READ.
            DISPLAY "2:" PAYLOAD ":" WS-FS.
            CLOSE OVLF.
            STOP RUN.
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Path subDir =
          Files.createDirectories(tempDir.resolve("ovlp-" + enc.name().toLowerCase(Locale.ROOT)));
      String out = compileAndRunStrict(src, subDir, enc, "OVLP-START");
      assertEquals("1:REC1:00\n2:REC2:00\n", out, "encoding=" + enc.name());
    }
  }

  @Test
  void pass5IndexedOpenExtendAndRecordIsVaryingEndToEnd() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIDX-EXTEND.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT VIDX-SEQ ASSIGN TO VIDXF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS SEQUENTIAL
                RECORD KEY IS VS-PK
                ALTERNATE RECORD KEY IS VS-ALT WITH DUPLICATES
                FILE STATUS IS WS-FS.
            SELECT VIDX-DYN ASSIGN TO VIDXF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS VD-PK
                ALTERNATE RECORD KEY IS VD-ALT WITH DUPLICATES
                FILE STATUS IS WS-FS.
        DATA DIVISION.
        FILE SECTION.
        FD VIDX-SEQ
            RECORD IS VARYING IN SIZE FROM 8 TO 20 CHARACTERS
            DEPENDING ON WS-SLEN.
        01 VS-REC.
           05 VS-PK.
              10 VS-PFX PIC X(2).
              10 VS-SEQ PIC X(2).
           05 VS-ALT PIC X(4).
           05 VS-PAY PIC X(12).
        FD VIDX-DYN
            RECORD IS VARYING IN SIZE FROM 8 TO 20 CHARACTERS
            DEPENDING ON WS-DLEN.
        01 VD-REC.
           05 VD-PK.
              10 VD-PFX PIC X(2).
              10 VD-SEQ PIC X(2).
           05 VD-ALT PIC X(4).
           05 VD-PAY PIC X(12).
        WORKING-STORAGE SECTION.
        01 WS-SLEN PIC 9(2) VALUE 0.
        01 WS-DLEN PIC 9(2) VALUE 0.
        01 WS-FS   PIC X(2) VALUE SPACES.
        01 WS-DONE PIC 9 VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT VIDX-SEQ.
            MOVE "AA01" TO VS-PK.
            MOVE "G100" TO VS-ALT.
            MOVE "HI" TO VS-PAY.
            MOVE 10 TO WS-SLEN.
            WRITE VS-REC.
            MOVE "AB01" TO VS-PK.
            MOVE "G200" TO VS-ALT.
            MOVE "MEDIUM" TO VS-PAY.
            MOVE 14 TO WS-SLEN.
            WRITE VS-REC.
            CLOSE VIDX-SEQ.

            OPEN EXTEND VIDX-SEQ.
            DISPLAY "EXT-OPEN=" WS-FS.
            MOVE "AB09" TO VS-PK.
            MOVE "G200" TO VS-ALT.
            MOVE "EXTENDED!!" TO VS-PAY.
            MOVE 18 TO WS-SLEN.
            WRITE VS-REC.
            DISPLAY "EXT-OK=" WS-FS.
            MOVE "AA50" TO VS-PK.
            MOVE "G100" TO VS-ALT.
            MOVE "BAD" TO VS-PAY.
            MOVE 11 TO WS-SLEN.
            WRITE VS-REC
                INVALID KEY DISPLAY "EXT-SEQ-ERR=" WS-FS
            END-WRITE.
            CLOSE VIDX-SEQ.

            OPEN I-O VIDX-DYN.
            MOVE "AB09" TO VD-PK.
            MOVE SPACES TO VD-PAY.
            READ VIDX-DYN KEY IS VD-PK END-READ.
            DISPLAY "RD-EXT=" WS-DLEN "|" VD-PK "|" VD-PAY(1:10).

            MOVE "AA01" TO VD-PK.
            READ VIDX-DYN KEY IS VD-PK END-READ.
            DISPLAY "RD-AA=" WS-DLEN "|" VD-PAY(1:2).
            MOVE "GROWN-PAYLOAD" TO VD-PAY.
            MOVE 16 TO WS-DLEN.
            REWRITE VD-REC.
            DISPLAY "RW-AA=" WS-FS.

            MOVE "AB09" TO VD-PK.
            MOVE "G200" TO VD-ALT.
            MOVE "TINY" TO VD-PAY.
            MOVE 12 TO WS-DLEN.
            REWRITE VD-REC.
            DISPLAY "RW-AB=" WS-FS.

            MOVE "AB" TO VD-PFX.
            MOVE "ZZ" TO VD-SEQ.
            START VIDX-DYN KEY = VD-PFX END-START.
            READ VIDX-DYN NEXT END-READ.
            DISPLAY "PFX1=" VD-PK "|" WS-DLEN "|" VD-PAY(1:6).
            READ VIDX-DYN NEXT END-READ.
            DISPLAY "PFX2=" VD-PK "|" WS-DLEN "|" VD-PAY(1:4).
            CLOSE VIDX-DYN.

            OPEN INPUT VIDX-DYN.
            MOVE 0 TO WS-DONE.
            PERFORM UNTIL WS-DONE = 1
                READ VIDX-DYN NEXT
                    AT END MOVE 1 TO WS-DONE
                    NOT AT END DISPLAY "ALL=" VD-PK "|" WS-DLEN "|" VD-PAY(1:8)
                END-READ
            END-PERFORM.
            CLOSE VIDX-DYN.
            STOP RUN.
        """;

    // AB01 and AB09 share alternate key "G200" (WITH DUPLICATES), so WRITE/REWRITE on AB09
    // returns COBOL file status 02 (success with duplicate alternate key).
    String expected =
        """
        EXT-OPEN=00
        EXT-OK=02
        EXT-SEQ-ERR=21
        RD-EXT=18|AB09|EXTENDED!!
        RD-AA=10|HI
        RW-AA=00
        RW-AB=02
        PFX1=AB01|14|MEDIUM
        PFX2=AB09|12|TINY
        ALL=AA01|16|GROWN-PA
        ALL=AB01|14|MEDIUM \s
        ALL=AB09|12|TINY   \s
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Path subDir =
          Files.createDirectories(tempDir.resolve("vidx-" + enc.name().toLowerCase(Locale.ROOT)));
      assertEquals(
          expected, compileAndRunStrict(src, subDir, enc, "VIDX-EXTEND"), "encoding=" + enc.name());
    }
  }

  private String compileAndRunStrict(
      String source, Path workDir, CblEncoding encoding, String mainProgramId) throws Exception {
    Files.createDirectories(workDir);
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("test.cbl", source, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors:\n" + bag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(
            unit, bag, List.of(), "", null, JavaSourceCompiler.TARGET_RELEASE);
    assertFalse(bag.hasErrors(), () -> "Semantic errors:\n" + bag.errors());

    List<GeneratedJava> generated = new ArrayList<>();
    for (AnalyzedProgram ap : analyzed) {
      generated.add(JavaCodeGenerator.generate(ap));
    }

    Path srcDir = Files.createDirectories(workDir.resolve("src"));
    Path outDir = Files.createDirectories(workDir.resolve("classes"));
    List<Path> files = new ArrayList<>();
    String mainClassName = null;
    for (int i = 0; i < generated.size(); i++) {
      GeneratedJava g = generated.get(i);
      Path file = srcDir.resolve(g.relativeJavaPath());
      Files.createDirectories(file.getParent());
      Files.writeString(file, g.sourceCode(), StandardCharsets.UTF_8);
      files.add(file);
      if (mainClassName == null
          && mainProgramId.equalsIgnoreCase(analyzed.get(i).ast().programId())) {
        mainClassName = g.className();
      }
    }
    if (mainClassName == null) {
      mainClassName = generated.getFirst().className();
    }

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
    StringWriter writer = new StringWriter();
    Path runtimeEntry = RuntimeClasspath.runtimeEntry();
    try (StandardJavaFileManager fm =
        compiler.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8)) {
      fm.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(outDir));
      fm.setLocationFromPaths(StandardLocation.CLASS_PATH, List.of(runtimeEntry));
      Iterable<? extends JavaFileObject> javaUnits = fm.getJavaFileObjectsFromPaths(files);
      boolean ok =
          compiler
              .getTask(
                  writer,
                  fm,
                  diags,
                  List.of(
                      "--release",
                      Integer.toString(JavaSourceCompiler.TARGET_RELEASE),
                      "-encoding",
                      "UTF-8",
                      "-proc:none",
                      "-implicit:none",
                      "-Xlint:all",
                      "-Werror"),
                  null,
                  javaUnits)
              .call();
      if (!ok) {
        StringBuilder sb = new StringBuilder("javac -Xlint:all -Werror failed:\n").append(writer);
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
          sb.append('\n').append(d);
        }
        throw new AssertionError(sb.toString());
      }
    }

    String[] ddNames = {"COMPF", "ORDF", "DYNF", "LEDGERF", "OVLF", "VIDXF"};
    for (String dd : ddNames) {
      Files.deleteIfExists(workDir.resolve(dd + ".cbli"));
    }

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> cls = cl.loadClass(mainClassName);
      PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
      CblRuntimeContext.Builder b =
          CblRuntimeContext.builder()
              .encoding(encoding)
              .console(new CblConsole(InputStream.nullInputStream(), ps, ps));
      for (String dd : ddNames) {
        b.bindFile(dd, workDir.resolve(dd + ".cbli").toAbsolutePath().toString());
      }
      Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(b.build());
      try {
        cls.getMethod("run").invoke(instance);
      } catch (InvocationTargetException e) {
        if (e.getCause() instanceof RuntimeException re) {
          throw re;
        }
        throw e;
      }
    }
    return baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
  }
}
