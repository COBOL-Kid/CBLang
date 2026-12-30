package dev.cblang.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import dev.cblang.runtime.call.CblArg;
import dev.cblang.runtime.call.CblLinkageException;
import dev.cblang.runtime.call.CblSlice;
import dev.cblang.runtime.call.CblSubprogram;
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
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
final class ComplexOdoSpecTest {
  @TempDir Path tempDir;

  @Test
  void allFourComplexOdoFormsWithDynamicGrowingShrinkingAndValueInit() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPLEX-FORMS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REC-INIT.
           05 RI-CNT PIC 9 VALUE 2.
           05 RI-ARR PIC X(2) OCCURS 1 TO 5 DEPENDING ON RI-CNT VALUE "AB".
           05 RI-TRL PIC X(3) VALUE "XYZ".
        01 REC-LATER.
           05 RL-ARR PIC X(2) OCCURS 1 TO 4 DEPENDING ON RL-CNT VALUE "PQ".
           05 RL-TRL PIC X(2) VALUE "OK".
        01 REC-CTL.
           05 RL-CNT PIC 9 VALUE 2.
           05 RL-PAD PIC X OCCURS 1 TO 2 DEPENDING ON RL-CNT.
        01 N1 PIC 9 VALUE 2.
        01 N2 PIC 9 VALUE 3.
        01 N3 PIC 9 VALUE 2.
        01 MULTI-REC.
           05 HDR PIC X(1) VALUE "H".
           05 TAB-A PIC X(2) OCCURS 1 TO 4 DEPENDING ON N1.
           05 FIX-B PIC X(2) OCCURS 2.
           05 TAB-C PIC X(1) OCCURS 1 TO 4 DEPENDING ON N2.
           05 TRL-GRP.
              10 TG-K PIC X(2).
              10 TG-V PIC 9(3).
        01 VAR-ELEM-REC.
           05 OUTER-ROW OCCURS 1 TO 3 DEPENDING ON N3
              ASCENDING KEY IS ROW-KEY INDEXED BY R-IX.
              10 ROW-KEY PIC X(2).
              10 INNER-CELL PIC X(2) OCCURS 1 TO 4 DEPENDING ON N1.
              10 ROW-TAG PIC X(1).
        01 WS-DEST PIC X(30) VALUE SPACES.
        PROCEDURE DIVISION.
            DISPLAY "INIT=" RI-ARR(1) RI-ARR(2) "|" RI-TRL "|" FUNCTION LENGTH(REC-INIT).
            DISPLAY "LATER=" RL-ARR(1) RL-ARR(2) "|" RL-TRL "|" FUNCTION LENGTH(REC-LATER).
            MOVE "A1" TO TAB-A(1).
            MOVE "A2" TO TAB-A(2).
            MOVE "B1" TO FIX-B(1).
            MOVE "B2" TO FIX-B(2).
            MOVE "X" TO TAB-C(1).
            MOVE "Y" TO TAB-C(2).
            MOVE "Z" TO TAB-C(3).
            MOVE "TK" TO TG-K.
            MOVE 42 TO TG-V.
            DISPLAY "MULTI=" MULTI-REC "|L=" FUNCTION LENGTH(MULTI-REC).
            MOVE 1 TO N1.
            MOVE 1 TO N2.
            MOVE "Q1" TO TAB-A(1).
            MOVE "F1" TO FIX-B(1).
            MOVE "F2" TO FIX-B(2).
            MOVE "W" TO TAB-C(1).
            MOVE "ZZ" TO TG-K.
            MOVE 7 TO TG-V.
            DISPLAY "SHRINK=" MULTI-REC "|L=" FUNCTION LENGTH(MULTI-REC).
            MOVE 2 TO N1.
            MOVE 3 TO N3.
            MOVE "AA" TO ROW-KEY(1).
            MOVE "11" TO INNER-CELL(1, 1).
            MOVE "12" TO INNER-CELL(1, 2).
            MOVE "P" TO ROW-TAG(1).
            MOVE "BB" TO ROW-KEY(2).
            MOVE "21" TO INNER-CELL(2, 1).
            MOVE "22" TO INNER-CELL(2, 2).
            MOVE "Q" TO ROW-TAG(2).
            MOVE "CC" TO ROW-KEY(3).
            MOVE "31" TO INNER-CELL(3, 1).
            MOVE "32" TO INNER-CELL(3, 2).
            MOVE "R" TO ROW-TAG(3).
            SET R-IX TO 1.
            SEARCH OUTER-ROW
                AT END DISPLAY "LIN=MISS"
                WHEN ROW-KEY(R-IX) = "BB"
                    DISPLAY "LIN=" ROW-KEY(R-IX) "|" INNER-CELL(R-IX, 2) "|" ROW-TAG(R-IX)
            END-SEARCH.
            SEARCH ALL OUTER-ROW
                AT END DISPLAY "BIN=MISS"
                WHEN ROW-KEY(R-IX) = "CC"
                    DISPLAY "BIN=" ROW-KEY(R-IX) "|" INNER-CELL(R-IX, 1) "|" ROW-TAG(R-IX)
            END-SEARCH.
            MOVE 1 TO N1.
            MOVE 2 TO N3.
            MOVE "DD" TO ROW-KEY(1).
            MOVE "91" TO INNER-CELL(1, 1).
            MOVE "X" TO ROW-TAG(1).
            MOVE "EE" TO ROW-KEY(2).
            MOVE "92" TO INNER-CELL(2, 1).
            MOVE "Y" TO ROW-TAG(2).
            DISPLAY "VARLEN=" FUNCTION LENGTH(VAR-ELEM-REC) "|" OUTER-ROW(2).
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        INIT=ABAB|XYZ|8
        LATER=PQPQ|OK|6
        MULTI=HA1A2B1B2XYZTK042|L=17
        SHRINK=HQ1F1F2WZZ007|L=13
        LIN=BB|22|Q
        BIN=CC|31|R
        VARLEN=10|EE92Y
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void complexOdoAcrossInitializeCorrespondingStringUnstringInspectAndFileIo() throws Exception {
    Path seqFile = tempDir.resolve("complex_odo.seq");
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPLEX-STMTS.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT VF ASSIGN TO VFILE
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD VF
            RECORD IS VARYING IN SIZE DEPENDING ON WS-VLEN.
        01 VREC.
           05 VH PIC X.
           05 VA PIC X(2) OCCURS 1 TO 4 DEPENDING ON WS-N.
           05 VT PIC X(2).
        WORKING-STORAGE SECTION.
        01 WS-VLEN PIC 9(3) VALUE 0.
        01 WS-N    PIC 9 VALUE 2.
        01 WS-EXT-GRP.
           05 EG-A PIC X(2) OCCURS 1 TO 4 DEPENDING ON WS-N.
           05 EG-T PIC X(3).
        01 WS-INT-GRP.
           05 IG-N PIC 9 VALUE 2.
           05 IG-A PIC X(2) OCCURS 1 TO 4 DEPENDING ON IG-N.
           05 IG-T PIC 9(3) VALUE 999.
        01 CS-SRC.
           05 CS-A PIC X(2) OCCURS 1 TO 4 DEPENDING ON WS-N.
           05 CS-K PIC X(2).
           05 CS-V PIC 9(3).
        01 CS-DST.
           05 CS-K PIC X(2).
           05 CS-V PIC 9(3).
        01 WS-STR-OUT PIC X(12) VALUE SPACES.
        01 WS-PTR     PIC 9(2) VALUE 1.
        01 WS-UN-SRC  PIC X(10) VALUE "1,ZZ".
        01 WS-INSP-T  PIC 9 VALUE 0.
        01 WS-T-SRC.
           05 TS-N PIC 9 VALUE 2.
           05 TS-A PIC X(2) OCCURS 1 TO 3 DEPENDING ON TS-N.
           05 TS-TRL PIC X(4).
        PROCEDURE DIVISION.
            MOVE "AA" TO EG-A(1).
            MOVE "BB" TO EG-A(2).
            MOVE "TTT" TO EG-T.
            INITIALIZE WS-EXT-GRP REPLACING ALPHANUMERIC DATA BY "X".
            DISPLAY "INIT-EXT=" EG-A(1) "|" EG-A(2) "|" EG-T.
            MOVE "11" TO IG-A(1).
            MOVE "22" TO IG-A(2).
            MOVE 777 TO IG-T.
            INITIALIZE WS-INT-GRP REPLACING ALPHANUMERIC DATA BY "Z".
            DISPLAY "INIT-INT=" IG-N "|" IG-A(1) "|" IG-A(2) "|" IG-T.
            MOVE "KK" TO CS-K OF CS-SRC.
            MOVE 55 TO CS-V OF CS-SRC.
            MOVE CORRESPONDING CS-SRC TO CS-DST.
            ADD CORRESPONDING CS-SRC TO CS-DST.
            DISPLAY "CORR=" CS-K OF CS-DST "|" CS-V OF CS-DST.
            MOVE "WXYZ" TO TS-TRL.
            STRING TS-TRL DELIMITED BY SIZE INTO WS-STR-OUT WITH POINTER WS-PTR.
            DISPLAY "STR=" WS-STR-OUT "|" WS-PTR.
            UNSTRING WS-UN-SRC DELIMITED BY "," INTO WS-N EG-T.
            DISPLAY "UNSTR-SNAP=" WS-N "|" EG-T.
            MOVE 2 TO WS-N.
            DISPLAY "UNSTR-ORIG=" WS-N "|" EG-T.
            MOVE "A1A2" TO TS-TRL.
            INSPECT TS-TRL TALLYING WS-INSP-T FOR ALL "A".
            DISPLAY "INSP=" WS-INSP-T "|" TS-TRL.
            MOVE 2 TO WS-N.
            MOVE "H" TO VH.
            MOVE "P1" TO VA(1).
            MOVE "P2" TO VA(2).
            MOVE "EN" TO VT.
            MOVE 7 TO WS-VLEN.
            OPEN OUTPUT VF.
            WRITE VREC.
            CLOSE VF.
            MOVE 0 TO WS-VLEN.
            MOVE 3 TO WS-N.
            OPEN INPUT VF.
            READ VF.
            CLOSE VF.
            MOVE 2 TO WS-N.
            DISPLAY "FILE=" WS-VLEN "|" VH VA(1) VA(2) VT.
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        INIT-EXT=AA|BB|TTT
        INIT-INT=2|11|22|777
        CORR=KK|110
        STR=WXYZ        |05
        UNSTR-SNAP=1|BBZ
        UNSTR-ORIG=2|ZZ\s
        INSP=2|A1A2
        FILE=007|HP1P2EN
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Files.deleteIfExists(seqFile);
      assertEquals(
          expected,
          runClass(outDir, units.getFirst().className(), enc, Map.of("VFILE", seqFile.toString())));
    }
  }

  @Test
  void complexOdoRedefinesStringIntoInspectGroupAndImplicitFileIo() throws Exception {
    Path lsFile = tempDir.resolve("complex_odo_implicit.txt");
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPLEX-EXTRA.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT LS-F ASSIGN TO LSFILE
                ORGANIZATION IS LINE SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD LS-F.
        01 LS-REC.
           05 LR-N   PIC 9.
           05 LR-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON LR-N.
           05 LR-TRL PIC X(2).
        WORKING-STORAGE SECTION.
        01 WS-RED-REC.
           05 RR-CNT  PIC 9 VALUE 2.
           05 RR-ARR  PIC X(2) OCCURS 1 TO 4 DEPENDING ON RR-CNT.
           05 RR-TAIL PIC X(4) VALUE "1234".
           05 RR-NUM REDEFINES RR-TAIL PIC 9(4).
        01 WS-EN      PIC 9 VALUE 2.
        01 WS-EXT-DST.
           05 ED-A    PIC X(2) OCCURS 1 TO 4 DEPENDING ON WS-EN.
           05 ED-T    PIC X(2).
        01 WS-P       PIC 9(2) VALUE 1.
        01 WS-OVF     PIC X VALUE "N".
        01 WS-CNT     PIC 9 VALUE 0.
        01 WS-RD-INTO.
           05 WRI-N   PIC 9 VALUE 3.
           05 WRI-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON WRI-N.
           05 WRI-TRL PIC X(2).
        PROCEDURE DIVISION.
            ADD 6 TO RR-NUM.
            DISPLAY "RED2=" RR-TAIL "|" RR-NUM.
            MOVE 1 TO RR-CNT.
            MOVE "0050" TO RR-TAIL.
            ADD 7 TO RR-NUM.
            DISPLAY "RED1=" RR-TAIL "|" RR-NUM.
            MOVE 2 TO RR-CNT.
            DISPLAY "RED2B=" RR-TAIL.

            MOVE ALL "." TO WS-EXT-DST.
            STRING "123456789" DELIMITED BY SIZE
                INTO WS-EXT-DST WITH POINTER WS-P
                ON OVERFLOW MOVE "Y" TO WS-OVF
            END-STRING.
            DISPLAY "STR-INTO=" ED-A(1) ED-A(2) "|" ED-T "|" WS-P "|" WS-OVF.

            MOVE 3 TO WS-EN.
            MOVE "AA" TO ED-T.
            MOVE 2 TO WS-EN.
            MOVE "AA" TO ED-A(1).
            MOVE "BB" TO ED-A(2).
            MOVE "AC" TO ED-T.
            INSPECT WS-EXT-DST TALLYING WS-CNT FOR ALL "A".
            DISPLAY "INSP-GRP=" WS-CNT.

            OPEN OUTPUT LS-F.
            MOVE 3 TO LR-N.
            MOVE "XX" TO LR-ARR(3).
            MOVE "ZZ" TO LR-TRL.
            MOVE 1 TO LR-N.
            MOVE "P1" TO LR-ARR(1).
            MOVE "OK" TO LR-TRL.
            WRITE LS-REC.
            CLOSE LS-F.

            OPEN INPUT LS-F.
            MOVE ALL "?" TO WS-RD-INTO.
            READ LS-F INTO WS-RD-INTO.
            CLOSE LS-F.
            DISPLAY "RD-INTO=" WRI-N "|" WRI-ARR(1) "|" WRI-TRL.
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    // At RR-CNT=2, RR-TAIL occupies bytes 5..8 ("1240"); at RR-CNT=1, bytes 3..6 ("0057")
    // overlap bytes 5..6 so returning to RR-CNT=2 reads "5740".
    String expected =
        """
        RED2=1240|1240
        RED1=0057|0057
        RED2B=5740
        STR-INTO=1234|56|07|Y
        INSP-GRP=3
        RD-INTO=1|P1|OK
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Files.deleteIfExists(lsFile);
      assertEquals(
          expected,
          runClass(outDir, units.getFirst().className(), enc, Map.of("LSFILE", lsFile.toString())),
          enc.name());
      assertEquals(
          "1P1OK\n",
          Files.readString(lsFile, StandardCharsets.ISO_8859_1).replace("\r\n", "\n"),
          enc.name());
    }
  }

  @Test
  void complexOdoWorksWithCallGlobalRecursiveInvokeAndTypedViews() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-MAIN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String"
            CLASS J-SB  IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-CNT PIC 9 VALUE 2 IS GLOBAL.
        01 G-REC IS GLOBAL.
           05 G-ARR PIC X(2) OCCURS 1 TO 4 DEPENDING ON G-CNT.
           05 G-TRL PIC X(3).
        01 WS-SUB-REC.
           05 SR-N   PIC 9 VALUE 2.
           05 SR-ARR PIC X(2) OCCURS 1 TO 4 DEPENDING ON SR-N.
           05 SR-TRL PIC X(3).
        01 WS-SB  USAGE OBJECT REFERENCE J-SB.
        01 WS-RES PIC X(20) VALUE SPACES.
        PROCEDURE DIVISION.
            MOVE "G1" TO G-ARR(1).
            MOVE "G2" TO G-ARR(2).
            MOVE "GTR" TO G-TRL.
            CALL "NEST-VIEW".
            INVOKE J-SB "NEW" USING BY VALUE G-TRL RETURNING WS-SB.
            INVOKE WS-SB "append" USING BY VALUE G-REC.
            INVOKE WS-SB "toString" RETURNING WS-RES.
            DISPLAY "INV=" WS-RES.
            MOVE "S1" TO SR-ARR(1).
            MOVE "S2" TO SR-ARR(2).
            MOVE "STR" TO SR-TRL.
            CALL "ODO-SUB" USING BY CONTENT WS-SUB-REC.
            DISPLAY "AFTER-CNT=" SR-N "|" SR-ARR(1) SR-ARR(2) "|" SR-TRL.
            CALL "ODO-SUB" USING BY REFERENCE WS-SUB-REC.
            DISPLAY "SUB=" SR-N "|" SR-ARR(1) SR-ARR(2) SR-ARR(3) "|" SR-TRL.
            CALL "ODO-REC-SUB" USING BY VALUE 2.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. NEST-VIEW.
        PROCEDURE DIVISION.
            DISPLAY "GLOB=" G-ARR(1) G-ARR(2) "|" G-TRL.
            EXIT PROGRAM.
        END PROGRAM NEST-VIEW.
        END PROGRAM ODO-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-N   PIC 9.
           05 LK-ARR PIC X(2) OCCURS 1 TO 4 DEPENDING ON LK-N.
           05 LK-TRL PIC X(3).
        PROCEDURE DIVISION USING LK-REC.
            MOVE 3 TO LK-N.
            MOVE "N3" TO LK-ARR(3).
            MOVE "NEW" TO LK-TRL.
            EXIT PROGRAM.
        END PROGRAM ODO-SUB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-REC-SUB IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-BUF.
           05 LS-N   PIC 9 VALUE 1.
           05 LS-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON LS-N.
           05 LS-TRL PIC X(2).
        LINKAGE SECTION.
        01 LK-DEPTH PIC 9.
        PROCEDURE DIVISION USING BY VALUE LK-DEPTH.
            MOVE LK-DEPTH TO LS-N.
            MOVE "AA" TO LS-ARR(1).
            IF LK-DEPTH > 1
                MOVE "BB" TO LS-ARR(2)
                MOVE "T2" TO LS-TRL
                CALL "ODO-REC-SUB" USING BY VALUE 1
            ELSE
                MOVE "T1" TO LS-TRL
            END-IF.
            DISPLAY "REC=" LK-DEPTH "|" LS-N "|" LS-TRL.
            EXIT PROGRAM.
        END PROGRAM ODO-REC-SUB.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        GLOB=G1G2|GTR
        INV=GTRG1G2GTR         \s
        AFTER-CNT=2|S1S2|STR
        SUB=3|S1S2N3|NEW
        REC=1|1|T1
        REC=2|2|T2
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "OdoMain", enc, Map.of()));

      // Exercise typed Java record view for OdoSub.LkRec with dynamic Complex ODO offsets!
      try (URLClassLoader loader =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        Class<?> subCls = loader.loadClass("OdoSub");
        Class<?> viewCls = loader.loadClass("OdoSub$LkRecView");
        Object view = viewCls.getConstructor(CblEncoding.class).newInstance(enc);
        viewCls.getMethod("setLkN", long.class).invoke(view, 2L);
        viewCls.getMethod("setLkArr", int.class, String.class).invoke(view, 1, "J1");
        viewCls.getMethod("setLkArr", int.class, String.class).invoke(view, 2, "J2");
        viewCls.getMethod("setLkTrl", String.class).invoke(view, "OLD");

        // Dynamic OOB check against LK-N=2 (not static maxTimes=4).
        InvocationTargetException oob =
            assertThrows(
                InvocationTargetException.class,
                () -> viewCls.getMethod("getLkArr", int.class).invoke(view, 3));
        assertTrue(oob.getCause() instanceof IndexOutOfBoundsException);

        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        Object sub = subCls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        subCls.getMethod("call", viewCls).invoke(sub, view);

        assertEquals(3L, viewCls.getMethod("getLkN").invoke(view));
        assertEquals("J1", viewCls.getMethod("getLkArr", int.class).invoke(view, 1));
        assertEquals("J2", viewCls.getMethod("getLkArr", int.class).invoke(view, 2));
        assertEquals("N3", viewCls.getMethod("getLkArr", int.class).invoke(view, 3));
        assertEquals("NEW", viewCls.getMethod("getLkTrl").invoke(view));
      }
    }
  }

  @Test
  void typedViewNestedVariableElementStrideAndExternalOdoGuard() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIEW-VAR-ELEM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-EXT-N PIC 9 VALUE 2.
        LINKAGE SECTION.
        01 LK-NEST.
           05 LN-N PIC 9.
           05 LN-ROW OCCURS 1 TO 3 DEPENDING ON LN-N.
              10 LR-KEY PIC X(2).
              10 LR-CELL PIC X(1) OCCURS 1 TO 4 DEPENDING ON LN-N.
              10 LR-END PIC X(1).
        01 LK-EXT.
           05 LE-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON WS-EXT-N.
           05 LE-TRL PIC X(2).
        PROCEDURE DIVISION USING LK-NEST LK-EXT.
            EXIT PROGRAM.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> nestCls = loader.loadClass("ViewVarElem$LkNestView");
      Class<?> rowCls = loader.loadClass("ViewVarElem$LkNestView$LnRowView");
      Object nest = nestCls.getConstructor(CblEncoding.class).newInstance(CblEncoding.IBM_1047);
      nestCls.getMethod("setLnN", long.class).invoke(nest, 2L);
      Method getRow = nestCls.getMethod("getLnRow", int.class);
      Object r1 = getRow.invoke(nest, 1);
      Object r2 = getRow.invoke(nest, 2);
      rowCls.getMethod("setLrKey", String.class).invoke(r1, "K1");
      rowCls.getMethod("setLrCell", int.class, String.class).invoke(r1, 1, "A");
      rowCls.getMethod("setLrCell", int.class, String.class).invoke(r1, 2, "B");
      rowCls.getMethod("setLrEnd", String.class).invoke(r1, "X");
      rowCls.getMethod("setLrKey", String.class).invoke(r2, "K2");
      rowCls.getMethod("setLrCell", int.class, String.class).invoke(r2, 1, "C");
      rowCls.getMethod("setLrCell", int.class, String.class).invoke(r2, 2, "D");
      rowCls.getMethod("setLrEnd", String.class).invoke(r2, "Y");
      assertEquals("K1", rowCls.getMethod("getLrKey").invoke(r1));
      assertEquals("B", rowCls.getMethod("getLrCell", int.class).invoke(r1, 2));
      assertEquals("X", rowCls.getMethod("getLrEnd").invoke(r1));
      assertEquals("K2", rowCls.getMethod("getLrKey").invoke(r2));
      assertEquals("D", rowCls.getMethod("getLrCell", int.class).invoke(r2, 2));
      assertEquals("Y", rowCls.getMethod("getLrEnd").invoke(r2));

      Class<?> extCls = loader.loadClass("ViewVarElem$LkExtView");
      Object ext = extCls.getConstructor().newInstance();
      InvocationTargetException ex =
          assertThrows(
              InvocationTargetException.class, () -> extCls.getMethod("getLeTrl").invoke(ext));
      assertTrue(ex.getCause() instanceof UnsupportedOperationException);
    }
  }

  @Test
  void nestedOdoWrapperGroupPreservesTrailingValueSiblingAcrossInitModes() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRAP-INIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REC1.
           05 CNT1 PIC 9 VALUE 2.
           05 WRAP1.
              10 TBL1 PIC X(2) OCCURS 0 TO 5 DEPENDING ON CNT1 VALUE "AB".
           05 TRL1 PIC X(4) VALUE SPACES.
        01 REC2.
           05 CNT2 PIC 9 VALUE 1.
           05 OUTER2.
              10 INNER2.
                 15 TBL2 PIC X(2) OCCURS 0 TO 4 DEPENDING ON CNT2 VALUE "CD".
           05 TRL2 PIC X(4) VALUE SPACES.
        PROCEDURE DIVISION.
            DISPLAY "WS1=[" TRL1 "] CNT1=" CNT1.
            DISPLAY "WS2=[" TRL2 "] CNT2=" CNT2.
            CALL "WRAP-INITIAL".
            CALL "WRAP-REC" USING BY VALUE 2.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRAP-INITIAL IS INITIAL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 I-REC.
           05 I-CNT PIC 9 VALUE 1.
           05 I-WRAP.
              10 I-TBL PIC X(3) OCCURS 0 TO 4 DEPENDING ON I-CNT VALUE "BAD".
           05 I-TRL PIC X(3) VALUE SPACES.
        PROCEDURE DIVISION.
            DISPLAY "INIT=[" I-TRL "] I-CNT=" I-CNT.
            MOVE "OLD" TO I-TRL.
            EXIT PROGRAM.
        END PROGRAM WRAP-INITIAL.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRAP-REC IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 L-REC.
           05 L-CNT PIC 9 VALUE 1.
           05 L-WRAP.
              10 L-TBL PIC X(3) OCCURS 0 TO 4 DEPENDING ON L-CNT VALUE "XYZ".
           05 L-TRL PIC X(3) VALUE SPACES.
        LINKAGE SECTION.
        01 LK-D PIC 9.
        PROCEDURE DIVISION USING BY VALUE LK-D.
            DISPLAY "LS=[" L-TRL "] D=" LK-D.
            IF LK-D > 1
                CALL "WRAP-REC" USING BY VALUE 1
            END-IF.
            EXIT PROGRAM.
        END PROGRAM WRAP-REC.
        END PROGRAM WRAP-INIT.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        WS1=[    ] CNT1=2
        WS2=[    ] CNT2=1
        INIT=[   ] I-CNT=1
        LS=[   ] D=2
        LS=[   ] D=1
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void initializeSkipsOdoTablesVariableLengthTablesAndVariablyLocatedItems() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-NUM-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REC1.
           05 N1   PIC 9 VALUE 2.
           05 T1   PIC X(4) OCCURS 0 TO 5 DEPENDING ON N1.
           05 NUM1 PIC 9(4) VALUE 1234.
        01 REC2.
           05 N2   PIC 9 VALUE 2.
           05 T2   PIC X(4) OCCURS 0 TO 9 DEPENDING ON N2.
           05 NUM2 PIC 9(4) VALUE 1234.
        01 REC3.
           05 N3   PIC 9 VALUE 2.
           05 OUTER3 OCCURS 3.
              10 IN3  PIC 99 OCCURS 0 TO 4 DEPENDING ON N3.
              10 TAG3 PIC X(2) VALUE "AA".
        01 REC4.
           05 N4   PIC 9 VALUE 2.
           05 OUTER4 OCCURS 2.
              10 IN4  PIC 99 OCCURS 0 TO 4 DEPENDING ON N4.
              10 TAG4 PIC 99 VALUE 99.
        PROCEDURE DIVISION.
            MOVE "X1  " TO T1(1).
            INITIALIZE REC1.
            DISPLAY "R1N=" N1.
            MOVE 2 TO N1.
            DISPLAY "R1=" T1(1) "|" NUM1.
            MOVE "Y1  " TO T2(1).
            INITIALIZE REC2 REPLACING NUMERIC DATA BY 5.
            DISPLAY "R2N=" N2.
            MOVE 2 TO N2.
            DISPLAY "R2=" T2(1) "|" NUM2.
            MOVE "T1" TO TAG3(1).
            MOVE "T2" TO TAG3(2).
            MOVE "T3" TO TAG3(3).
            INITIALIZE REC3.
            DISPLAY "R3N=" N3.
            MOVE 2 TO N3.
            DISPLAY "R3=[" TAG3(1) "]|[" TAG3(2) "]|[" TAG3(3) "]".
            MOVE 77 TO TAG4(1).
            MOVE 88 TO TAG4(2).
            INITIALIZE REC4 REPLACING NUMERIC DATA BY 5.
            DISPLAY "R4N=" N4.
            MOVE 2 TO N4.
            DISPLAY "R4=" TAG4(1) "|" TAG4(2).
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        R1N=0
        R1=X1  |1234
        R2N=5
        R2=Y1  |1234
        R3N=0
        R3=[T1]|[T2]|[T3]
        R4N=5
        R4=77|88
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void initializeReplacingAlphanumericSkipsVariablyLocatedItemsAfterFillerOdo() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-FILLER-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REC1.
           05 HDR1   PIC X(2) VALUE "HI".
           05 N1     PIC 9(2) VALUE 2.
           05 FILLER OCCURS 0 TO 5 DEPENDING ON N1 PIC X(3).
           05 TAIL1  PIC X(4) VALUE "TAIL".
           05 AFTER1 PIC X(3) VALUE "END".
        01 FE-REC.
           05 FE-HDR PIC X(2) VALUE "LO".
           05 FEN    PIC 9(2) VALUE 3.
           05 SUB-G.
              10 FILLER OCCURS 0 TO 5 DEPENDING ON FEN PIC X(2).
              10 S-TAIL PIC X(4) VALUE "ABCD".
           05 FE-END PIC X(3) VALUE "XYZ".
        PROCEDURE DIVISION.
            MOVE 4 TO N1.
            MOVE "WXYZ" TO TAIL1.
            MOVE "987" TO AFTER1.
            INITIALIZE REC1 REPLACING ALPHANUMERIC DATA BY "Q".
            DISPLAY "R1=[" HDR1 "]|" N1 "|[" TAIL1 "]|[" AFTER1 "]".
            MOVE 3 TO FEN.
            MOVE "1234" TO S-TAIL.
            MOVE "XYZ" TO FE-END.
            INITIALIZE FE-REC REPLACING ALPHANUMERIC DATA BY "Q".
            DISPLAY "FE=[" FE-HDR "]|" FEN "|[" S-TAIL "]|[" FE-END "]".
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        R1=[Q ]|04|[WXYZ]|[987]
        FE=[Q ]|03|[1234]|[XYZ]
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void callByContentAndByValueAcceptOdoBelowMinTimesWhileRejectingTooShortSlice() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-CALLER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-N    PIC 9(2) VALUE 0.
           05 WS-FX   PIC X(2) OCCURS 2.
           05 WS-T    OCCURS 2 TO 5 DEPENDING ON WS-N.
              10 WS-E PIC X(4).
           05 WS-TAIL PIC 9(4) VALUE 1234.
        PROCEDURE DIVISION.
            MOVE "F1" TO WS-FX(1).
            MOVE "F2" TO WS-FX(2).
            MOVE 0 TO WS-N.
            MOVE 1234 TO WS-TAIL.
            CALL "MIN-REF" USING BY CONTENT WS-REC.
            CALL "MIN-VAL" USING BY VALUE WS-REC.
            MOVE 1 TO WS-N.
            MOVE "ABCD" TO WS-E(1).
            MOVE 5678 TO WS-TAIL.
            CALL "MIN-REF" USING BY CONTENT WS-REC.
            CALL "MIN-VAL" USING BY VALUE WS-REC.
            STOP RUN.
        END PROGRAM MIN-CALLER.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-REF.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-N    PIC 9(2).
           05 LK-FX   PIC X(2) OCCURS 2.
           05 LK-T    OCCURS 2 TO 5 DEPENDING ON LK-N.
              10 LK-E PIC X(4).
           05 LK-TAIL PIC 9(4).
        PROCEDURE DIVISION USING LK-REC.
            DISPLAY "REF:N=" LK-N "|FX=" LK-FX(1) LK-FX(2) "|TAIL=" LK-TAIL.
            GOBACK.
        END PROGRAM MIN-REF.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-VAL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-N    PIC 9(2).
           05 LK-FX   PIC X(2) OCCURS 2.
           05 LK-T    OCCURS 2 TO 5 DEPENDING ON LK-N.
              10 LK-E PIC X(4).
           05 LK-TAIL PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-REC.
            DISPLAY "VAL:N=" LK-N "|FX=" LK-FX(1) LK-FX(2) "|TAIL=" LK-TAIL.
            GOBACK.
        END PROGRAM MIN-VAL.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        REF:N=00|FX=F1F2|TAIL=1234
        VAL:N=00|FX=F1F2|TAIL=1234
        REF:N=01|FX=F1F2|TAIL=5678
        VAL:N=01|FX=F1F2|TAIL=5678
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "MinCaller", enc, Map.of()));

      // Fixed minimum is 2 (LK-N) + 4 (LK-FX) + 0 (LK-T) + 4 (LK-TAIL) = 10 bytes.
      try (URLClassLoader loader =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        CblSubprogram refSub =
            (CblSubprogram)
                loader.loadClass("MinRef").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        CblSubprogram valSub =
            (CblSubprogram)
                loader.loadClass("MinVal").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        CblArg tooShort = CblArg.byContent(new byte[9], 0, 9);
        assertThrows(
            CblLinkageException.class, () -> refSub.invoke(new CblArg[] {tooShort}, false));
        assertThrows(
            CblLinkageException.class, () -> valSub.invoke(new CblArg[] {tooShort}, false));
      }
    }
  }

  @Test
  void typedViewLevel88ThruUsesEncodingCollationAcrossAllBytes() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIEW-THRU.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-CNT PIC 9(2).
           05 LK-TBL OCCURS 0 TO 4 DEPENDING ON LK-CNT.
              10 LK-E PIC X(2).
           05 LK-FLG PIC X(1).
              88 IS-ANY-BYTE VALUE LOW-VALUE THRU HIGH-VALUE.
              88 IS-EBC-A9   VALUE "A" THRU "9".
        PROCEDURE DIVISION USING LK-REC.
            IF IS-ANY-BYTE
                DISPLAY "ANY=T"
            ELSE
                DISPLAY "ANY=F"
            END-IF.
            IF IS-EBC-A9
                DISPLAY "A9=T"
            ELSE
                DISPLAY "A9=F"
            END-IF.
            EXIT PROGRAM.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> viewCls = loader.loadClass("ViewThru$LkRecView");
      Method setCnt = viewCls.getMethod("setLkCnt", long.class);
      Method bytes = viewCls.getMethod("bytes");
      Method setFlg = viewCls.getMethod("setLkFlg", String.class);
      Method isAny = viewCls.getMethod("isIsAnyByte");
      Method isA9 = viewCls.getMethod("isIsEbcA9");

      for (CblEncoding enc :
          List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
        Object view = viewCls.getConstructor(CblEncoding.class).newInstance(enc);
        setCnt.invoke(view, 2L);
        byte[] buf = (byte[]) bytes.invoke(view);
        for (int b = 0; b < 256; b++) {
          buf[6] = (byte) b;
          assertTrue(
              (Boolean) isAny.invoke(view),
              "LOW-VALUE THRU HIGH-VALUE should match 0x"
                  + Integer.toHexString(b)
                  + " in "
                  + enc.name());
        }
        setFlg.invoke(view, "M");
        assertEquals(enc.isEbcdic(), isA9.invoke(view));
        // Double-check COBOL parity for byte 0x90 and char 'M'
        buf[6] = (byte) 0x90;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
        CblRuntimeContext ctx =
            CblRuntimeContext.builder()
                .encoding(enc)
                .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                .build();
        CblSubprogram sub =
            (CblSubprogram)
                loader
                    .loadClass("ViewThru")
                    .getConstructor(CblRuntimeContext.class)
                    .newInstance(ctx);
        sub.invoke(new CblArg[] {CblArg.byReference(CblSlice.of(buf))}, false);
        assertTrue(baos.toString(StandardCharsets.UTF_8).contains("ANY=T"));
        setFlg.invoke(view, "M");
        baos.reset();
        sub.invoke(new CblArg[] {CblArg.byReference(CblSlice.of(buf))}, false);
        assertTrue(
            baos.toString(StandardCharsets.UTF_8).contains(enc.isEbcdic() ? "A9=T" : "A9=F"));
      }
    }
  }

  @Test
  void initializeInternalOdoLoopBoundMatchesEffectiveOffsetsAndStrides() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-CONSISTENT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TOP.
           05 WS-SUB.
              10 WS-N  PIC 9 VALUE 3.
              10 WS-T  PIC X(2) OCCURS 0 TO 5 DEPENDING ON WS-N VALUE "AA".
              10 WS-TA PIC X(2) VALUE "BB".
           05 WS-AFTER PIC 9(4) VALUE 5678.
        01 WS-TOP-Z.
           05 WS-SUB-Z.
              10 WS-NZ PIC 9 VALUE 0.
              10 WS-TZ PIC X(2) OCCURS 0 TO 5 DEPENDING ON WS-NZ VALUE "AA".
              10 WS-TAZ PIC X(2) VALUE "BB".
           05 WS-AFTER-Z PIC 9(4) VALUE 5678.
        01 REC-FLAT.
           05 NF    PIC 9 VALUE 1.
           05 TF    PIC 9(2) OCCURS 0 TO 5 DEPENDING ON NF.
           05 TRL-F PIC X(4) VALUE "KEEP".
        01 REC-NEST.
           05 NN PIC 9 VALUE 1.
           05 OUTER-N OCCURS 2.
              10 TN    PIC 9(2) OCCURS 0 TO 4 DEPENDING ON NN.
              10 TRL-N PIC X(2) VALUE "OK".
        01 R-WRAP.
           05 N1 PIC 9 VALUE 1.
           05 W1.
              10 T1 PIC 9(2) OCCURS 0 TO 5 DEPENDING ON N1.
           05 TRL1 PIC X(4) VALUE "KEEP".
        01 R-FIL.
           05 N2 PIC 9 VALUE 1.
           05 FILLER OCCURS 0 TO 5 DEPENDING ON N2.
              10 F2-N PIC 9(2).
           05 T2 PIC X(4) VALUE "KEEP".
        01 R-C3.
           05 NC    PIC 9(3) COMP-3 VALUE 1.
           05 TC    PIC 9(2) OCCURS 0 TO 5 DEPENDING ON NC.
           05 TRL-C PIC X(4) VALUE "KEEP".
        01 R-SHR.
           05 NS    PIC 9 VALUE 3.
           05 TS    PIC 9(2) OCCURS 0 TO 5 DEPENDING ON NS.
           05 TRL-S PIC X(4) VALUE "KEEP".
        01 R-GRW.
           05 NG PIC 9 VALUE 3.
           05 OUTER-G OCCURS 2.
              10 IG PIC 9(2) OCCURS 0 TO 4 DEPENDING ON NG.
              10 FG PIC X(2) VALUE "ZZ".
           05 TRL-G PIC X(4) VALUE "KEEP".
        01 R-DBL.
           05 N-OUT PIC 9 VALUE 1.
           05 N-IN  PIC 9 VALUE 1.
           05 OUTER-D OCCURS 0 TO 3 DEPENDING ON N-OUT.
              10 INNER-D PIC 9(2) OCCURS 0 TO 4 DEPENDING ON N-IN.
              10 FIX-D   PIC X(2) VALUE "ZZ".
           05 TAIL-D PIC X(4) VALUE "KEEP".
        PROCEDURE DIVISION.
            INITIALIZE WS-SUB.
            MOVE 3 TO WS-N.
            IF WS-AFTER IS NUMERIC
                DISPLAY "SUB=" WS-AFTER "|Y"
            ELSE
                DISPLAY "SUB=" WS-AFTER "|N"
            END-IF.
            INITIALIZE WS-SUB-Z.
            IF WS-AFTER-Z IS NUMERIC
                DISPLAY "SUBZ=" WS-AFTER-Z "|Y"
            ELSE
                DISPLAY "SUBZ=" WS-AFTER-Z "|N"
            END-IF.
            INITIALIZE REC-FLAT REPLACING NUMERIC DATA BY 1.
            DISPLAY "FLAT=" NF "|[" TRL-F "]".
            INITIALIZE REC-NEST REPLACING NUMERIC DATA BY 1.
            DISPLAY "NEST=" NN "|[" TRL-N(1) "|" TRL-N(2) "]".
            INITIALIZE R-WRAP REPLACING NUMERIC DATA BY 1.
            DISPLAY "WRAP=" N1 "|[" TRL1 "]".
            INITIALIZE R-FIL REPLACING NUMERIC DATA BY 1.
            DISPLAY "FIL=" N2 "|[" T2 "]".
            INITIALIZE R-C3 REPLACING NUMERIC DATA BY 1.
            DISPLAY "C3=" NC "|[" TRL-C "]".
            MOVE 3 TO NS.
            MOVE "KEEP" TO TRL-S.
            INITIALIZE R-SHR REPLACING NUMERIC DATA BY 1.
            DISPLAY "SHRN=" NS.
            MOVE 3 TO NS.
            DISPLAY "SHRT=[" TRL-S "]".
            MOVE 3 TO NG.
            MOVE "Z1" TO FG(1).
            MOVE "Z2" TO FG(2).
            MOVE "KEEP" TO TRL-G.
            MOVE 1 TO NG.
            INITIALIZE R-GRW REPLACING NUMERIC DATA BY 3.
            DISPLAY "GRW=" NG "|" IG(1, 3) "|" IG(2, 3) "|[" FG(1) "|" FG(2) "|" TRL-G "]".
            INITIALIZE R-DBL REPLACING NUMERIC DATA BY 1.
            DISPLAY "DBL=" N-OUT "|" N-IN "|" INNER-D(1, 1) "|[" FIX-D(1) "|" TAIL-D "]".
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    // IBM Enterprise COBOL 6.4: INITIALIZE initializes fixed non-ODO items (including ODO objects)
    // and skips ODO tables, tables with variable-length elements, and variably located items.
    String expected =
        """
        SUB=5678|Y
        SUBZ=5678|Y
        FLAT=1|[KEEP]
        NEST=1|[OK|OK]
        WRAP=1|[KEEP]
        FIL=1|[KEEP]
        C3=001|[KEEP]
        SHRN=1
        SHRT=[KEEP]
        GRW=3|00|00|[Z1|Z2|KEEP]
        DBL=1|1|00|[ZZ|KEEP]
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void callByReferenceAndReturningPassAllocatedCapacityForExternalOdoGroups() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-CALLER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-EXT-N PIC 9(2) VALUE 0.
        01 WS-GRP.
           05 WS-ITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON WS-EXT-N.
           05 WS-TAIL PIC X(4) VALUE SPACES.
        01 WS-ROOT.
           05 RS-N    PIC 9(2) VALUE 0.
           05 RS-GRP.
              10 RS-ITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON RS-N.
              10 RS-TAIL PIC X(4) VALUE SPACES.
        01 WS-RET-ROOT.
           05 RR-N    PIC 9(2) VALUE 0.
           05 RR-GRP.
              10 RR-ITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON RR-N.
              10 RR-TAIL PIC X(4) VALUE SPACES.
        PROCEDURE DIVISION.
            MOVE 0 TO WS-EXT-N.
            MOVE "ET00" TO WS-TAIL.
            CALL "EXT-CALLEE" USING BY REFERENCE WS-EXT-N BY REFERENCE WS-GRP.
            DISPLAY "AFTER01-0=" WS-TAIL.
            MOVE 2 TO WS-EXT-N.
            MOVE "ET02" TO WS-TAIL.
            CALL "EXT-CALLEE" USING BY REFERENCE WS-EXT-N BY REFERENCE WS-GRP.
            DISPLAY "AFTER01-2=" WS-TAIL.
            MOVE "CT02" TO WS-TAIL.
            CALL "EXT-CONT" USING BY REFERENCE WS-EXT-N BY CONTENT WS-GRP.
            DISPLAY "CONT01-2=" WS-TAIL.
            MOVE 0 TO RS-N.
            MOVE "ES00" TO RS-TAIL.
            CALL "EXT-CALLEE" USING BY REFERENCE RS-N BY REFERENCE RS-GRP.
            DISPLAY "AFTER05-0=" RS-TAIL.
            MOVE 2 TO RS-N.
            MOVE "ES02" TO RS-TAIL.
            CALL "EXT-CALLEE" USING BY REFERENCE RS-N BY REFERENCE RS-GRP.
            DISPLAY "AFTER05-2=" RS-TAIL.
            MOVE 0 TO RR-N.
            MOVE "RT00" TO RR-TAIL.
            CALL "EXT-RET" USING BY REFERENCE RR-N RETURNING RR-GRP.
            DISPLAY "RET05-0=" RR-TAIL.
            MOVE 2 TO RR-N.
            MOVE "RT02" TO RR-TAIL.
            CALL "EXT-RET" USING BY REFERENCE RR-N RETURNING RR-GRP.
            DISPLAY "RET05-2=" RR-TAIL.
            STOP RUN.
        END PROGRAM EXT-CALLER.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-CALLEE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-N PIC 9(2).
        01 LK-GRP.
           05 LK-ITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON LK-EXT-N.
           05 LK-TAIL PIC X(4).
        PROCEDURE DIVISION USING BY REFERENCE LK-EXT-N BY REFERENCE LK-GRP.
            DISPLAY "REF:" LK-EXT-N ":" LK-TAIL.
            MOVE "MOD!" TO LK-TAIL.
            GOBACK.
        END PROGRAM EXT-CALLEE.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-CONT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-N PIC 9(2).
        01 LK-GRP.
           05 LK-ITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON LK-EXT-N.
           05 LK-TAIL PIC X(4).
        PROCEDURE DIVISION USING BY REFERENCE LK-EXT-N BY REFERENCE LK-GRP.
            DISPLAY "CNT:" LK-EXT-N ":" LK-TAIL.
            MOVE "CLOB" TO LK-TAIL.
            GOBACK.
        END PROGRAM EXT-CONT.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-N PIC 9(2).
        01 LK-RET.
           05 LK-RITEM PIC X(4) OCCURS 2 TO 5 DEPENDING ON LK-EXT-N.
           05 LK-RTAIL PIC X(4).
        PROCEDURE DIVISION USING BY REFERENCE LK-EXT-N RETURNING LK-RET.
            DISPLAY "RET:" LK-EXT-N ":" LK-RTAIL.
            MOVE "DONE" TO LK-RTAIL.
            GOBACK.
        END PROGRAM EXT-RET.
        """;
    List<GeneratedJava> units = generateUnits(src);
    String callerJava = units.getFirst().sourceCode();
    assertTrue(
        callerJava.contains("CblArg.byReference(_buf_wsGrp, 0, 24)"),
        () -> "01 BY REFERENCE should pass allocated capacity 24:\n" + callerJava);
    assertTrue(
        callerJava.contains("CblArg.byReference(_buf_wsRoot, 2, 24)"),
        () -> "05 BY REFERENCE should pass allocated capacity 24:\n" + callerJava);
    assertTrue(
        callerJava.contains("CblArg.byContent(_buf_wsGrp, 0, ("),
        () -> "BY CONTENT should keep dynamic effective length:\n" + callerJava);

    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        REF:00:ET00
        AFTER01-0=MOD!
        REF:02:ET02
        AFTER01-2=MOD!
        CNT:02:CT02
        CONT01-2=CT02
        REF:00:ES00
        AFTER05-0=MOD!
        REF:02:ES02
        AFTER05-2=MOD!
        RET:00:RT00
        RET05-0=DONE
        RET:02:RT02
        RET05-2=DONE
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "ExtCaller", enc, Map.of()));
    }
  }

  @Test
  void correspondingSnapshotsVariablyLocatedOffsetsBeforeOdoMutation() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CORR-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC-M.
           05 CNT   PIC 9 VALUE 2.
           05 TAIL  PIC X(4) VALUE "NEW!".
        01 DST-M.
           05 CNT   PIC 9 VALUE 4.
           05 TBL   PIC X(2) OCCURS 0 TO 5 DEPENDING ON CNT OF DST-M.
           05 TAIL  PIC X(4) VALUE "OLD!".
        01 SRC-A.
           05 CNT   PIC 9 VALUE 1.
           05 AMT   PIC 9(2) VALUE 10.
        01 DST-A.
           05 CNT   PIC 9 VALUE 2.
           05 TBL   PIC X(2) OCCURS 0 TO 5 DEPENDING ON CNT OF DST-A.
           05 AMT   PIC 9(2) VALUE 5.
        PROCEDURE DIVISION.
            MOVE "11" TO TBL OF DST-M(1).
            MOVE "22" TO TBL OF DST-M(2).
            MOVE "33" TO TBL OF DST-M(3).
            MOVE "44" TO TBL OF DST-M(4).
            MOVE CORR SRC-M TO DST-M.
            DISPLAY "AFTER-CNT=" CNT OF DST-M.
            MOVE 4 TO CNT OF DST-M.
            DISPLAY "M=" TBL OF DST-M(3) TBL OF DST-M(4) "|" TAIL OF DST-M.
            MOVE 3 TO CNT OF DST-A.
            MOVE "AA" TO TBL OF DST-A(1).
            MOVE "BB" TO TBL OF DST-A(2).
            MOVE "CC" TO TBL OF DST-A(3).
            MOVE 99 TO AMT OF DST-A.
            MOVE 2 TO CNT OF DST-A.
            MOVE 5 TO AMT OF DST-A.
            ADD CORR SRC-A TO DST-A.
            DISPLAY "A3=" CNT OF DST-A "|" AMT OF DST-A.
            MOVE 2 TO CNT OF DST-A.
            DISPLAY "A2=" AMT OF DST-A.
            MOVE 3 TO CNT OF DST-A.
            SUBTRACT CORR SRC-A FROM DST-A.
            DISPLAY "S2=" CNT OF DST-A "|" AMT OF DST-A.
            MOVE 3 TO CNT OF DST-A.
            DISPLAY "S3=" AMT OF DST-A.
            STOP RUN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        AFTER-CNT=2
        M=3344|NEW!
        A3=3|99
        A2=15
        S2=2|15
        S3=89
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "CorrOdo", enc, Map.of()));
    }
  }

  private List<GeneratedJava> generateUnits(String cobol) {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("complex_odo.cbl", cobol, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors: " + bag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(
            unit, bag, List.of(), "", null, JavaSourceCompiler.TARGET_RELEASE);
    assertFalse(bag.hasErrors(), () -> "Semantic errors: " + bag.errors());
    List<GeneratedJava> out = new ArrayList<>(analyzed.size());
    for (AnalyzedProgram ap : analyzed) {
      out.add(JavaCodeGenerator.generate(ap));
    }
    return out;
  }

  private String runClass(
      Path classesDir, String className, CblEncoding encoding, Map<String, String> fileBindings)
      throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> cls = loader.loadClass(className);
      PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
      CblRuntimeContext.Builder b =
          CblRuntimeContext.builder()
              .encoding(encoding)
              .console(new CblConsole(InputStream.nullInputStream(), ps, ps));
      for (Map.Entry<String, String> e : fileBindings.entrySet()) {
        b.bindFile(e.getKey(), e.getValue());
      }
      Object inst = cls.getConstructor(CblRuntimeContext.class).newInstance(b.build());
      cls.getMethod("run").invoke(inst);
    }
    return baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
  }

  @Test
  void crossSectionComplexOdoInitializesSafely() throws Exception {
    String wsOnLk =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WS-ON-LK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL-GRP.
           05 WS-ITEM OCCURS 1 TO 4 TIMES DEPENDING ON LK-CNT.
              10 WS-A PIC X(2).
           05 WS-TAIL PIC X(2) VALUE "OK".
        LINKAGE SECTION.
        01 LK-CNT PIC 9(2) COMP-5.
        PROCEDURE DIVISION USING LK-CNT.
            IF LK-CNT IS NOT OMITTED
                MOVE "HI" TO WS-TAIL
                DISPLAY WS-TAIL
            ELSE
                DISPLAY "HI"
            END-IF.
            GOBACK.
        """;
    String wsOnLkRec = wsOnLk.replace("WS-ON-LK.", "WS-ON-LK-REC IS RECURSIVE.");
    String wsOnLs =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WS-ON-LS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL-GRP.
           05 WS-ITEM OCCURS 1 TO 4 TIMES DEPENDING ON LS-CNT.
              10 WS-A PIC X(2).
           05 WS-TAIL PIC X(2) VALUE "OK".
        LOCAL-STORAGE SECTION.
        01 LS-CNT PIC 9(2) COMP-5 VALUE 2.
        PROCEDURE DIVISION.
            MOVE "AB" TO WS-TAIL.
            DISPLAY WS-TAIL.
            GOBACK.
        """;
    String wsOnLsRec = wsOnLs.replace("WS-ON-LS.", "WS-ON-LS-REC IS RECURSIVE.");
    String lsOnLk =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LS-ON-LK.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-TBL-GRP.
           05 LS-ITEM OCCURS 1 TO 4 TIMES DEPENDING ON LK-CNT.
              10 LS-A PIC X(2).
           05 LS-TAIL PIC X(2) VALUE "ZZ".
        LINKAGE SECTION.
        01 LK-CNT PIC 9(2) COMP-5.
        PROCEDURE DIVISION USING LK-CNT.
            IF LK-CNT IS NOT OMITTED
                DISPLAY LS-TAIL
            ELSE
                DISPLAY "ZZ"
            END-IF.
            GOBACK.
        """;

    List<GeneratedJava> units = new ArrayList<>();
    for (String[] pair :
        new String[][] {
          {"ws_on_lk.cbl", wsOnLk},
          {"ws_on_lk_rec.cbl", wsOnLkRec},
          {"ws_on_ls.cbl", wsOnLs},
          {"ws_on_ls_rec.cbl", wsOnLsRec},
          {"ls_on_lk.cbl", lsOnLk}
        }) {
      DiagnosticBag bag = new DiagnosticBag();
      AnalyzedProgram prog =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess(pair[0], pair[1], SourceFormat.FREE, bag), bag),
                  bag),
              bag);
      assertFalse(bag.hasErrors(), () -> pair[0] + ": " + bag.errors());
      units.add(JavaCodeGenerator.generate(prog));
    }

    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()}, ComplexOdoSpecTest.class.getClassLoader())) {
      // Bound CALL on WS-ON-LK, WS-ON-LK-REC, and LS-ON-LK
      byte[] cntBuf = new byte[] {0, 2};
      for (String clsName : List.of("WsOnLk", "WsOnLkRec", "LsOnLk")) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          CblRuntimeContext ctx =
              CblRuntimeContext.builder()
                  .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                  .build();
          CblSubprogram sub =
              (CblSubprogram)
                  cl.loadClass(clsName).getConstructor(CblRuntimeContext.class).newInstance(ctx);
          sub.invoke(new CblArg[] {CblArg.byReference(cntBuf, 0, 2)}, false);
          // OMITTED invocation must not throw NPE/CblLinkageException during init.
          sub.invoke(new CblArg[] {CblArg.OMITTED}, false);
          if (clsName.equals("LsOnLk")) {
            cl.loadClass(clsName).getMethod("run").invoke(sub);
          }
        }
        String out = baos.toString(StandardCharsets.UTF_8).stripTrailing();
        assertEquals(
            clsName.equals("LsOnLk") ? "ZZ\nZZ\nZZ" : "HI\nHI", out.replace("\r\n", "\n"), clsName);
      }

      // Direct run() on WS-ON-LS and WS-ON-LS-REC must not crash during constructor/local init.
      for (String clsName : List.of("WsOnLs", "WsOnLsRec")) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          CblRuntimeContext ctx =
              CblRuntimeContext.builder()
                  .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                  .build();
          Object inst =
              cl.loadClass(clsName).getConstructor(CblRuntimeContext.class).newInstance(ctx);
          cl.loadClass(clsName).getMethod("run").invoke(inst);
        }
        assertEquals("AB", baos.toString(StandardCharsets.UTF_8).strip(), clsName);
      }
    }
  }

  @Test
  void pass4ComplexOdoSiblingPreservationMixedOdoAndRedefinesPreInit() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-ODO-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-SUB.
              10 WS-N PIC 9 VALUE 1.
              10 WS-T PIC X(2) OCCURS 1 TO 3 DEPENDING ON WS-N.
           05 WS-SIB PIC X(4) VALUE "KEEP".
        01 WS-EXT-N PIC 9 VALUE 1.
        01 WS-MIX.
           05 MX-IN-N PIC 9 VALUE 1.
           05 MX-IN-T PIC X(2) OCCURS 1 TO 3 DEPENDING ON MX-IN-N.
           05 MX-EX-T PIC X(2) OCCURS 1 TO 3 DEPENDING ON WS-EXT-N.
        01 WS-RAW-CNT PIC X VALUE "2".
        01 WS-NUM-CNT REDEFINES WS-RAW-CNT PIC 9.
        01 WS-RD-REC.
           05 RD-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-NUM-CNT.
           05 RD-TAIL PIC X(4) VALUE "TAIL".
        PROCEDURE DIVISION.
            MOVE "1AA" TO WS-SUB.
            DISPLAY "MOVE-SIB=" WS-SIB "|SUB=" WS-SUB.
            CALL "P4-ODO-CALLEE" USING BY REFERENCE WS-SUB.
            DISPLAY "CALL-SIB=" WS-SIB "|SUB=" WS-SUB.
            MOVE "1AABBCCDD" TO WS-MIX.
            MOVE 3 TO MX-IN-N.
            MOVE 3 TO WS-EXT-N.
            DISPLAY "MIX=[" WS-MIX "]".
            DISPLAY "RD-TAIL=[" RD-TAIL "]".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-ODO-CALLEE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN PIC X(3).
        PROCEDURE DIVISION USING LK-IN.
            MOVE "1ZZ" TO LK-IN.
            GOBACK.
        END PROGRAM P4-ODO-CALLEE.
        END PROGRAM P4-ODO-MAIN.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    // MOVE and CALL BY REFERENCE on WS-SUB (followed by WS-SIB) use actual length (3), preserving
    // WS-SIB="KEEP". WS-MIX receives max for internal MX-IN-T (1+6=7) + active for external
    // MX-EX-T (1*2=2) = 9 bytes ("1AABBCCDD"), leaving bytes 9..12 (MX-EX-T(2..3)) as spaces.
    String expected =
        """
        MOVE-SIB=KEEP|SUB=1AA
        CALL-SIB=KEEP|SUB=1ZZ
        MIX=[3AABBCCDD    ]
        RD-TAIL=[TAIL]
        """;
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, units.getFirst().className(), enc, Map.of()));
    }
  }

  @Test
  void pass5ComplexOdoCallByRefReturningSubViewSliceAndLiveOffsets() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-ODO-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REF-REC.
           05 WR-HDR PIC X(2) VALUE "HD".
           05 WR-SUB.
              10 WR-N PIC 9 VALUE 2.
              10 WR-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WR-N.
           05 WR-SIB PIC X(4).
        01 WS-RET-REC.
           05 WT-HDR PIC X(2) VALUE "RH".
           05 WT-SUB.
              10 WT-N PIC 9 VALUE 2.
              10 WT-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WT-N.
           05 WT-SIB PIC X(4).
        PROCEDURE DIVISION.
            MOVE "A1" TO WR-T(1).
            MOVE "B2" TO WR-T(2).
            MOVE "KEEP" TO WR-SIB.
            CALL "P5-ODO-REF" USING BY REFERENCE WR-SUB.
            DISPLAY "REF=" WR-N "|" WR-T(1) WR-T(2) "|" WR-SIB.
            MOVE "11" TO WT-T(1).
            MOVE "22" TO WT-T(2).
            MOVE "SAFE" TO WT-SIB.
            CALL "P5-ODO-RET" RETURNING WT-SUB.
            DISPLAY "RET=" WT-N "|" WT-T(1) WT-T(2) "|" WT-SIB.
            STOP RUN.
        END PROGRAM P5-ODO-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-ODO-REF.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-SUB.
           05 LK-N PIC 9.
           05 LK-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-N.
        PROCEDURE DIVISION USING BY REFERENCE LK-SUB.
            MOVE "X1" TO LK-T(1).
            MOVE "Y2" TO LK-T(2).
            GOBACK.
        END PROGRAM P5-ODO-REF.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-ODO-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT.
           05 LO-N PIC 9.
           05 LO-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LO-N.
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "P1" TO LO-T(1).
            MOVE "Q2" TO LO-T(2).
            GOBACK.
        END PROGRAM P5-ODO-RET.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-ODO-VIEW.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-HOST.
           05 LH-N PIC 9.
           05 FILLER PIC X(2).
              88 HDR-OK VALUE "OK".
              88 HDR-HI VALUE "HI" THRU "ZZ".
           05 FILLER.
              88 PAIR-EMPTY VALUE SPACES.
              10 LH-P1 PIC X(2).
              10 LH-P2 PIC X(2).
           05 LH-SUB.
              10 LHS-N PIC 9.
              10 LHS-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LHS-N.
           05 LH-ITEMS PIC X(2) OCCURS 0 TO 4 DEPENDING ON LH-N.
           05 LH-TAIL.
              88 TAIL-BLANK VALUE SPACES.
              10 LHT-CODE PIC X(4).
              10 LHT-INNER.
                 15 LHT-IN PIC X(2).
        PROCEDURE DIVISION USING LK-HOST.
            GOBACK.
        END PROGRAM P5-ODO-VIEW.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected = "REF=2|X1Y2|KEEP\nRET=2|P1Q2|SAFE\n";

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "P5OdoMain", enc, Map.of()), enc.name());

      try (URLClassLoader cl =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        CblSubprogram refSub =
            (CblSubprogram)
                cl.loadClass("P5OdoRef").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        CblSubprogram retSub =
            (CblSubprogram)
                cl.loadClass("P5OdoRet").getConstructor(CblRuntimeContext.class).newInstance(ctx);

        // Active slice from RecordView sub-view (LHS-N=2 -> 5 bytes < max 9) passes to callee,
        // mutates in place, and leaves sibling fields intact.
        Class<?> hostCls = cl.loadClass("P5OdoView$LkHostView");
        Object host = hostCls.getConstructor(CblEncoding.class).newInstance(enc);
        Object subView = hostCls.getMethod("getLhSub").invoke(host);
        Class<?> subViewCls = subView.getClass();
        subViewCls.getMethod("setLhsN", long.class).invoke(subView, 2L);
        subViewCls.getMethod("setLhsT", int.class, String.class).invoke(subView, 1, "M1");
        subViewCls.getMethod("setLhsT", int.class, String.class).invoke(subView, 2, "M2");
        CblSlice activeSlice = (CblSlice) subViewCls.getMethod("slice").invoke(subView);
        assertEquals(5, activeSlice.length(), enc.name());
        refSub.invoke(new CblArg[] {CblArg.byReference(activeSlice)}, false);
        assertEquals(
            "X1", subViewCls.getMethod("getLhsT", int.class).invoke(subView, 1), enc.name());
        assertEquals(
            "Y2", subViewCls.getMethod("getLhsT", int.class).invoke(subView, 2), enc.name());

        // Undersized active slice (CNT=2 needs 5 bytes, only 3 supplied) throws
        // CblLinkageException.
        byte[] undersized = new byte[3];
        enc.encodeAlpha("2AB", undersized, 0, 3);
        assertThrows(
            CblLinkageException.class,
            () ->
                refSub.invoke(
                    new CblArg[] {CblArg.byReference(new CblSlice(undersized, 0, 3))}, false),
            enc.name());
        assertThrows(
            CblLinkageException.class,
            () ->
                retSub.invoke(
                    new CblArg[] {CblArg.byReference(new CblSlice(new byte[0], 0, 0))}, true),
            enc.name());

        // FILLER level-88 helpers (elementary + flattened group).
        assertFalse((Boolean) hostCls.getMethod("isHdrOk").invoke(host), enc.name());
        hostCls.getMethod("setHdrOk").invoke(host);
        assertTrue((Boolean) hostCls.getMethod("isHdrOk").invoke(host), enc.name());
        assertTrue((Boolean) hostCls.getMethod("isHdrHi").invoke(host), enc.name());
        assertTrue((Boolean) hostCls.getMethod("isPairEmpty").invoke(host), enc.name());
        hostCls.getMethod("setLhP1", String.class).invoke(host, "ZZ");
        assertFalse((Boolean) hostCls.getMethod("isPairEmpty").invoke(host), enc.name());
        hostCls.getMethod("setPairEmpty").invoke(host);
        assertTrue((Boolean) hostCls.getMethod("isPairEmpty").invoke(host), enc.name());

        // Live variably located sub-view tracks root ODO counter mutations dynamically.
        hostCls.getMethod("setLhN", long.class).invoke(host, 0L);
        Object tail = hostCls.getMethod("getLhTail").invoke(host);
        Class<?> tailCls = tail.getClass();
        Object inner = tailCls.getMethod("getLhtInner").invoke(tail);
        Class<?> innerCls = inner.getClass();
        int off0 = ((CblSlice) tailCls.getMethod("slice").invoke(tail)).offset();
        tailCls.getMethod("setLhtCode", String.class).invoke(tail, "ZERO");
        innerCls.getMethod("setLhtIn", String.class).invoke(inner, "Z0");

        hostCls.getMethod("setLhN", long.class).invoke(host, 4L);
        int off4 = ((CblSlice) tailCls.getMethod("slice").invoke(tail)).offset();
        assertEquals(off0 + 8, off4, enc.name());
        tailCls.getMethod("setLhtCode", String.class).invoke(tail, "FOR4");
        innerCls.getMethod("setLhtIn", String.class).invoke(inner, "I4");
        assertEquals("FOR4", tailCls.getMethod("getLhtCode").invoke(tail), enc.name());
        assertEquals("I4", innerCls.getMethod("getLhtIn").invoke(inner), enc.name());

        // Restoring LH-N=0 reads back the untouched bytes written at offset off0.
        hostCls.getMethod("setLhN", long.class).invoke(host, 0L);
        assertEquals("ZERO", tailCls.getMethod("getLhtCode").invoke(tail), enc.name());
        assertEquals("Z0", innerCls.getMethod("getLhtIn").invoke(inner), enc.name());
      }
    }
  }

  @Test
  void clusterAOdoLinkageSiblingRefModAndViewSliceMatrix() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-CLUSA-MAIN.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO INFILE
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(10).
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-HDR PIC X(2) VALUE "HD".
           05 WS-SUB.
              10 WS-N PIC 9 VALUE 2.
              10 WS-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-N.
           05 WS-SIB PIC X(4) VALUE "KEEP".
        01 WS-RET-REC.
           05 WS-RH PIC X(2) VALUE "RH".
           05 WS-RSUB.
              10 WS-RN PIC 9 VALUE 2.
              10 WS-RT PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-RN.
           05 WS-RSIB PIC X(4) VALUE "SAFE".
        01 WS-RM.
           05 WS-RM-N PIC 9 VALUE 4.
           05 WS-RM-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-RM-N.
        01 WS-UN-SRC PIC X(10) VALUE "RSUVWXYZ".
        PROCEDURE DIVISION.
            OPEN OUTPUT IN-FILE.
            MOVE "2GGHHWWWWW" TO IN-REC.
            WRITE IN-REC.
            CLOSE IN-FILE.

            MOVE "11" TO WS-RT(1).
            MOVE "22" TO WS-RT(2).
            MOVE "SAFE" TO WS-RSIB.
            CALL "P6-RET-FULL" RETURNING WS-RSUB.
            DISPLAY "RET=" WS-RN "|" WS-RT(1) WS-RT(2) "|" WS-RSIB.

            MOVE "00" TO WS-T(1).
            MOVE "00" TO WS-T(2).
            MOVE "KEEP" TO WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 1.
            DISPLAY "M1=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 2.
            DISPLAY "M2=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 3.
            DISPLAY "M3=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 4.
            DISPLAY "M4=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 5.
            DISPLAY "M5=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.
            CALL "P6-REF-OPS" USING BY REFERENCE WS-SUB BY VALUE 6.
            DISPLAY "M6=" WS-N "|" WS-T(1) WS-T(2) "|" WS-SIB.

            MOVE 4 TO WS-RM-N.
            MOVE "AA" TO WS-RM-T(1).
            MOVE "BB" TO WS-RM-T(2).
            MOVE "33" TO WS-RM-T(3).
            MOVE "44" TO WS-RM-T(4).
            MOVE 2 TO WS-RM-N.
            MOVE "XY" TO WS-RM(3:).
            DISPLAY "RM-MV=" WS-RM(1:5).
            MOVE "AA" TO WS-RM-T(1).
            MOVE "BB" TO WS-RM-T(2).
            STRING "PQ" DELIMITED BY SIZE INTO WS-RM(4:).
            DISPLAY "RM-ST=" WS-RM(1:5).
            UNSTRING WS-UN-SRC DELIMITED BY "," INTO WS-RM(4:).
            DISPLAY "RM-UN=" WS-RM(1:5).
            CALL "P6-RM-WIDE" USING BY REFERENCE WS-RM(2:)
                ON EXCEPTION DISPLAY "RM-SLICE=4"
                NOT ON EXCEPTION DISPLAY "RM-SLICE=BAD"
            END-CALL.
            MOVE 4 TO WS-RM-N.
            DISPLAY "RM-TAIL=" WS-RM-T(3) WS-RM-T(4).
            STOP RUN.
        END PROGRAM P6-CLUSA-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-RET-FULL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT.
           05 LK-ON PIC 9.
           05 LK-OT PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-ON.
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "2ZZZZZZZZZZZZZZ" TO LK-OUT.
            GOBACK.
        END PROGRAM P6-RET-FULL.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-REF-OPS.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT SUB-IN ASSIGN TO INFILE
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD SUB-IN.
        01 SUB-REC PIC X(10).
        WORKING-STORAGE SECTION.
        01 WS-SUB-UN PIC X(16) VALUE "2EEFFYYYY,MORE".
        LINKAGE SECTION.
        01 LK-GRP.
           88 LK-COND VALUE "2IIJJQQQQ".
           05 LK-N PIC 9.
           05 LK-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-N.
        01 LK-MODE PIC 9.
        PROCEDURE DIVISION USING BY REFERENCE LK-GRP BY VALUE LK-MODE.
            EVALUATE LK-MODE
                WHEN 1
                    MOVE "2AABBXXXXXXXX" TO LK-GRP
                WHEN 2
                    STRING "2CCDDZZZZ" DELIMITED BY SIZE INTO LK-GRP
                WHEN 3
                    UNSTRING WS-SUB-UN DELIMITED BY "," INTO LK-GRP
                WHEN 4
                    OPEN INPUT SUB-IN
                    READ SUB-IN INTO LK-GRP END-READ
                    CLOSE SUB-IN
                WHEN 5
                    SET LK-COND TO TRUE
                WHEN 6
                    CALL "P6-HOP2" USING BY REFERENCE LK-GRP
            END-EVALUATE.
            GOBACK.
        END PROGRAM P6-REF-OPS.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-HOP2.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-G2.
           05 LK-N2 PIC 9.
           05 LK-T2 PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-N2.
        PROCEDURE DIVISION USING BY REFERENCE LK-G2.
            MOVE "2KKLLVVVVVV" TO LK-G2.
            GOBACK.
        END PROGRAM P6-HOP2.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-RM-WIDE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-W PIC X(8).
        PROCEDURE DIVISION USING BY REFERENCE LK-W.
            GOBACK.
        END PROGRAM P6-RM-WIDE.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-RM-OOB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-G.
           05 WS-GN PIC 9 VALUE 2.
           05 WS-GT PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-GN.
        PROCEDURE DIVISION.
            MOVE "Z" TO WS-G(6:1).
            STOP RUN.
        END PROGRAM P6-RM-OOB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-STALE-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT.
           05 LK-ON PIC 9.
           05 LK-OT PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-ON.
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE 2 TO LK-ON.
            MOVE "P1" TO LK-OT(1).
            MOVE "Q2" TO LK-OT(2).
            GOBACK.
        END PROGRAM P6-STALE-RET.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-VIEW-HOST.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-CNT PIC 9.
        01 LK-HOST.
           05 LH-HDR PIC X(2).
           05 LH-SUB.
              10 LHS-N PIC 9.
              10 LHS-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LHS-N.
           05 LH-SIB PIC X(4).
           05 LH-EXT-SUB.
              10 LHE-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-EXT-CNT.
        PROCEDURE DIVISION USING LK-EXT-CNT LK-HOST.
            GOBACK.
        END PROGRAM P6-VIEW-HOST.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    String expected =
        """
        RET=2|ZZZZ|SAFE
        M1=2|AABB|KEEP
        M2=2|CCDD|KEEP
        M3=2|EEFF|KEEP
        M4=2|GGHH|KEEP
        M5=2|IIJJ|KEEP
        M6=2|KKLL|KEEP
        RM-MV=2AXY\s
        RM-ST=2AAPQ
        RM-UN=2AARS
        RM-SLICE=4
        RM-TAIL=3344
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      Path inFile = tempDir.resolve("clusa-in-" + enc.name() + ".dat");
      assertEquals(
          expected,
          runClass(outDir, "P6ClusaMain", enc, Map.of("INFILE", inFile.toString())),
          enc.name());

      try (URLClassLoader cl =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        CblSubprogram refOps =
            (CblSubprogram)
                cl.loadClass("P6RefOps").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        CblSubprogram staleRet =
            (CblSubprogram)
                cl.loadClass("P6StaleRet").getConstructor(CblRuntimeContext.class).newInstance(ctx);

        // Tight RecordView sub-view slice (5 bytes) passed to callee full-group MOVE: clamped, no
        // OOB, sibling preserved.
        Class<?> hostCls = cl.loadClass("P6ViewHost$LkHostView");
        Object host = hostCls.getConstructor(CblEncoding.class).newInstance(enc);
        Object subView = hostCls.getMethod("getLhSub").invoke(host);
        Class<?> subViewCls = subView.getClass();
        subViewCls.getMethod("setLhsN", long.class).invoke(subView, 2L);
        hostCls.getMethod("setLhSib", String.class).invoke(host, "TAIL");
        CblSlice tightSlice = (CblSlice) subViewCls.getMethod("slice").invoke(subView);
        assertEquals(5, tightSlice.length(), enc.name());
        refOps.invoke(new CblArg[] {CblArg.byReference(tightSlice), CblArg.byValue(1L)}, false);
        assertEquals(
            "AA", subViewCls.getMethod("getLhsT", int.class).invoke(subView, 1), enc.name());
        assertEquals(
            "BB", subViewCls.getMethod("getLhsT", int.class).invoke(subView, 2), enc.name());
        assertEquals("TAIL", hostCls.getMethod("getLhSib").invoke(host), enc.name());

        // Subordinate RecordView driven by external ODO: slice() throws UnsupportedOperation.
        Object extSub = hostCls.getMethod("getLhExtSub").invoke(host);
        InvocationTargetException extEx =
            assertThrows(
                InvocationTargetException.class,
                () -> extSub.getClass().getMethod("slice").invoke(extSub),
                enc.name());
        assertTrue(extEx.getCause() instanceof UnsupportedOperationException, enc.name());

        // CALL RETURNING ODO with stale pre-call counter byte ('9' -> would need 19 bytes)
        // succeeds on a 5-byte slice, while 0-byte slice (< minPossibleLength 1) throws.
        byte[] staleBuf = new byte[5];
        enc.encodeAlpha("9XXXX", staleBuf, 0, 5);
        Object retObj =
            staleRet.invoke(new CblArg[] {CblArg.byReference(new CblSlice(staleBuf, 0, 5))}, true);
        assertTrue(retObj instanceof CblSlice, enc.name());
        assertEquals("2P1Q2", enc.decodeAlpha(staleBuf, 0, 5), enc.name());
        assertThrows(
            CblLinkageException.class,
            () ->
                staleRet.invoke(
                    new CblArg[] {CblArg.byReference(new CblSlice(new byte[0], 0, 0))}, true),
            enc.name());

        // Receiving ref-mod past current actual ODO length (6 > active 5, though <= max 9) throws.
        Object oobProg =
            cl.loadClass("P6RmOob").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        InvocationTargetException oobEx =
            assertThrows(
                InvocationTargetException.class,
                () -> oobProg.getClass().getMethod("run").invoke(oobProg),
                enc.name());
        assertTrue(oobEx.getCause() instanceof IndexOutOfBoundsException, enc.name());
      }
    }
  }

  @Test
  void pass7FunctionLengthOnOmittedExternalOdoLinkageFailsFast() throws Exception {
    // F-12: FUNCTION LENGTH on an OMITTED external-ODO LINKAGE group must throw
    // CblLinkageException instead of silently returning 0, while still clamping to slice capacity
    // when bound.
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-LEN-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9 VALUE 2.
        01 WS-REC.
           05 WS-EXT.
              10 WS-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON WS-CNT.
           05 WS-SIB PIC X(4) VALUE "KEEP".
        PROCEDURE DIVISION.
            MOVE "AA" TO WS-T(1).
            MOVE "BB" TO WS-T(2).
            CALL "P7-LEN-SUB" USING BY VALUE 2 BY REFERENCE WS-EXT.
            DISPLAY "SIB=" WS-SIB.
            STOP RUN.
        END PROGRAM P7-LEN-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-LEN-SUB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-L PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-CNT PIC 9.
        01 LK-EXT.
           05 LK-T PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-CNT.
        PROCEDURE DIVISION USING BY VALUE LK-CNT BY REFERENCE LK-EXT.
            MOVE 4 TO LK-CNT.
            COMPUTE WS-L = FUNCTION LENGTH(LK-EXT).
            DISPLAY "LEN=" WS-L.
            GOBACK.
        END PROGRAM P7-LEN-SUB.
        """;
    List<GeneratedJava> units = generateUnits(src);
    Path outDir = compileWithXlintAllWerror(units);
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      // Bound 4-byte slice with LK-CNT expanded to 4 (raw 8 bytes) clamps cleanly to 4.
      assertEquals(
          "LEN=0004\nSIB=KEEP\n", runClass(outDir, "P7LenMain", enc, Map.of()), enc.name());

      // OMITTED external-ODO LINKAGE group must throw CblLinkageException.
      try (URLClassLoader cl =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        CblSubprogram sub =
            (CblSubprogram)
                cl.loadClass("P7LenSub").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        CblLinkageException ex =
            assertThrows(
                CblLinkageException.class,
                () -> sub.invoke(new CblArg[] {CblArg.byValue(3L), CblArg.OMITTED}, false),
                enc.name());
        assertTrue(ex.isPostEntry(), enc.name());
      }
    }
  }

  @Test
  void pass7LinkageOdoNumericSliceBoundsAndSingleSubscriptEval() throws Exception {
    // F-13: Expanding an ODO counter inside a callee past a sibling-followed LINKAGE slice must
    // ignore out-of-bounds numeric and alpha writes without corrupting caller trailing siblings,
    // return zero/empty on out-of-bounds reads without throwing ArrayIndexOutOfBoundsException,
    // and evaluate dynamic LINKAGE subscripts only once per access.
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-BND-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-HDR PIC X(2) VALUE "HD".
           05 WS-SUB.
              10 WS-N PIC 9 VALUE 1.
              10 WS-E OCCURS 0 TO 4 DEPENDING ON WS-N.
                 15 WS-Z  PIC 9(3).
                 15 WS-C5 PIC S9(4) COMP-5.
                 15 WS-C3 PIC S9(3) COMP-3.
                 15 WS-A  PIC X(2).
                 15 WS-F1 USAGE COMP-1.
                 15 WS-F2 USAGE COMP-2.
           05 WS-SIB PIC X(6) VALUE "SIBOK!".
        PROCEDURE DIVISION.
            MOVE 111 TO WS-Z(1).
            MOVE 222 TO WS-C5(1).
            MOVE 333 TO WS-C3(1).
            MOVE "OK" TO WS-A(1).
            MOVE 1.5 TO WS-F1(1).
            MOVE 2.5 TO WS-F2(1).
            CALL "P7-BND-SUB" USING BY REFERENCE WS-SUB.
            DISPLAY "MAIN=" WS-Z(1) "|" WS-C5(1) "|" WS-C3(1) "|" WS-A(1) "|" WS-SIB.
            STOP RUN.
        END PROGRAM P7-BND-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-BND-SUB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I  PIC 9 VALUE 2.
        01 WS-RM PIC X(2) VALUE SPACES.
        01 WS-RZ PIC 9(3) VALUE 999.
        01 WS-R5 PIC S9(4) COMP-5 VALUE 999.
        01 WS-R3 PIC S9(3) COMP-3 VALUE 999.
        01 WS-RA PIC X(2) VALUE "ZZ".
        01 WS-RCALL PIC X VALUE "N".
        01 WS-CCALL PIC X VALUE "N".
        LINKAGE SECTION.
        01 LK-SUB.
           05 LK-N PIC 9.
           05 LK-E OCCURS 0 TO 4 DEPENDING ON LK-N.
              10 LK-Z  PIC 9(3).
              10 LK-C5 PIC S9(4) COMP-5.
              10 LK-C3 PIC S9(3) COMP-3.
              10 LK-A  PIC X(2).
              10 LK-F1 USAGE COMP-1.
              10 LK-F2 USAGE COMP-2.
        PROCEDURE DIVISION USING BY REFERENCE LK-SUB.
            MOVE 4 TO LK-N.
            MOVE 777 TO LK-Z(1).
            MOVE 888 TO LK-C5(1).
            MOVE 444 TO LK-C3(1).
            MOVE "HI" TO LK-A(1).
            MOVE "X" TO LK-A(1)(2:1).
            MOVE LK-A(1)(1:2) TO WS-RM.
            MOVE 999 TO LK-Z(WS-I).
            MOVE 999 TO LK-C5(WS-I).
            MOVE 999 TO LK-C3(WS-I).
            MOVE "NO" TO LK-A(WS-I).
            MOVE 9.5 TO LK-F1(WS-I).
            MOVE 8.5 TO LK-F2(WS-I).
            MOVE 999 TO LK-Z(4).
            MOVE "NO" TO LK-A(4).
            MOVE LK-Z(WS-I) TO WS-RZ.
            MOVE LK-C5(WS-I) TO WS-R5.
            MOVE LK-C3(WS-I) TO WS-R3.
            MOVE LK-A(4) TO WS-RA.
            MOVE "N" TO WS-RCALL.
            CALL "P7-NEED-TWO" USING BY REFERENCE LK-A(4)
                ON EXCEPTION MOVE "Y" TO WS-RCALL
            END-CALL.
            MOVE "N" TO WS-CCALL.
            CALL "P7-NEED-TWO" USING BY CONTENT LK-A(4)
                ON EXCEPTION MOVE "Y" TO WS-CCALL
            END-CALL.
            DISPLAY "SUB=" WS-RM "|" WS-RZ "|" WS-R5 "|" WS-R3 "|[" WS-RA "]|"
                    WS-RCALL WS-CCALL.
            MOVE 1 TO LK-N.
            GOBACK.
        END PROGRAM P7-BND-SUB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-NEED-TWO.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-TWO PIC X(2).
        PROCEDURE DIVISION USING BY REFERENCE LK-TWO.
            MOVE "NO" TO LK-TWO.
            GOBACK.
        END PROGRAM P7-NEED-TWO.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-TIGHT-STR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TALLY PIC 9(2) VALUE 0.
        01 WS-SRC   PIC X(5) VALUE "XY,ZW".
        LINKAGE SECTION.
        01 LK-VAR.
           05 LK-HN PIC 9.
           05 LK-TN PIC 9.
           05 LK-H  PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-HN.
           05 LK-TAIL-GRP.
              10 LK-TT PIC X(2) OCCURS 0 TO 3 DEPENDING ON LK-TN.
        PROCEDURE DIVISION USING BY REFERENCE LK-VAR.
            MOVE 4 TO LK-HN.
            MOVE 0 TO WS-TALLY.
            INSPECT LK-TAIL-GRP TALLYING WS-TALLY FOR ALL "A".
            INSPECT LK-TAIL-GRP REPLACING ALL "A" BY "Z".
            UNSTRING WS-SRC DELIMITED BY "," INTO LK-TAIL-GRP.
            DISPLAY "TIGHT-STR=" WS-TALLY.
            MOVE 1 TO LK-HN.
            GOBACK.
        END PROGRAM P7-TIGHT-STR.
        """;
    List<GeneratedJava> units = generateUnits(src);
    String subSrc = units.get(1).sourceCode();
    // Dynamic LINKAGE alpha/ref-mod accesses must route through single-eval helpers/snapshots.
    assertTrue(subSrc.contains("_cblLinkageAlphaGet("), subSrc);
    assertTrue(subSrc.contains("_cblLinkageRefModGet("), subSrc);
    assertTrue(subSrc.contains("_cblLinkageZonedLong("), subSrc);
    assertTrue(subSrc.contains("_cblLinkageBinLong("), subSrc);
    assertTrue(subSrc.contains("_cblLinkageComp3Dec("), subSrc);

    Path outDir = compileWithXlintAllWerror(units);
    String expected = "SUB=HX|000|0000|000|[  ]|YY\nMAIN=777|0888|444|HX|SIBOK!\n";
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      assertEquals(expected, runClass(outDir, "P7BndMain", enc, Map.of()), enc.name());

      // Tight buffers with no trailing bytes: off > buf.length must still ignore writes, return
      // zero/empty on reads/INSPECT/UNSTRING, and pass a valid 0-length slice to CALL callees.
      try (URLClassLoader cl =
          new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
        CblRuntimeContext ctx =
            CblRuntimeContext.builder()
                .encoding(enc)
                .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                .build();
        CblSubprogram sub =
            (CblSubprogram)
                cl.loadClass("P7BndSub").getConstructor(CblRuntimeContext.class).newInstance(ctx);
        byte[] tight = new byte[22];
        enc.encodeAlpha("1", tight, 0, 1);
        sub.invoke(new CblArg[] {CblArg.byReference(new CblSlice(tight, 0, 22))}, false);

        CblSubprogram tightStr =
            (CblSubprogram)
                cl.loadClass("P7TightStr")
                    .getConstructor(CblRuntimeContext.class)
                    .newInstance(ctx);
        byte[] tightVar = new byte[6];
        enc.encodeAlpha("11AAAB", tightVar, 0, 6);
        tightStr.invoke(new CblArg[] {CblArg.byReference(new CblSlice(tightVar, 0, 6))}, false);
        assertEquals("11AAAB", enc.decodeAlpha(tightVar, 0, 6), enc.name());

        assertEquals(
            "SUB=HX|000|0000|000|[  ]|YY\nTIGHT-STR=00\n",
            baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
            enc.name());
      }
    }
  }

  private Path compileWithXlintAllWerror(List<GeneratedJava> units) throws Exception {
    Path srcDir = Files.createDirectory(tempDir.resolve("xlint-src-" + System.nanoTime()));
    Path outDir = Files.createDirectory(tempDir.resolve("xlint-cls-" + System.nanoTime()));
    List<Path> files = new ArrayList<>(units.size());
    for (GeneratedJava unit : units) {
      Path file = srcDir.resolve(unit.relativeJavaPath());
      Files.createDirectories(file.getParent());
      Files.writeString(file, unit.sourceCode(), StandardCharsets.UTF_8);
      files.add(file);
    }

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "System JavaCompiler required");
    DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
    StringWriter out = new StringWriter();
    boolean ok;
    try (StandardJavaFileManager fm =
        compiler.getStandardFileManager(collector, Locale.ROOT, StandardCharsets.UTF_8)) {
      fm.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(outDir));
      fm.setLocationFromPaths(
          StandardLocation.CLASS_PATH, List.of(RuntimeClasspath.runtimeEntry()));
      Iterable<? extends JavaFileObject> javaUnits = fm.getJavaFileObjectsFromPaths(files);
      List<String> options =
          List.of(
              "--release",
              Integer.toString(JavaSourceCompiler.TARGET_RELEASE),
              "-encoding",
              "UTF-8",
              "-proc:none",
              "-implicit:none",
              "-Xlint:all",
              "-Werror");
      ok = compiler.getTask(out, fm, collector, options, null, javaUnits).call();
    }
    if (!ok) {
      StringBuilder msg = new StringBuilder("javac -Xlint:all -Werror failed:\n").append(out);
      for (Diagnostic<? extends JavaFileObject> d : collector.getDiagnostics()) {
        msg.append(d.getKind())
            .append(" ")
            .append(d.getLineNumber())
            .append(":")
            .append(d.getColumnNumber())
            .append(" ")
            .append(d.getMessage(Locale.ROOT))
            .append('\n');
      }
      for (GeneratedJava unit : units) {
        msg.append("=== ").append(unit.className()).append(" ===\n").append(unit.sourceCode());
      }
      throw new AssertionError(msg.toString());
    }
    return outDir;
  }
}
