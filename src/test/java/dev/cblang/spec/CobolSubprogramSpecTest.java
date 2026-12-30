package dev.cblang.spec;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.CompileResult;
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
import dev.cblang.runtime.call.CblCallException;
import dev.cblang.runtime.call.CblLinkageException;
import dev.cblang.runtime.call.CblObjectRef;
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
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** End-to-end COBOL subprogram and CALL conformance tests (Phase 4 Milestone 4.2). */
@Tag("spec")
class CobolSubprogramSpecTest {

  @TempDir Path tempDir;

  private String compileAndRun(
      String entryProgramId, Map<String, String> cobolPrograms, CblEncoding encoding)
      throws Exception {
    List<GeneratedJava> generated = new ArrayList<>();
    StringBuilder index = new StringBuilder();
    for (Map.Entry<String, String> entry : cobolPrograms.entrySet()) {
      String src = entry.getValue();
      DiagnosticBag diags = new DiagnosticBag();
      PreprocessedSource pp =
          SourcePreprocessor.preprocess(entry.getKey() + ".cbl", src, SourceFormat.FREE, diags);
      assertFalse(
          diags.hasErrors(),
          () -> "Preprocess errors in " + entry.getKey() + ": " + diags.errors());
      List<Token> tokens = Lexer.tokenize(pp, diags);
      assertFalse(
          diags.hasErrors(), () -> "Lex errors in " + entry.getKey() + ": " + diags.errors());
      var ast = Parser.parse(tokens, diags);
      assertFalse(
          diags.hasErrors(), () -> "Parse errors in " + entry.getKey() + ": " + diags.errors());
      AnalyzedProgram analyzed = SemanticAnalyzer.analyze(ast, diags);
      assertFalse(
          diags.hasErrors(), () -> "Semantic errors in " + entry.getKey() + ": " + diags.errors());
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      generated.add(gen);
      index
          .append(ast.programId().trim().toUpperCase(Locale.ROOT))
          .append('=')
          .append(gen.fqcn())
          .append('\n');
    }

    Path classesDir = Files.createDirectory(tempDir.resolve("classes-" + System.nanoTime()));
    CompileResult cr = JavaSourceCompiler.compile(generated, classesDir, List.of());
    assertTrue(cr.success(), () -> "Java compile failed: " + cr.diagnostics());

    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(metaDir.resolve("programs"), index.toString(), StandardCharsets.UTF_8);

    String entryClass = null;
    for (String line : index.toString().split("\n")) {
      if (line.startsWith(entryProgramId.toUpperCase(Locale.ROOT) + "=")) {
        entryClass = line.substring(line.indexOf('=') + 1);
      }
    }
    assertNotNull(entryClass, "Entry program not found: " + entryProgramId);

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
    CblConsole console = new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps);
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(encoding).console(console).build();

    URL[] urls =
        new URL[] {classesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()};
    try (URLClassLoader loader =
        new URLClassLoader(urls, CblRuntimeContext.class.getClassLoader())) {
      Class<?> cls = loader.loadClass(entryClass);
      Constructor<?> ctor = cls.getConstructor(CblRuntimeContext.class);
      Object instance = ctor.newInstance(ctx);
      cls.getMethod("run").invoke(instance);
    }
    return baos.toString(StandardCharsets.UTF_8);
  }

  @Test
  void byReferenceAliasingByContentIsolationAndByValue() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-CALLER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NUM       PIC 9(4) VALUE 10.
        01 WS-TXT       PIC X(6) VALUE "HELLO ".
        01 WS-COPY      PIC X(6) VALUE "SAFE  ".
        01 WS-RET       PIC 9(4) VALUE 0.
        01 WS-PROG      PIC X(12) VALUE "  SUB-ARG   ".
        PROCEDURE DIVISION.
            CALL WS-PROG USING BY REFERENCE WS-NUM WS-TXT
                               BY CONTENT WS-COPY
                               BY VALUE 5
                         RETURNING WS-RET
            END-CALL.
            DISPLAY WS-NUM "|" WS-TXT "|" WS-COPY "|" WS-RET.
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-ARG.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-NUM       PIC 9(4).
        01 LK-TXT       PIC X(6).
        01 LK-COPY      PIC X(6).
        01 LK-VAL       PIC 9(4).
        01 LK-RET       PIC 9(4).
        PROCEDURE DIVISION USING LK-NUM LK-TXT LK-COPY BY VALUE LK-VAL RETURNING LK-RET.
            ADD LK-VAL TO LK-NUM.
            MOVE "WORLD!" TO LK-TXT.
            MOVE "DIRTY!" TO LK-COPY.
            COMPUTE LK-RET = LK-NUM + LK-VAL.
            GOBACK.
        """;
    String out = compileAndRun("MAIN-CALLER", Map.of("main", main, "sub", sub), CblEncoding.ASCII);
    assertEquals("0015|WORLD!|SAFE  |0020\n", out);
  }

  @Test
  void omittedParameterAndExceptionOverflowHandlers() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-OPT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OUT       PIC X(10) VALUE SPACES.
        01 WS-STATUS    PIC X(4) VALUE SPACES.
        PROCEDURE DIVISION.
            CALL "SUB-OPT" USING BY REFERENCE OMITTED WS-OUT
            END-CALL.
            DISPLAY "A=" WS-OUT.
            CALL "NO-SUCH-PGM"
                ON EXCEPTION MOVE "ERR1" TO WS-STATUS
                NOT ON EXCEPTION MOVE "OK1 " TO WS-STATUS
            END-CALL.
            DISPLAY "B=" WS-STATUS.
            CALL "NO-SUCH-PGM"
                ON OVERFLOW MOVE "OVF1" TO WS-STATUS
                NOT ON OVERFLOW MOVE "OK2 " TO WS-STATUS
            END-CALL.
            DISPLAY "C=" WS-STATUS.
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-OPT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-MAYBE     PIC X(10).
        01 LK-OUT       PIC X(10).
        PROCEDURE DIVISION USING LK-MAYBE LK-OUT.
            IF LK-MAYBE IS OMITTED
                MOVE "MISSING" TO LK-OUT
            ELSE
                MOVE LK-MAYBE TO LK-OUT
            END-IF.
            EXIT PROGRAM.
        """;
    String out = compileAndRun("MAIN-OPT", Map.of("main", main, "sub", sub), CblEncoding.ASCII);
    assertEquals("A=MISSING   \nB=ERR1\nC=OVF1\n", out);
  }

  @Test
  void cancelResetsWorkingStorageAndInitialResetsEveryCall() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-LIFE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-VAL       PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
            CALL "SUB-DEF" USING BY REFERENCE WS-VAL.
            DISPLAY "D1=" WS-VAL.
            CALL "SUB-DEF" USING BY REFERENCE WS-VAL.
            DISPLAY "D2=" WS-VAL.
            CANCEL "SUB-DEF".
            CALL "SUB-DEF" USING BY REFERENCE WS-VAL.
            DISPLAY "D3=" WS-VAL.
            CALL "SUB-INIT" USING BY REFERENCE WS-VAL.
            DISPLAY "I1=" WS-VAL.
            CALL "SUB-INIT" USING BY REFERENCE WS-VAL.
            DISPLAY "I2=" WS-VAL.
            STOP RUN.
        """;
    String subDef =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-DEF.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT       PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT       PIC 9(4).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-CNT.
            MOVE WS-CNT TO LK-OUT.
            EXIT PROGRAM.
        """;
    String subInit =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-INIT IS INITIAL PROGRAM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT       PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT       PIC 9(4).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-CNT.
            MOVE WS-CNT TO LK-OUT.
            EXIT PROGRAM.
        """;
    String out =
        compileAndRun(
            "MAIN-LIFE",
            Map.of("main", main, "subdef", subDef, "subinit", subInit),
            CblEncoding.ASCII);
    assertEquals("D1=0001\nD2=0002\nD3=0001\nI1=0001\nI2=0001\n", out);
  }

  @Test
  void recursiveFactorialWithLocalStorageAndEbcdicSubprogramCall() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-REC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N         PIC 9(4) VALUE 5.
        01 WS-RES       PIC 9(6) VALUE 0.
        01 WS-MSG       PIC X(8) VALUE SPACES.
        PROCEDURE DIVISION.
            CALL "FACT" USING BY VALUE WS-N BY REFERENCE WS-RES.
            CALL "GREET" USING BY REFERENCE WS-MSG.
            DISPLAY WS-RES "|" WS-MSG.
            STOP RUN.
        """;
    String fact =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FACT IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-SUB       PIC 9(6) VALUE 0.
        01 LS-N-MINUS1  PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-N         PIC 9(4).
        01 LK-RES       PIC 9(6).
        PROCEDURE DIVISION USING BY VALUE LK-N BY REFERENCE LK-RES.
            IF LK-N <= 1
                MOVE 1 TO LK-RES
                GOBACK
            END-IF.
            COMPUTE LS-N-MINUS1 = LK-N - 1.
            CALL "FACT" USING BY VALUE LS-N-MINUS1 BY REFERENCE LS-SUB.
            COMPUTE LK-RES = LK-N * LS-SUB.
            GOBACK.
        """;
    String greet =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GREET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-MSG       PIC X(8).
        PROCEDURE DIVISION USING LK-MSG.
            MOVE "IBM1047" TO LK-MSG.
            EXIT PROGRAM.
        """;
    String out =
        compileAndRun(
            "MAIN-REC", Map.of("main", main, "fact", fact, "greet", greet), CblEncoding.IBM_1047);
    assertEquals("000120|IBM1047 \n", out);
  }

  @Test
  void exitProgramIsNoOpInMainProgram() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-EXIT.
        PROCEDURE DIVISION.
            DISPLAY "BEFORE".
            EXIT PROGRAM.
            DISPLAY "AFTER".
            STOP RUN.
        """;
    String out = compileAndRun("MAIN-EXIT", Map.of("main", main), CblEncoding.ASCII);
    assertEquals("BEFORE\nAFTER\n", out);
  }

  @Test
  void objectReferenceByReferenceMutatesCallerSlot() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-OBJ.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ OBJECT REFERENCE JSTRING.
        01 WS-OUT PIC X(10) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE JSTRING "NEW" USING "FIRST" RETURNING WS-OBJ.
            CALL "SUB-OBJ" USING BY REFERENCE WS-OBJ.
            INVOKE WS-OBJ "toString" RETURNING WS-OUT.
            DISPLAY WS-OUT.
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-OBJ.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OBJ OBJECT REFERENCE JSTRING.
        PROCEDURE DIVISION USING LK-OBJ.
            INVOKE JSTRING "NEW" USING "SECOND" RETURNING LK-OBJ.
            EXIT PROGRAM.
        """;
    String out = compileAndRun("MAIN-OBJ", Map.of("main", main, "sub", sub), CblEncoding.ASCII);
    assertEquals("SECOND    \n", out);
  }

  @Test
  void omittedAccessInsideCalleePropagatesLinkageExceptionPastOnException() {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-OMIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STATUS PIC X(6) VALUE "NONE  ".
        PROCEDURE DIVISION.
            CALL "SUB-BOOM" USING BY REFERENCE OMITTED
                ON EXCEPTION MOVE "CAUGHT" TO WS-STATUS
            END-CALL.
            DISPLAY WS-STATUS.
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-BOOM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-BAD PIC X(4).
        PROCEDURE DIVISION USING LK-BAD.
            MOVE "NOPE" TO LK-BAD.
            EXIT PROGRAM.
        """;
    InvocationTargetException ite =
        assertThrows(
            InvocationTargetException.class,
            () ->
                compileAndRun("MAIN-OMIT", Map.of("main", main, "sub", sub), CblEncoding.ASCII));
    CblLinkageException ex = assertInstanceOf(CblLinkageException.class, ite.getCause());
    assertTrue(ex.isPostEntry());
  }

  @Test
  void stopRunClosesCalleeOpenFilesAndFlushesOutput() throws Exception {
    Path outFile = tempDir.resolve("callee-out.txt");
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-CLOSE.
        PROCEDURE DIVISION.
            CALL "SUB-WRITER".
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-WRITER.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OUT-F ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD OUT-F.
        01 OUT-REC PIC X(8).
        LINKAGE SECTION.
        01 LK-UNUSED PIC X.
        PROCEDURE DIVISION.
            OPEN OUTPUT OUT-F.
            MOVE "FLUSHED!" TO OUT-REC.
            WRITE OUT-REC.
            EXIT PROGRAM.
        """
            .formatted(outFile.toAbsolutePath().toString().replace("\\", "\\\\"));
    compileAndRun("MAIN-CLOSE", Map.of("main", main, "sub", sub), CblEncoding.ASCII);
    assertEquals("FLUSHED!\n", Files.readString(outFile, StandardCharsets.UTF_8));
  }

  @Test
  void stopRunUnwindsCallerFromFlatDispatcherAndMinimalSubprograms() throws Exception {
    // 1. Minimal FLAT subprogram STOP RUN unwinds caller without running NOT ON EXCEPTION.
    String callerMin =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STOP-CALLER.
        PROCEDURE DIVISION.
            CALL "BOOM-STOP"
                ON EXCEPTION DISPLAY "SWALLOWED-BAD"
                NOT ON EXCEPTION DISPLAY "NOT-EX-BAD"
            END-CALL.
            DISPLAY "AFTER-BAD".
            STOP RUN RETURNING 1.
        """;
    String minBoom =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BOOM-STOP.
        PROCEDURE DIVISION.
            DISPLAY "BOOM-STOP".
            STOP RUN RETURNING 42.
            DISPLAY "UNREACHABLE".
        """;
    assertEquals(
        "BOOM-STOP\n",
        compileAndRun(
            "STOP-CALLER", Map.of("caller", callerMin, "boom", minBoom), CblEncoding.ASCII));

    // 2. DISPATCHER CblSubprogram STOP RUN unwinds caller.
    String callerDisp =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DISP-CALLER.
        PROCEDURE DIVISION.
            CALL "DISP-STOP"
                NOT ON EXCEPTION DISPLAY "NOT-EX-BAD"
            END-CALL.
            DISPLAY "AFTER-BAD".
        """;
    String dispStop =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DISP-STOP.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-X PIC 9 VALUE 1.
        PROCEDURE DIVISION.
        P-START.
            GO TO P-STOP.
        P-STOP.
            DISPLAY "DISP-STOP".
            STOP RUN RETURNING 7.
        """;
    assertEquals(
        "DISP-STOP\n",
        compileAndRun(
            "DISP-CALLER", Map.of("caller", callerDisp, "sub", dispStop), CblEncoding.ASCII));

    // 3. Minimal subprogram with EXIT PROGRAM stops execution cleanly.
    String exitCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXIT-CALLER.
        PROCEDURE DIVISION.
            CALL "EXIT-MIN".
            DISPLAY "DONE".
        """;
    String exitMin =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXIT-MIN.
        PROCEDURE DIVISION.
            DISPLAY "BEFORE".
            EXIT PROGRAM.
            DISPLAY "AFTER-BAD".
        """;
    assertEquals(
        "BEFORE\nDONE\n",
        compileAndRun(
            "EXIT-CALLER", Map.of("caller", exitCaller, "sub", exitMin), CblEncoding.ASCII));
  }

  @Test
  void minimalDefaultFileSubprogramKeepsFileOpenAcrossCalls() throws Exception {
    Path outFile = tempDir.resolve("keep-open.txt");
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-FILE-KEEP.
        PROCEDURE DIVISION.
            CALL "FILE-SUB".
            CALL "FILE-SUB".
            CANCEL "FILE-SUB".
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FILE-SUB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OUT-F ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD OUT-F.
        01 OUT-REC PIC X(5).
        WORKING-STORAGE SECTION.
        01 WS-OPEN PIC 9 VALUE 0.
        PROCEDURE DIVISION.
            IF WS-OPEN = 0
                OPEN OUTPUT OUT-F
                MOVE 1 TO WS-OPEN
            END-IF.
            MOVE "HELLO" TO OUT-REC.
            WRITE OUT-REC.
        """
            .formatted(outFile.toAbsolutePath().toString().replace("\\", "\\\\"));
    compileAndRun("MAIN-FILE-KEEP", Map.of("main", main, "sub", sub), CblEncoding.ASCII);
    assertEquals("HELLO\nHELLO\n", Files.readString(outFile, StandardCharsets.UTF_8));
  }

  @Test
  void recursiveFrameIndexAndPlainRefModAndTopLevelRegistration() throws Exception {
    String recIdx =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-IDX IS RECURSIVE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LVL PIC 9(2) VALUE 0.
        LOCAL-STORAGE SECTION.
        01 LS-MY PIC 9(2) VALUE 0.
        01 LS-SRC PIC X(3) VALUE "A,B".
        01 LS-DST PIC X(4) VALUE "XXXX".
        01 LS-TBL.
           05 LS-EL PIC X(2) OCCURS 3 TIMES INDEXED BY LS-IX.
        PROCEDURE DIVISION.
            ADD 1 TO WS-LVL.
            MOVE WS-LVL TO LS-MY.
            SET LS-IX TO 1.
            PERFORM VARYING LS-IX FROM 1 BY 1 UNTIL LS-IX > 3
                MOVE "OK" TO LS-EL(LS-IX)
            END-PERFORM.
            UNSTRING LS-SRC DELIMITED BY "," INTO LS-DST(1:1).
            DISPLAY "LVL=" LS-MY " D=" LS-DST.
            IF LS-MY < 2
                CALL "REC-IDX"
            END-IF.
            GOBACK.
        """;
    assertEquals(
        "LVL=01 D=AXXX\nLVL=02 D=AXXX\n",
        compileAndRun("REC-IDX", Map.of("rec", recIdx), CblEncoding.ASCII));

    String selfDef =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SELF-DEF.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9(2) VALUE 0.
        LOCAL-STORAGE SECTION.
        01 LS-DUMMY PIC X VALUE SPACE.
        PROCEDURE DIVISION.
            ADD 1 TO WS-CNT.
            DISPLAY "CNT=" WS-CNT.
            CALL "SELF-DEF"
                ON EXCEPTION DISPLAY "CAUGHT-FIRST"
            END-CALL.
            STOP RUN.
        """;
    assertEquals(
        "CNT=01\nCAUGHT-FIRST\n",
        compileAndRun("SELF-DEF", Map.of("self", selfDef), CblEncoding.ASCII));
  }

  @Test
  void byContentPlainNumericLiteralsBigDecimalByValueAndExprs() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-NUM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-DISP  PIC 9(4) VALUE 42.
        01 WS-C3    PIC S9(5) COMP-3 VALUE 123.
        01 WS-AMT   PIC 9(4)V99 VALUE 123.45.
        01 WS-A     PIC 9(2) VALUE 3.
        01 WS-B     PIC 9(2) VALUE 4.
        01 WS-STR   PIC X(8) VALUE "AABBCCDD".
        01 WS-EXPR  PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
            CALL "NUM-SUB" USING BY CONTENT WS-DISP WS-C3 42
                                 BY VALUE WS-AMT
                                 BY VALUE (WS-A + WS-B * 2)
                                 BY REFERENCE WS-STR(3:4).
            DISPLAY "CALLER=" WS-DISP "|" WS-C3 "|" WS-STR.
            STOP RUN.
        """;
    String sub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NUM-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-DISP  PIC 9(4).
        01 LK-C3    PIC S9(5) COMP-3.
        01 LK-LIT   PIC 9(4).
        01 LK-AMT   PIC 9(4)V99.
        01 LK-EXPR  PIC 9(4).
        01 LK-SLICE PIC X(4).
        PROCEDURE DIVISION USING LK-DISP LK-C3 LK-LIT
                                 BY VALUE LK-AMT LK-EXPR
                                 BY REFERENCE LK-SLICE.
            ADD 10 TO LK-DISP.
            ADD 10 TO LK-C3.
            MOVE "ZZZZ" TO LK-SLICE.
            DISPLAY "SUB=" LK-DISP "|" LK-C3 "|" LK-LIT "|" LK-AMT "|" LK-EXPR.
            EXIT PROGRAM.
        """;
    assertEquals(
        "SUB=0052|00133|0042|0123.45|0011\nCALLER=0042|00123|AAZZZZDD\n",
        compileAndRun("MAIN-NUM", Map.of("main", main, "sub", sub), CblEncoding.IBM_1047));
  }

  @Test
  void exitPerformInsideCallAndNestedOnException() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-NEST.
        PROCEDURE DIVISION.
            PERFORM 3 TIMES
                CALL "NO-PGM-1"
                    ON EXCEPTION
                        CALL "NO-PGM-2"
                            ON EXCEPTION
                                CALL "NO-PGM-3"
                                    ON EXCEPTION
                                        DISPLAY "NESTED-EX"
                                        EXIT PERFORM
                                END-CALL
                        END-CALL
                END-CALL
                DISPLAY "SHOULD-NOT-PRINT"
            END-PERFORM.
            DISPLAY "DONE".
            STOP RUN.
        """;
    assertEquals(
        "NESTED-EX\nDONE\n", compileAndRun("MAIN-NEST", Map.of("main", main), CblEncoding.ASCII));
  }

  @Test
  void minimalGobackSubprogramReturnsToCallerAcrossFlatAndDispatcher() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-GB.
        PROCEDURE DIVISION.
            CALL "MIN-FLAT".
            DISPLAY "AFTER-FLAT".
            CALL "MIN-DISP".
            DISPLAY "AFTER-DISP".
            STOP RUN.
        """;
    String minFlat =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-FLAT.
        PROCEDURE DIVISION.
            DISPLAY "IN-FLAT".
            GOBACK.
        """;
    String minDisp =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-DISP.
        PROCEDURE DIVISION.
        P1.
            DISPLAY "IN-DISP".
            GO TO P2.
        P2.
            GOBACK.
        """;
    assertEquals(
        "IN-FLAT\nAFTER-FLAT\nIN-DISP\nAFTER-DISP\n",
        compileAndRun(
            "MAIN-GB", Map.of("main", main, "flat", minFlat, "disp", minDisp), CblEncoding.ASCII));

    // Also verify no dead CblStopRun check is emitted after GOBACK in non-STRUCTURED subprograms.
    String subGoback =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-GB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC X.
        PROCEDURE DIVISION USING LK-X.
            GOBACK.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    List<Token> tokens =
        Lexer.tokenize(
            SourcePreprocessor.preprocess("sub_gb.cbl", subGoback, SourceFormat.FREE, bag), bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(Parser.parse(tokens, bag), bag);
    assertFalse(bag.hasErrors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertFalse(gen.sourceCode().contains("throw CblStopRun.INSTANCE;"), gen::sourceCode);
  }

  @Test
  void callByContentRefModAndContentLiteralToValueAndFunctionsZeroIndex() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-ARGS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-PART PIC X(6) VALUE "ABCDEF".
        01 WS-NUM PIC 9(6) VALUE 123456.
        01 WS-STR PIC X(5) VALUE "HELLO".
        01 WS-TBL.
           05 WS-E PIC X(2) OCCURS 4 TIMES INDEXED BY IX.
        PROCEDURE DIVISION.
            CALL "SLICE3" USING BY CONTENT WS-REC(2:3).
            CALL "SLICE3" USING BY CONTENT WS-NUM(2:3).
            DISPLAY "CALLER=" WS-REC "|" WS-NUM.
            CALL "VAL4" USING BY CONTENT 42.
            CALL "VAL4" USING BY CONTENT ZERO.
            CALL "VAL4" USING BY VALUE FUNCTION LENGTH(WS-STR).
            CALL "VAL4" USING BY VALUE ZERO.
            CALL "VAL4" USING BY VALUE ZEROES.
            SET IX TO 3.
            CALL "VAL4" USING BY VALUE IX.
            STOP RUN.
        """;
    String slice3 =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SLICE3.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-S PIC X(3).
        PROCEDURE DIVISION USING LK-S.
            DISPLAY "S=[" LK-S "]".
            MOVE "ZZZ" TO LK-S.
            EXIT PROGRAM.
        """;
    String val4 =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAL4.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-N.
            DISPLAY "V=" LK-N.
            EXIT PROGRAM.
        """;
    assertEquals(
        "S=[BCD]\nS=[234]\nCALLER=ABCDEF|123456\nV=0042\nV=0000\nV=0005\nV=0000\nV=0000\nV=0003\n",
        compileAndRun(
            "MAIN-ARGS",
            Map.of("main", main, "slice3", slice3, "val4", val4),
            CblEncoding.IBM_1047));

    // Direct Java BigInteger BY VALUE and BY CONTENT dispatch.
    Path outDir = tempDir.resolve("bigint-out");
    Files.createDirectories(outDir);
    String bigSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BIG-VAL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-B PIC 9(18).
        PROCEDURE DIVISION USING BY VALUE LK-B.
            DISPLAY "BIG=" LK-B.
            EXIT PROGRAM.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("big.cbl", bigSub, SourceFormat.FREE, bag), bag),
                bag),
            bag);
    assertFalse(bag.hasErrors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    CompileResult cr = JavaSourceCompiler.compile(List.of(gen), outDir, List.of());
    assertTrue(cr.success(), () -> cr.diagnostics().toString());
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(out, true, StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            CblRuntimeContext.class.getClassLoader())) {
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .console(new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps))
              .build();
      CblSubprogram sub =
          (CblSubprogram)
              loader.loadClass(gen.fqcn()).getConstructor(CblRuntimeContext.class).newInstance(ctx);
      sub.invoke(new CblArg[] {CblArg.byValue(new BigInteger("123456789012345678"))}, false);
      sub.invoke(new CblArg[] {CblArg.byContentValue(new BigInteger("987654321098765432"))}, false);
    }
    assertEquals(
        "BIG=123456789012345678\nBIG=987654321098765432\n", out.toString(StandardCharsets.UTF_8));
  }

  @Test
  void minimalDefaultMainRegistersSelfAndRecursiveLinkageIndexIsFrameIsolated() throws Exception {
    // 1. Minimal DEFAULT main with CALL catches recursion on first self-call.
    String selfRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEF-MAIN.
        PROCEDURE DIVISION.
            DISPLAY "ENTER".
            CALL "DEF-MAIN"
                ON EXCEPTION DISPLAY "CAUGHT-REC"
            END-CALL.
            STOP RUN.
        """;
    assertEquals(
        "ENTER\nCAUGHT-REC\n",
        compileAndRun("DEF-MAIN", Map.of("main", selfRec), CblEncoding.ASCII));

    // 2. Callee cannot CANCEL active minimal DEFAULT main; post-entry CblCallException
    //    propagates out past caller's ON EXCEPTION.
    String mainCancel =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAN-MAIN.
        PROCEDURE DIVISION.
            CALL "TRY-CAN"
                ON EXCEPTION DISPLAY "CANCEL-BLOCKED-BAD"
            END-CALL.
            STOP RUN.
        """;
    String tryCan =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TRY-CAN.
        PROCEDURE DIVISION.
            CANCEL "CAN-MAIN".
            DISPLAY "CANCEL-OK-BAD".
            EXIT PROGRAM.
        """;
    InvocationTargetException cancelIte =
        assertThrows(
            InvocationTargetException.class,
            () ->
                compileAndRun(
                    "CAN-MAIN",
                    Map.of("main", mainCancel, "tryCan", tryCan),
                    CblEncoding.ASCII));
    CblCallException cancelEx = assertInstanceOf(CblCallException.class, cancelIte.getCause());
    assertTrue(cancelEx.isPostEntry());

    // 3. IS RECURSIVE LINKAGE SECTION table INDEXED BY index is isolated per _Frame.
    String recMain =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-DRV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TAB.
           05 WS-ITEM PIC X(2) OCCURS 3 TIMES.
        01 WS-DEPTH PIC 9(2) VALUE 1.
        PROCEDURE DIVISION.
            MOVE "AA" TO WS-ITEM(1).
            MOVE "BB" TO WS-ITEM(2).
            MOVE "CC" TO WS-ITEM(3).
            CALL "REC-LK" USING WS-TAB WS-DEPTH.
            STOP RUN.
        """;
    String recLk =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-LK IS RECURSIVE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NEXT PIC 9(2).
        LINKAGE SECTION.
        01 LK-TAB.
           05 LK-ITEM PIC X(2) OCCURS 3 TIMES INDEXED BY LK-IX.
        01 LK-DEPTH PIC 9(2).
        PROCEDURE DIVISION USING LK-TAB LK-DEPTH.
            SET LK-IX TO LK-DEPTH.
            IF LK-DEPTH < 3
                COMPUTE WS-NEXT = LK-DEPTH + 1
                CALL "REC-LK" USING LK-TAB BY CONTENT WS-NEXT
            END-IF.
            DISPLAY "D=" LK-DEPTH " V=" LK-ITEM(LK-IX).
            GOBACK.
        """;
    assertEquals(
        "D=03 V=CC\nD=02 V=BB\nD=01 V=AA\n",
        compileAndRun("REC-DRV", Map.of("main", recMain, "recLk", recLk), CblEncoding.ASCII));
  }

  @Test
  void byContentIndexNameAndFunctionsAndBigIntegerReturning() throws Exception {
    String main =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-CNT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL.
           05 WS-EL PIC X(2) OCCURS 5 TIMES INDEXED BY IDX-1.
        01 WS-STR PIC X(3) VALUE "abc".
        PROCEDURE DIVISION.
            SET IDX-1 TO 3.
            CALL "N-REF" USING BY CONTENT IDX-1.
            CALL "N-VAL" USING BY CONTENT IDX-1.
            CALL "N-REF" USING BY CONTENT FUNCTION LENGTH(WS-STR).
            CALL "N-VAL" USING BY CONTENT FUNCTION LENGTH(WS-STR).
            CALL "S-REF" USING BY CONTENT FUNCTION UPPER-CASE(WS-STR).
            CALL "S-VAL" USING BY CONTENT FUNCTION UPPER-CASE(WS-STR).
            DISPLAY "IDX-OK=" WS-STR.
            STOP RUN.
        """;
    String nRef =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. N-REF.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING LK-N.
            DISPLAY "NR=" LK-N.
            ADD 10 TO LK-N.
            EXIT PROGRAM.
        """;
    String nVal =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. N-VAL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-N.
            DISPLAY "NV=" LK-N.
            EXIT PROGRAM.
        """;
    String sRef =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S-REF.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-S PIC X(3).
        PROCEDURE DIVISION USING LK-S.
            DISPLAY "SR=[" LK-S "]".
            MOVE "ZZZ" TO LK-S.
            EXIT PROGRAM.
        """;
    String sVal =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S-VAL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-S PIC X(3).
        PROCEDURE DIVISION USING BY VALUE LK-S.
            DISPLAY "SV=[" LK-S "]".
            EXIT PROGRAM.
        """;
    assertEquals(
        "NR=0003\nNV=0003\nNR=0003\nNV=0003\nSR=[ABC]\nSV=[ABC]\nIDX-OK=abc\n",
        compileAndRun(
            "MAIN-CNT",
            Map.of("main", main, "nRef", nRef, "nVal", nVal, "sRef", sRef, "sVal", sVal),
            CblEncoding.IBM_1047));

    // Verify BigInteger RETURNING preserves exact precision beyond long/double.
    String retMain =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-BIG-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG PIC 9(23) VALUE 0.
        PROCEDURE DIVISION.
            CALL "BIG-RET" RETURNING WS-BIG.
            DISPLAY "RET=" WS-BIG.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("retbig.cbl", retMain, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors());
    GeneratedJava mainGen = JavaCodeGenerator.generate(analyzed);
    GeneratedJava subGen =
        new GeneratedJava(
            "BigIntRetSub",
            """
            import dev.cblang.runtime.call.CblArg;
            import dev.cblang.runtime.call.CblSubprogram;
            import dev.cblang.runtime.config.CblRuntimeContext;
            import java.math.BigInteger;
            public final class BigIntRetSub implements CblSubprogram {
              public BigIntRetSub(CblRuntimeContext ctx) {}
              @Override public String programId() { return "BIG-RET"; }
              @Override public Object invoke(CblArg[] args, boolean hasReturning) {
                return new BigInteger("12345678901234567890123");
              }
            }
            """);
    Path outDir = Files.createDirectory(tempDir.resolve("ret-big-" + System.nanoTime()));
    CompileResult cr = JavaSourceCompiler.compile(List.of(mainGen, subGen), outDir, List.of());
    assertTrue(cr.success(), () -> cr.diagnostics().toString());
    Path metaDir = outDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        "RET-BIG-MAIN=" + mainGen.fqcn() + "\nBIG-RET=BigIntRetSub\n",
        StandardCharsets.UTF_8);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(out, true, StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            CblRuntimeContext.class.getClassLoader())) {
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .encoding(CblEncoding.IBM_1047)
              .console(new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps))
              .build();
      Class<?> cls = loader.loadClass(mainGen.fqcn());
      Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cls.getMethod("run").invoke(instance);
    }
    assertEquals("RET=12345678901234567890123\n", out.toString(StandardCharsets.UTF_8));
  }

  @Test
  void longBackedReturningAndByContentValueApplyCobolMoveSemantics() throws Exception {
    // 1. RETURNING BigInteger / BigDecimal / negative Long into LONG-backed targets.
    String retMain =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-LONG-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-U4        PIC 9(4).
        01 WS-S4        PIC S9(4).
        01 WS-U10       PIC 9(10).
        01 WS-U15       PIC 9(15).
        01 WS-U18       PIC 9(18).
        01 WS-S10C      PIC S9(10) COMP.
        01 WS-U9C       PIC 9(9) COMP.
        01 WS-U9C5      PIC 9(9) COMP-5.
        01 WS-U18C      PIC 9(18) COMP.
        01 WS-U10PP     PIC 9(10)PP.
        01 WS-S10PP     PIC S9(10)PP.
        01 WS-U10PPC    PIC 9(10)PP COMP.
        01 WS-U4C5      PIC 9(4) COMP-5.
        PROCEDURE DIVISION.
            CALL "R-POW19" RETURNING WS-U4.
            CALL "R-POW19" RETURNING WS-S4.
            CALL "R-POW19" RETURNING WS-U10.
            CALL "R-POW19" RETURNING WS-U15.
            CALL "R-POW19" RETURNING WS-U18.
            CALL "R-POW19" RETURNING WS-U18C.
            CALL "R-POW19" RETURNING WS-U10PP.
            CALL "R-POW19" RETURNING WS-U10PPC.
            DISPLAY "P19=" WS-U4 "|" WS-S4 "|" WS-U10 "|" WS-U15 "|" WS-U18
                "|" WS-U18C "|" WS-U10PP "|" WS-U10PPC.
            CALL "R-POS23" RETURNING WS-U4.
            CALL "R-POS23" RETURNING WS-S4.
            CALL "R-POS23" RETURNING WS-U10.
            CALL "R-POS23" RETURNING WS-U15.
            CALL "R-POS23" RETURNING WS-U18.
            CALL "R-POS23" RETURNING WS-S10C.
            CALL "R-POS23" RETURNING WS-U18C.
            CALL "R-POS23" RETURNING WS-U10PP.
            CALL "R-POS23" RETURNING WS-U10PPC.
            CALL "R-POS23" RETURNING WS-U4C5.
            DISPLAY "POS23=" WS-U4 "|" WS-S4 "|" WS-U10 "|" WS-U15 "|" WS-U18
                "|" WS-S10C "|" WS-U18C "|" WS-U10PP "|" WS-U10PPC "|" WS-U4C5.
            CALL "R-NEG23" RETURNING WS-U4.
            CALL "R-NEG23" RETURNING WS-S4.
            CALL "R-NEG23" RETURNING WS-U18C.
            CALL "R-NEG23" RETURNING WS-S10PP.
            CALL "R-NEG23" RETURNING WS-U10PPC.
            DISPLAY "NEG23=" WS-U4 "|" WS-S4 "|" WS-U18C "|" WS-S10PP "|" WS-U10PPC.
            CALL "R-NEG42" RETURNING WS-U4.
            CALL "R-NEG42" RETURNING WS-S4.
            CALL "R-NEG42" RETURNING WS-U9C.
            CALL "R-NEG42" RETURNING WS-U9C5.
            CALL "R-NEG42" RETURNING WS-U18C.
            CALL "R-NEG42" RETURNING WS-U4C5.
            CALL "R-NEG42" RETURNING WS-U10PPC.
            DISPLAY "N42=" WS-U4 "|" WS-S4 "|" WS-U9C "|" WS-U9C5
                "|" WS-U18C "|" WS-U4C5 "|" WS-U10PPC.
            CALL "R-LNEG42" RETURNING WS-U18C.
            CALL "R-LNEG42" RETURNING WS-U9C5.
            DISPLAY "LN42=" WS-U18C "|" WS-U9C5.
            CALL "R-BD23" RETURNING WS-U4.
            CALL "R-BD23" RETURNING WS-S4.
            CALL "R-BD23" RETURNING WS-U10.
            CALL "R-BD23" RETURNING WS-U18.
            CALL "R-BD23" RETURNING WS-U10PPC.
            DISPLAY "BD23=" WS-U4 "|" WS-S4 "|" WS-U10 "|" WS-U18 "|" WS-U10PPC.
            CALL "R-NBD23" RETURNING WS-S4.
            CALL "R-NBD23" RETURNING WS-U18C.
            DISPLAY "NBD23=" WS-S4 "|" WS-U18C.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("retlong.cbl", retMain, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors());
    GeneratedJava mainGen = JavaCodeGenerator.generate(analyzed);
    GeneratedJava subGen =
        new GeneratedJava(
            "LongRetSubs",
            """
            import dev.cblang.runtime.call.CblArg;
            import dev.cblang.runtime.call.CblSubprogram;
            import dev.cblang.runtime.config.CblRuntimeContext;
            import java.math.BigDecimal;
            import java.math.BigInteger;
            public final class LongRetSubs {
              private abstract static class Base implements CblSubprogram {
                private final String id;
                Base(String id) { this.id = id; }
                @Override public String programId() { return id; }
              }
              public static final class Pow19 extends Base {
                public Pow19(CblRuntimeContext ctx) { super("R-POW19"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new BigInteger("10000000000000000000");
                }
              }
              public static final class Pos23 extends Base {
                public Pos23(CblRuntimeContext ctx) { super("R-POS23"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new BigInteger("12345678901234567890123");
                }
              }
              public static final class Neg23 extends Base {
                public Neg23(CblRuntimeContext ctx) { super("R-NEG23"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new BigInteger("-12345678901234567890123");
                }
              }
              public static final class Neg42 extends Base {
                public Neg42(CblRuntimeContext ctx) { super("R-NEG42"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return BigInteger.valueOf(-42);
                }
              }
              public static final class LNeg42 extends Base {
                public LNeg42(CblRuntimeContext ctx) { super("R-LNEG42"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return -42L;
                }
              }
              public static final class Bd23 extends Base {
                public Bd23(CblRuntimeContext ctx) { super("R-BD23"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new BigDecimal("12345678901234567890123.45");
                }
              }
              public static final class NBd23 extends Base {
                public NBd23(CblRuntimeContext ctx) { super("R-NBD23"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new BigDecimal("-12345678901234567890123.45");
                }
              }
            }
            """);
    Path outDir = Files.createDirectory(tempDir.resolve("ret-long-" + System.nanoTime()));
    CompileResult cr = JavaSourceCompiler.compile(List.of(mainGen, subGen), outDir, List.of());
    assertTrue(cr.success(), () -> cr.diagnostics().toString());
    Path metaDir = outDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        String.join(
                "\n",
                "RET-LONG-MAIN=" + mainGen.fqcn(),
                "R-POW19=LongRetSubs$Pow19",
                "R-POS23=LongRetSubs$Pos23",
                "R-NEG23=LongRetSubs$Neg23",
                "R-NEG42=LongRetSubs$Neg42",
                "R-LNEG42=LongRetSubs$LNeg42",
                "R-BD23=LongRetSubs$Bd23",
                "R-NBD23=LongRetSubs$NBd23")
            + "\n",
        StandardCharsets.UTF_8);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(out, true, StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            CblRuntimeContext.class.getClassLoader())) {
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .encoding(CblEncoding.IBM_1047)
              .console(new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps))
              .build();
      Class<?> cls = loader.loadClass(mainGen.fqcn());
      Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cls.getMethod("run").invoke(instance);
    }
    assertEquals(
        String.join(
                "\n",
                "P19=0000|0000|0000000000|000000000000000|000000000000000000"
                    + "|000000000000000000|000000000000|000000000000",
                "POS23=0123|0123|4567890123|901234567890123|678901234567890123"
                    + "|4567890123|678901234567890123|234567890100|234567890100|17611",
                "NEG23=0123|-0123|678901234567890123|-234567890100|234567890100",
                "N42=0042|-0042|000000042|000000042|000000000000000042|0042|000000000000",
                "LN42=000000000000000042|000000042",
                "BD23=0123|0123|4567890123|678901234567890123|234567890100",
                "NBD23=-0123|678901234567890123")
            + "\n",
        out.toString(StandardCharsets.UTF_8));

    // 2. Pure COBOL BY CONTENT / BY VALUE FUNCTION NUMVAL(...) into LONG-backed callees.
    String drv =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ARG-LONG-DRV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG PIC X(23) VALUE "12345678901234567890123".
        01 WS-NEG PIC X(3)  VALUE "-42".
        PROCEDURE DIVISION.
            CALL "CR-U4"    USING BY CONTENT FUNCTION NUMVAL(WS-BIG).
            CALL "CV-U4"    USING BY VALUE   FUNCTION NUMVAL(WS-BIG).
            CALL "CR-S4"    USING BY CONTENT FUNCTION NUMVAL(WS-BIG).
            CALL "CR-U18C"  USING BY CONTENT FUNCTION NUMVAL(WS-BIG).
            CALL "CR-U10PP" USING BY CONTENT FUNCTION NUMVAL(WS-BIG).
            CALL "CV-U4"    USING BY VALUE   FUNCTION NUMVAL(WS-NEG).
            CALL "CR-S4"    USING BY CONTENT FUNCTION NUMVAL(WS-NEG).
            CALL "CR-U18C"  USING BY CONTENT FUNCTION NUMVAL(WS-NEG).
            CALL "CV-U18C"  USING BY VALUE   FUNCTION NUMVAL(WS-NEG).
            CALL "CR-U10PP" USING BY CONTENT FUNCTION NUMVAL(WS-NEG).
            STOP RUN.
        """;
    String crU4 =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CR-U4.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(4).
        PROCEDURE DIVISION USING LK-X.
            DISPLAY "RU4=" LK-X.
            EXIT PROGRAM.
        """;
    String cvU4 =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CV-U4.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-X.
            DISPLAY "VU4=" LK-X.
            EXIT PROGRAM.
        """;
    String crS4 =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CR-S4.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC S9(4).
        PROCEDURE DIVISION USING LK-X.
            DISPLAY "RS4=" LK-X.
            EXIT PROGRAM.
        """;
    String crU18c =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CR-U18C.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(18) COMP.
        PROCEDURE DIVISION USING LK-X.
            DISPLAY "RU18C=" LK-X.
            EXIT PROGRAM.
        """;
    String cvU18c =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CV-U18C.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(18) COMP.
        PROCEDURE DIVISION USING BY VALUE LK-X.
            DISPLAY "VU18C=" LK-X.
            EXIT PROGRAM.
        """;
    String crU10pp =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CR-U10PP.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(10)PP COMP.
        PROCEDURE DIVISION USING LK-X.
            DISPLAY "RU10PP=" LK-X.
            EXIT PROGRAM.
        """;
    assertEquals(
        String.join(
                "\n",
                "RU4=0123",
                "VU4=0123",
                "RS4=0123",
                "RU18C=678901234567890123",
                "RU10PP=234567890100",
                "VU4=0042",
                "RS4=-0042",
                "RU18C=000000000000000042",
                "VU18C=000000000000000042",
                "RU10PP=000000000000")
            + "\n",
        compileAndRun(
            "ARG-LONG-DRV",
            Map.of(
                "drv", drv,
                "crU4", crU4,
                "cvU4", cvU4,
                "crS4", crS4,
                "crU18c", crU18c,
                "cvU18c", cvU18c,
                "crU10pp", crU10pp),
            CblEncoding.IBM_1047));
  }

  @Test
  void atomicAndAdderNumbersPreserveExactPrecisionOnReturningAndByValue() throws Exception {
    String retMain =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-ATOM-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-U4     PIC 9(4).
        01 WS-U18    PIC 9(18).
        01 WS-U18C   PIC 9(18) COMP.
        01 WS-S18C5  PIC S9(18) COMP-5.
        01 WS-U18C5  PIC 9(18) COMP-5.
        01 WS-U4C5   PIC 9(4) COMP-5.
        01 WS-S4C5   PIC S9(4) COMP-5.
        01 WS-S4     PIC S9(4).
        PROCEDURE DIVISION.
            CALL "R-AL-MAX" RETURNING WS-U4.
            CALL "R-AL-MAX" RETURNING WS-U18.
            CALL "R-AL-MAX" RETURNING WS-U18C.
            CALL "R-AL-MAX" RETURNING WS-S18C5.
            CALL "R-AL-MAX" RETURNING WS-U18C5.
            CALL "R-AL-MAX" RETURNING WS-U4C5.
            CALL "R-AL-MAX" RETURNING WS-S4C5.
            DISPLAY "ALMAX=" WS-U4 "|" WS-U18 "|" WS-U18C "|" WS-S18C5
                "|" WS-U18C5 "|" WS-U4C5 "|" WS-S4C5.
            CALL "R-AL-2P53" RETURNING WS-U18.
            CALL "R-AL-2P53" RETURNING WS-U4C5.
            DISPLAY "AL2P53=" WS-U18 "|" WS-U4C5.
            CALL "R-LA-2P53" RETURNING WS-U18.
            CALL "R-LA-2P53" RETURNING WS-U4C5.
            DISPLAY "LA2P53=" WS-U18 "|" WS-U4C5.
            CALL "R-ACC-MAX" RETURNING WS-U18.
            CALL "R-ACC-MAX" RETURNING WS-S18C5.
            DISPLAY "ACCMAX=" WS-U18 "|" WS-S18C5.
            CALL "R-AI-NEG42" RETURNING WS-S4.
            CALL "R-AI-NEG42" RETURNING WS-U18C.
            DISPLAY "AINEG42=" WS-S4 "|" WS-U18C.
            STOP RUN.
        """;
    String bvTarget =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BV-ATOM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-U18   PIC 9(18).
        01 LK-U18C  PIC 9(18) COMP.
        01 LK-U4C5  PIC 9(4) COMP-5.
        01 LK-S18C5 PIC S9(18) COMP-5.
        PROCEDURE DIVISION USING
            BY VALUE LK-U18
            BY VALUE LK-U18C
            BY VALUE LK-U4C5
            BY VALUE LK-S18C5.
            DISPLAY LK-U18 "|" LK-U18C "|" LK-U4C5 "|" LK-S18C5.
            GOBACK.
        """;
    GeneratedJava retMainGen = generateUnit("retAtomMain.cbl", retMain);
    GeneratedJava bvTargetGen = generateUnit("bvAtom.cbl", bvTarget);
    GeneratedJava subGen =
        new GeneratedJava(
            "AtomicRetSubs",
            """
            import dev.cblang.runtime.call.CblArg;
            import dev.cblang.runtime.call.CblSubprogram;
            import dev.cblang.runtime.config.CblRuntimeContext;
            import java.util.concurrent.atomic.AtomicInteger;
            import java.util.concurrent.atomic.AtomicLong;
            import java.util.concurrent.atomic.LongAccumulator;
            import java.util.concurrent.atomic.LongAdder;

            public final class AtomicRetSubs {
              private AtomicRetSubs() {}
              private abstract static class Base implements CblSubprogram {
                private final String id;
                Base(String id) { this.id = id; }
                @Override public String programId() { return id; }
              }
              public static final class AlMax extends Base {
                public AlMax(CblRuntimeContext ctx) { super("R-AL-MAX"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new AtomicLong(Long.MAX_VALUE);
                }
              }
              public static final class Al2p53 extends Base {
                public Al2p53(CblRuntimeContext ctx) { super("R-AL-2P53"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new AtomicLong(9007199254740993L);
                }
              }
              public static final class La2p53 extends Base {
                public La2p53(CblRuntimeContext ctx) { super("R-LA-2P53"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  LongAdder la = new LongAdder();
                  la.add(9007199254740993L);
                  return la;
                }
              }
              public static final class AccMax extends Base {
                public AccMax(CblRuntimeContext ctx) { super("R-ACC-MAX"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  LongAccumulator acc = new LongAccumulator(Long::sum, 0L);
                  acc.accumulate(Long.MAX_VALUE);
                  return acc;
                }
              }
              public static final class AiNeg42 extends Base {
                public AiNeg42(CblRuntimeContext ctx) { super("R-AI-NEG42"); }
                @Override public Object invoke(CblArg[] a, boolean r) {
                  return new AtomicInteger(-42);
                }
              }
            }
            """);
    Path outDir = Files.createDirectory(tempDir.resolve("atomic-num-" + System.nanoTime()));
    CompileResult cr =
        JavaSourceCompiler.compile(List.of(retMainGen, bvTargetGen, subGen), outDir, List.of());
    assertTrue(cr.success(), () -> cr.diagnostics().toString());
    Path metaDir = outDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        String.join(
                "\n",
                "RET-ATOM-MAIN=" + retMainGen.fqcn(),
                "BV-ATOM=" + bvTargetGen.fqcn(),
                "R-AL-MAX=AtomicRetSubs$AlMax",
                "R-AL-2P53=AtomicRetSubs$Al2p53",
                "R-LA-2P53=AtomicRetSubs$La2p53",
                "R-ACC-MAX=AtomicRetSubs$AccMax",
                "R-AI-NEG42=AtomicRetSubs$AiNeg42")
            + "\n",
        StandardCharsets.UTF_8);

    ByteArrayOutputStream retOut = new ByteArrayOutputStream();
    PrintStream retPs = new PrintStream(retOut, true, StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            CblRuntimeContext.class.getClassLoader())) {
      CblRuntimeContext retCtx =
          CblRuntimeContext.builder()
              .encoding(CblEncoding.IBM_1047)
              .console(new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), retPs, retPs))
              .build();
      Class<?> mainCls = loader.loadClass(retMainGen.fqcn());
      Object mainInst = mainCls.getConstructor(CblRuntimeContext.class).newInstance(retCtx);
      mainCls.getMethod("run").invoke(mainInst);

      assertEquals(
          String.join(
                  "\n",
                  "ALMAX=5807|223372036854775807|223372036854775807|9223372036854775807"
                      + "|9223372036854775807|65535|-0001",
                  "AL2P53=009007199254740993|0001",
                  "LA2P53=009007199254740993|0001",
                  "ACCMAX=223372036854775807|9223372036854775807",
                  "AINEG42=-0042|000000000000000042")
              + "\n",
          retOut.toString(StandardCharsets.UTF_8));

      // Verify BY VALUE (Object) matches Long / Integer / byContentValue exactly.
      LongAdder adder2p53 = new LongAdder();
      adder2p53.add(9007199254740993L);
      LongAccumulator accMax = new LongAccumulator(Long::sum, 0L);
      accMax.accumulate(Long.MAX_VALUE);
      Number[][] cases = {
        {Long.MAX_VALUE, new AtomicLong(Long.MAX_VALUE), accMax},
        {9007199254740993L, new AtomicLong(9007199254740993L), adder2p53},
        {-42, new AtomicInteger(-42)}
      };
      String[] expectedLines = {
        "223372036854775807|223372036854775807|65535|9223372036854775807\n",
        "009007199254740993|009007199254740993|0001|009007199254740993\n",
        "000000000000000042|000000000000000042|0042|-000000000000000042\n"
      };
      Class<?> bvCls = loader.loadClass(bvTargetGen.fqcn());
      Constructor<?> bvCtor = bvCls.getConstructor(CblRuntimeContext.class);
      for (int i = 0; i < cases.length; i++) {
        for (Number num : cases[i]) {
          for (boolean contentVal : new boolean[] {false, true}) {
            ByteArrayOutputStream bvOut = new ByteArrayOutputStream();
            PrintStream bvPs = new PrintStream(bvOut, true, StandardCharsets.UTF_8);
            CblRuntimeContext bvCtx =
                CblRuntimeContext.builder()
                    .encoding(CblEncoding.IBM_1047)
                    .console(
                        new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), bvPs, bvPs))
                    .build();
            CblSubprogram sub = (CblSubprogram) bvCtor.newInstance(bvCtx);
            CblArg arg = contentVal ? CblArg.byContentValue(num) : CblArg.byValue((Object) num);
            sub.invoke(new CblArg[] {arg, arg, arg, arg}, false);
            assertEquals(
                expectedLines[i],
                bvOut.toString(StandardCharsets.UTF_8),
                () -> "Mismatch for " + num.getClass().getSimpleName() + " content=" + contentVal);
          }
        }
      }
    }
  }

  @Test
  void concurrentRecursiveSubprogramCallsIsolatePerThreadFrames() throws Exception {
    String fact =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FACT IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-SUB       PIC 9(14) VALUE 0.
        01 LS-N-MINUS1  PIC 9(4) VALUE 0.
        LINKAGE SECTION.
        01 LK-N         PIC 9(4).
        01 LK-RES       PIC 9(14).
        PROCEDURE DIVISION USING BY VALUE LK-N BY REFERENCE LK-RES.
            IF LK-N <= 1
                MOVE 1 TO LK-RES
                GOBACK
            END-IF.
            COMPUTE LS-N-MINUS1 = LK-N - 1.
            CALL "FACT" USING BY VALUE LS-N-MINUS1 BY REFERENCE LS-SUB.
            COMPUTE LK-RES = LK-N * LS-SUB.
            GOBACK.
        """;
    GeneratedJava factGen = generateUnit("factConcurrent.cbl", fact);
    Path outDir = Files.createDirectory(tempDir.resolve("fact-conc-" + System.nanoTime()));
    CompileResult cr = JavaSourceCompiler.compile(List.of(factGen), outDir, List.of());
    assertTrue(cr.success(), () -> cr.diagnostics().toString());
    Path metaDir = outDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"), "FACT=" + factGen.fqcn() + "\n", StandardCharsets.UTF_8);

    long[] expected = new long[16];
    expected[0] = 1L;
    expected[1] = 1L;
    for (int n = 2; n <= 15; n++) {
      expected[n] = expected[n - 1] * n;
    }

    int threads = 8;
    int tasks = 48;
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            CblRuntimeContext.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);
      CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.IBM_1047).build();
      ExecutorService pool = Executors.newFixedThreadPool(threads);
      try {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();
        for (int t = 0; t < tasks; t++) {
          final int n = (t % 15) + 1;
          final boolean firstWave = t < threads;
          futures.add(
              pool.submit(() -> {
                Thread.currentThread().setContextClassLoader(loader);
                if (firstWave) {
                  ready.countDown();
                  start.await(10, TimeUnit.SECONDS);
                }
                byte[] resBuf = new byte[14];
                ctx.programRegistry()
                    .call(
                        "FACT",
                        new CblArg[] {
                          CblArg.byValue((long) n), CblArg.byReference(CblSlice.of(resBuf))
                        },
                        false);
                String digits = CblEncoding.IBM_1047.decode(resBuf);
                return Long.parseLong(digits.trim());
              }));
        }
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        start.countDown();
        for (int t = 0; t < tasks; t++) {
          int n = (t % 15) + 1;
          assertEquals(
              expected[n],
              futures.get(t).get(15, TimeUnit.SECONDS),
              "FACT(" + n + ") mismatch on task " + t);
        }
      } finally {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
      }
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void linkageObjectRefSubprogramsCompileWithXlintAllWerror() throws Exception {
    String recObj =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-OBJ-XLINT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-LEN PIC 9(4) VALUE 0.
        01 LS-COPY OBJECT REFERENCE J-STRING.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-STRING.
        01 LK-VAL OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL.
            IF LK-REF = NULL
                EXIT PROGRAM
            END-IF.
            IF LK-VAL NOT = NULL
                INVOKE LK-REF "length" RETURNING LS-LEN
                INVOKE LK-REF "concat" USING LK-VAL RETURNING LS-COPY
                SET LK-REF TO LS-COPY
            END-IF.
            EXIT PROGRAM.
        """;
    String nonRecObj =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NONREC-OBJ-XLINT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LEN PIC 9(4) VALUE 0.
        01 WS-COPY OBJECT REFERENCE J-STRING.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-STRING.
        01 LK-VAL OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL.
            IF LK-REF = NULL
                EXIT PROGRAM
            END-IF.
            IF LK-VAL NOT = NULL
                INVOKE LK-REF "length" RETURNING WS-LEN
                INVOKE LK-REF "concat" USING LK-VAL RETURNING WS-COPY
                SET LK-REF TO WS-COPY
            END-IF.
            EXIT PROGRAM.
        """;

    String recObjAny =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-OBJ-ANY-XLINT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-O-REF OBJECT REFERENCE J-OBJECT.
        01 LK-O-VAL OBJECT REFERENCE J-OBJECT.
        01 LK-U-REF OBJECT REFERENCE.
        01 LK-U-VAL OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY REFERENCE LK-O-REF
                                 BY VALUE LK-O-VAL
                                 BY REFERENCE LK-U-REF
                                 BY VALUE LK-U-VAL.
            IF LK-O-REF = NULL
                SET LK-O-REF TO LK-O-VAL
                CALL "MAKE-OBJ" RETURNING LK-O-REF
            END-IF.
            IF LK-U-REF = NULL
                SET LK-U-REF TO LK-U-VAL
                CALL "MAKE-OBJ" RETURNING LK-U-REF
            END-IF.
            EXIT PROGRAM.
        """;
    String nonRecObjAny =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NONREC-OBJ-ANY-XLINT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-O OBJECT REFERENCE J-OBJECT.
        01 WS-U OBJECT REFERENCE.
        LINKAGE SECTION.
        01 LK-O-VAL OBJECT REFERENCE J-OBJECT.
        01 LK-U-VAL OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY VALUE LK-O-VAL BY VALUE LK-U-VAL.
            SET WS-O TO LK-O-VAL.
            SET WS-U TO LK-U-VAL.
            CALL "MAKE-OBJ" RETURNING WS-O.
            CALL "MAKE-OBJ" RETURNING WS-U.
            EXIT PROGRAM.
        """;
    String retStrRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-STR-REC-XLINT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION RETURNING LK-RET.
            INVOKE J-STRING "valueOf" USING "RET-STR" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String retSbNonRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-SB-NONREC-XLINT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.StringBuilder".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-RET OBJECT REFERENCE J-SB.
        PROCEDURE DIVISION RETURNING LK-RET.
            INVOKE J-SB "NEW" USING "RET-SB" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String retObjRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-OBJ-REC-XLINT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-VAL OBJECT REFERENCE J-OBJECT.
        01 LK-RET OBJECT REFERENCE J-OBJECT.
        PROCEDURE DIVISION USING BY VALUE LK-VAL RETURNING LK-RET.
            SET LK-RET TO LK-VAL.
            EXIT PROGRAM.
        """;
    String retUntypedNonRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-UNTYPED-NONREC-XLINT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-VAL OBJECT REFERENCE.
        01 LK-RET OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY VALUE LK-VAL RETURNING LK-RET.
            SET LK-RET TO LK-VAL.
            EXIT PROGRAM.
        """;
    String arrDescXlint =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ARR-DESC-XLINT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-ARR IS "[Ljava.lang.String;".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-ARR.
        01 LK-VAL OBJECT REFERENCE J-ARR.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL.
            IF LK-REF = NULL
                SET LK-REF TO LK-VAL
            END-IF.
            EXIT PROGRAM.
        """;

    List<GeneratedJava> units =
        List.of(
            generateUnit("recObjXlint.cbl", recObj),
            generateUnit("nonRecObjXlint.cbl", nonRecObj),
            generateUnit("recObjAnyXlint.cbl", recObjAny),
            generateUnit("nonRecObjAnyXlint.cbl", nonRecObjAny),
            generateUnit("retStrRecXlint.cbl", retStrRec),
            generateUnit("retSbNonRecXlint.cbl", retSbNonRec),
            generateUnit("retObjRecXlint.cbl", retObjRec),
            generateUnit("retUntypedNonRecXlint.cbl", retUntypedNonRec),
            generateUnit("arrDescXlint.cbl", arrDescXlint));

    Path outDir = compileWithXlintAllWerror(units);
    assertTrue(Files.isDirectory(outDir));
  }

  @Test
  void returningObjectRefSubprogramsExecuteProperly() throws Exception {
    String retStrRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-STR-REC IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION RETURNING LK-RET.
            INVOKE J-STRING "valueOf" USING "OK-REC" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String retSbNonRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-SB-NONREC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-SB IS "java.lang.StringBuilder".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-RET OBJECT REFERENCE J-SB.
        PROCEDURE DIVISION RETURNING LK-RET.
            INVOKE J-SB "NEW" USING "SB-VAL" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String retObjRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-OBJ-REC IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-VAL OBJECT REFERENCE J-OBJECT.
        01 LK-RET OBJECT REFERENCE J-OBJECT.
        PROCEDURE DIVISION USING BY VALUE LK-VAL RETURNING LK-RET.
            SET LK-RET TO LK-VAL.
            EXIT PROGRAM.
        """;
    String retUntypedNonRec =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-UNTYPED-NONREC.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-VAL OBJECT REFERENCE.
        01 LK-RET OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY VALUE LK-VAL RETURNING LK-RET.
            SET LK-RET TO LK-VAL.
            EXIT PROGRAM.
        """;

    List<GeneratedJava> units =
        List.of(
            generateUnit("retStrRec.cbl", retStrRec),
            generateUnit("retSbNonRec.cbl", retSbNonRec),
            generateUnit("retObjRec.cbl", retObjRec),
            generateUnit("retUntypedNonRec.cbl", retUntypedNonRec));
    Path outDir = compileWithXlintAllWerror(units);

    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL()}, CobolSubprogramSpecTest.class.getClassLoader())) {
      CblSubprogram strSub = newSubprogram(loader, "RetStrRec", ctx);
      assertEquals("OK-REC", strSub.invoke(new CblArg[0], true));
      assertNull(strSub.invoke(new CblArg[0], false));

      CblSubprogram sbSub = newSubprogram(loader, "RetSbNonrec", ctx);
      Object sbRes = sbSub.invoke(new CblArg[0], true);
      assertInstanceOf(StringBuilder.class, sbRes);
      assertEquals("SB-VAL", sbRes.toString());

      Object sentinel = new Object();
      CblSubprogram objSub = newSubprogram(loader, "RetObjRec", ctx);
      assertSame(sentinel, objSub.invoke(new CblArg[] {CblArg.byValue(sentinel)}, true));

      CblSubprogram untypedSub = newSubprogram(loader, "RetUntypedNonrec", ctx);
      assertSame(sentinel, untypedSub.invoke(new CblArg[] {CblArg.byValue(sentinel)}, true));
    }
  }

  @Test
  void objectRefParamValidationRejectsWrongRuntimeType() throws Exception {
    String typedSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TYPED-OBJ-SUB IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-STRING.
        01 LK-VAL OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL.
            IF LK-REF = NULL
                EXIT PROGRAM
            END-IF.
            IF LK-VAL NOT = NULL
                SET LK-REF TO LK-VAL
            END-IF.
            EXIT PROGRAM.
        """;
    String writeOnlySub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITE-ONLY-OBJ IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR OBJECT REFERENCE J-STRING.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF.
            INVOKE J-STRING "valueOf" USING "POLLUTED" RETURNING WS-STR.
            SET LK-REF TO WS-STR.
            EXIT PROGRAM.
        """;
    String arrSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ARR-OBJ-SUB IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-ARR IS "[Ljava.lang.String;".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REF OBJECT REFERENCE J-ARR.
        01 LK-VAL OBJECT REFERENCE J-ARR.
        PROCEDURE DIVISION USING BY REFERENCE LK-REF BY VALUE LK-VAL.
            IF LK-REF NOT = NULL
                SET LK-REF TO LK-VAL
            END-IF.
            EXIT PROGRAM.
        """;

    Path outDir =
        compileWithXlintAllWerror(
            List.of(
                generateUnit("typedObjSub.cbl", typedSub),
                generateUnit("writeOnlyObj.cbl", writeOnlySub),
                generateUnit("arrObjSub.cbl", arrSub)));

    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {outDir.toUri().toURL()}, CobolSubprogramSpecTest.class.getClassLoader())) {
      CblSubprogram typed = newSubprogram(loader, "TypedObjSub", ctx);
      CblObjectRef<String> validRef = new CblObjectRef<>("init");
      assertThrows(
          CblLinkageException.class,
          () ->
              typed.invoke(
                  new CblArg[] {CblArg.objectRef(validRef), CblArg.byValue(Integer.valueOf(42))},
                  false));
      assertThrows(
          CblLinkageException.class,
          () ->
              typed.invoke(
                  new CblArg[] {
                    CblArg.objectRef(validRef), CblArg.objectRef(new CblObjectRef<>(42))
                  },
                  false));
      assertThrows(
          CblLinkageException.class,
          () ->
              typed.invoke(
                  new CblArg[] {
                    CblArg.objectRef(new CblObjectRef<>(42)), CblArg.byValue((Object) null)
                  },
                  false));
      // Null values remain accepted.
      typed.invoke(
          new CblArg[] {CblArg.objectRef(new CblObjectRef<>(null)), CblArg.byValue((Object) null)},
          false);

      // Write-only BY REFERENCE must reject incompatible non-null value without mutating caller
      // slot.
      CblSubprogram writeOnly = newSubprogram(loader, "WriteOnlyObj", ctx);
      CblObjectRef<Integer> intRef = new CblObjectRef<>(7);
      assertThrows(
          CblLinkageException.class,
          () -> writeOnly.invoke(new CblArg[] {CblArg.objectRef(intRef)}, false));
      assertEquals(Integer.valueOf(7), intRef.get());

      // Array descriptor class accepts String[] and rejects Integer with CblLinkageException.
      CblSubprogram arr = newSubprogram(loader, "ArrObjSub", ctx);
      CblObjectRef<String[]> arrRef = new CblObjectRef<>(new String[] {"a"});
      String[] replacement = new String[] {"b", "c"};
      arr.invoke(
          new CblArg[] {CblArg.objectRef(arrRef), CblArg.byValue((Object) replacement)}, false);
      assertSame(replacement, arrRef.get());
      assertThrows(
          CblLinkageException.class,
          () ->
              arr.invoke(
                  new CblArg[] {CblArg.objectRef(arrRef), CblArg.byValue(Integer.valueOf(9))},
                  false));
      assertSame(replacement, arrRef.get());
    }
  }

  @Test
  void aliasedObjectRefByRefAndReturningPrefersReturningValue() throws Exception {
    String aliasKeep =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-OBJ-KEEP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN OBJECT REFERENCE J-STRING.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-IN RETURNING LK-RET.
            INVOKE J-STRING "NEW" USING "RETURNED" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String aliasMutate =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-OBJ-MUT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN OBJECT REFERENCE J-STRING.
        01 LK-OTHER OBJECT REFERENCE J-STRING.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-IN LK-OTHER RETURNING LK-RET.
            INVOKE J-STRING "NEW" USING "MUTATED" RETURNING LK-IN.
            INVOKE J-STRING "NEW" USING "OTHER-NEW" RETURNING LK-OTHER.
            INVOKE J-STRING "NEW" USING "RETURNED" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String aliasNull =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-OBJ-NULL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN OBJECT REFERENCE J-STRING.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-IN RETURNING LK-RET.
            SET LK-RET TO NULL.
            EXIT PROGRAM.
        """;
    String aliasThrow =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-OBJ-THROW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN OBJECT REFERENCE J-STRING.
        01 LK-BAD PIC X.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-IN LK-BAD RETURNING LK-RET.
            INVOKE J-STRING "NEW" USING "PARTIAL" RETURNING LK-IN.
            INVOKE J-STRING "NEW" USING "NOPE" RETURNING LK-RET.
            MOVE "X" TO LK-BAD.
            EXIT PROGRAM.
        """;
    String picRetObjRef =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PIC-RET-OBJREF.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OBJ OBJECT REFERENCE J-STRING.
        01 LK-RET PIC X(8).
        PROCEDURE DIVISION USING BY REFERENCE LK-OBJ RETURNING LK-RET.
            INVOKE J-STRING "NEW" USING "OBJ-UPD" RETURNING LK-OBJ.
            MOVE "PIC-OK  " TO LK-RET.
            EXIT PROGRAM.
        """;
    String recCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-ALIAS-CALLER IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String"
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-S OBJECT REFERENCE J-STRING.
        01 LS-O OBJECT REFERENCE J-OBJECT.
        01 LS-U OBJECT REFERENCE.
        01 LS-OTHER OBJECT REFERENCE J-STRING.
        01 LS-PIC PIC X(8) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE J-STRING "NEW" USING "LS-ORIG" RETURNING LS-S.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE LS-S RETURNING LS-S.
            DISPLAY "REC-S=" LS-S.
            INVOKE J-STRING "NEW" USING "LS-O-ORIG" RETURNING LS-O.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE LS-O RETURNING LS-O.
            DISPLAY "REC-O=" LS-O.
            INVOKE J-STRING "NEW" USING "LS-U-ORIG" RETURNING LS-U.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE LS-U RETURNING LS-U.
            DISPLAY "REC-U=" LS-U.
            INVOKE J-STRING "NEW" USING "LS-INIT" RETURNING LS-OTHER.
            CALL "PIC-RET-OBJREF" USING BY REFERENCE LS-OTHER RETURNING LS-PIC.
            DISPLAY "REC-PIC=" LS-PIC "|" LS-OTHER.
            EXIT PROGRAM.
        """;
    String caller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-ALIAS-OBJ.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String"
            CLASS J-OBJECT IS "java.lang.Object".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S OBJECT REFERENCE J-STRING.
        01 WS-OTHER OBJECT REFERENCE J-STRING.
        01 WS-O OBJECT REFERENCE J-OBJECT.
        01 WS-U OBJECT REFERENCE.
        PROCEDURE DIVISION.
            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE WS-S RETURNING WS-S.
            DISPLAY "KEEP=" WS-S.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S.
            INVOKE J-STRING "NEW" USING "OTHER-ORIG" RETURNING WS-OTHER.
            CALL "ALIAS-OBJ-MUT" USING BY REFERENCE WS-S WS-OTHER RETURNING WS-S.
            DISPLAY "MUT=" WS-S "|" WS-OTHER.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S.
            CALL "ALIAS-OBJ-NULL" USING BY REFERENCE WS-S RETURNING WS-S.
            IF WS-S = NULL
                DISPLAY "NULL=OK"
            ELSE
                DISPLAY "NULL=BAD:" WS-S
            END-IF.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE WS-S RETURNING WS-S
                ON EXCEPTION DISPLAY "OK-EX-BAD"
                NOT ON EXCEPTION DISPLAY "OK-NOEX=" WS-S
            END-CALL.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S.
            CALL "NO-SUCH-ALIAS-SUB" USING BY REFERENCE WS-S RETURNING WS-S
                ON EXCEPTION DISPLAY "MISS-EX=" WS-S
                NOT ON EXCEPTION DISPLAY "MISS-NOEX-BAD"
            END-CALL.

            INVOKE J-STRING "NEW" USING "O-ORIG" RETURNING WS-O.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE WS-O RETURNING WS-O.
            DISPLAY "OBJ=" WS-O.

            INVOKE J-STRING "NEW" USING "U-ORIG" RETURNING WS-U.
            CALL "ALIAS-OBJ-KEEP" USING BY REFERENCE WS-U RETURNING WS-U.
            DISPLAY "UNT=" WS-U.

            CALL "REC-ALIAS-CALLER".
            STOP RUN.
        """;

    String throwDrv =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-THROW-DRV.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S OBJECT REFERENCE J-STRING.
        LINKAGE SECTION.
        01 LK-MODE PIC 9.
        PROCEDURE DIVISION USING BY VALUE LK-MODE.
            IF LK-MODE = 1
                INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-S
                CALL "ALIAS-OBJ-THROW" USING BY REFERENCE WS-S BY REFERENCE OMITTED RETURNING WS-S
                    ON EXCEPTION DISPLAY "TH-EX-BAD=" WS-S
                    NOT ON EXCEPTION DISPLAY "TH-NOEX-BAD"
                END-CALL
            ELSE
                DISPLAY "TH-AFTER=" WS-S
            END-IF.
            GOBACK.
        """;

    List<GeneratedJava> units =
        List.of(
            generateUnit("aliasKeep.cbl", aliasKeep),
            generateUnit("aliasMutate.cbl", aliasMutate),
            generateUnit("aliasNull.cbl", aliasNull),
            generateUnit("aliasThrow.cbl", aliasThrow),
            generateUnit("picRetObjRef.cbl", picRetObjRef),
            generateUnit("recCaller.cbl", recCaller),
            generateUnit("caller.cbl", caller),
            generateUnit("throwDrv.cbl", throwDrv));

    // Verify zero redundant casts (e.g. (java.lang.Object)) or other warnings under -Xlint:all
    // -Werror.
    Path classesDir = compileWithXlintAllWerror(units);

    String index =
        String.join(
                "\n",
                "ALIAS-OBJ-KEEP=AliasObjKeep",
                "ALIAS-OBJ-MUT=AliasObjMut",
                "ALIAS-OBJ-NULL=AliasObjNull",
                "ALIAS-OBJ-THROW=AliasObjThrow",
                "PIC-RET-OBJREF=PicRetObjref",
                "REC-ALIAS-CALLER=RecAliasCaller",
                "MAIN-ALIAS-OBJ=MainAliasObj",
                "ALIAS-THROW-DRV=AliasThrowDrv")
            + "\n";
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(metaDir.resolve("programs"), index, StandardCharsets.UTF_8);

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
    CblConsole console = new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps);
    CblRuntimeContext ctx =
        CblRuntimeContext.builder().encoding(CblEncoding.ASCII).console(console).build();

    URL[] urls =
        new URL[] {classesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()};
    try (URLClassLoader loader =
        new URLClassLoader(urls, CblRuntimeContext.class.getClassLoader())) {
      Class<?> cls = loader.loadClass("MainAliasObj");
      Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cls.getMethod("run").invoke(instance);

      CblSubprogram drv = newSubprogram(loader, "AliasThrowDrv", ctx);
      CblLinkageException ex =
          assertThrows(
              CblLinkageException.class,
              () -> drv.invoke(new CblArg[] {CblArg.byValue(1L)}, false));
      assertTrue(ex.isPostEntry());
      drv.invoke(new CblArg[] {CblArg.byValue(2L)}, false);
    }

    assertEquals(
        String.join(
                "\n",
                "KEEP=RETURNED",
                "MUT=RETURNED|OTHER-NEW",
                "NULL=OK",
                "OK-NOEX=RETURNED",
                "MISS-EX=ORIG",
                "OBJ=RETURNED",
                "UNT=RETURNED",
                "REC-S=RETURNED",
                "REC-O=RETURNED",
                "REC-U=RETURNED",
                "REC-PIC=PIC-OK  |OBJ-UPD",
                "TH-AFTER=PARTIAL")
            + "\n",
        baos.toString(StandardCharsets.UTF_8));
  }

  @Test
  void duplicateByReferenceObjectRefSharesHolderAndPreservesMutations() throws Exception {
    String dupMut =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-MUT-ONE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 OBJECT REFERENCE J-STRING.
        01 LK-2 OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-1 LK-2.
            INVOKE J-STRING "NEW" USING "FROM-1" RETURNING LK-1.
            DISPLAY "LK2=" LK-2.
            EXIT PROGRAM.
        """;
    String dupNull =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-NULL-ONE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 OBJECT REFERENCE J-STRING.
        01 LK-2 OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-1 LK-2.
            SET LK-1 TO NULL.
            IF LK-2 = NULL
                DISPLAY "LK2=NULL"
            ELSE
                DISPLAY "LK2=BAD:" LK-2
            END-IF.
            EXIT PROGRAM.
        """;
    String dupThrow =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-THROW-ONE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 OBJECT REFERENCE J-STRING.
        01 LK-2 OBJECT REFERENCE J-STRING.
        01 LK-BAD PIC X.
        PROCEDURE DIVISION USING BY REFERENCE LK-1 LK-2 LK-BAD.
            INVOKE J-STRING "NEW" USING "PARTIAL-1" RETURNING LK-1.
            MOVE "X" TO LK-BAD.
            EXIT PROGRAM.
        """;
    String dupRet =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-RET-ONE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 OBJECT REFERENCE J-STRING.
        01 LK-2 OBJECT REFERENCE J-STRING.
        01 LK-RET OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY REFERENCE LK-1 LK-2 RETURNING LK-RET.
            INVOKE J-STRING "NEW" USING "FROM-1" RETURNING LK-1.
            DISPLAY "LK2-RET=" LK-2.
            INVOKE J-STRING "NEW" USING "RET-OK" RETURNING LK-RET.
            EXIT PROGRAM.
        """;
    String recLsCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-DUP-LS IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-A OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION.
            INVOKE J-STRING "NEW" USING "LS-ORIG" RETURNING LS-A.
            CALL "CHECK-SAME-HOLDER" USING BY REFERENCE LS-A BY REFERENCE LS-A.
            CALL "DUP-MUT-ONE" USING BY REFERENCE LS-A BY REFERENCE LS-A.
            DISPLAY "LS-MUT=" LS-A.

            INVOKE J-STRING "NEW" USING "LS-ORIG" RETURNING LS-A.
            CALL "DUP-NULL-ONE" USING BY REFERENCE LS-A BY REFERENCE LS-A.
            IF LS-A = NULL
                DISPLAY "LS-NULL=NULL"
            ELSE
                DISPLAY "LS-NULL=BAD:" LS-A
            END-IF.
            EXIT PROGRAM.
        """;
    String lkByValCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-LK-BYVAL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-VAL OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY VALUE LK-VAL.
            CALL "CHECK-SAME-HOLDER" USING BY REFERENCE LK-VAL BY REFERENCE LK-VAL.
            CALL "DUP-MUT-ONE" USING BY REFERENCE LK-VAL BY REFERENCE LK-VAL.
            DISPLAY "LV-MUT=" LK-VAL.

            CALL "DUP-NULL-ONE" USING BY REFERENCE LK-VAL BY REFERENCE LK-VAL.
            IF LK-VAL = NULL
                DISPLAY "LV-NULL=NULL"
            ELSE
                DISPLAY "LV-NULL=BAD:" LK-VAL
            END-IF.
            EXIT PROGRAM.
        """;
    String dupThrowDrv =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-THROW-DRV IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A OBJECT REFERENCE J-STRING.
        LOCAL-STORAGE SECTION.
        01 LS-A OBJECT REFERENCE J-STRING.
        LINKAGE SECTION.
        01 LK-MODE PIC 9.
        01 LK-VAL OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION USING BY VALUE LK-MODE BY VALUE LK-VAL.
            IF LK-MODE = 1
                INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-A
                CALL "DUP-THROW-ONE"
                    USING BY REFERENCE WS-A BY REFERENCE WS-A BY REFERENCE OMITTED
                    ON EXCEPTION DISPLAY "WS-EX-BAD=" WS-A
                    NOT ON EXCEPTION DISPLAY "WS-NOEX-BAD"
                END-CALL
            ELSE IF LK-MODE = 2
                DISPLAY "WS-AFTER=" WS-A
            ELSE IF LK-MODE = 3
                INVOKE J-STRING "NEW" USING "LS-ORIG" RETURNING LS-A
                CALL "DUP-THROW-ONE"
                    USING BY REFERENCE LS-A BY REFERENCE LS-A BY REFERENCE OMITTED
                    ON EXCEPTION DISPLAY "LS-EX-BAD=" LS-A
                    NOT ON EXCEPTION DISPLAY "LS-NOEX-BAD"
                END-CALL
            ELSE
                CALL "DUP-THROW-ONE"
                    USING BY REFERENCE LK-VAL BY REFERENCE LK-VAL BY REFERENCE OMITTED
                    ON EXCEPTION DISPLAY "LV-EX-BAD=" LK-VAL
                    NOT ON EXCEPTION DISPLAY "LV-NOEX-BAD"
                END-CALL
            END-IF.
            GOBACK.
        """;
    String mainCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MAIN-DUP-OBJ.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STRING IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A OBJECT REFERENCE J-STRING.
        PROCEDURE DIVISION.
            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-A.
            CALL "CHECK-SAME-HOLDER" USING BY REFERENCE WS-A BY REFERENCE WS-A.
            CALL "DUP-MUT-ONE" USING BY REFERENCE WS-A BY REFERENCE WS-A.
            DISPLAY "WS-MUT=" WS-A.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-A.
            CALL "DUP-NULL-ONE" USING BY REFERENCE WS-A BY REFERENCE WS-A.
            IF WS-A = NULL
                DISPLAY "WS-NULL=NULL"
            ELSE
                DISPLAY "WS-NULL=BAD:" WS-A
            END-IF.

            INVOKE J-STRING "NEW" USING "ORIG" RETURNING WS-A.
            CALL "DUP-RET-ONE" USING BY REFERENCE WS-A BY REFERENCE WS-A RETURNING WS-A.
            DISPLAY "WS-RET=" WS-A.

            CALL "REC-DUP-LS".
            INVOKE J-STRING "NEW" USING "LV-ORIG" RETURNING WS-A.
            CALL "DUP-LK-BYVAL" USING BY VALUE WS-A.
            STOP RUN.
        """;

    GeneratedJava mainUnit = generateUnit("mainDup.cbl", mainCaller);
    List<GeneratedJava> units =
        List.of(
            generateUnit("dupMut.cbl", dupMut),
            generateUnit("dupNull.cbl", dupNull),
            generateUnit("dupThrow.cbl", dupThrow),
            generateUnit("dupRet.cbl", dupRet),
            generateUnit("recDupLs.cbl", recLsCaller),
            generateUnit("dupLkByVal.cbl", lkByValCaller),
            generateUnit("dupThrowDrv.cbl", dupThrowDrv),
            mainUnit);

    // Every duplicate BY REFERENCE call in MainDupObj allocates only one CblObjectRef holder.
    String mainJava = mainUnit.sourceCode();
    int holderAllocs = mainJava.split("new CblObjectRef<>\\(", -1).length - 1;
    assertEquals(4, holderAllocs, () -> "Expected 1 holder per CALL, got:\n" + mainJava);

    Path classesDir = compileWithXlintAllWerror(units);
    String index =
        String.join(
                "\n",
                "DUP-MUT-ONE=DupMutOne",
                "DUP-NULL-ONE=DupNullOne",
                "DUP-THROW-ONE=DupThrowOne",
                "DUP-RET-ONE=DupRetOne",
                "REC-DUP-LS=RecDupLs",
                "DUP-LK-BYVAL=DupLkByval",
                "DUP-THROW-DRV=DupThrowDrv",
                "MAIN-DUP-OBJ=MainDupObj")
            + "\n";
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(metaDir.resolve("programs"), index, StandardCharsets.UTF_8);

    List<Boolean> sameHolderChecks = new ArrayList<>();
    CblSubprogram holderChecker =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "CHECK-SAME-HOLDER";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            CblObjectRef<?> first = ((CblArg.ObjectRef) args[0]).ref();
            CblObjectRef<?> second = ((CblArg.ObjectRef) args[1]).ref();
            sameHolderChecks.add(first == second);
            return null;
          }
        };

    String expected =
        String.join(
                "\n",
                "LK2=FROM-1",
                "WS-MUT=FROM-1",
                "LK2=NULL",
                "WS-NULL=NULL",
                "LK2-RET=FROM-1",
                "WS-RET=RET-OK",
                "LK2=FROM-1",
                "LS-MUT=FROM-1",
                "LK2=NULL",
                "LS-NULL=NULL",
                "LK2=FROM-1",
                "LV-MUT=FROM-1",
                "LK2=NULL",
                "LV-NULL=NULL",
                "WS-AFTER=PARTIAL-1")
            + "\n";

    URL[] urls =
        new URL[] {classesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()};
    try (URLClassLoader loader =
        new URLClassLoader(urls, CblRuntimeContext.class.getClassLoader())) {
      Class<?> cls = loader.loadClass("MainDupObj");
      for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
        sameHolderChecks.clear();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
        CblConsole console = new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps);
        CblRuntimeContext ctx =
            CblRuntimeContext.builder()
                .encoding(enc)
                .console(console)
                .registerProgram("CHECK-SAME-HOLDER", holderChecker)
                .build();
        Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
        cls.getMethod("run").invoke(instance);

        CblSubprogram drv = newSubprogram(loader, "DupThrowDrv", ctx);
        CblLinkageException wsEx =
            assertThrows(
                CblLinkageException.class,
                () -> drv.invoke(new CblArg[] {CblArg.byValue(1L), CblArg.byValue("X")}, false));
        assertTrue(wsEx.isPostEntry(), "encoding=" + enc);
        drv.invoke(new CblArg[] {CblArg.byValue(2L), CblArg.byValue("X")}, false);
        CblLinkageException lsEx =
            assertThrows(
                CblLinkageException.class,
                () -> drv.invoke(new CblArg[] {CblArg.byValue(3L), CblArg.byValue("X")}, false));
        assertTrue(lsEx.isPostEntry(), "encoding=" + enc);
        CblLinkageException lvEx =
            assertThrows(
                CblLinkageException.class,
                () -> drv.invoke(new CblArg[] {CblArg.byValue(4L), CblArg.byValue("LV")}, false));
        assertTrue(lvEx.isPostEntry(), "encoding=" + enc);

        assertEquals(expected, baos.toString(StandardCharsets.UTF_8), "encoding=" + enc);
        assertEquals(
            List.of(true, true, true), sameHolderChecks, "same holder identity for " + enc);
      }
    }
  }

  @Test
  void phase4CallReturnCodeNullShadowingAndAutoCloseable() throws Exception {
    // 1. CALL with BY CONTENT RETURN-CODE, RETURNING RETURN-CODE (with and without callee
    //    RETURNING), BY VALUE NULL, BY CONTENT NULL, short-slice RETURNING padding, and
    //    mismatched OBJECT REFERENCE RETURNING caught by ON EXCEPTION.
    String callerSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RC-CALLER.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RET PIC X(6) VALUE "XXXXXX".
        01 WS-STR USAGE OBJECT REFERENCE JSTR VALUE NULL.
        01 WS-CAUGHT PIC X VALUE "N".
        PROCEDURE DIVISION.
            MOVE 42 TO RETURN-CODE.
            CALL "RC-CALLEE" USING BY CONTENT RETURN-CODE RETURNING RETURN-CODE.
            DISPLAY "RC1=" RETURN-CODE.
            MOVE 77 TO RETURN-CODE.
            CALL "NO-RET-RC" RETURNING RETURN-CODE.
            DISPLAY "RC2=" RETURN-CODE.
            CALL "NUM-RET-RC" RETURNING RETURN-CODE.
            DISPLAY "RC3=" RETURN-CODE.
            CALL "OBJ-NULL-SUB" USING BY VALUE NULL BY CONTENT NULL.
            CALL "SHORT-RET" RETURNING WS-RET.
            DISPLAY "SR=[" WS-RET "]".
            MOVE "N" TO WS-CAUGHT.
            CALL "BAD-OBJ-RET" RETURNING WS-STR
                ON EXCEPTION MOVE "Y" TO WS-CAUGHT
            END-CALL.
            DISPLAY "CAUGHT=" WS-CAUGHT.
            STOP RUN.
        """;
    String calleeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RC-CALLEE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN PIC S9(9) COMP-5.
        01 LK-OUT PIC S9(9) COMP-5.
        PROCEDURE DIVISION USING LK-IN RETURNING LK-OUT.
            COMPUTE LK-OUT = LK-IN + 8.
            GOBACK.
        """;
    String objNullSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OBJ-NULL-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A USAGE OBJECT REFERENCE.
        01 LK-B USAGE OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY VALUE LK-A BY VALUE LK-B.
            IF LK-A = NULL AND LK-B = NULL
                DISPLAY "NULLS=OK"
            ELSE
                DISPLAY "NULLS=BAD"
            END-IF.
            GOBACK.
        """;
    String shortRetSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHORT-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT PIC X(2).
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "AB" TO LK-OUT.
            GOBACK.
        """;

    // 2. Shadowing hardening with -Xlint:all -Werror.
    String shadowNumberSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NUMBER.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC S9(9) COMP-5.
        01 LK-R PIC S9(9) COMP-5.
        PROCEDURE DIVISION USING BY VALUE LK-N RETURNING LK-R.
            MOVE LK-N TO LK-R.
            GOBACK.
        """;
    String shadowListSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LIST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS CUST.
        SPECIAL-NAMES.
            ALPHABET CUST IS "Z" THRU "A".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X VALUE "A".
        PROCEDURE DIVISION.
            IF WS-A > "B"
                STOP RUN
            END-IF.
            STOP RUN.
        """;
    String shadowThreadLocalSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. THREAD-LOCAL IS RECURSIVE.
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-X PIC 9 VALUE 1.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    String shadowIobeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INDEX-OUT-OF-BOUNDS-EXCEPTION.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR PIC X(4) VALUE "ABCD".
        LINKAGE SECTION.
        01 LK-GRP.
           05 LK-F PIC X(2).
        PROCEDURE DIVISION USING LK-GRP.
            CALL "NOP" USING WS-STR(1:2).
            GOBACK.
        """;
    String shadowUoeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSUPPORTED-OPERATION-EXCEPTION.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9 VALUE 1.
        LINKAGE SECTION.
        01 LK-EXT.
           05 LK-TBL PIC X OCCURS 1 TO 3 TIMES DEPENDING ON WS-CNT.
           05 LK-TAIL PIC X.
        PROCEDURE DIVISION USING LK-EXT.
            GOBACK.
        """;
    String shadowMembersSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MEMBER-SHADOW.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 IS-INITIAL PIC X VALUE "A".
        01 IS-RECURSIVE PIC X VALUE "B".
        01 CLOSE-FILES PIC X VALUE "C".
        LOCAL-STORAGE SECTION.
        01 LS-V PIC 9 VALUE 1.
        LINKAGE SECTION.
        01 LK-P PIC X(2).
        PROCEDURE DIVISION USING LK-P.
            PERFORM EXEC-PROGRAM-BODY.
            PERFORM INIT-LOCAL-STORAGE.
            PERFORM REQUIRE-LINKAGE.
            PERFORM REQUIRE-LINKAGE-OBJ.
            GOBACK.
        EXEC-PROGRAM-BODY.
            CONTINUE.
        INIT-LOCAL-STORAGE.
            CONTINUE.
        REQUIRE-LINKAGE.
            CONTINUE.
        REQUIRE-LINKAGE-OBJ.
            CONTINUE.
        """;
    Path acFile = tempDir.resolve("dummy_ac.txt");
    String shadowAutoCloseSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. AUTO-CLOSEABLE.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 R1 PIC X(4).
        PROCEDURE DIVISION.
            OPEN OUTPUT F1.
            MOVE "TEST" TO R1.
            WRITE R1.
        """
            .formatted(acFile.toAbsolutePath().toString().replace("\\", "/"));

    List<GeneratedJava> units =
        List.of(
            generateUnit("rc_caller.cbl", callerSrc),
            generateUnit("rc_callee.cbl", calleeSrc),
            generateUnit("obj_null_sub.cbl", objNullSrc),
            generateUnit("short_ret.cbl", shortRetSrc),
            generateUnit("shadow_number.cbl", shadowNumberSrc),
            generateUnit("shadow_list.cbl", shadowListSrc),
            generateUnit("shadow_tl.cbl", shadowThreadLocalSrc),
            generateUnit("shadow_iobe.cbl", shadowIobeSrc),
            generateUnit("shadow_uoe.cbl", shadowUoeSrc),
            generateUnit("shadow_members.cbl", shadowMembersSrc),
            generateUnit("shadow_ac.cbl", shadowAutoCloseSrc));
    Path classesDir = compileWithXlintAllWerror(units);

    // Verify ClassFileInspector accepts minimal file-I/O program implementing AutoCloseable.
    Path acClass = classesDir.resolve("AutoCloseable.class");
    assertTrue(Files.exists(acClass));
    assertEquals(
        new dev.cblang.compiler.ClassFileInspector.Parsed("AutoCloseable", true),
        dev.cblang.compiler.ClassFileInspector.inspect(acClass));

    try (URLClassLoader cl =
        new URLClassLoader(
            new URL[] {classesDir.toUri().toURL()},
            CobolSubprogramSpecTest.class.getClassLoader())) {
      assertTrue(AutoCloseable.class.isAssignableFrom(cl.loadClass("AutoCloseable")));

      CblSubprogram badObjRet =
          new CblSubprogram() {
            @Override
            public String programId() {
              return "BAD-OBJ-RET";
            }

            @Override
            public Object invoke(CblArg[] args, boolean hasReturning) {
              return Integer.valueOf(123);
            }
          };
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .console(new CblConsole(new java.io.ByteArrayInputStream(new byte[0]), ps, ps))
              .registerProgram(
                  "NO-RET-RC",
                  c ->
                      new CblSubprogram() {
                        @Override
                        public String programId() {
                          return "NO-RET-RC";
                        }

                        @Override
                        public Object invoke(CblArg[] args, boolean hasReturning) {
                          c.setReturnCode(99);
                          return null;
                        }
                      })
              .registerProgram(
                  "NUM-RET-RC",
                  c ->
                      new CblSubprogram() {
                        @Override
                        public String programId() {
                          return "NUM-RET-RC";
                        }

                        @Override
                        public Object invoke(CblArg[] args, boolean hasReturning) {
                          return Long.valueOf(88L);
                        }
                      })
              .registerProgram("BAD-OBJ-RET", c -> badObjRet)
              .build();
      Object caller =
          cl.loadClass("RcCaller").getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cl.loadClass("RcCaller").getMethod("run").invoke(caller);
      String output = baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
      assertEquals(
          String.join(
                  "\n",
                  "RC1=000000050",
                  "RC2=000000077",
                  "RC3=000000088",
                  "NULLS=OK",
                  "SR=[AB    ]",
                  "CAUGHT=Y")
              + "\n",
          output);

      // Verify minimal AutoCloseable file-I/O program closes cleanly via CANCEL without reflection.
      CblRuntimeContext acCtx = CblRuntimeContext.builder().build();
      acCtx
          .programRegistry()
          .call("AUTO-CLOSEABLE", new CblArg[0], false, cl.loadClass("AutoCloseable"));
      acCtx.programRegistry().cancel("AUTO-CLOSEABLE");
      assertTrue(Files.exists(acFile));
      assertEquals("TEST", Files.readString(acFile, StandardCharsets.UTF_8).trim());
    }
  }

  @Test
  void objectRefWideningByReferenceThrowsCblLinkageExceptionInsteadOfHeapPollution()
      throws Exception {
    String callerSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WIDEN-CALLER.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION.
            INVOKE JSTR "valueOf" USING "hi" RETURNING WS-STR.
            CALL "WIDEN-SUB" USING BY REFERENCE WS-STR.
            STOP RUN.
        """;
    String calleeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WIDEN-SUB.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JINT IS "java.lang.Integer".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC S9(9) COMP-5 VALUE 42.
        LINKAGE SECTION.
        01 LK-OBJ USAGE OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY REFERENCE LK-OBJ.
            INVOKE JINT "valueOf" USING WS-N RETURNING LK-OBJ.
            GOBACK.
        """;
    List<GeneratedJava> units =
        List.of(
            generateUnit("widen_caller.cbl", callerSrc), generateUnit("widen_sub.cbl", calleeSrc));
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblSubprogram caller = newSubprogram(cl, "WidenCaller", ctx);
      assertThrows(CblLinkageException.class, () -> caller.invoke(new CblArg[0], false));
    }
  }

  @Test
  void callReturningStringAppliesJustifiedRight() throws Exception {
    String callerSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-JUST.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SHORT PIC X(5) JUSTIFIED RIGHT.
        01 WS-LONG  PIC X(5) JUSTIFIED RIGHT.
        PROCEDURE DIVISION.
            CALL "STR-SHORT" RETURNING WS-SHORT.
            CALL "STR-LONG" RETURNING WS-LONG.
            DISPLAY "[" WS-SHORT "][" WS-LONG "]".
            STOP RUN.
        """;
    GeneratedJava unit = generateUnit("ret_just.cbl", callerSrc);
    Path classesDir = compileWithXlintAllWerror(List.of(unit));
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .console(
                  new CblConsole(
                      java.io.InputStream.nullInputStream(),
                      new PrintStream(baos, true, StandardCharsets.UTF_8),
                      System.err))
              .registerProgram(
                  "STR-SHORT",
                  c ->
                      new CblSubprogram() {
                        @Override
                        public String programId() {
                          return "STR-SHORT";
                        }

                        @Override
                        public Object invoke(CblArg[] args, boolean hasReturning) {
                          return "AB";
                        }
                      })
              .registerProgram(
                  "STR-LONG",
                  c ->
                      new CblSubprogram() {
                        @Override
                        public String programId() {
                          return "STR-LONG";
                        }

                        @Override
                        public Object invoke(CblArg[] args, boolean hasReturning) {
                          return "ABCDEFGH";
                        }
                      })
              .build();
      Object inst =
          cl.loadClass("RetJust").getConstructor(CblRuntimeContext.class).newInstance(ctx);
      cl.loadClass("RetJust").getMethod("run").invoke(inst);
    }
    assertEquals("[   AB][DEFGH]", baos.toString(StandardCharsets.UTF_8).trim());
  }

  @Test
  void byValueNonObjectRejectsNullByObjectArg() throws Exception {
    String calleeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAL-ALPHA.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-STR PIC X(6).
        PROCEDURE DIVISION USING BY VALUE LK-STR.
            GOBACK.
        """;
    GeneratedJava unit = generateUnit("val_alpha.cbl", calleeSrc);
    Path classesDir = compileWithXlintAllWerror(List.of(unit));
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblSubprogram callee = newSubprogram(cl, "ValAlpha", ctx);
      assertThrows(
          CblLinkageException.class,
          () -> callee.invoke(new CblArg[] {CblArg.byValue((Object) null)}, false));
      // Arbitrary non-CharSequence object must also be rejected for non-numeric BY VALUE.
      assertThrows(
          CblLinkageException.class,
          () -> callee.invoke(new CblArg[] {CblArg.byValue(Integer.valueOf(123))}, false));
      // Dynamic BY REFERENCE passed into BY VALUE must be rejected with CblLinkageException.
      assertThrows(
          CblLinkageException.class,
          () -> callee.invoke(new CblArg[] {CblArg.byReference(CblSlice.of(new byte[6]))}, false));
    }
  }

  @Test
  void pass4SubprogramLinkageCleanupFigurativesReturnCodeAndOnExceptionRegressions()
      throws Exception {
    String callerSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-CALLER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RET PIC X(4) VALUE "KEEP".
        01 WS-MISSING PIC X(12) VALUE "NO-SUCH-SUB ".
        PROCEDURE DIVISION.
            MOVE 7 TO RETURN-CODE.
            CALL "P4-FIG" USING BY CONTENT SPACES
                                BY CONTENT ZERO
                                BY CONTENT HIGH-VALUES
                                BY CONTENT ALL "AB".
            DISPLAY "RC-AFTER-NORM=" RETURN-CODE.
            MOVE 19 TO RETURN-CODE.
            CALL "P4-RET" RETURNING WS-RET.
            DISPLAY "RET=" WS-RET "|RC-AFTER-RET=" RETURN-CODE.
            MOVE "SAFE" TO WS-RET.
            CALL WS-MISSING RETURNING WS-RET
                ON EXCEPTION DISPLAY "EX-RET=" WS-RET
            END-CALL.
            STOP RUN.
        """;
    String figSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-FIG.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-SP PIC X(3).
        01 LK-ZR PIC 9(3).
        01 LK-HI PIC X(2).
        01 LK-AL PIC X(5).
        PROCEDURE DIVISION USING LK-SP LK-ZR LK-HI LK-AL.
            DISPLAY "ENTRY-RC=" RETURN-CODE.
            IF LK-SP = SPACES AND LK-HI = HIGH-VALUES
                DISPLAY "FIG=" LK-ZR "|" LK-AL
            END-IF.
            MOVE 33 TO RETURN-CODE.
            GOBACK.
        """;
    String retSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT PIC X(4).
        PROCEDURE DIVISION RETURNING LK-OUT.
            DISPLAY "RET-ENTRY-RC=" RETURN-CODE.
            MOVE "DONE" TO LK-OUT.
            MOVE 88 TO RETURN-CODE.
            GOBACK.
        """;
    String cleanSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4-CLEAN.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        01 LK-BIN PIC S9(4) COMP.
        PROCEDURE DIVISION USING LK-A LK-BIN.
            IF LK-A IS OMITTED
                DISPLAY "OMITTED=Y"
            ELSE
                DISPLAY "OMITTED=N|" LK-A
            END-IF.
            IF LK-BIN IS NUMERIC
                DISPLAY "BIN=NUM"
            END-IF.
            GOBACK.
        """;
    List<GeneratedJava> units =
        List.of(
            generateUnit("p4_caller.cbl", callerSrc),
            generateUnit("p4_fig.cbl", figSrc),
            generateUnit("p4_ret.cbl", retSrc),
            generateUnit("p4_clean.cbl", cleanSrc));
    Path classesDir = compileWithXlintAllWerror(units);
    try (URLClassLoader cl =
        new URLClassLoader(new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(cl);
      try {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          CblRuntimeContext ctx =
              CblRuntimeContext.builder()
                  .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                  .build();
          Object caller =
              cl.loadClass("P4Caller").getConstructor(CblRuntimeContext.class).newInstance(ctx);
          cl.loadClass("P4Caller").getMethod("run").invoke(caller);
        }
        String expected =
            String.join(
                    "\n",
                    "ENTRY-RC=000000000",
                    "FIG=000|ABABA",
                    "RC-AFTER-NORM=000000033",
                    "RET-ENTRY-RC=000000000",
                    "RET=DONE|RC-AFTER-RET=000000019",
                    "EX-RET=SAFE")
                + "\n";
        assertEquals(expected, baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));

        // Verify call() clears LINKAGE state before subsequent run() AND omitted COMP IS NUMERIC
        // throws CblLinkageException.
        ByteArrayOutputStream baos2 = new ByteArrayOutputStream();
        try (PrintStream ps2 = new PrintStream(baos2, true, StandardCharsets.UTF_8)) {
          CblRuntimeContext ctx2 =
              CblRuntimeContext.builder()
                  .console(new CblConsole(InputStream.nullInputStream(), ps2, ps2))
                  .build();
          CblSubprogram cleanSub = newSubprogram(cl, "P4Clean", ctx2);
          byte[] aBuf = "TEST".getBytes(StandardCharsets.ISO_8859_1);
          byte[] bBuf = new byte[] {0, 5};
          ctx2.programRegistry()
              .callDirect(
                  cleanSub,
                  new CblArg[] {
                    CblArg.byReference(CblSlice.of(aBuf)), CblArg.byReference(CblSlice.of(bBuf))
                  },
                  false);
          // Subsequent direct run() has no LINKAGE bound: LK-A is OMITTED, LK-BIN IS NUMERIC
          // throws.
          InvocationTargetException ite =
              assertThrows(
                  InvocationTargetException.class,
                  () -> cleanSub.getClass().getMethod("run").invoke(cleanSub));
          assertInstanceOf(CblLinkageException.class, ite.getCause());
        }
        assertEquals(
            "OMITTED=N|TEST\nBIN=NUM\nOMITTED=Y\n",
            baos2.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  @Test
  void pass5SignedByValueNestedHandlersGivingStagingAndRecursiveExceptionObject() throws Exception {
    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-SUB-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SUM    PIC S9(4) VALUE 0.
        01 WS-GIV    PIC S9(4) VALUE 0.
        01 WS-STAGE  PIC X(6) VALUE "SAFE!!".
        01 WS-STR    PIC X(3) VALUE SPACES.
        01 WS-PTR    PIC 9(2) VALUE 1.
        01 WS-RES    PIC X(40) VALUE SPACES.
        PROCEDURE DIVISION.
            CALL "P5-ADD-SGN" USING BY VALUE 10 -5 RETURNING WS-SUM.
            DISPLAY "SGN=" WS-SUM.

            CALL "P5-ADD-SGN" USING BY VALUE 20 7 GIVING WS-GIV.
            DISPLAY "GIV=" WS-GIV.

            CALL "NO-OUTER"
                ON EXCEPTION
                    CALL "P5-OK"
                        NOT ON EXCEPTION
                            DISPLAY "INNER-NOT-EX"
                    END-CALL
                NOT ON EXCEPTION
                    DISPLAY "OUTER-NOT-EX-BAD"
            END-CALL.

            CALL "P5-OK"
                ON EXCEPTION
                    CALL "NO-INNER"
                        NOT ON EXCEPTION
                            DISPLAY "INNER-BAD"
                    END-CALL
                NOT ON EXCEPTION
                    DISPLAY "OUTER-NOT-EX-OK"
            END-CALL.

            MOVE 1 TO WS-PTR.
            CALL "NO-OVF"
                ON OVERFLOW
                    STRING "ABCDEF" DELIMITED BY SIZE INTO WS-STR WITH POINTER WS-PTR
                NOT ON OVERFLOW
                    DISPLAY "OVF-NOT-BAD"
            END-CALL.
            DISPLAY "STR=" WS-STR "|PTR=" WS-PTR.

            MOVE 1 TO WS-PTR.
            CALL "P5-OK"
                ON OVERFLOW
                    STRING "ZZZ" DELIMITED BY SIZE INTO WS-STR WITH POINTER WS-PTR
                NOT ON OVERFLOW
                    DISPLAY "OVF-NOT-OK"
            END-CALL.

            MOVE "SAFE!!" TO WS-STAGE.
            CALL "P5-STAGE-SHORT" RETURNING WS-STAGE
                ON EXCEPTION
                    DISPLAY "STAGE-EX=" WS-STAGE
                NOT ON EXCEPTION
                    DISPLAY "STAGE-BAD=" WS-STAGE
            END-CALL.

            CALL "P5-REC-EX" USING BY VALUE 2.
            STOP RUN.
        """;
    String addSgnSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-ADD-SGN.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A   PIC S9(4).
        01 LK-B   PIC S9(4).
        01 LK-OUT PIC S9(4).
        PROCEDURE DIVISION USING BY VALUE LK-A LK-B RETURNING LK-OUT.
            DISPLAY "ARGS=" LK-A "|" LK-B.
            COMPUTE LK-OUT = LK-A + LK-B.
            GOBACK.
        """;
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-OK.
        PROCEDURE DIVISION.
            GOBACK.
        """;
    String stageShortSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-STAGE-SHORT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT PIC X(10).
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "DIRTY!!!!!" TO LK-OUT.
            GOBACK.
        """;
    String stageBoomSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-STAGE-BOOM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT PIC X(6).
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "DIRTY!" TO LK-OUT.
            CALL "P5-MISSING-CALLEE".
            GOBACK.
        """;
    String stageBoomDrvSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-STAGE-DRV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STAGE PIC X(6) VALUE "SAFE!!".
        LINKAGE SECTION.
        01 LK-MODE PIC 9.
        PROCEDURE DIVISION USING BY VALUE LK-MODE.
            IF LK-MODE = 1
                MOVE "SAFE!!" TO WS-STAGE
                CALL "P5-STAGE-BOOM" RETURNING WS-STAGE
                    ON EXCEPTION DISPLAY "STAGE-BOOM-EX-BAD=" WS-STAGE
                    NOT ON EXCEPTION DISPLAY "STAGE-BOOM-OK-BAD=" WS-STAGE
                END-CALL
            ELSE
                DISPLAY "STAGE-AFTER=" WS-STAGE
            END-IF.
            GOBACK.
        """;
    String recExSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5-REC-EX IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-INT IS "java.lang.Integer".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-NEXT PIC 9 VALUE 0.
        01 LS-MSG  PIC X(36) VALUE SPACES.
        01 LS-VAL  PIC S9(9) COMP-5 VALUE 0.
        LINKAGE SECTION.
        01 LK-DEPTH PIC 9.
        PROCEDURE DIVISION USING BY VALUE LK-DEPTH.
            IF EXCEPTION-OBJECT = NULL
                DISPLAY "D" LK-DEPTH "-INIT=NULL"
            ELSE
                DISPLAY "D" LK-DEPTH "-INIT=SET"
            END-IF.
            IF LK-DEPTH = 2
                INVOKE J-INT "parseInt" USING BY VALUE "OUTER-BAD" RETURNING LS-VAL
                    ON EXCEPTION
                        INVOKE EXCEPTION-OBJECT "getMessage" RETURNING LS-MSG
                        DISPLAY "D2-PRE=" LS-MSG
                        COMPUTE LS-NEXT = LK-DEPTH - 1
                        CALL "P5-REC-EX" USING BY VALUE LS-NEXT
                        INVOKE EXCEPTION-OBJECT "getMessage" RETURNING LS-MSG
                        DISPLAY "D2-POST=" LS-MSG
                END-INVOKE
            ELSE
                INVOKE J-INT "parseInt" USING BY VALUE "INNER-BAD" RETURNING LS-VAL
                    ON EXCEPTION
                        INVOKE EXCEPTION-OBJECT "getMessage" RETURNING LS-MSG
                        DISPLAY "D1-EX=" LS-MSG
                END-INVOKE
            END-IF.
            GOBACK.
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      String out =
          compileAndRun(
                  "P5-SUB-MAIN",
                  Map.of(
                      "main", mainSrc,
                      "addsgn", addSgnSrc,
                      "ok", okSrc,
                      "stageshort", stageShortSrc,
                      "recex", recExSrc),
                  enc)
              .replace("\r\n", "\n");
      String[] lines = out.split("\n");
      assertEquals(14, lines.length, () -> enc.name() + ":\n" + out);
      assertEquals("ARGS=0010|-0005", lines[0], enc.name());
      assertEquals("SGN=0005", lines[1], enc.name());
      assertEquals("ARGS=0020|0007", lines[2], enc.name());
      assertEquals("GIV=0027", lines[3], enc.name());
      assertEquals("INNER-NOT-EX", lines[4], enc.name());
      assertEquals("OUTER-NOT-EX-OK", lines[5], enc.name());
      assertEquals("STR=ABC|PTR=04", lines[6], enc.name());
      assertEquals("OVF-NOT-OK", lines[7], enc.name());
      assertEquals("STAGE-EX=SAFE!!", lines[8], enc.name());
      assertEquals("D2-INIT=NULL", lines[9], enc.name());
      assertTrue(
          lines[10].startsWith("D2-PRE=") && lines[10].contains("OUTER-BAD"),
          () -> enc.name() + ": " + lines[10]);
      assertEquals("D1-INIT=NULL", lines[11], enc.name());
      assertTrue(
          lines[12].startsWith("D1-EX=") && lines[12].contains("INNER-BAD"),
          () -> enc.name() + ": " + lines[12]);
      assertTrue(
          lines[13].startsWith("D2-POST=") && lines[13].contains("OUTER-BAD"),
          () -> enc.name() + ": " + lines[13]);
    }

    // Verify unguarded inner CALL inside P5-STAGE-BOOM propagates post-entry CblCallException
    // past outer ON EXCEPTION while keeping staged WS-STAGE untouched ("SAFE!!").
    Path stageClassesDir =
        compileWithXlintAllWerror(
            List.of(
                generateUnit("stageBoom.cbl", stageBoomSrc),
                generateUnit("stageBoomDrv.cbl", stageBoomDrvSrc)));
    Path stageMeta = stageClassesDir.resolve("META-INF/cblang");
    Files.createDirectories(stageMeta);
    Files.writeString(
        stageMeta.resolve("programs"),
        "P5-STAGE-BOOM=P5StageBoom\nP5-STAGE-DRV=P5StageDrv\n",
        StandardCharsets.UTF_8);
    ByteArrayOutputStream stageOut = new ByteArrayOutputStream();
    PrintStream stagePs = new PrintStream(stageOut, true, StandardCharsets.UTF_8);
    CblRuntimeContext stageCtx =
        CblRuntimeContext.builder()
            .encoding(CblEncoding.ASCII)
            .console(new CblConsole(InputStream.nullInputStream(), stagePs, stagePs))
            .build();
    URL[] stageUrls =
        new URL[] {
          stageClassesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()
        };
    try (URLClassLoader loader =
        new URLClassLoader(stageUrls, CblRuntimeContext.class.getClassLoader())) {
      CblSubprogram drv = newSubprogram(loader, "P5StageDrv", stageCtx);
      CblCallException ex =
          assertThrows(
              CblCallException.class,
              () -> drv.invoke(new CblArg[] {CblArg.byValue(1L)}, false));
      assertTrue(ex.isPostEntry());
      drv.invoke(new CblArg[] {CblArg.byValue(2L)}, false);
    }
    assertEquals(
        "STAGE-AFTER=SAFE!!\n", stageOut.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  @Test
  void pass6CallSignatureValidatorRejectsNonNumericFunctionAndIndexByContentToByValue() {
    String nonNumFnSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-BAD-FN-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(4) VALUE "abcd".
        PROCEDURE DIVISION.
            CALL "P6-VAL-NUM" USING BY CONTENT FUNCTION UPPER-CASE(WS-X).
            STOP RUN.
        END PROGRAM P6-BAD-FN-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-VAL-NUM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC S9(4) COMP-5.
        PROCEDURE DIVISION USING BY VALUE LK-N.
            GOBACK.
        END PROGRAM P6-VAL-NUM.
        """;
    DiagnosticBag fnBag = new DiagnosticBag();
    var fnUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("fn.cbl", nonNumFnSrc, SourceFormat.FREE, fnBag),
                fnBag),
            fnBag);
    assertFalse(fnBag.hasErrors(), () -> fnBag.all().toString());
    SemanticAnalyzer.analyzeCompilationUnit(fnUnit, fnBag, List.of(), "", null, 0);
    assertTrue(
        fnBag.hasErrors(),
        () -> "Expected CallSignatureValidator error for non-numeric FunctionCall BY CONTENT");

    String idxContentSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-BAD-IDX-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NUM PIC 9(4) VALUE 1.
        PROCEDURE DIVISION.
            CALL "P6-VAL-IDX" USING BY CONTENT WS-NUM.
            STOP RUN.
        END PROGRAM P6-BAD-IDX-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-VAL-IDX.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IDX USAGE INDEX.
        PROCEDURE DIVISION USING BY VALUE LK-IDX.
            GOBACK.
        END PROGRAM P6-VAL-IDX.
        """;
    DiagnosticBag idxBag = new DiagnosticBag();
    var idxUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("idx.cbl", idxContentSrc, SourceFormat.FREE, idxBag),
                idxBag),
            idxBag);
    assertFalse(idxBag.hasErrors(), () -> idxBag.all().toString());
    SemanticAnalyzer.analyzeCompilationUnit(idxUnit, idxBag, List.of(), "", null, 0);
    assertTrue(
        idxBag.hasErrors(),
        () ->
            "Expected CallSignatureValidator error for non-index BY CONTENT -> USAGE INDEX VALUE");
  }

  @Test
  void pass6Cobol64ProgramIdMultiCancelDupNestedDisplayCallOptionalProcAndNumericEditedReturning()
      throws Exception {
    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-C64-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I1     PIC 9(2) VALUE 0.
        01 WS-I2     PIC 9(2) VALUE 0.
        01 WS-A1     PIC 9(2) VALUE 0.
        01 WS-A2     PIC 9(2) VALUE 0.
        01 WS-A3     PIC 9(2) VALUE 0.
        01 WS-B1     PIC 9(2) VALUE 0.
        01 WS-B2     PIC 9(2) VALUE 0.
        01 WS-B3     PIC 9(2) VALUE 0.
        01 WS-DYN-ID PIC 9(4) VALUE 42.
        01 WS-GRP-ID-REC.
           05 WS-GRP-ID PIC 9(4) VALUE 42.
        01 WS-D1     PIC 9(2) VALUE 0.
        01 WS-D2     PIC 9(2) VALUE 0.
        01 WS-D3     PIC 9(2) VALUE 0.
        01 WS-ED-INT PIC ZZZ9 VALUE ZERO.
        01 WS-ED-DEC PIC ZZZ9.99 VALUE ZERO.
        PROCEDURE DIVISION.
            CALL "P6-INIT-DOT" USING BY REFERENCE WS-I1.
            CALL "P6-INIT-DOT" USING BY REFERENCE WS-I2.
            DISPLAY "INIT=" WS-I1 "|" WS-I2.

            CALL "P6-ST-A" USING BY REFERENCE WS-A1.
            CALL "P6-ST-A" USING BY REFERENCE WS-A2.
            CALL "P6-ST-B" USING BY REFERENCE WS-B1.
            CALL "P6-ST-B" USING BY REFERENCE WS-B2.
            CANCEL "P6-ST-A" "P6-ST-B".
            CALL "P6-ST-A" USING BY REFERENCE WS-A3.
            CALL "P6-ST-B" USING BY REFERENCE WS-B3.
            DISPLAY "MCAN=" WS-A1 WS-A2 WS-A3 "|" WS-B1 WS-B2 WS-B3.

            CALL WS-DYN-ID USING BY REFERENCE WS-D1.
            CALL WS-GRP-ID USING BY REFERENCE WS-D2.
            CANCEL WS-DYN-ID.
            CALL WS-DYN-ID USING BY REFERENCE WS-D3.
            DISPLAY "DISP=" WS-D1 "|" WS-D2 "|" WS-D3.

            CALL "P6-DUP-OUTER".

            CALL "P6-RC-RET" RETURNING WS-ED-INT.
            DISPLAY "ED-INT=[" WS-ED-INT "]".
            CALL "P6-JAVA-DEC" RETURNING WS-ED-DEC.
            DISPLAY "ED-DEC=[" WS-ED-DEC "]".
            STOP RUN.
        """;
    String initDotSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-INIT-DOT. IS INITIAL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-C.
            MOVE WS-C TO LK-OUT.
            GOBACK.
        """;
    String stASrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-ST-A.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-C.
            MOVE WS-C TO LK-OUT.
            GOBACK.
        """;
    String stBSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-ST-B.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-C.
            MOVE WS-C TO LK-OUT.
            GOBACK.
        """;
    String num0042Src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "0042".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C PIC 9(2) VALUE 0.
        LINKAGE SECTION.
        01 LK-OUT PIC 9(2).
        PROCEDURE DIVISION USING LK-OUT.
            ADD 1 TO WS-C.
            MOVE WS-C TO LK-OUT.
            GOBACK.
        """;
    String rcRetSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-RC-RET.
        PROCEDURE DIVISION.
            MOVE 42 TO RETURN-CODE.
            GOBACK.
        """;
    String dupOuterSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6-DUP-OUTER.
        PROCEDURE DIVISION.
            CALL "P6-BR-A".
            CALL "P6-BR-B".
            CALL "P6-DATA-ONLY".
            DISPLAY "DATA-ONLY=OK".
            GOBACK.

            IDENTIFICATION DIVISION.
            PROGRAM-ID. P6-BR-A.
            PROCEDURE DIVISION.
                CALL "P6-HELPER".
                GOBACK.
                IDENTIFICATION DIVISION.
                PROGRAM-ID. P6-HELPER.
                PROCEDURE DIVISION.
                    DISPLAY "HELPER=A".
                    GOBACK.
                END PROGRAM P6-HELPER.
            END PROGRAM P6-BR-A.

            IDENTIFICATION DIVISION.
            PROGRAM-ID. P6-BR-B.
            PROCEDURE DIVISION.
                CALL "P6-HELPER".
                GOBACK.
                IDENTIFICATION DIVISION.
                PROGRAM-ID. P6-HELPER.
                PROCEDURE DIVISION.
                    DISPLAY "HELPER=B".
                    GOBACK.
                END PROGRAM P6-HELPER.
            END PROGRAM P6-BR-B.

            IDENTIFICATION DIVISION.
            PROGRAM-ID. P6-DATA-ONLY.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-UNUSED PIC X(4) VALUE "DATA".
            END PROGRAM P6-DATA-ONLY.
        END PROGRAM P6-DUP-OUTER.
        """;

    List<GeneratedJava> generated =
        List.of(
            generateUnit("main.cbl", mainSrc),
            generateUnit("initdot.cbl", initDotSrc),
            generateUnit("sta.cbl", stASrc),
            generateUnit("stb.cbl", stBSrc),
            generateUnit("n0042.cbl", num0042Src),
            generateUnit("rcret.cbl", rcRetSrc),
            generateUnit("dupouter.cbl", dupOuterSrc));
    Path classesDir = compileWithXlintAllWerror(generated);
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    String indexText =
        "P6-C64-MAIN="
            + generated.get(0).fqcn()
            + "\nP6-INIT-DOT="
            + generated.get(1).fqcn()
            + "\nP6-ST-A="
            + generated.get(2).fqcn()
            + "\nP6-ST-B="
            + generated.get(3).fqcn()
            + "\n0042="
            + generated.get(4).fqcn()
            + "\nP6-RC-RET="
            + generated.get(5).fqcn()
            + "\nP6-DUP-OUTER="
            + generated.get(6).fqcn()
            + "\n";
    Files.writeString(metaDir.resolve("programs"), indexText, StandardCharsets.UTF_8);

    String expected =
        """
        INIT=01|01
        MCAN=010201|010201
        DISP=01|02|01
        HELPER=A
        HELPER=B
        DATA-ONLY=OK
        ED-INT=[  42]
        ED-DEC=[  12.34]
        """;

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047)) {
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
          URLClassLoader cl =
              new URLClassLoader(
                  new URL[] {classesDir.toUri().toURL()}, getClass().getClassLoader())) {
        ClassLoader prev = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(cl);
        try {
          CblRuntimeContext ctx =
              CblRuntimeContext.builder()
                  .encoding(enc)
                  .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
                  .registerProgram(
                      "P6-JAVA-DEC",
                      new CblSubprogram() {
                        @Override
                        public String programId() {
                          return "P6-JAVA-DEC";
                        }

                        @Override
                        public Object invoke(CblArg[] args, boolean hasReturning) {
                          return new java.math.BigDecimal("12.34");
                        }
                      })
                  .build();
          Object main =
              cl.loadClass(generated.get(0).fqcn())
                  .getConstructor(CblRuntimeContext.class)
                  .newInstance(ctx);
          main.getClass().getMethod("run").invoke(main);
        } finally {
          Thread.currentThread().setContextClassLoader(prev);
        }
      }
      assertEquals(
          expected, baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"), enc.name());
    }
  }

  @Test
  void pass7LinkageOffLenAndObjRefFieldCollisionRegressions() throws Exception {
    // F-01: LINKAGE items named LK-REC, LK-REC-LEN, LK-REC-OFF must not collide with
    // companion _off/_len slice fields in either non-recursive or IS RECURSIVE programs.
    // F-02: LINKAGE items named LK-OBJ-REF and LK-OBJ (OBJECT REFERENCE) must not collide
    // with CblObjectRef holder fields in either non-recursive or IS RECURSIVE programs.
    String nonRecSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-COL-SUB.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC PIC X(10).
        01 LK-REC-LEN PIC S9(9) COMP-5.
        01 LK-REC-OFF PIC S9(9) COMP-5.
        01 LK-OBJ-REF PIC X(4).
        01 LK-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING LK-REC LK-REC-LEN LK-REC-OFF LK-OBJ-REF LK-OBJ.
            MOVE "UPDATED-NR" TO LK-REC.
            ADD 10 TO LK-REC-LEN.
            ADD 20 TO LK-REC-OFF.
            MOVE "NR-R" TO LK-OBJ-REF.
            INVOKE J-STR "NEW" USING "OBJ-NR" RETURNING LK-OBJ.
            GOBACK.
        """;
    String recSub =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-COL-REC IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC PIC X(10).
        01 LK-REC-LEN PIC S9(9) COMP-5.
        01 LK-REC-OFF PIC S9(9) COMP-5.
        01 LK-OBJ-REF PIC X(4).
        01 LK-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING LK-REC LK-REC-LEN LK-REC-OFF LK-OBJ-REF LK-OBJ.
            MOVE "UPDATED-RC" TO LK-REC.
            ADD 100 TO LK-REC-LEN.
            ADD 200 TO LK-REC-OFF.
            MOVE "RC-R" TO LK-OBJ-REF.
            INVOKE J-STR "NEW" USING "OBJ-RC" RETURNING LK-OBJ.
            GOBACK.
        """;
    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-COL-MAIN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC PIC X(10) VALUE "INIT      ".
        01 WS-LEN PIC S9(9) COMP-5 VALUE 1.
        01 WS-OFF PIC S9(9) COMP-5 VALUE 2.
        01 WS-OREF PIC X(4) VALUE "INIT".
        01 WS-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION.
            INVOKE J-STR "NEW" USING "START" RETURNING WS-OBJ.
            CALL "P7-COL-SUB" USING WS-REC WS-LEN WS-OFF WS-OREF WS-OBJ.
            DISPLAY "NR=" WS-REC "|" WS-LEN "|" WS-OFF "|" WS-OREF "|" WS-OBJ.
            CALL "P7-COL-REC" USING WS-REC WS-LEN WS-OFF WS-OREF WS-OBJ.
            DISPLAY "RC=" WS-REC "|" WS-LEN "|" WS-OFF "|" WS-OREF "|" WS-OBJ.
            STOP RUN.
        """;

    GeneratedJava nrUnit = generateUnit("p7ColSub.cbl", nonRecSub);
    GeneratedJava rcUnit = generateUnit("p7ColRec.cbl", recSub);
    GeneratedJava mainUnit = generateUnit("p7ColMain.cbl", mainSrc);
    assertTrue(nrUnit.sourceCode().contains("_buf_lkRec_off"));
    assertTrue(nrUnit.sourceCode().contains("_buf_lkRec_len"));
    assertTrue(nrUnit.sourceCode().contains("_cblRef_lkObj"));
    assertTrue(rcUnit.sourceCode().contains("_buf_lkRec_off"));
    assertTrue(rcUnit.sourceCode().contains("_buf_lkRec_len"));
    assertTrue(rcUnit.sourceCode().contains("_cblRef_lkObj"));

    Path classesDir = compileWithXlintAllWerror(List.of(nrUnit, rcUnit, mainUnit));
    Path metaDir = classesDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        "P7-COL-SUB=P7ColSub\nP7-COL-REC=P7ColRec\nP7-COL-MAIN=P7ColMain\n",
        StandardCharsets.UTF_8);

    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .encoding(CblEncoding.ASCII)
            .console(new CblConsole(InputStream.nullInputStream(), ps, ps))
            .build();
    URL[] urls =
        new URL[] {classesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()};
    try (URLClassLoader cl = new URLClassLoader(urls, CblRuntimeContext.class.getClassLoader())) {
      Object inst =
          cl.loadClass("P7ColMain").getConstructor(CblRuntimeContext.class).newInstance(ctx);
      inst.getClass().getMethod("run").invoke(inst);
    }
    assertEquals(
        "NR=UPDATED-NR|000000011|000000022|NR-R|OBJ-NR\n"
            + "RC=UPDATED-RC|000000111|000000222|RC-R|OBJ-RC\n",
        baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  @Test
  void pass7OnExceptionPostEntryIsolationAndNoDeadControlFlowImport() throws Exception {
    // F-04 & F-21: Unguarded transitive CALL "NO-SUCH" inside an entered callee must NOT be
    // swallowed by outer CALL ... ON EXCEPTION or ON OVERFLOW, and CALL ... ON EXCEPTION must
    // not pull in an unused CblControlFlowSignal import.
    String outerExSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-OUTER-EX.
        PROCEDURE DIVISION.
            CALL "P7-MID-TRANS"
                ON EXCEPTION DISPLAY "OUTER-EX-SWALLOWED-BAD"
                NOT ON EXCEPTION DISPLAY "OUTER-NOT-EX-BAD"
            END-CALL.
            STOP RUN.
        """;
    String outerOvfSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-OUTER-OVF.
        PROCEDURE DIVISION.
            CALL "P7-MID-TRANS"
                ON OVERFLOW DISPLAY "OUTER-OVF-SWALLOWED-BAD"
            END-CALL.
            STOP RUN.
        """;
    String midSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-MID-TRANS.
        PROCEDURE DIVISION.
            CALL "NO-SUCH".
            GOBACK.
        """;

    GeneratedJava outerExUnit = generateUnit("p7OuterEx.cbl", outerExSrc);
    GeneratedJava outerOvfUnit = generateUnit("p7OuterOvf.cbl", outerOvfSrc);
    GeneratedJava midUnit = generateUnit("p7MidTrans.cbl", midSrc);
    assertFalse(
        outerExUnit.sourceCode().contains("CblControlFlowSignal"),
        () -> "Unexpected CblControlFlowSignal in:\n" + outerExUnit.sourceCode());
    assertFalse(
        outerOvfUnit.sourceCode().contains("CblControlFlowSignal"),
        () -> "Unexpected CblControlFlowSignal in:\n" + outerOvfUnit.sourceCode());
    compileWithXlintAllWerror(List.of(outerExUnit, outerOvfUnit, midUnit));

    InvocationTargetException exIte =
        assertThrows(
            InvocationTargetException.class,
            () ->
                compileAndRun(
                    "P7-OUTER-EX",
                    Map.of("outer", outerExSrc, "mid", midSrc),
                    CblEncoding.ASCII));
    CblCallException callEx = assertInstanceOf(CblCallException.class, exIte.getCause());
    assertTrue(callEx.isPostEntry());

    InvocationTargetException ovfIte =
        assertThrows(
            InvocationTargetException.class,
            () ->
                compileAndRun(
                    "P7-OUTER-OVF",
                    Map.of("outer", outerOvfSrc, "mid", midSrc),
                    CblEncoding.ASCII));
    CblCallException ovfEx = assertInstanceOf(CblCallException.class, ovfIte.getCause());
    assertTrue(ovfEx.isPostEntry());
  }

  @Test
  void pass7ByReferenceOmittedForwardingAndReturningMismatchRegressions() throws Exception {
    // F-11: MAIN -> MID(OMITTED) -> LEAF(BY REFERENCE LK-OPT) succeeds for both buffer-backed
    // and OBJECT REFERENCE 01/77 LINKAGE roots, while BY CONTENT forwarding still throws.
    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-FWD-MAIN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BUF PIC X(4) VALUE "LIVE".
        01 WS-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION.
            CALL "P7-FWD-MID" USING BY REFERENCE OMITTED BY REFERENCE OMITTED.
            INVOKE J-STR "NEW" USING "HELO" RETURNING WS-OBJ.
            CALL "P7-FWD-MID" USING BY REFERENCE WS-BUF BY REFERENCE WS-OBJ.
            DISPLAY "AFTER=" WS-BUF "|" WS-OBJ.
            STOP RUN.
        """;
    String midSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-FWD-MID.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OPT PIC X(4).
        01 LK-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING BY REFERENCE LK-OPT BY REFERENCE LK-OBJ.
            CALL "P7-FWD-LEAF" USING BY REFERENCE LK-OPT BY REFERENCE LK-OBJ.
            GOBACK.
        """;
    String leafSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-FWD-LEAF.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OPT PIC X(4).
        01 LK-OBJ USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING BY REFERENCE LK-OPT BY REFERENCE LK-OBJ.
            IF LK-OPT IS OMITTED
                DISPLAY "BUF=OMITTED"
            ELSE
                DISPLAY "BUF=" LK-OPT
                MOVE "DONE" TO LK-OPT
            END-IF.
            IF LK-OBJ IS OMITTED
                DISPLAY "OBJ=OMITTED"
            ELSE
                DISPLAY "OBJ=" LK-OBJ
                INVOKE J-STR "NEW" USING "MOD!" RETURNING LK-OBJ
            END-IF.
            GOBACK.
        """;

    assertEquals(
        "BUF=OMITTED\nOBJ=OMITTED\nBUF=LIVE\nOBJ=HELO\nAFTER=DONE|MOD!\n",
        compileAndRun(
                "P7-FWD-MAIN",
                Map.of("main", mainSrc, "mid", midSrc, "leaf", leafSrc),
                CblEncoding.ASCII)
            .replace("\r\n", "\n"));

    // Negative test: BY CONTENT forwarding of an OMITTED LINKAGE item must still throw.
    String badContentMain =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-CONT-MAIN.
        PROCEDURE DIVISION.
            CALL "P7-CONT-MID" USING BY REFERENCE OMITTED.
            STOP RUN.
        """;
    String badContentMid =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-CONT-MID.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OPT PIC X(4).
        PROCEDURE DIVISION USING BY REFERENCE LK-OPT.
            CALL "P7-FWD-LEAF" USING BY CONTENT LK-OPT BY REFERENCE OMITTED.
            GOBACK.
        """;
    InvocationTargetException contIte =
        assertThrows(
            InvocationTargetException.class,
            () ->
                compileAndRun(
                    "P7-CONT-MAIN",
                    Map.of("main", badContentMain, "mid", badContentMid, "leaf", leafSrc),
                    CblEncoding.ASCII));
    assertInstanceOf(CblLinkageException.class, contIte.getCause());

    // F-22 & F-24: LOCAL-STORAGE plain items omit redundant field initializers, generic
    // REPOSITORY classes compile cleanly under -Xlint:all -Werror, and OBJECT REFERENCE
    // RETURNING mismatch reports a RETURNING error rather than a USING arity error.
    String retObjGenSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7-GEN-RET IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-LIST IS "java.util.List".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-CNT PIC 9(4) VALUE 7.
        LINKAGE SECTION.
        01 LK-IN  USAGE OBJECT REFERENCE J-LIST.
        01 LK-OUT USAGE OBJECT REFERENCE J-LIST.
        PROCEDURE DIVISION USING BY REFERENCE LK-IN RETURNING LK-OUT.
            SET LK-OUT TO LK-IN.
            GOBACK.
        """;
    GeneratedJava retObjGenUnit = generateUnit("p7GenRet.cbl", retObjGenSrc);
    assertFalse(
        retObjGenUnit.sourceCode().contains("long lsCnt = 7L;"),
        () -> "Unexpected duplicate _Frame initializer in:\n" + retObjGenUnit.sourceCode());
    Path genClassesDir = compileWithXlintAllWerror(List.of(retObjGenUnit));
    URL[] genUrls =
        new URL[] {
          genClassesDir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()
        };
    try (URLClassLoader cl =
        new URLClassLoader(genUrls, CblRuntimeContext.class.getClassLoader())) {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblSubprogram sub = newSubprogram(cl, "P7GenRet", ctx);
      CblLinkageException retMismatch =
          assertThrows(
              CblLinkageException.class,
              () ->
                  sub.invoke(
                      new CblArg[] {CblArg.OMITTED, CblArg.byReference(CblSlice.of(new byte[4]))},
                      true));
      assertTrue(
          retMismatch.getMessage().contains("RETURNING"),
          () -> "Expected RETURNING mismatch message, got: " + retMismatch.getMessage());
      assertFalse(
          retMismatch.getMessage().contains("USING argument(s)"),
          () -> "Should not report USING arity error, got: " + retMismatch.getMessage());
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
      ok =
          Boolean.TRUE.equals(
              compiler.getTask(out, fm, collector, options, null, javaUnits).call());
    }
    assertTrue(
        ok && collector.getDiagnostics().isEmpty(),
        () -> "Expected zero -Xlint:all warnings/errors, got: " + collector.getDiagnostics() + out);
    return outDir;
  }

  private static CblSubprogram newSubprogram(
      URLClassLoader loader, String className, CblRuntimeContext ctx) throws Exception {
    Class<?> cls = loader.loadClass(className);
    Constructor<?> ctor = cls.getDeclaredConstructor(CblRuntimeContext.class);
    return (CblSubprogram) ctor.newInstance(ctx);
  }

  private static GeneratedJava generateUnit(String fileName, String source) {
    DiagnosticBag bag = new DiagnosticBag();
    var unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(fileName, source, SourceFormat.FREE, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> fileName + ": " + bag.all());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertFalse(bag.hasErrors(), () -> fileName + ": " + bag.all());
    return JavaCodeGenerator.generate(analyzed.getFirst());
  }
}
