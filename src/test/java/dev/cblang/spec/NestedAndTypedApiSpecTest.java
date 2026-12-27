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
import dev.cblang.runtime.call.CblSlice;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.runtime.io.CblConsole;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
final class NestedAndTypedApiSpecTest {
  @TempDir Path tempDir;

  @Test
  void nestedProgramsCommonGlobalAndShadowingWorkEndToEnd() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-COUNTER PIC 9(4) VALUE 10 IS GLOBAL.
        01 G-TAG     PIC X(6) VALUE "INIT" IS GLOBAL.
        01 G-REC IS GLOBAL.
           05 G-CODE PIC X(2) VALUE "OK".
              88 G-IS-OK VALUE "OK".
           05 G-AMT  PIC S9(5)V99 COMP-3 VALUE 12.50.
        01 LOCAL-ONLY PIC X(4) VALUE "HIDE".
        PROCEDURE DIVISION.
            CALL "CHILD-A".
            CALL "CHILD-B".
            DISPLAY "AFTER=" G-COUNTER "|" G-TAG "|" G-CODE "|" G-AMT.
            CANCEL "CHILD-A".
            CALL "CHILD-A".
            DISPLAY "FINAL=" G-COUNTER.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-A.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CALLS PIC 9(2) VALUE 0.
        01 G-TAG    PIC X(6) VALUE "SHADOW".
        PROCEDURE DIVISION.
            ADD 1 TO WS-CALLS.
            ADD 5 TO G-COUNTER.
            DISPLAY "A=" WS-CALLS "|" G-COUNTER "|" G-TAG.
            IF G-IS-OK
                DISPLAY "A-OK"
            END-IF.
            CALL "COMMON-UTIL" USING BY REFERENCE G-COUNTER.
            CALL "GRAND-A".
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. GRAND-A.
        PROCEDURE DIVISION.
            CALL "COMMON-UTIL" USING BY REFERENCE G-COUNTER.
            ADD 100 TO G-AMT.
            DISPLAY "GA=" G-COUNTER "|" G-AMT.
            EXIT PROGRAM.
        END PROGRAM GRAND-A.
        END PROGRAM CHILD-A.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-B.
        PROCEDURE DIVISION.
            MOVE "FROMB" TO G-TAG.
            CALL "COMMON-UTIL" USING BY REFERENCE G-COUNTER.
            DISPLAY "B=" G-COUNTER "|" G-TAG.
            EXIT PROGRAM.
        END PROGRAM CHILD-B.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMMON-UTIL IS COMMON.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING LK-N.
            ADD 1 TO LK-N.
            EXIT PROGRAM.
        END PROGRAM COMMON-UTIL.
        END PROGRAM OUTER.
        """;

    List<GeneratedJava> units = generateBatch("nested.cbl", src, "");
    assertEquals(1, units.size());
    Path classesDir = compileWithXlintAllWerror(units);

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      String output = runMainClass(classesDir, "Outer", enc);
      String expected =
          String.join(
                  "\n",
                  "A=01|0015|SHADOW",
                  "A-OK",
                  "GA=0017|00112.50",
                  "B=0018|FROMB ",
                  "AFTER=0018|FROMB |OK|00112.50",
                  "A=01|0023|SHADOW",
                  "A-OK",
                  "GA=0025|00212.50",
                  "FINAL=0025")
              + "\n";
      assertEquals(expected, output, () -> "Encoding " + enc.name());
    }
  }

  @Test
  void nestedGlobalFdAndInitialRecursiveLifecyclesWork() throws Exception {
    Path dataFile = tempDir.resolve("global-fd.txt");
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FD-HOST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT G-FILE ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS WS-FS.
        DATA DIVISION.
        FILE SECTION.
        FD G-FILE IS GLOBAL.
        01 G-FILE-REC PIC X(12).
        WORKING-STORAGE SECTION.
        01 WS-FS PIC X(2) IS GLOBAL.
        01 WS-INIT-RES PIC 9(4) VALUE 0.
        01 WS-FACT-RES PIC 9(8) VALUE 0.
        PROCEDURE DIVISION.
            OPEN OUTPUT G-FILE.
            CALL "WRITER-SUB".
            CLOSE G-FILE.
            OPEN INPUT G-FILE.
            CALL "READER-SUB".
            CLOSE G-FILE.
            CALL "INIT-SUB" RETURNING WS-INIT-RES.
            DISPLAY "INIT1=" WS-INIT-RES.
            CALL "INIT-SUB" RETURNING WS-INIT-RES.
            DISPLAY "INIT2=" WS-INIT-RES.
            CALL "NEST-FACT" USING BY VALUE 6 BY REFERENCE WS-FACT-RES.
            DISPLAY "FACT6=" WS-FACT-RES.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITER-SUB.
        PROCEDURE DIVISION.
            MOVE "HELLO GLOBAL" TO G-FILE-REC.
            WRITE G-FILE-REC.
            DISPLAY "W-FS=" WS-FS.
            EXIT PROGRAM.
        END PROGRAM WRITER-SUB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. READER-SUB.
        PROCEDURE DIVISION.
            READ G-FILE
                AT END DISPLAY "EOF"
                NOT AT END DISPLAY "READ=" G-FILE-REC
            END-READ.
            EXIT PROGRAM.
        END PROGRAM READER-SUB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-SUB IS INITIAL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-RET PIC 9(4).
        PROCEDURE DIVISION RETURNING LK-RET.
            ADD 1 TO WS-CNT.
            MOVE WS-CNT TO LK-RET.
            EXIT PROGRAM.
        END PROGRAM INIT-SUB.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. NEST-FACT IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-SUB PIC 9(8) VALUE 0.
        01 LS-M1  PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-N   PIC 9(4).
        01 LK-RES PIC 9(8).
        PROCEDURE DIVISION USING BY VALUE LK-N BY REFERENCE LK-RES.
            IF LK-N <= 1
                MOVE 1 TO LK-RES
                EXIT PROGRAM
            END-IF.
            COMPUTE LS-M1 = LK-N - 1.
            CALL "NEST-FACT" USING BY VALUE LS-M1 BY REFERENCE LS-SUB.
            COMPUTE LK-RES = LK-N * LS-SUB.
            EXIT PROGRAM.
        END PROGRAM NEST-FACT.
        END PROGRAM FD-HOST.
        """
            .formatted(dataFile.toString().replace("\\", "\\\\"));

    List<GeneratedJava> units = generateBatch("globalFd.cbl", src, "");
    Path classesDir = compileWithXlintAllWerror(units);
    String output = runMainClass(classesDir, "FdHost", CblEncoding.ASCII);
    assertEquals("W-FS=00\nREAD=HELLO GLOBAL\nINIT1=0001\nINIT2=0001\nFACT6=00000720\n", output);
  }

  @Test
  void typedRecordViewsAndDualCallOverloadsWorkAcrossEncodings() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PAY-CALC.
        DATA DIVISION.
        LINKAGE SECTION.
        01 PAY-REQ.
           05 EMP-NAME   PIC X(10).
           05 EMP-CODE   PIC X(1).
              88 IS-ACTIVE   VALUE "A".
              88 IS-INACTIVE VALUE "I".
              88 IS-KNOWN    VALUE "A" "I".
           05 EMP-HOURS  PIC 9(3).
           05 EMP-RATE   PIC 9(3)V99 COMP-3.
           05 EMP-BONUS  PIC S9(5) COMP.
           05 EMP-FLAGS  PIC 9(2) COMP-5.
           05 EMP-RATIO  COMP-1.
           05 EMP-FACTOR COMP-2.
           05 EMP-ADDR.
              10 CITY    PIC X(8).
              10 GRADE   PIC 9(2).
                 88 SENIOR-GRADE VALUE 5 THRU 9.
           05 EMP-ITEMS OCCURS 3 TIMES.
              10 ITEM-AMT PIC 9(3).
           05 EMP-TAG  PIC X(2) OCCURS 2 TIMES.
        01 PAY-RESP.
           05 TOTAL-PAY   PIC 9(6)V99 COMP-3.
           05 STATUS-TEXT PIC X(6).
        PROCEDURE DIVISION USING PAY-REQ RETURNING PAY-RESP.
            IF PAY-REQ IS OMITTED
                MOVE 0 TO TOTAL-PAY
                MOVE "OMIT  " TO STATUS-TEXT
                EXIT PROGRAM
            END-IF.
            COMPUTE TOTAL-PAY =
                EMP-HOURS * EMP-RATE + EMP-BONUS + ITEM-AMT(1) + ITEM-AMT(2) + ITEM-AMT(3).
            IF IS-ACTIVE
                MOVE "ACTIVE" TO STATUS-TEXT
                MOVE "Z" TO EMP-CODE
            ELSE
                MOVE "OTHER " TO STATUS-TEXT
            END-IF.
            EXIT PROGRAM.
        """;

    List<GeneratedJava> units = generateBatch("payCalc.cbl", src, "com.acme.pay");
    assertEquals(1, units.size());
    Path classesDir = compileWithXlintAllWerror(units);

    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> payClass = cl.loadClass("com.acme.pay.PayCalc");
      Class<?> reqViewClass = cl.loadClass("com.acme.pay.PayCalc$PayReqView");
      Class<?> respViewClass = cl.loadClass("com.acme.pay.PayCalc$PayRespView");
      Class<?> addrViewClass = cl.loadClass("com.acme.pay.PayCalc$PayReqView$EmpAddrView");

      // Both typed call(PayReqView) and raw call(CblSlice) overloads must exist.
      Method typedCall = payClass.getMethod("call", reqViewClass);
      Method rawCall = payClass.getMethod("call", CblSlice.class);
      assertEquals(respViewClass, typedCall.getReturnType());
      assertEquals(CblSlice.class, rawCall.getReturnType());

      for (CblEncoding enc :
          List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        Object payCalc = payClass.getConstructor(CblRuntimeContext.class).newInstance(ctx);

        Object req = reqViewClass.getConstructor(CblEncoding.class).newInstance(enc);
        reqViewClass.getMethod("setEmpName", String.class).invoke(req, "ALICE");
        reqViewClass.getMethod("setIsActive").invoke(req);
        assertTrue((Boolean) reqViewClass.getMethod("isIsActive").invoke(req));
        assertTrue((Boolean) reqViewClass.getMethod("isIsKnown").invoke(req));
        assertFalse((Boolean) reqViewClass.getMethod("isIsInactive").invoke(req));

        reqViewClass.getMethod("setEmpHours", long.class).invoke(req, 40L);
        reqViewClass.getMethod("setEmpRate", BigDecimal.class).invoke(req, new BigDecimal("25.50"));
        reqViewClass.getMethod("setEmpBonus", long.class).invoke(req, -20L);
        reqViewClass.getMethod("setEmpFlags", long.class).invoke(req, 7L);
        reqViewClass.getMethod("setEmpRatio", float.class).invoke(req, 1.5f);
        reqViewClass.getMethod("setEmpFactor", double.class).invoke(req, 2.25d);

        Object addr = reqViewClass.getMethod("getEmpAddr").invoke(req);
        addrViewClass.getMethod("setCity", String.class).invoke(addr, "NYC");
        addrViewClass.getMethod("setGrade", long.class).invoke(addr, 7L);
        assertTrue((Boolean) addrViewClass.getMethod("isSeniorGrade").invoke(addr));
        assertEquals("NYC     ", addrViewClass.getMethod("getCity").invoke(addr));

        Class<?> itemsViewClass = cl.loadClass("com.acme.pay.PayCalc$PayReqView$EmpItemsView");
        Object item1 = reqViewClass.getMethod("getEmpItems", int.class).invoke(req, 1);
        Object item2 = reqViewClass.getMethod("getEmpItems", int.class).invoke(req, 2);
        Object item3 = reqViewClass.getMethod("getEmpItems", int.class).invoke(req, 3);
        itemsViewClass.getMethod("setItemAmt", long.class).invoke(item1, 10L);
        itemsViewClass.getMethod("setItemAmt", long.class).invoke(item2, 20L);
        itemsViewClass.getMethod("setItemAmt", long.class).invoke(item3, 30L);
        assertEquals(20L, itemsViewClass.getMethod("getItemAmt").invoke(item2));
        reqViewClass.getMethod("setEmpTag", int.class, String.class).invoke(req, 1, "AB");
        assertEquals("AB", reqViewClass.getMethod("getEmpTag", int.class).invoke(req, 1));
        InvocationTargetException oob =
            assertThrows(
                InvocationTargetException.class,
                () -> reqViewClass.getMethod("getEmpItems", int.class).invoke(req, 4));
        assertTrue(oob.getCause() instanceof IndexOutOfBoundsException);

        // Zero-copy round-trip through typed call(PayReqView).
        Object resp = typedCall.invoke(payCalc, req);
        assertEquals(
            0,
            new BigDecimal("1060.00")
                .compareTo((BigDecimal) respViewClass.getMethod("getTotalPay").invoke(resp)));
        assertEquals("ACTIVE", respViewClass.getMethod("getStatusText").invoke(resp));
        // Callee mutation aliased directly onto caller's view buffer.
        assertEquals("Z", reqViewClass.getMethod("getEmpCode").invoke(req));

        // Verify wrap(byte[], offset, encoding) validates bounds and shares backing array.
        byte[] rawBytes = (byte[]) reqViewClass.getMethod("bytes").invoke(req);
        byte[] padded = new byte[rawBytes.length + 4];
        System.arraycopy(rawBytes, 0, padded, 4, rawBytes.length);
        Object wrapped =
            reqViewClass
                .getMethod("wrap", byte[].class, int.class, CblEncoding.class)
                .invoke(null, padded, 4, enc);
        assertEquals("ALICE     ", reqViewClass.getMethod("getEmpName").invoke(wrapped));
        assertEquals(
            enc.spaceByte(), ((byte[]) reqViewClass.getMethod("bytes").invoke(wrapped))[4 + 9]);
        InvocationTargetException wrapOob =
            assertThrows(
                InvocationTargetException.class,
                () ->
                    reqViewClass
                        .getMethod("wrap", byte[].class, int.class, CblEncoding.class)
                        .invoke(null, new byte[4], 0, enc));
        assertTrue(wrapOob.getCause() instanceof IndexOutOfBoundsException);

        // Null typed arg lowers to OMITTED.
        Object omitResp = typedCall.invoke(payCalc, new Object[] {null});
        assertEquals("OMIT  ", respViewClass.getMethod("getStatusText").invoke(omitResp));

        // Raw overload works directly on CblSlice.
        CblSlice rawResp = (CblSlice) rawCall.invoke(payCalc, new Object[] {null});
        assertNotNull(rawResp);
        Object wrappedResp =
            respViewClass
                .getMethod("wrap", byte[].class, int.class, CblEncoding.class)
                .invoke(null, rawResp.buf(), rawResp.offset(), enc);
        assertEquals("OMIT  ", respViewClass.getMethod("getStatusText").invoke(wrappedResp));
      }
    }
  }

  @Test
  void callOverloadDeduplicatesIdenticalPrimitiveSignatureAndKeepsMinimalSurface()
      throws Exception {
    String byValSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ADD-TWO.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC 9(4).
        01 LK-B PIC 9(4).
        01 LK-SUM PIC 9(5).
        PROCEDURE DIVISION USING BY VALUE LK-A BY VALUE LK-B RETURNING LK-SUM.
            COMPUTE LK-SUM = LK-A + LK-B.
            EXIT PROGRAM.
        """;
    String minimal =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-ONLY.
        PROCEDURE DIVISION.
            DISPLAY "HELLO".
            STOP RUN.
        """;

    List<GeneratedJava> subUnits = generateBatch("addTwo.cbl", byValSub, "");
    List<GeneratedJava> minUnits = generateBatch("minOnly.cbl", minimal, "");
    assertFalse(minUnits.get(0).sourceCode().contains("call("));
    assertFalse(minUnits.get(0).sourceCode().contains("View"));

    Path classesDir = compileWithXlintAllWerror(List.of(subUnits.get(0), minUnits.get(0)));
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass("AddTwo");
      long callMethodCount =
          Arrays.stream(cls.getDeclaredMethods()).filter(m -> m.getName().equals("call")).count();
      assertEquals(1, callMethodCount);
      Object inst = cls.getConstructor().newInstance();
      assertEquals(42L, cls.getMethod("call", long.class, long.class).invoke(inst, 19L, 23L));
    }
  }

  @Test
  void batchedTopLevelProgramsCompileWithXlintAndCallEachOther() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BATCH-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-MSG PIC X(5) VALUE "WORLD".
        PROCEDURE DIVISION.
            CALL "BATCH-GREET" USING BY REFERENCE WS-MSG.
            DISPLAY WS-MSG.
            STOP RUN.
        END PROGRAM BATCH-MAIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. BATCH-GREET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-MSG PIC X(5).
        PROCEDURE DIVISION USING LK-MSG.
            MOVE "HELLO" TO LK-MSG.
            EXIT PROGRAM.
        END PROGRAM BATCH-GREET.
        """;

    List<GeneratedJava> units = generateBatch("batch.cbl", src, "");
    assertEquals(2, units.size());
    assertEquals("BatchMain", units.get(0).className());
    assertEquals("BatchGreet", units.get(1).className());

    Path classesDir = compileWithXlintAllWerror(units);
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        "BATCH-GREET=BatchGreet\nBATCH-MAIN=BatchMain\n",
        StandardCharsets.UTF_8);
    assertEquals("HELLO\n", runMainClass(classesDir, "BatchMain", CblEncoding.ASCII));
  }

  @Test
  void concurrentRecursiveNestedCallsAreThreadSafe() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CONC-OUTER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RESULT PIC 9(8) VALUE 0.
        PROCEDURE DIVISION.
            CALL "REC-SUM" USING BY VALUE 10 BY REFERENCE WS-RESULT.
            DISPLAY WS-RESULT.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-SUM IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-PREV PIC 9(8) VALUE 0.
        01 LS-M1   PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-N   PIC 9(4).
        01 LK-RES PIC 9(8).
        PROCEDURE DIVISION USING BY VALUE LK-N BY REFERENCE LK-RES.
            IF LK-N <= 0
                MOVE 0 TO LK-RES
                EXIT PROGRAM
            END-IF.
            COMPUTE LS-M1 = LK-N - 1.
            CALL "REC-SUM" USING BY VALUE LS-M1 BY REFERENCE LS-PREV.
            COMPUTE LK-RES = LK-N + LS-PREV.
            EXIT PROGRAM.
        END PROGRAM REC-SUM.
        END PROGRAM CONC-OUTER.
        """;

    List<GeneratedJava> units = generateBatch("concNested.cbl", src, "");
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass("ConcOuter");
      Constructor<?> ctor = cls.getConstructor(CblRuntimeContext.class);
      ExecutorService pool = Executors.newFixedThreadPool(4);
      try {
        List<Future<String>> futures = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
          futures.add(
              pool.submit(() -> {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
                CblRuntimeContext ctx =
                    CblRuntimeContext.builder()
                        .encoding(CblEncoding.ASCII)
                        .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                        .build();
                Object inst = ctor.newInstance(ctx);
                cls.getMethod("run").invoke(inst);
                return baos.toString(StandardCharsets.UTF_8).trim();
              }));
        }
        for (Future<String> f : futures) {
          assertEquals("00000055", f.get());
        }
      } finally {
        pool.shutdownNow();
      }
    }
  }

  @Test
  void globalObjectReferenceUsesOwningProgramRepositoryClass() throws Exception {
    String validSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OBJ-ROOT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-SB USAGE OBJECT REFERENCE J-SB IS GLOBAL.
        01 OUT  PIC X(20) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE J-SB "NEW" RETURNING G-SB.
            CALL "APPENDER".
            CALL "HELPER".
            CALL "SHADOW".
            INVOKE G-SB "toString" RETURNING OUT.
            DISPLAY "SB:" OUT.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. APPENDER.
        PROCEDURE DIVISION.
            INVOKE G-SB "append" USING "NO-REPO".
            GOBACK.
        END PROGRAM APPENDER.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJ IS "java.util.Objects".
        PROCEDURE DIVISION.
            INVOKE J-OBJ "requireNonNull" USING G-SB.
            GOBACK.
        END PROGRAM HELPER.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHADOW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.String".
        PROCEDURE DIVISION.
            INVOKE G-SB "append" USING "-OK".
            GOBACK.
        END PROGRAM SHADOW.
        END PROGRAM OBJ-ROOT.
        """;

    List<GeneratedJava> units = generateBatch("globalObjRef.cbl", validSrc, "");
    Path classesDir = compileWithXlintAllWerror(units);
    assertEquals(
        "SB:NO-REPO-OK          \n", runMainClass(classesDir, "ObjRoot", CblEncoding.ASCII));

    String invalidSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OBJ-ERR.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-SB USAGE OBJECT REFERENCE J-SB IS GLOBAL.
        PROCEDURE DIVISION.
            INVOKE J-SB "NEW" RETURNING G-SB.
            CALL "SHADOW-ERR".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHADOW-ERR.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 L-S USAGE OBJECT REFERENCE J-SB.
        PROCEDURE DIVISION.
            INVOKE J-SB "valueOf" USING 123 RETURNING G-SB.
            SET L-S TO G-SB.
            GOBACK.
        END PROGRAM SHADOW-ERR.
        END PROGRAM OBJ-ERR.
        """;

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("globalObjRefErr.cbl", invalidSrc, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors: " + bag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(
        unit, bag, List.of(), "", null, JavaSourceCompiler.TARGET_RELEASE);
    assertTrue(bag.hasErrors());
    assertTrue(
        bag.errors().stream()
            .anyMatch(d -> d.message().contains("Incompatible INVOKE RETURNING type")),
        () -> "Expected INVOKE RETURNING error, got: " + bag.errors());
    assertTrue(
        bag.errors().stream()
            .anyMatch(d -> d.message().contains("Incompatible OBJECT REFERENCE assignment")),
        () -> "Expected SET assignment error, got: " + bag.errors());
  }

  @Test
  void typedViewHighLowValueLevel88RoundTripsRawBytesAcrossEncodings() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HI-LO-VIEW.
        DATA DIVISION.
        LINKAGE SECTION.
        01 REC.
           05 FLAG   PIC X(1).
              88 IS-HIGH VALUE HIGH-VALUE.
              88 IS-LOW  VALUE LOW-VALUE.
           05 MULTI  PIC X(3).
              88 ALL-HIGH VALUE HIGH-VALUES.
              88 ALL-LOW  VALUE LOW-VALUES.
           05 OP     PIC X(1).
        PROCEDURE DIVISION USING REC.
            EVALUATE OP
                WHEN "H"
                    MOVE HIGH-VALUE TO FLAG
                    MOVE HIGH-VALUES TO MULTI
                WHEN "L"
                    MOVE LOW-VALUE TO FLAG
                    MOVE LOW-VALUES TO MULTI
                WHEN "C"
                    IF IS-HIGH AND ALL-HIGH
                        MOVE "1" TO OP
                    ELSE IF IS-LOW AND ALL-LOW
                        MOVE "2" TO OP
                    ELSE
                        MOVE "0" TO OP
                    END-IF
            END-EVALUATE.
            GOBACK.
        """;

    List<GeneratedJava> units = generateBatch("hiLoView.cbl", src, "");
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass("HiLoView");
      Class<?> viewCls = cl.loadClass("HiLoView$RecView");
      Method call = cls.getMethod("call", viewCls);

      for (CblEncoding enc :
          List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        Object prog = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        Object v = viewCls.getConstructor(CblEncoding.class).newInstance(enc);

        // Java setter writes raw 0xFF / 0x00 and COBOL sees IS-HIGH / ALL-HIGH / IS-LOW / ALL-LOW.
        viewCls.getMethod("setIsHigh").invoke(v);
        viewCls.getMethod("setAllHigh").invoke(v);
        byte[] bytes = (byte[]) viewCls.getMethod("bytes").invoke(v);
        assertEquals((byte) 0xFF, bytes[0], enc.name());
        assertEquals((byte) 0xFF, bytes[1], enc.name());
        assertEquals((byte) 0xFF, bytes[2], enc.name());
        assertEquals((byte) 0xFF, bytes[3], enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsHigh").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isAllHigh").invoke(v), enc.name());
        viewCls.getMethod("setOp", String.class).invoke(v, "C");
        call.invoke(prog, v);
        assertEquals("1", viewCls.getMethod("getOp").invoke(v), enc.name());

        viewCls.getMethod("setIsLow").invoke(v);
        viewCls.getMethod("setAllLow").invoke(v);
        assertEquals((byte) 0x00, bytes[0], enc.name());
        assertEquals((byte) 0x00, bytes[1], enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsLow").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isAllLow").invoke(v), enc.name());
        viewCls.getMethod("setOp", String.class).invoke(v, "C");
        call.invoke(prog, v);
        assertEquals("2", viewCls.getMethod("getOp").invoke(v), enc.name());

        // COBOL MOVE HIGH-VALUE / LOW-VALUE -> Java view predicates return true.
        viewCls.getMethod("setOp", String.class).invoke(v, "H");
        call.invoke(prog, v);
        assertEquals((byte) 0xFF, bytes[0], enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsHigh").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isAllHigh").invoke(v), enc.name());
        assertFalse((Boolean) viewCls.getMethod("isIsLow").invoke(v), enc.name());

        viewCls.getMethod("setOp", String.class).invoke(v, "L");
        call.invoke(prog, v);
        assertEquals((byte) 0x00, bytes[0], enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsLow").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isAllLow").invoke(v), enc.name());
        assertFalse((Boolean) viewCls.getMethod("isIsHigh").invoke(v), enc.name());
      }
    }
  }

  @Test
  void nestedViewNamesAvoidEnclosingProgramAndAncestorCollisions() throws Exception {
    String ancestorCollision =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P01-PROG.
        DATA DIVISION.
        LINKAGE SECTION.
        01 FOO.
           05 BAR.
              10 FOO.
                 15 VAL PIC X(4).
        PROCEDURE DIVISION USING FOO.
            GOBACK.
        """;
    String programCollision =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-VIEW.
        DATA DIVISION.
        LINKAGE SECTION.
        01 ROOT.
           05 SUB.
              10 VAL PIC X(4).
        PROCEDURE DIVISION USING ROOT.
            GOBACK.
        """;

    List<GeneratedJava> u1 = generateBatch("p01.cbl", ancestorCollision, "");
    List<GeneratedJava> u2 = generateBatch("p02.cbl", programCollision, "");
    Path classesDir = compileWithXlintAllWerror(List.of(u1.get(0), u2.get(0)));

    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> fooViewCls = cl.loadClass("P01Prog$FooView");
      Object foo = fooViewCls.getConstructor().newInstance();
      Object bar = fooViewCls.getMethod("getBar").invoke(foo);
      Object innerFoo = bar.getClass().getMethod("getFoo").invoke(bar);
      innerFoo.getClass().getMethod("setVal", String.class).invoke(innerFoo, "ABCD");
      assertEquals("ABCD", innerFoo.getClass().getMethod("getVal").invoke(innerFoo));

      Class<?> rootViewCls = cl.loadClass("SubView$RootView");
      Object root = rootViewCls.getConstructor().newInstance();
      Object sub = rootViewCls.getMethod("getSub").invoke(root);
      sub.getClass().getMethod("setVal", String.class).invoke(sub, "WXYZ");
      assertEquals("WXYZ", sub.getClass().getMethod("getVal").invoke(sub));
    }
  }

  @Test
  void typedViewJustifiedRightLevel88MatchesCobol() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. JUST-VIEW.
        DATA DIVISION.
        LINKAGE SECTION.
        01 REC.
           05 JFLD PIC X(6) JUSTIFIED RIGHT.
              88 IS-AB   VALUE "AB".
              88 IS-OVER VALUE "12345678".
           05 MATCHED PIC X(1).
        PROCEDURE DIVISION USING REC.
            IF IS-AB
                MOVE "A" TO MATCHED
            ELSE IF IS-OVER
                MOVE "O" TO MATCHED
            ELSE
                MOVE "N" TO MATCHED
            END-IF.
            GOBACK.
        """;

    List<GeneratedJava> units = generateBatch("justView.cbl", src, "");
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass("JustView");
      Class<?> viewCls = cl.loadClass("JustView$RecView");
      Method call = cls.getMethod("call", viewCls);

      for (CblEncoding enc :
          List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        Object prog = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        Object v = viewCls.getConstructor(CblEncoding.class).newInstance(enc);

        viewCls.getMethod("setJfld", String.class).invoke(v, "AB");
        assertEquals("    AB", viewCls.getMethod("getJfld").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsAb").invoke(v), enc.name());
        assertFalse((Boolean) viewCls.getMethod("isIsOver").invoke(v), enc.name());
        call.invoke(prog, v);
        assertEquals("A", viewCls.getMethod("getMatched").invoke(v), enc.name());

        viewCls.getMethod("setIsOver").invoke(v);
        assertEquals("345678", viewCls.getMethod("getJfld").invoke(v), enc.name());
        assertTrue((Boolean) viewCls.getMethod("isIsOver").invoke(v), enc.name());
        call.invoke(prog, v);
        assertEquals("O", viewCls.getMethod("getMatched").invoke(v), enc.name());
      }
    }
  }

  @Test
  void typedCallLowersNullNullableByReferenceArgsToOmitted() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NULL-ARGS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 L-DEC PIC S9(5)V99 COMP-3.
        01 L-STR PIC X(5).
        01 L-OBJ USAGE OBJECT REFERENCE J-STR.
        01 L-OUT PIC X(3).
        PROCEDURE DIVISION USING L-DEC L-STR L-OBJ RETURNING L-OUT.
            IF L-DEC IS OMITTED
                MOVE "O" TO L-OUT(1:1)
            ELSE
                MOVE "P" TO L-OUT(1:1)
            END-IF.
            IF L-STR IS OMITTED
                MOVE "O" TO L-OUT(2:1)
            ELSE
                MOVE "P" TO L-OUT(2:1)
            END-IF.
            IF L-OBJ IS OMITTED
                MOVE "O" TO L-OUT(3:1)
            ELSE
                MOVE "P" TO L-OUT(3:1)
            END-IF.
            GOBACK.
        """;

    List<GeneratedJava> units = generateBatch("nullArgs.cbl", src, "");
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass("NullArgs");
      Method typedCall = cls.getMethod("call", BigDecimal.class, String.class, String.class);

      for (CblEncoding enc :
          List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
        CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
        Object prog = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        assertEquals("OOO", typedCall.invoke(prog, null, null, null), enc.name());
        assertEquals(
            "PPP", typedCall.invoke(prog, new BigDecimal("12.34"), "HELLO", "OBJ"), enc.name());
      }
    }
  }

  private List<GeneratedJava> generateBatch(String fileName, String src, String pkg) {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = SourcePreprocessor.preprocess(fileName, src, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors: " + bag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(
            unit, bag, List.of(), pkg, null, JavaSourceCompiler.TARGET_RELEASE);
    assertFalse(bag.hasErrors(), () -> "Semantic errors: " + bag.errors());
    return analyzed.stream().map(a -> JavaCodeGenerator.generate(a, pkg)).toList();
  }

  private String runMainClass(Path classesDir, String fqcn, CblEncoding encoding) throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass(fqcn);
      PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .encoding(encoding)
              .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
              .build();
      Object inst = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cls.getMethod("run").invoke(inst);
    }
    return baos.toString(StandardCharsets.UTF_8);
  }

  @Test
  void phase4RecordViewAndDirectCallRegressions() throws Exception {
    // 1. new <View>() initializes numeric and USAGE INDEX fields to valid zeros / 1 under ASCII
    //    and IBM-1047, including with an internal ODO layout.
    String initViewSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIEW-INIT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 REC.
           05 CNT PIC 9(2) COMP-5.
           05 DISP-N PIC S9(3)V9(2).
           05 COMP-N PIC S9(4) COMP.
           05 COMP3-N PIC S9(5) COMP-3.
           05 COMP1-N USAGE COMP-1.
           05 COMP2-N USAGE COMP-2.
           05 IDX-ITEM USAGE INDEX.
           05 ITEMS OCCURS 1 TO 3 TIMES DEPENDING ON CNT INDEXED BY IX.
              10 ITEM-NUM PIC 9(3).
              10 ITEM-TXT PIC X(2).
        PROCEDURE DIVISION USING REC.
            GOBACK.
        """;

    // 2. RecordView level-88s: NUMERIC_EDITED / BLANK WHEN ZERO, custom ALPHABET THRU + ALSO +
    //    non-NATIVE HIGH-VALUE/LOW-VALUE, and huge COMP-1/COMP-2 VALUE literals.
    String condViewSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COND-VIEW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS CUST.
        SPECIAL-NAMES.
            ALPHABET CUST IS "Z" ALSO "z", "Y" THRU "A".
        DATA DIVISION.
        LINKAGE SECTION.
        01 REC.
           05 ED-AMT PIC Z,ZZ9.99 BLANK WHEN ZERO.
              88 ED-ZERO VALUE 0.
              88 ED-MID VALUE 10.00 THRU 50.00.
           05 CH PIC X.
              88 IS-EQ-Z VALUE "Z".
              88 IS-RNG VALUE "Y" THRU "M".
              88 IS-HI VALUE HIGH-VALUE.
              88 IS-LO VALUE LOW-VALUE.
           05 HUGE-F USAGE COMP-1.
              88 IS-HUGE-F VALUE %s.
           05 HUGE-D USAGE COMP-2.
              88 IS-HUGE-D VALUE %s.
        PROCEDURE DIVISION USING REC.
            GOBACK.
        """
            .formatted("1" + "0".repeat(50), "1" + "0".repeat(400));

    // 3. JUSTIFIED RIGHT elementary BY REFERENCE & BY VALUE typed call(...), sub-view slice()
    //    effective length, and direct call() STOP RUN / mutual recursion handling.
    String justSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. JUST-CALL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REF PIC X(5) JUSTIFIED RIGHT.
        01 LK-VAL PIC X(5) JUSTIFIED RIGHT.
        01 LK-OUT PIC X(10).
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL RETURNING LK-OUT.
            STRING LK-REF LK-VAL DELIMITED BY SIZE INTO LK-OUT.
            GOBACK.
        """;
    String subSliceSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-SLICE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 ROOT.
           05 HDR PIC X(2).
           05 INNER.
              10 CNT PIC 9.
              10 ELEM PIC X(2) OCCURS 1 TO 4 TIMES DEPENDING ON CNT.
        PROCEDURE DIVISION USING ROOT.
            GOBACK.
        """;
    String stopDirectSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STOP-DIRECT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC S9(9) COMP-5.
        01 LK-R PIC S9(9) COMP-5.
        PROCEDURE DIVISION USING BY VALUE LK-N RETURNING LK-R.
            MOVE 99 TO LK-R.
            STOP RUN.
        """;
    String nestedInitSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-INIT.
        PROCEDURE DIVISION.
            CALL "CHILD-INIT".
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-INIT IS INITIAL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC 9 VALUE 1.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM CHILD-INIT.
        END PROGRAM OUTER-INIT.
        """;

    List<GeneratedJava> units = new ArrayList<>();
    units.addAll(generateBatch("view_init.cbl", initViewSrc, ""));
    units.addAll(generateBatch("cond_view.cbl", condViewSrc, ""));
    units.addAll(generateBatch("just_call.cbl", justSrc, ""));
    units.addAll(generateBatch("sub_slice.cbl", subSliceSrc, ""));
    units.addAll(generateBatch("stop_direct.cbl", stopDirectSrc, ""));
    List<GeneratedJava> nestedInitUnits = generateBatch("outer_init.cbl", nestedInitSrc, "");
    units.addAll(nestedInitUnits);

    // Confirm nested IS INITIAL child construction is inside try so _cblNestedActive_ cannot wedge.
    String outerInitCode = nestedInitUnits.getFirst().sourceCode();
    int tryIdx = outerInitCode.indexOf("try {");
    int newChildIdx = outerInitCode.indexOf("new ChildInit(");
    assertTrue(tryIdx >= 0 && newChildIdx > tryIdx, outerInitCode);

    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            NestedAndTypedApiSpecTest.class.getClassLoader())) {
      // 1. Numeric init under ASCII and IBM-1047.
      Class<?> initViewCls = cl.loadClass("ViewInit$RecView");
      for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
        Object v = initViewCls.getConstructor(CblEncoding.class).newInstance(enc);
        assertEquals(0L, initViewCls.getMethod("getCnt").invoke(v), enc.name());
        assertEquals(
            0, BigDecimal.ZERO.compareTo((BigDecimal) initViewCls.getMethod("getDispN").invoke(v)));
        assertEquals(0L, initViewCls.getMethod("getCompN").invoke(v), enc.name());
        assertEquals(
            0,
            BigDecimal.ZERO.compareTo((BigDecimal) initViewCls.getMethod("getComp3N").invoke(v)),
            enc.name());
        assertEquals(0.0f, (Float) initViewCls.getMethod("getComp1N").invoke(v), enc.name());
        assertEquals(0.0d, (Double) initViewCls.getMethod("getComp2N").invoke(v), enc.name());
        assertEquals(1, initViewCls.getMethod("getIdxItem").invoke(v), enc.name());
      }

      // 2. Level-88 NUMERIC_EDITED / BLANK WHEN ZERO / CUSTOM ALPHABET.
      Class<?> condViewCls = cl.loadClass("CondView$RecView");
      Object cv = condViewCls.getConstructor(CblEncoding.class).newInstance(CblEncoding.IBM_1047);
      condViewCls.getMethod("setEdZero").invoke(cv);
      assertEquals("        ", condViewCls.getMethod("getEdAmt").invoke(cv));
      assertTrue((Boolean) condViewCls.getMethod("isEdZero").invoke(cv));
      condViewCls.getMethod("setEdAmt", String.class).invoke(cv, "   25.00");
      assertTrue((Boolean) condViewCls.getMethod("isEdMid").invoke(cv));
      condViewCls.getMethod("setCh", String.class).invoke(cv, "z");
      assertTrue((Boolean) condViewCls.getMethod("isIsEqZ").invoke(cv));
      condViewCls.getMethod("setCh", String.class).invoke(cv, "P");
      assertTrue((Boolean) condViewCls.getMethod("isIsRng").invoke(cv));
      condViewCls.getMethod("setIsHi").invoke(cv);
      assertEquals(
          String.valueOf(CblEncoding.IBM_1047.decodeByte((byte) 0xFF)),
          condViewCls.getMethod("getCh").invoke(cv));
      assertTrue((Boolean) condViewCls.getMethod("isIsHi").invoke(cv));
      condViewCls.getMethod("setIsLo").invoke(cv);
      assertEquals("Z", condViewCls.getMethod("getCh").invoke(cv));
      assertTrue((Boolean) condViewCls.getMethod("isIsLo").invoke(cv));

      // 3. JUSTIFIED RIGHT typed call(...).
      Class<?> justCls = cl.loadClass("JustCall");
      CblRuntimeContext jCtx = CblRuntimeContext.builder().build();
      Object jProg = justCls.getConstructor(CblRuntimeContext.class).newInstance(jCtx);
      String jr =
          (String) justCls.getMethod("call", String.class, String.class).invoke(jProg, "AB", "CD");
      assertEquals("   AB   CD", jr);

      // 4. Sub-view slice() returns effective runtime length; root view slice() keeps maxBytes.
      Class<?> subRootCls = cl.loadClass("SubSlice$RootView");
      Object sr = subRootCls.getConstructor().newInstance();
      CblSlice rootSlice = (CblSlice) subRootCls.getMethod("slice").invoke(sr);
      assertEquals(11, rootSlice.length());
      Object inner = subRootCls.getMethod("getInner").invoke(sr);
      inner.getClass().getMethod("setCnt", long.class).invoke(inner, 2L);
      CblSlice innerSlice = (CblSlice) inner.getClass().getMethod("slice").invoke(inner);
      assertEquals(5, innerSlice.length()); // 1 (CNT) + 2 * 2 (ELEM)

      // 5. Direct Java call() top-level STOP RUN returns primitive default 0L instead of throwing.
      Class<?> stopCls = cl.loadClass("StopDirect");
      CblRuntimeContext sCtx = CblRuntimeContext.builder().build();
      Object sProg = stopCls.getConstructor(CblRuntimeContext.class).newInstance(sCtx);
      assertEquals(0L, stopCls.getMethod("call", long.class).invoke(sProg, 1L));
    }
  }

  @Test
  void pass4RecordViewWiderRedefinesAndFillerOccursFields() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-VIEW-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-SHORT.
           05 LK-CODE PIC X(2).
           05 FILLER OCCURS 2 TIMES.
              10 LK-ITEM PIC X(2).
        01 LK-WIDE REDEFINES LK-SHORT PIC X(12).
        PROCEDURE DIVISION USING LK-SHORT.
            MOVE "OK1122WWWWWW" TO LK-WIDE.
            GOBACK.
        END PROGRAM P4-VIEW-SUB.
        """;
    List<GeneratedJava> units = generateBatch("p4_view.cbl", src, "");
    Path outDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> viewCls = cl.loadClass("P4ViewSub$LkShortView");
      Object view = viewCls.getConstructor().newInstance();
      // Buffer allocated for LkShortView must cover wider 12-byte REDEFINES LK-WIDE.
      byte[] raw = (byte[]) viewCls.getMethod("bytes").invoke(view);
      assertEquals(12, raw.length);
      // Named fields under FILLER OCCURS 2 must be exposed on the RecordView.
      viewCls.getMethod("setLkItem", int.class, String.class).invoke(view, 1, "AA");
      viewCls.getMethod("setLkItem", int.class, String.class).invoke(view, 2, "BB");
      assertEquals("AA", viewCls.getMethod("getLkItem", int.class).invoke(view, 1));
      assertEquals("BB", viewCls.getMethod("getLkItem", int.class).invoke(view, 2));

      // Calling typed call(LkShortView) executes MOVE to 12-byte LK-WIDE without AIOOBE.
      Class<?> progCls = cl.loadClass("P4ViewSub");
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      Object prog = progCls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      progCls.getMethod("call", viewCls).invoke(prog, view);
      assertEquals("OK", viewCls.getMethod("getLkCode").invoke(view));
      assertEquals("11", viewCls.getMethod("getLkItem", int.class).invoke(view, 1));
      assertEquals("22", viewCls.getMethod("getLkItem", int.class).invoke(view, 2));
    }
  }

  @Test
  void pass5NonVisibleNestedCancelWarnsAndCancelsExternalTopLevelProgram() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CANCEL-HOST.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-VAL PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            CALL "CHILD-A".
            CALL "CHILD-B".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-A.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-DUMMY PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            CALL "HIDDEN-TARGET" USING BY REFERENCE WS-DUMMY.
            GOBACK.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. HIDDEN-TARGET.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NEST-CNT PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-NEST-CNT.
            MOVE WS-NEST-CNT TO LK-OUT.
            DISPLAY "NESTED=" LK-OUT.
            GOBACK.
        END PROGRAM HIDDEN-TARGET.
        END PROGRAM CHILD-A.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-B.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-B PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            CALL "HIDDEN-TARGET" USING BY REFERENCE WS-B.
            DISPLAY "B1=" WS-B.
            CALL "HIDDEN-TARGET" USING BY REFERENCE WS-B.
            DISPLAY "B2=" WS-B.
            CANCEL "HIDDEN-TARGET".
            CALL "HIDDEN-TARGET" USING BY REFERENCE WS-B.
            DISPLAY "B3=" WS-B.
            GOBACK.
        END PROGRAM CHILD-B.
        END PROGRAM CANCEL-HOST.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. HIDDEN-TARGET.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-EXT-CNT PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-EXT-CNT.
            MOVE WS-EXT-CNT TO LK-OUT.
            GOBACK.
        END PROGRAM HIDDEN-TARGET.
        """;

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("nested_cancel.cbl", src, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors: " + bag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(
            unit, bag, List.of(), "", null, JavaSourceCompiler.TARGET_RELEASE);
    assertFalse(bag.hasErrors(), () -> "Semantic errors: " + bag.errors());
    assertTrue(
        bag.warnings().stream()
            .anyMatch(d ->
                d.message().contains("HIDDEN-TARGET")
                    && d.message().contains("resolving as external CANCEL")),
        () -> "Expected external CANCEL warning, got: " + bag.warnings());

    List<GeneratedJava> units =
        analyzed.stream().map(a -> JavaCodeGenerator.generate(a, "")).toList();
    Path classesDir = compileWithXlintAllWerror(units);
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        "CANCEL-HOST=CancelHost\nHIDDEN-TARGET=HiddenTarget\n",
        StandardCharsets.UTF_8);

    // CHILD-A calls its private nested HIDDEN-TARGET ("NESTED=01").
    // CHILD-B cannot see CHILD-A's private child, so both CALL and CANCEL resolve to the external
    // top-level HIDDEN-TARGET: count goes 01 -> 02, then CANCEL resets it back to 01.
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      String out = runMainClass(classesDir, "CancelHost", enc).replace("\r\n", "\n");
      assertEquals("NESTED=01\nB1=01\nB2=02\nB3=01\n", out, enc.name());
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
