package dev.cblang.codegen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.cblang.ast.Program;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.FixedFormatPreprocessor;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnterpriseCobolCodegenTest {
  @TempDir Path tempDir;

  private record RunResult(String stdout, String stderr, int returnCode) {}

  private DiagnosticBag analyzeOnly(String cobol) {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = FixedFormatPreprocessor.preprocess("m33.cbl", cobol, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    Program program = Parser.parse(tokens, bag);
    SemanticAnalyzer.analyze(program, bag);
    return bag;
  }

  private RunResult compileAndRun(String cobol, CblRuntimeContext ctx) throws Exception {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = FixedFormatPreprocessor.preprocess("m33.cbl", cobol, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    Program program = Parser.parse(tokens, bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(program, bag);
    if (bag.hasErrors()) {
      StringBuilder sb = new StringBuilder("Unexpected COBOL errors:\n");
      for (Diagnostic d : bag.errors()) {
        sb.append("  ").append(d.format()).append('\n');
      }
      fail(sb.toString());
    }
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    Path outDir = tempDir.resolve(gen.className() + "_" + System.nanoTime());
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(
        compiled.success(),
        () -> "javac failed:\n" + compiled.diagnostics() + "\n--- SOURCE ---\n" + gen.sourceCode());

    PrintStream origOut = System.out;
    PrintStream origErr = System.err;
    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> cls = loader.loadClass(gen.className());
      Object instance =
          ctx != null
              ? cls.getConstructor(CblRuntimeContext.class).newInstance(ctx)
              : cls.getConstructor().newInstance();
      System.setOut(new PrintStream(outBuf, true, StandardCharsets.UTF_8));
      System.setErr(new PrintStream(errBuf, true, StandardCharsets.UTF_8));
      Method run = cls.getMethod("run");
      run.invoke(instance);
      int rc = (int) cls.getMethod("getReturnCode").invoke(instance);
      return new RunResult(
          outBuf.toString(StandardCharsets.UTF_8), errBuf.toString(StandardCharsets.UTF_8), rc);
    } finally {
      System.setOut(origOut);
      System.setErr(origErr);
    }
  }

  private RunResult compileAndRun(String cobol) throws Exception {
    return compileAndRun(cobol, null);
  }

  @Test
  void editedPicsDeeditingJustifiedBlankWhenZeroComp5AndPScaling() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-DATA.
        AUTHOR. CBLANG-TEST.
        DATE-WRITTEN. 2026-12-10.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-AMT      PIC S9(5)V99 VALUE 1234.56.
        01 WS-NEG      PIC S9(5)V99 VALUE -123.45.
        01 WS-ED1      PIC $ZZ,ZZ9.99.
        01 WS-ED2      PIC $$$,$$9.99-.
        01 WS-ED3      PIC ZZ,ZZ9.99CR.
        01 WS-ED4      PIC **,**9.99.
        01 WS-AE       PIC XXB99/990.
        01 WS-DEEDIT   PIC S9(5)V99.
        01 WS-BWZ      PIC ZZ,ZZ9.99 BLANK WHEN ZERO.
        01 WS-BWZ-NUM  PIC 9(4) BLANK WHEN ZERO.
        01 WS-RIGHT    PIC X(6) JUSTIFIED RIGHT.
        01 WS-C5       PIC 9(4) COMP-5 VALUE 65535.
        01 WS-TP       PIC 99PPP VALUE 42000.
        01 WS-LP       PIC VPPP99 VALUE 0.00075.
        01 WS-RES      PIC 9(6).
        01 WS-DEC-RES  PIC 9V9(5).
        PROCEDURE DIVISION.
            MOVE WS-AMT TO WS-ED1.
            MOVE WS-NEG TO WS-ED2.
            MOVE WS-NEG TO WS-ED3.
            MOVE 7.50 TO WS-ED4.
            MOVE "AB1234" TO WS-AE.
            MOVE WS-ED3 TO WS-DEEDIT.
            MOVE 0 TO WS-BWZ.
            MOVE 0 TO WS-BWZ-NUM.
            MOVE "HI" TO WS-RIGHT.
            COMPUTE WS-RES = WS-TP + 500.
            COMPUTE WS-DEC-RES = WS-LP * 2.
            DISPLAY "[" WS-ED1 "][" WS-ED2 "][" WS-ED3 "][" WS-ED4 "]".
            DISPLAY "[" WS-AE "][" WS-DEEDIT "]".
            DISPLAY "[" WS-BWZ "][" WS-BWZ-NUM "][" WS-RIGHT "]".
            DISPLAY WS-C5 "|" WS-RES "|" WS-DEC-RES.
            STOP RUN.
        END PROGRAM M33-DATA.
        """;

    RunResult res = compileAndRun(cobol);
    assertEquals(
        "[$ 1,234.56][   $123.45-][   123.45CR][*****7.50]\n"
            + "[AB 12/340][-00123.45]\n"
            + "[         ][    ][    HI]\n"
            + "65535|042500|0.00150\n",
        res.stdout());
  }

  @Test
  void numericEditedSimpleInsertionBoundariesFollowIbmRules() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-IBM-EDIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 IBM-REF    PIC $B*,***,***.**BBDB.
        01 ED-SUP     PIC ZZ/99.
        01 ED-STAR    PIC **B99.
        01 ED-FLTB    PIC $$$B99.
        01 ED-FLTS    PIC $$$/99.
        01 ED-FLTZ    PIC $$$099.
        01 ED-Z0      PIC ZZ099.
        01 ED-LEAD0   PIC 0***.
        01 DEED-AMT   PIC S9(7)V99.
        PROCEDURE DIVISION.
            MOVE -12345.67 TO IBM-REF.
            MOVE IBM-REF TO DEED-AMT.
            DISPLAY "[" IBM-REF "]|" DEED-AMT.
            MOVE 12 TO ED-SUP ED-STAR ED-FLTB ED-FLTS ED-FLTZ ED-Z0.
            DISPLAY "[" ED-SUP "][" ED-STAR "][" ED-FLTB "][" ED-FLTS "][" ED-FLTZ "][" ED-Z0 "]".
            MOVE 123 TO ED-SUP ED-STAR ED-FLTB ED-FLTS ED-FLTZ ED-Z0.
            DISPLAY "[" ED-SUP "][" ED-STAR "][" ED-FLTB "][" ED-FLTS "][" ED-FLTZ "][" ED-Z0 "]".
            MOVE 5 TO ED-LEAD0.
            DISPLAY "[" ED-LEAD0 "]".
            STOP RUN.
        """;

    RunResult res = compileAndRun(cobol);
    assertEquals(
        "[$ ***12,345.67  DB]|-0012345.67\n"
            + "[   12][***12][   $12][   $12][   $12][   12]\n"
            + "[ 1/23][*1 23][ $1 23][ $1/23][ $1023][ 1023]\n"
            + "[0**5]\n",
        res.stdout());
  }

  @Test
  void fractionalComp5StoresNativeValuesInPlainAndBufferedItems() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-FRACTIONAL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 AMT PIC S99V99 COMP-5 VALUE 327.67.
        01 BUCKET.
           05 BACK-AMT PIC S99V99 COMP-5 VALUE -327.68.
        01 WIDE-AMT PIC S999V99.
        01 INT-AMT PIC S999 VALUE -300.
        01 FLOAT-AMT COMP-1 VALUE 123.25.
        01 DOUBLE-AMT COMP-2 VALUE -123.50.
        PROCEDURE DIVISION.
            DISPLAY AMT ":" BACK-AMT.
            MOVE 123.459 TO AMT BACK-AMT.
            DISPLAY AMT ":" BACK-AMT.
            MOVE -327.68 TO WIDE-AMT.
            MOVE WIDE-AMT TO AMT.
            MOVE AMT TO BACK-AMT.
            DISPLAY AMT ":" BACK-AMT.
            MOVE INT-AMT TO AMT.
            MOVE FLOAT-AMT TO BACK-AMT.
            DISPLAY AMT ":" BACK-AMT.
            COMPUTE AMT ROUNDED = 327.666 END-COMPUTE.
            COMPUTE BACK-AMT = DOUBLE-AMT END-COMPUTE.
            DISPLAY AMT ":" BACK-AMT.
            STOP RUN.
        """;
    assertEquals(
        "327.67:-327.68\n"
            + "123.45:123.45\n"
            + "-327.68:-327.68\n"
            + "-300.00:123.25\n"
            + "327.67:-123.50\n",
        compileAndRun(cobol).stdout());
  }

  @Test
  void fractionalComp5MoveFitsOrdinaryDecimalReceiverEvenWithSamePicture() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-RAW.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 BUCKET.
           05 AMT PIC S99V99 COMP-5.
        01 RAW-BUF REDEFINES BUCKET PIC XX.
        01 WIDE-AMT PIC S999V99.
        01 SMALL-AMT PIC S99V99.
        PROCEDURE DIVISION.
            MOVE "09" TO RAW-BUF.
            MOVE AMT TO WIDE-AMT SMALL-AMT.
            DISPLAY WIDE-AMT.
            DISPLAY SMALL-AMT.
            STOP RUN.
        """;
    assertEquals("123.45\n23.45\n", compileAndRun(cobol).stdout());
  }

  @Test
  void comp5CheckedArithmeticUsesPictureBoundsAfterRoundingOrTruncation() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-SIZE-ERROR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 QTY PIC 9(4) COMP-5 VALUE 9999.
        01 AMT PIC S99V99 COMP-5 VALUE 12.34.
        01 BUCKET.
           05 BACK-AMT PIC S99V99 COMP-5 VALUE -12.34.
        01 DOUBLE-AMT COMP-2 VALUE 9999.6.
        01 FLOAT-AMT COMP-1 VALUE -99.996.
        PROCEDURE DIVISION.
            ADD 1 TO QTY
                ON SIZE ERROR DISPLAY "add:" QTY
                NOT ON SIZE ERROR DISPLAY "unexpected success"
            END-ADD.
            COMPUTE QTY ROUNDED = DOUBLE-AMT
                ON SIZE ERROR DISPLAY "rounded integer:" QTY
                NOT ON SIZE ERROR DISPLAY "unexpected success"
            END-COMPUTE.
            ADD 1 TO QTY.
            DISPLAY "unchecked:" QTY.
            COMPUTE AMT = 100.00
                ON SIZE ERROR DISPLAY "decimal:" AMT
                NOT ON SIZE ERROR DISPLAY "unexpected success"
            END-COMPUTE.
            COMPUTE BACK-AMT ROUNDED = FLOAT-AMT
                ON SIZE ERROR DISPLAY "rounded decimal:" BACK-AMT
                NOT ON SIZE ERROR DISPLAY "unexpected success"
            END-COMPUTE.
            COMPUTE BACK-AMT = FLOAT-AMT
                ON SIZE ERROR DISPLAY "unexpected error"
                NOT ON SIZE ERROR DISPLAY "truncated:" BACK-AMT
            END-COMPUTE.
            STOP RUN.
        """;
    assertEquals(
        "add:9999\n"
            + "rounded integer:9999\n"
            + "unchecked:10000\n"
            + "decimal:12.34\n"
            + "rounded decimal:-12.34\n"
            + "truncated:-99.99\n",
        compileAndRun(cobol).stdout());
  }

  @Test
  void unsignedEightByteComp5LiteralsAcceptTruncatedMaxMagnitude() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-UNSIGNED-MAX.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 NN PIC 9(18) COMP-5 VALUE 9223372036854775807.9.
        PROCEDURE DIVISION.
            DISPLAY NN.
            MOVE -9223372036854775807.9 TO NN.
            DISPLAY NN.
            STOP RUN.
        """;
    assertEquals("9223372036854775807\n9223372036854775807\n", compileAndRun(cobol).stdout());
  }

  @Test
  void unsignedEightByteComp5MoveLiteralRejectsHighBit() {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-UNSIGNED-MOVE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 NN PIC 9(18) COMP-5.
        PROCEDURE DIVISION.
            MOVE 9223372036854775808 TO NN.
            STOP RUN.
        """;
    InvocationTargetException ex =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(cobol));
    assertInstanceOf(ArithmeticException.class, ex.getCause());
  }

  @Test
  void unsignedEightByteComp5ValueLiteralRejectsMagnitudeBeyond64Bits() {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-UNSIGNED-VALUE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 NN PIC 9(18) COMP-5 VALUE 18446744073709551616.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    InvocationTargetException ex =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(cobol));
    assertInstanceOf(ArithmeticException.class, ex.getCause());
  }

  @Test
  void refModStringUnstringAndInspect() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-STR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TEXT    PIC X(10) VALUE "ABCDEFGHIJ".
        01 WS-SLICE   PIC X(4).
        01 WS-OUT     PIC X(15) VALUE SPACES.
        01 WS-PTR     PIC 9(2) VALUE 1.
        01 WS-OVF     PIC 9 VALUE 0.
        01 WS-CSV     PIC X(20) VALUE "ONE,,TWO;THREE      ".
        01 WS-P1      PIC X(6).
        01 WS-P2      PIC X(6).
        01 WS-P3      PIC X(6).
        01 WS-D1      PIC X(1).
        01 WS-C1      PIC 9(2).
        01 WS-TAL     PIC 9(2) VALUE 0.
        01 WS-INS     PIC X(12) VALUE "000abaaba   ".
        01 WS-CNT1    PIC 9(2) VALUE 0.
        01 WS-CNT2    PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            MOVE WS-TEXT(3:4) TO WS-SLICE.
            MOVE "XY" TO WS-TEXT(2:2).
            DISPLAY WS-SLICE "|" WS-TEXT(1:6).

            STRING "HELLO   " DELIMITED BY SPACE
                   "-" DELIMITED BY SIZE
                   "WORLD   " DELIMITED BY SPACE
                INTO WS-OUT
                WITH POINTER WS-PTR
                ON OVERFLOW MOVE 1 TO WS-OVF
                NOT ON OVERFLOW MOVE 2 TO WS-OVF
            END-STRING.
            DISPLAY "[" WS-OUT "]|" WS-PTR "|" WS-OVF.

            UNSTRING WS-CSV DELIMITED BY ALL "," OR ";"
                INTO WS-P1 DELIMITER IN WS-D1 COUNT IN WS-C1
                     WS-P2
                     WS-P3
                TALLYING IN WS-TAL
            END-UNSTRING.
            DISPLAY "[" WS-P1 "][" WS-P2 "][" WS-P3 "]|" WS-D1 "|" WS-C1 "|" WS-TAL.

            INSPECT WS-INS TALLYING
                WS-CNT1 FOR LEADING "0"
                WS-CNT2 FOR ALL "a".
            INSPECT WS-INS REPLACING FIRST "aba" BY "XYZ".
            INSPECT WS-INS CONVERTING "ab" TO "AB".
            DISPLAY WS-CNT1 "|" WS-CNT2 "|[" WS-INS "]".
            STOP RUN.
        """;

    RunResult res = compileAndRun(cobol);
    assertEquals(
        "CDEF|AXYDEF\n"
            + "[HELLO-WORLD    ]|12|2\n"
            + "[ONE   ][TWO   ][THREE ]|,|03|03\n"
            + "03|04|[000XYZABA   ]\n",
        res.stdout());
  }

  @Test
  void unstringUsesOriginalOdoWidthForConsumptionAndWriteBack() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSTRING-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT PIC 9 VALUE 4.
        01 GR.
           05 ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT.
        01 SRC PIC X(5) VALUE "2ABCD".
        01 TAIL-ITEM PIC XX VALUE "ZZ".
        01 OWN-GR.
           05 OWN-CNT PIC 9 VALUE 1.
           05 OWN-ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON OWN-CNT.
        PROCEDURE DIVISION.
            UNSTRING SRC INTO CNT GR TAIL-ITEM
                ON OVERFLOW DISPLAY "overflow"
                NOT ON OVERFLOW DISPLAY "ok"
            END-UNSTRING.
            DISPLAY CNT "[" GR "][" TAIL-ITEM "]".
            MOVE 4 TO CNT.
            DISPLAY "storage=[" GR "]".

            MOVE "2XYZ!" TO SRC.
            UNSTRING SRC INTO CNT GR(2:) TAIL-ITEM
                ON OVERFLOW DISPLAY "overflow"
                NOT ON OVERFLOW DISPLAY "ok"
            END-UNSTRING.
            DISPLAY CNT "[" GR "][" TAIL-ITEM "]".
            MOVE 4 TO CNT.
            DISPLAY "storage=[" GR "]".

            MOVE "4WXYZ" TO SRC.
            UNSTRING SRC INTO OWN-GR
                ON OVERFLOW DISPLAY "overflow"
            END-UNSTRING.
            DISPLAY "[" OWN-GR "]".
            STOP RUN.
        """;
    assertEquals(
        "ok\n2[AB][ZZ]\nstorage=[ABCD]\nok\n2[AX][! ]\nstorage=[AXYZ]\n[4WXYZ]\n",
        compileAndRun(cobol).stdout());
  }

  @Test
  void unstringSnapshotsOdoReferenceModificationsAndDelimiterReceivers() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSTRING-ODO-DELIMS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT PIC 9 VALUE 4.
        01 GR.
           05 ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT.
        01 DEL-GR.
           05 DEL-ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT.
        01 DEL-SLICE.
           05 SLICE-ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT.
        01 SRC PIC X(11) VALUE "2,HI--BYE--".
        01 LAST-ITEM PIC XXX.
        PROCEDURE DIVISION.
            MOVE "ABCD" TO GR.
            MOVE "WXYZ" TO DEL-GR.
            MOVE "LMNO" TO DEL-SLICE.
            UNSTRING SRC DELIMITED BY "," OR "--"
                INTO CNT GR(2:CNT - 1) DELIMITER IN DEL-GR
                     LAST-ITEM DELIMITER IN DEL-SLICE(CNT - 2:)
                ON OVERFLOW DISPLAY "overflow"
            END-UNSTRING.
            DISPLAY CNT "[" LAST-ITEM "]".
            MOVE 4 TO CNT.
            DISPLAY "[" GR "][" DEL-GR "][" DEL-SLICE "]".
            STOP RUN.
        """;
    assertEquals("2[BYE]\n[AHI ][--  ][L-- ]\n", compileAndRun(cobol).stdout());
  }

  @Test
  void unstringSnapshotsSubscriptsAndFixedReferenceModifications() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSTRING-RECEIVERS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 JJ PIC 9 VALUE 1.
        01 SRC PIC X(4) VALUE "27AB".
        01 NUMS.
           05 ELEM PIC 9 OCCURS 2 TIMES.
        01 FLAT PIC XX VALUE "..".
        01 REST-ARG PIC XX.
        PROCEDURE DIVISION.
            UNSTRING SRC INTO JJ ELEM(JJ) REST-ARG.
            DISPLAY NUMS "[" REST-ARG "]".

            MOVE 1 TO JJ.
            MOVE "2ZMR" TO SRC.
            UNSTRING SRC INTO JJ FLAT(JJ:JJ) REST-ARG
                ON OVERFLOW DISPLAY "overflow"
            END-UNSTRING.
            DISPLAY "[" FLAT "][" REST-ARG "]".

            MOVE 1 TO JJ.
            UNSTRING SRC INTO JJ FLAT(JJ:) REST-ARG
                ON OVERFLOW DISPLAY "overflow"
            END-UNSTRING.
            DISPLAY "[" FLAT "][" REST-ARG "]".
            STOP RUN.
        """;
    assertEquals("70[AB]\n[Z.][MR]\n[ZM][R ]\n", compileAndRun(cobol).stdout());
  }

  @Test
  void unstringUsesOriginalOccursBoundForAnElement() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSTRING-ODO-ELEM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT PIC 9 VALUE 2.
        01 GR.
           05 ELEM PIC X OCCURS 0 TO 2 DEPENDING ON CNT.
        01 SRC PIC XX VALUE "1Z".
        PROCEDURE DIVISION.
            MOVE "AB" TO GR.
            UNSTRING SRC INTO CNT ELEM(2).
            DISPLAY CNT "[" GR "]".
            MOVE 2 TO CNT.
            DISPLAY "[" GR "]".
            STOP RUN.
        """;
    assertEquals("1[A]\n[AZ]\n", compileAndRun(cobol).stdout());
  }

  @Test
  void unstringSnapshotsDelimiterCountPointerAndTallyLocations() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNSTRING-COUNTERS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 JJ PIC 9 VALUE 1.
        01 SRC PIC X(5) VALUE "2,HI:".
        01 WORD-ARG PIC XX.
        01 GR.
           05 ROW-ARG OCCURS 2 TIMES.
              10 SEP PIC XX JUSTIFIED RIGHT.
              10 CT PIC 9.
              10 POSN PIC 9.
              10 TALL PIC 9(19).
        PROCEDURE DIVISION.
            MOVE ".." TO SEP(1) SEP(2).
            MOVE 1 TO POSN(1).
            MOVE 8 TO POSN(2).
            MOVE 5 TO TALL(1).
            MOVE 8 TO TALL(2).
            UNSTRING SRC DELIMITED BY "," OR ":"
                INTO JJ DELIMITER IN SEP(JJ) COUNT IN CT(JJ)
                     WORD-ARG
                WITH POINTER POSN(JJ)
                TALLYING IN TALL(JJ)
            END-UNSTRING.
            DISPLAY JJ ":" WORD-ARG.
            DISPLAY "[" SEP(1) "]" CT(1) POSN(1) ":" TALL(1).
            DISPLAY "[" SEP(2) "]" CT(2) POSN(2) ":" TALL(2).
            STOP RUN.
        """;
    assertEquals(
        "2:HI\n[ ,]16:0000000000000000007\n[..]08:0000000000000000008\n",
        compileAndRun(cobol).stdout());
  }

  @Test
  void stringSnapshotsPointerLocationAndPreservesOverflowHandling() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STRING-PTR-SNAPSHOT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 DST.
           05 IDX PIC 9 VALUE 1.
        01 PTRS.
           05 PP PIC 9 OCCURS 2 VALUE 1.
        01 BIG-PTRS.
           05 BIG-PP PIC 9(20) OCCURS 2 VALUE 1.
        01 OVF PIC XX VALUE "NO".
        PROCEDURE DIVISION.
            STRING "2" DELIMITED BY SIZE INTO DST WITH POINTER PP(IDX)
                ON OVERFLOW MOVE "OV" TO OVF
                NOT ON OVERFLOW MOVE "OK" TO OVF
            END-STRING.
            DISPLAY DST ":" PTRS ":" OVF.

            MOVE 1 TO IDX.
            MOVE "11" TO PTRS.
            MOVE "NO" TO OVF.
            STRING "23" DELIMITED BY SIZE INTO DST WITH POINTER PP(IDX)
                ON OVERFLOW MOVE "OV" TO OVF
                NOT ON OVERFLOW MOVE "OK" TO OVF
            END-STRING.
            DISPLAY DST ":" PTRS ":" OVF.

            MOVE 1 TO IDX.
            MOVE 0 TO PP(1).
            MOVE 1 TO PP(2).
            MOVE "NO" TO OVF.
            STRING "2" DELIMITED BY SIZE INTO DST WITH POINTER PP(IDX)
                ON OVERFLOW MOVE "OV" TO OVF
                NOT ON OVERFLOW MOVE "OK" TO OVF
            END-STRING.
            DISPLAY DST ":" PTRS ":" OVF.

            MOVE 1 TO IDX.
            MOVE 18446744073709551617 TO BIG-PP(1).
            MOVE 1 TO BIG-PP(2).
            MOVE "NO" TO OVF.
            STRING "2" DELIMITED BY SIZE INTO DST WITH POINTER BIG-PP(IDX)
                ON OVERFLOW MOVE "OV" TO OVF
                NOT ON OVERFLOW MOVE "OK" TO OVF
            END-STRING.
            DISPLAY DST ":" BIG-PP(1) ":" BIG-PP(2) ":" OVF.

            MOVE 1 TO IDX.
            MOVE 1 TO BIG-PP(1).
            MOVE 1 TO BIG-PP(2).
            MOVE "NO" TO OVF.
            STRING "2" DELIMITED BY SIZE INTO DST WITH POINTER BIG-PP(IDX)
                ON OVERFLOW MOVE "OV" TO OVF
                NOT ON OVERFLOW MOVE "OK" TO OVF
            END-STRING.
            DISPLAY DST ":" BIG-PP(1) ":" BIG-PP(2) ":" OVF.
            STOP RUN.
        """;
    assertEquals(
        "2:21:OK\n"
            + "2:21:OV\n"
            + "1:01:OV\n"
            + "1:18446744073709551617:00000000000000000001:OV\n"
            + "2:00000000000000000002:00000000000000000001:OK\n",
        compileAndRun(cobol).stdout());
  }

  @Test
  void inspectTallyingSnapshotsCounterLocationsAndAccumulatesRepeatedStorage() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INSPECT-TALLY-SNAPSHOT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC PIC XX VALUE "AB".
        01 SRC2 PIC X(5) VALUE "AABCD".
        01 SRC3 PIC X(10) VALUE "AAAAAAAAAB".
        01 IDX PIC 9 VALUE 1.
        01 CTRS.
           05 CC PIC 9 OCCURS 2 VALUE 0.
        01 ODO-LEN PIC 9 VALUE 2.
        01 ODO-TBL.
           05 OC PIC 9 OCCURS 0 TO 2 DEPENDING ON ODO-LEN.
        PROCEDURE DIVISION.
            INSPECT SRC TALLYING IDX FOR ALL "A" CC(IDX) FOR ALL "B".
            DISPLAY IDX ":" CTRS.

            MOVE 1 TO IDX.
            MOVE "00" TO CTRS.
            INSPECT SRC2 TALLYING
                CC(IDX) FOR ALL "A"
                IDX FOR ALL "B"
                CC(IDX) FOR ALL "C" ALL "D".
            DISPLAY IDX ":" CTRS.

            MOVE 1 TO IDX.
            MOVE 3 TO CC(1).
            MOVE 0 TO CC(2).
            INSPECT SRC TALLYING CC(1) FOR ALL "A" CC(IDX) FOR ALL "B".
            DISPLAY CTRS.

            MOVE 0 TO OC(1) OC(2).
            INSPECT SRC3 TALLYING ODO-LEN FOR ALL "A" OC(2) FOR ALL "B".
            DISPLAY ODO-LEN.
            MOVE 2 TO ODO-LEN.
            DISPLAY OC(1) OC(2).
            STOP RUN.
        """;
    assertEquals("2:10\n2:40\n50\n1\n01\n", compileAndRun(cobol).stdout());
  }

  @Test
  void intrinsicFunctionsClassSignAndAbbreviatedConditions() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-FN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR     PIC X(10) VALUE "  Hello   ".
        01 WS-NUMSTR  PIC X(12) VALUE " $1,234.50- ".
        01 WS-LEN     PIC 9(2).
        01 WS-NV      PIC S9(6)V99.
        01 WS-MOD     PIC S9(3).
        01 WS-INT     PIC S9(3).
        01 WS-MAX     PIC 9(3).
        01 WS-MIN     PIC 9(3).
        01 WS-A       PIC S9(3) VALUE 7.
        01 WS-DIGITS  PIC X(4) VALUE "1234".
        01 WS-ALPHA   PIC X(4) VALUE "AbC ".
        01 WS-DT      PIC X(8).
        PROCEDURE DIVISION.
            COMPUTE WS-LEN = FUNCTION LENGTH(WS-STR).
            COMPUTE WS-NV = FUNCTION NUMVAL-C(WS-NUMSTR "$").
            COMPUTE WS-MOD = FUNCTION MOD(-11 3).
            COMPUTE WS-INT = FUNCTION INTEGER(-3.2).
            COMPUTE WS-MAX = FUNCTION MAX(4 19 8).
            COMPUTE WS-MIN = FUNCTION MIN(4 19 8).
            MOVE FUNCTION CURRENT-DATE(1:8) TO WS-DT.
            DISPLAY WS-LEN "|" WS-NV "|" WS-MOD "|" WS-INT "|" WS-MAX "|" WS-MIN.
            DISPLAY "[" FUNCTION TRIM(WS-STR) "][" FUNCTION UPPER-CASE(FUNCTION TRIM(WS-STR)) "]["
                    FUNCTION LOWER-CASE(FUNCTION TRIM(WS-STR)) "][" FUNCTION REVERSE("ABCD") "]".
            IF WS-DIGITS IS NUMERIC AND WS-ALPHA IS ALPHABETIC AND WS-A IS POSITIVE
                DISPLAY "CLS-OK"
            END-IF.
            IF WS-A = 1 OR 7
                DISPLAY "ABB-OR"
            END-IF.
            IF WS-A > 5 AND < 10
                DISPLAY "ABB-RANGE"
            END-IF.
            IF WS-A NOT = 1 AND 2
                DISPLAY "ABB-NOT"
            END-IF.
            IF WS-DT IS NUMERIC
                DISPLAY "DT-OK"
            END-IF.
            STOP RUN.
        """;

    RunResult res = compileAndRun(cobol);
    assertEquals(
        "10|-001234.50|001|-004|019|004\n"
            + "[Hello][HELLO][hello][DCBA]\n"
            + "CLS-OK\n"
            + "ABB-OR\n"
            + "ABB-RANGE\n"
            + "ABB-NOT\n"
            + "DT-OK\n",
        res.stdout());
  }

  @Test
  void searchSearchAllUsageIndexCorrespondingFigurativesAndEnv() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-TBL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL.
           05 WS-ROW OCCURS 4 TIMES
                     ASCENDING KEY IS WS-KEY
                     INDEXED BY WS-IX.
              10 WS-KEY PIC 9(3).
              10 WS-VAL PIC X(3).
        01 WS-SAVED-IX USAGE IS INDEX.
        01 WS-G1.
           05 WS-X PIC 9(3) VALUE 10.
           05 WS-Y PIC 9(3) VALUE 20.
           05 WS-S PIC X(3) VALUE "ABC".
        01 WS-G2.
           05 WS-Y PIC 9(3) VALUE 5.
           05 WS-X PIC 9(3) VALUE 3.
           05 WS-S PIC X(3) VALUE "ZZZ".
           05 WS-EXTRA PIC 9(3) VALUE 99.
        01 WS-FIG     PIC X(5) VALUE ALL "AB".
        01 WS-QT      PIC X(3) VALUE QUOTES.
        01 WS-CMD     PIC X(12).
        01 WS-ENV1    PIC X(8).
        01 WS-ENV2    PIC X(8).
        PROCEDURE DIVISION.
            MOVE 100 TO WS-KEY(1). MOVE "AAA" TO WS-VAL(1).
            MOVE 200 TO WS-KEY(2). MOVE "BBB" TO WS-VAL(2).
            MOVE 300 TO WS-KEY(3). MOVE "CCC" TO WS-VAL(3).
            MOVE 400 TO WS-KEY(4). MOVE "DDD" TO WS-VAL(4).

            SET WS-IX TO 1.
            SEARCH WS-ROW
                AT END DISPLAY "LIN-MISS"
                WHEN WS-VAL(WS-IX) = "CCC"
                    SET WS-SAVED-IX TO WS-IX
                    DISPLAY "LIN=" WS-KEY(WS-IX)
            END-SEARCH.

            SEARCH ALL WS-ROW
                AT END DISPLAY "BIN-MISS"
                WHEN WS-KEY(WS-IX) = 200
                    DISPLAY "BIN=" WS-VAL(WS-IX)
            END-SEARCH.

            SEARCH ALL WS-ROW
                AT END DISPLAY "BIN-404"
                WHEN WS-KEY(WS-IX) = 999
                    DISPLAY "NOPE"
            END-SEARCH.

            ADD CORR WS-G1 TO WS-G2.
            DISPLAY WS-X OF WS-G2 "|" WS-Y OF WS-G2 "|" WS-S OF WS-G2 "|" WS-EXTRA.
            SUBTRACT CORR WS-G1 FROM WS-G2.
            MOVE CORR WS-G1 TO WS-G2.
            DISPLAY WS-X OF WS-G2 "|" WS-Y OF WS-G2 "|" WS-S OF WS-G2.
            DISPLAY "[" WS-FIG "][" WS-QT "]".

            ACCEPT WS-CMD FROM COMMAND-LINE.
            DISPLAY "MY_ENV" UPON ENVIRONMENT-NAME.
            ACCEPT WS-ENV1 FROM ENVIRONMENT-VALUE.
            ACCEPT WS-ENV2 FROM ENVIRONMENT "MY_ENV".
            DISPLAY "[" WS-CMD "][" WS-ENV1 "][" WS-ENV2 "]".
            DISPLAY "ERR-LINE" UPON SYSERR.
            GOBACK RETURNING 9.
        """;

    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .commandLineArgs(List.of("foo", "bar"))
            .env(Map.of("MY_ENV", "HELLO"))
            .build();
    RunResult res = compileAndRun(cobol, ctx);
    assertEquals(
        "LIN=300\n"
            + "BIN=BBB\n"
            + "BIN-404\n"
            + "013|025|ZZZ|099\n"
            + "010|020|ABC\n"
            + "[ABABA][\"\"\"]\n"
            + "[foo bar     ][HELLO   ][HELLO   ]\n",
        res.stdout());
    assertEquals("ERR-LINE\n", res.stderr());
    assertEquals(9, res.returnCode());
  }

  @Test
  void refModOutOfBoundsThrowsIndexOutOfBoundsException() {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-OOB.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(4) VALUE "ABCD".
        01 WS-I PIC 9(2) VALUE 5.
        PROCEDURE DIVISION.
            DISPLAY WS-X(WS-I:1).
            STOP RUN.
        """;

    InvocationTargetException ex =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(cobol));
    assertInstanceOf(IndexOutOfBoundsException.class, ex.getCause());
  }

  @Test
  void rejectsInvalidM33ConstructsCleanly() throws Exception {
    DiagnosticBag badEndProg =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. FOO.
            PROCEDURE DIVISION.
                STOP RUN.
            END PROGRAM BAR.
            """);
    assertTrue(badEndProg.hasErrors());
    assertTrue(badEndProg.errors().stream().anyMatch(d -> d.message().contains("does not match")));

    DiagnosticBag badSearchAll =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-SEARCH.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-T.
               05 WS-R PIC X(2) OCCURS 3 TIMES INDEXED BY WS-I.
            PROCEDURE DIVISION.
                SEARCH ALL WS-R
                    WHEN WS-R(WS-I) = "AB"
                        CONTINUE
                END-SEARCH.
                STOP RUN.
            """);
    assertTrue(badSearchAll.hasErrors());
    assertTrue(
        badSearchAll.errors().stream().anyMatch(d -> d.message().contains("ASCENDING/DESCENDING")));

    DiagnosticBag badJustified =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-JUST.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-N PIC 9(4) JUSTIFIED RIGHT.
            PROCEDURE DIVISION.
                STOP RUN.
            """);
    assertTrue(badJustified.hasErrors());

    DiagnosticBag badRefModNum =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-RM.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-N PIC 9(4) COMP-3 VALUE 1234.
            PROCEDURE DIVISION.
                DISPLAY WS-N(1:2).
                STOP RUN.
            """);
    assertTrue(badRefModNum.hasErrors());
    assertFalse(badRefModNum.errors().isEmpty());

    RunResult displayRefMod =
        compileAndRun(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. DISP-RM.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-N PIC 9(4) VALUE 1234.
            PROCEDURE DIVISION.
                DISPLAY WS-N(1:2).
                MOVE "98" TO WS-N(2:2).
                DISPLAY WS-N.
                STOP RUN.
            """);
    assertEquals("12\n1984\n", displayRefMod.stdout());

    DiagnosticBag badSearchAllNonKey =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-SA1.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-TBL.
               05 WS-ROW OCCURS 3 TIMES ASCENDING KEY IS WS-K1 WS-K2 INDEXED BY WS-I.
                  10 WS-K1 PIC 9(2).
                  10 WS-K2 PIC 9(2).
                  10 WS-VAL PIC X(2).
            PROCEDURE DIVISION.
                SEARCH ALL WS-ROW
                    WHEN WS-K1(WS-I) = 1 AND WS-VAL(WS-I) = "AB"
                        CONTINUE
                END-SEARCH.
                STOP RUN.
            """);
    assertTrue(badSearchAllNonKey.hasErrors());
    assertTrue(
        badSearchAllNonKey.errors().stream()
            .anyMatch(d -> d.message().contains("not a declared OCCURS KEY")));

    DiagnosticBag badSearchAllSkippedKey =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-SA2.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-TBL.
               05 WS-ROW OCCURS 3 TIMES ASCENDING KEY IS WS-K1 WS-K2 WS-K3 INDEXED BY WS-I.
                  10 WS-K1 PIC 9(2).
                  10 WS-K2 PIC 9(2).
                  10 WS-K3 PIC 9(2).
            PROCEDURE DIVISION.
                SEARCH ALL WS-ROW
                    WHEN WS-K1(WS-I) = 1 AND WS-K3(WS-I) = 3
                        CONTINUE
                END-SEARCH.
                STOP RUN.
            """);
    assertTrue(badSearchAllSkippedKey.hasErrors());
    assertTrue(
        badSearchAllSkippedKey.errors().stream()
            .anyMatch(d -> d.message().contains("contiguous prefix")));

    DiagnosticBag badSearchAllDupKey =
        analyzeOnly(
            """
            >>SOURCE FORMAT FREE
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-SA3.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-TBL.
               05 WS-ROW OCCURS 3 TIMES ASCENDING KEY IS WS-K1 INDEXED BY WS-I.
                  10 WS-K1 PIC 9(2).
            PROCEDURE DIVISION.
                SEARCH ALL WS-ROW
                    WHEN WS-K1(WS-I) = 1 AND WS-K1(WS-I) = 2
                        CONTINUE
                END-SEARCH.
                STOP RUN.
            """);
    assertTrue(badSearchAllDupKey.hasErrors());
    assertTrue(
        badSearchAllDupKey.errors().stream().anyMatch(d -> d.message().contains("Duplicate")));
  }

  @Test
  void functionSignedLiteralArgumentsAndPlainLength() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-FN-FIX.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-R1     PIC S9(4).
        01 WS-R2     PIC S9(4).
        01 WS-R3     PIC S9(4).
        01 WS-R4     PIC S9(4).
        01 WS-R5     PIC S9(4).
        01 WS-R6     PIC S9(4).
        01 WS-R7     PIC S9(4).
        01 WS-C1     COMP-1.
        01 WS-C2     COMP-2.
        01 WS-IDX    USAGE INDEX.
        01 WS-C3     PIC S9(5) COMP-3.
        01 WS-BIN    PIC S9(4) BINARY.
        01 WS-C5     PIC S9(4) COMP-5.
        01 WS-L      PIC 9(2).
        PROCEDURE DIVISION.
            COMPUTE WS-R1 = FUNCTION MOD(7, -3).
            COMPUTE WS-R2 = FUNCTION MOD(-7, -3).
            COMPUTE WS-R3 = FUNCTION MAX(10, -5).
            COMPUTE WS-R4 = FUNCTION MIN(10, -5).
            COMPUTE WS-R5 = FUNCTION MAX(10, +5).
            COMPUTE WS-R6 = FUNCTION MAX(10 -5).
            COMPUTE WS-R7 = FUNCTION MAX(10 - 5, 2).
            DISPLAY WS-R1 "|" WS-R2 "|" WS-R3 "|" WS-R4 "|" WS-R5 "|" WS-R6 "|" WS-R7.
            DISPLAY FUNCTION LENGTH(WS-C1) "|" FUNCTION LENGTH(WS-C2) "|"
                    FUNCTION LENGTH(WS-IDX) "|" FUNCTION LENGTH(WS-C3) "|"
                    FUNCTION LENGTH(WS-BIN) "|" FUNCTION LENGTH(WS-C5).
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals("-0002|-0001|0010|-0005|0010|0010|0005\n4|8|4|3|2|2\n", res.stdout());
  }

  @Test
  void abbreviatedConditionsWithLevel88AndSearchAllFiguratives() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-L88-SA.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A     PIC 9(2) VALUE 1.
        01 WS-STAT  PIC X(1) VALUE "Y".
           88 FLAG-OK VALUE "Y".
        01 WS-TBL.
           05 WS-ROW OCCURS 3 TIMES ASCENDING KEY IS WS-KEY INDEXED BY WS-I.
              10 WS-KEY PIC X(3).
              10 WS-VAL PIC X(2).
        PROCEDURE DIVISION.
            IF WS-A = 1 AND FLAG-OK
               DISPLAY "C1:T"
            END-IF.
            IF WS-A = 2 OR FLAG-OK
               DISPLAY "C2:T"
            END-IF.
            MOVE "N" TO WS-STAT.
            IF WS-A = 1 AND NOT FLAG-OK
               DISPLAY "C3:T"
            END-IF.
            IF WS-A NOT = 2 AND NOT FLAG-OK
               DISPLAY "C4:T"
            END-IF.
            MOVE "Y" TO WS-STAT.
            IF WS-A NOT = 2 AND FLAG-OK
               DISPLAY "C5:T"
            END-IF.
            MOVE LOW-VALUES TO WS-KEY(1).
            MOVE "LO" TO WS-VAL(1).
            MOVE "ZZZ" TO WS-KEY(2).
            MOVE "ZZ" TO WS-VAL(2).
            MOVE HIGH-VALUES TO WS-KEY(3).
            MOVE "HI" TO WS-VAL(3).
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA1:MISS"
                WHEN WS-KEY(WS-I) = HIGH-VALUE
                    DISPLAY "SA1:" WS-VAL(WS-I)
            END-SEARCH.
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA2:MISS"
                WHEN WS-KEY(WS-I) = ALL "Z"
                    DISPLAY "SA2:" WS-VAL(WS-I)
            END-SEARCH.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals("C1:T\nC2:T\nC3:T\nC4:T\nC5:T\nSA1:HI\nSA2:ZZ\n", res.stdout());
  }

  @Test
  void inspectMultiPhraseFigurativeUnstringRefModAndExitPerform() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-INS-EX.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SWAP   PIC X(4) VALUE "ABAB".
        01 WS-CHAIN  PIC X(6) VALUE "ABABAB".
        01 WS-AAA    PIC X(3) VALUE "AAA".
        01 WS-C1     PIC 9(2) VALUE 0.
        01 WS-C2     PIC 9(2) VALUE 0.
        01 WS-FIG    PIC X(6) VALUE "AB12AB".
        01 WS-DST    PIC X(6) VALUE "......".
        01 WS-SRC    PIC X(6) VALUE "ABCDEF".
        01 WS-OUT    PIC X(2) VALUE SPACES.
        01 WS-TBL.
           05 WS-ROW OCCURS 3 TIMES INDEXED BY WS-I.
              10 WS-K PIC 9(1).
        01 WS-HIT    PIC 9(1) VALUE 0.
        PROCEDURE DIVISION.
            INSPECT WS-SWAP REPLACING ALL "A" BY "B" ALL "B" BY "A".
            INSPECT WS-CHAIN REPLACING ALL "A" BY "B" ALL "B" BY "C".
            INSPECT WS-AAA TALLYING WS-C1 FOR ALL "AA" WS-C2 FOR ALL "A".
            INSPECT WS-FIG REPLACING ALL "AB" BY SPACES.
            DISPLAY WS-SWAP "|" WS-CHAIN "|" WS-C1 "," WS-C2 "|[" WS-FIG "]".
            UNSTRING WS-SRC INTO WS-DST(2:3) END-UNSTRING.
            DISPLAY "[" WS-DST "]".
            MOVE 1 TO WS-K(1).
            MOVE 2 TO WS-K(2).
            MOVE 3 TO WS-K(3).
            PERFORM
                SET WS-I TO 1
                SEARCH WS-ROW
                    WHEN WS-K(WS-I) = 2
                        MOVE 1 TO WS-HIT
                        EXIT PERFORM
                END-SEARCH
                MOVE 9 TO WS-HIT
            END-PERFORM.
            PERFORM
                STRING "ABCDE" DELIMITED BY SIZE INTO WS-OUT
                    ON OVERFLOW
                        ADD 1 TO WS-HIT
                        EXIT PERFORM
                END-STRING
                MOVE 9 TO WS-HIT
            END-PERFORM.
            DISPLAY "HIT=" WS-HIT.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals("BABA|BCBCBC|01,01|[  12  ]\n[.ABC..]\nHIT=2\n", res.stdout());
  }

  @Test
  void correspondingUsageIndexMultiTargetAndContextualKeywords() throws Exception {
    String cobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-CORR-CTX.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 AUTHOR    PIC X(4) VALUE SPACES.
        01 BLANK     PIC X(4) VALUE "BLNK".
        01 JUSTIFIED PIC X(4) VALUE "JUST".
        01 INDEX     PIC X(4) VALUE "INDX".
        01 STRING    PIC X(4) VALUE "STRV".
        01 WS-DST    PIC X(4) VALUE SPACES.
        01 WS-SRC.
           05 WS-V   PIC 9(2) VALUE 42.
           05 WS-IX  USAGE INDEX.
        01 WS-B-TBL.
           05 WS-B OCCURS 2 TIMES.
              10 WS-V  PIC 9(2) VALUE 0.
              10 WS-IX USAGE INDEX.
        01 WS-C-TBL.
           05 WS-C OCCURS 2 TIMES.
              10 WS-V  PIC 9(2) VALUE 0.
        PROCEDURE DIVISION.
            MOVE "AUTH" TO AUTHOR. DISPLAY AUTHOR.
            DISPLAY BLANK "|" JUSTIFIED "|" INDEX.
            DISPLAY STRING
            STRING "AB" DELIMITED BY SIZE INTO WS-DST
            END-STRING.
            DISPLAY "[" WS-DST "]".
            MOVE CORRESPONDING WS-SRC TO WS-B(1) WS-C(2).
            DISPLAY WS-V OF WS-B(1) "|" WS-V OF WS-B(2) "|"
                    WS-V OF WS-C(1) "|" WS-V OF WS-C(2).
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals("AUTH\nBLNK|JUST|INDX\nSTRV\n[AB  ]\n42|00|00|42\n", res.stdout());
  }

  @Test
  void inspectAllUnstringCompNegativeFnMovesDynamicFigurativeAndNumericEdited88() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-REG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CONV      PIC X(8) VALUE "AABCCDZ ".
        01 WS-UNSTR-SRC PIC X(10) VALUE "1234,HI   ".
        01 WS-COMP-GRP.
           05 WS-COMP-N PIC 9(4) COMP VALUE 0.
           05 WS-REST   PIC X(4) VALUE SPACES.
        01 WS-ALPH-MV   PIC X(5) VALUE SPACES.
        01 WS-AE-MV     PIC XXBXXX VALUE SPACES.
        01 WS-INIT-GRP.
           05 WS-IG-STR PIC X(4) VALUE "XXXX".
        01 WS-DYN       PIC X(4) VALUE "AB  ".
        01 WS-HI        PIC X(3) VALUE HIGH-VALUES.
        01 WS-ZEROS     PIC X(3) VALUE "000".
        01 WS-NE-99     PIC Z9 VALUE 0.
           88 NE-OVER-99 VALUE 100.
           88 NE-ZERO-99 VALUE 0.
        01 WS-NE-GRP.
           05 WS-NE-ZZ  PIC ZZZ9.
              88 NE-ZZ-RNG VALUE 0 THRU 10.
        PROCEDURE DIVISION.
            INSPECT WS-CONV CONVERTING FUNCTION TRIM("ABCD ") TO ALL "XY".
            UNSTRING WS-UNSTR-SRC DELIMITED BY ","
                INTO WS-COMP-N WS-REST.
            MOVE FUNCTION MIN(-123, 5) TO WS-ALPH-MV WS-AE-MV.
            INITIALIZE WS-INIT-GRP REPLACING ALPHANUMERIC DATA BY FUNCTION MIN(-45, 9).
            IF FUNCTION TRIM("   ") = HIGH-VALUE
                DISPLAY "TRIM-HI-BAD"
            ELSE
                DISPLAY "TRIM-HI-OK"
            END-IF.
            EVALUATE HIGH-VALUE
                WHEN FUNCTION TRIM("   ")
                    DISPLAY "EVAL-TRIM-BAD"
                WHEN WS-HI(1:3)
                    DISPLAY "EVAL-HI-OK"
            END-EVALUATE.
            EVALUATE ZERO
                WHEN WS-ZEROS(1:3)
                    DISPLAY "EVAL-Z-OK"
            END-EVALUATE.
            IF NE-OVER-99
                DISPLAY "NE99-BAD"
            END-IF.
            IF NE-ZERO-99
                DISPLAY "NE99-ZERO-OK"
            END-IF.
            IF NE-ZZ-RNG
                DISPLAY "NEZZ-INIT-BAD"
            ELSE
                DISPLAY "NEZZ-INIT-OK"
            END-IF.
            MOVE 5 TO WS-NE-ZZ.
            IF NE-ZZ-RNG
                DISPLAY "NEZZ-5-OK"
            END-IF.
            MOVE SPACES TO WS-NE-GRP.
            IF NE-ZZ-RNG
                DISPLAY "NEZZ-BLANK-BAD"
            ELSE
                DISPLAY "NEZZ-BLANK-OK"
            END-IF.
            MOVE "XXXX" TO WS-NE-GRP.
            IF NE-ZZ-RNG
                DISPLAY "NEZZ-GARBAGE-BAD"
            ELSE
                DISPLAY "NEZZ-GARBAGE-OK"
            END-IF.
            DISPLAY "[" WS-CONV "][" WS-COMP-N "|" WS-REST "]["
                    WS-ALPH-MV "][" WS-AE-MV "][" WS-IG-STR "]".
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals(
        "TRIM-HI-OK\n"
            + "EVAL-HI-OK\n"
            + "EVAL-Z-OK\n"
            + "NE99-ZERO-OK\n"
            + "NEZZ-INIT-OK\n"
            + "NEZZ-5-OK\n"
            + "NEZZ-BLANK-OK\n"
            + "NEZZ-GARBAGE-OK\n"
            + "[XXYXXYZ ][1234|HI  ][123  ][12 3  ][45  ]\n",
        res.stdout());

    String singleReadCobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-NE-SINGLE-READ.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I PIC 9 VALUE 1.
        01 WS-TBL.
           05 WS-ITEM PIC ZZZ9 OCCURS 2 TIMES.
              88 ITEM-RNG VALUE 0 THRU 10.
        PROCEDURE DIVISION.
            MOVE 5 TO WS-ITEM(WS-I).
            IF ITEM-RNG(WS-I)
                DISPLAY "OK"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = FixedFormatPreprocessor.preprocess("ne_sr.cbl", singleReadCobol, bag);
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(pre, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> bag.all().toString());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    String src = gen.sourceCode();
    int idx = src.indexOf("CblEdit.isNumericEditedInRange(");
    assertTrue(idx > 0, () -> "Expected CblEdit.isNumericEditedInRange in:\n" + src);
    int secondGetAlpha =
        src.indexOf("CblCodec.getAlpha(", src.indexOf("CblCodec.getAlpha(", idx) + 1);
    assertEquals(-1, secondGetAlpha, () -> "Expected single parent read in:\n" + src);
  }

  @Test
  void level88JustifiedRightAlphaEditedAndFigurativeComparisons() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M42-L88-FIG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-JR        PIC X(5) JUSTIFIED RIGHT VALUE SPACES.
           88 JR-HI     VALUE "HI".
           88 JR-RANGE  VALUE "A" THRU "Z".
           88 JR-LONG   VALUE "ABCDEFG".
           88 JR-SP     VALUE SPACES.
           88 JR-STAR   VALUE ALL "*".
        01 WS-GRP.
           05 WS-G-JR   PIC X(4) JUSTIFIED RIGHT VALUE "OK".
              88 G-JR-OK VALUE "OK".
           05 WS-G-AE   PIC XX/XX OCCURS 2 TIMES.
              88 G-AE-VAL VALUE "XY/ZW".
        01 WS-AE        PIC XX/XX VALUE SPACES.
           88 AE-OK     VALUE "AB/CD".
           88 AE-SHORT  VALUE "AB".
           88 AE-BLANK  VALUE SPACES.
           88 AE-ZERO   VALUE ZEROS.
           88 AE-DASH   VALUE ALL "-".
        PROCEDURE DIVISION.
            SET JR-HI TO TRUE.
            IF JR-HI DISPLAY "JR-HI-OK" END-IF.
            MOVE "M" TO WS-JR.
            IF JR-RANGE DISPLAY "JR-RNG-OK" END-IF.
            SET JR-LONG TO TRUE.
            IF JR-LONG DISPLAY "JR-LONG=[" WS-JR "]" END-IF.
            SET JR-SP TO TRUE.
            IF JR-SP DISPLAY "JR-SP-OK" END-IF.
            SET JR-STAR TO TRUE.
            IF JR-STAR DISPLAY "JR-STAR=[" WS-JR "]" END-IF.
            IF G-JR-OK DISPLAY "G-JR-OK" END-IF.

            SET AE-OK TO TRUE.
            IF AE-OK DISPLAY "AE1=[" WS-AE "]" END-IF.
            SET AE-SHORT TO TRUE.
            IF AE-SHORT DISPLAY "AE2=[" WS-AE "]" END-IF.
            SET AE-BLANK TO TRUE.
            IF AE-BLANK DISPLAY "AE3=[" WS-AE "]" END-IF.
            SET AE-ZERO TO TRUE.
            IF AE-ZERO DISPLAY "AE4=[" WS-AE "]" END-IF.
            SET AE-DASH TO TRUE.
            IF AE-DASH DISPLAY "AE5=[" WS-AE "]" END-IF.
            SET G-AE-VAL(2) TO TRUE.
            IF G-AE-VAL(2) DISPLAY "GAE=[" WS-G-AE(2) "]" END-IF.
            MOVE "ABCD" TO WS-AE.
            DISPLAY "AEMV=[" WS-AE "]".

            EVALUATE SPACES
                WHEN ALL " A"
                    DISPLAY "EV-SP-BAD"
                WHEN ALL "  "
                    DISPLAY "EV-SP-OK"
            END-EVALUATE.
            EVALUATE FUNCTION TRIM("   ")
                WHEN ALL "AB"
                    DISPLAY "EV-TR-BAD"
                WHEN ALL " A"
                    DISPLAY "EV-TR-OK"
            END-EVALUATE.
            EVALUATE ALL "0"
                WHEN ALL "00"
                    DISPLAY "EV-Z-OK"
            END-EVALUATE.
            IF ALL "0" = ALL "00" DISPLAY "F1" END-IF.
            IF SPACES = ALL "  " DISPLAY "F2" END-IF.
            IF SPACES NOT = ALL " A" DISPLAY "F3" END-IF.
            IF ALL "AB" = ALL "ABAB" DISPLAY "F4" END-IF.
            IF ALL "AB" NOT = ALL "ABA" DISPLAY "F5" END-IF.
            IF HIGH-VALUES > LOW-VALUES DISPLAY "F6" END-IF.
            IF ALL "0" NOT = SPACES DISPLAY "F7" END-IF.
            IF QUOTES = ALL '""' DISPLAY "F8" END-IF.
            IF "" = ALL " A" AND "" NOT = ALL "AB" DISPLAY "F9" END-IF.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals(
        String.join(
            "\n",
            "JR-HI-OK",
            "JR-RNG-OK",
            "JR-LONG=[CDEFG]",
            "JR-SP-OK",
            "JR-STAR=[*****]",
            "G-JR-OK",
            "AE1=[AB/CD]",
            "AE2=[AB   ]",
            "AE3=[     ]",
            "AE4=[00000]",
            "AE5=[-----]",
            "GAE=[XY/ZW]",
            "AEMV=[AB/CD]",
            "EV-SP-OK",
            "EV-TR-OK",
            "EV-Z-OK",
            "F1",
            "F2",
            "F3",
            "F4",
            "F5",
            "F6",
            "F7",
            "F8",
            "F9",
            ""),
        res.stdout());
  }

  @Test
  void comp1FloatPrecisionAcrossConditionsEvaluateLevel88AndSearchAll() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M42-COMP1-PREC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-F1        USAGE COMP-1 VALUE 0.1.
        01 WS-F3        USAGE COMP-1 VALUE 0.3.
        01 WS-FNZ       USAGE COMP-1 VALUE 0.
        01 WS-D2        USAGE COMP-2 VALUE 0.1.
        01 WS-DEC       PIC 9V9 VALUE 0.1.
        01 WS-F88       USAGE COMP-1 VALUE 0.1.
           88 F88-TENTH VALUE 0.1.
           88 F88-RNG   VALUE 0.1 THRU 0.3.
        01 WS-TBL.
           05 WS-ROW OCCURS 3 TIMES
                     ASCENDING KEY IS WS-K
                     INDEXED BY K-IDX.
              10 WS-K   USAGE COMP-1.
              10 WS-V   PIC X(2).
        PROCEDURE DIVISION.
            COMPUTE WS-FNZ = -1 * WS-FNZ.
            IF F88-TENTH DISPLAY "L88-EQ-OK" END-IF.
            MOVE 0.3 TO WS-F88.
            IF F88-RNG DISPLAY "L88-RNG-OK" END-IF.
            IF WS-F1 = 0.1 AND 0.1 = WS-F1 AND WS-F1 = WS-DEC
                DISPLAY "IF-EQ-OK"
            END-IF.
            IF WS-F1 + 0.2 = 0.3 DISPLAY "IF-ADD-OK" END-IF.
            IF (WS-F1 - 0.1) IS ZERO DISPLAY "SIGN-OK" END-IF.
            IF WS-F1 NOT = WS-D2 DISPLAY "IF-D2-OK" END-IF.
            IF WS-FNZ = 0.0 DISPLAY "IF-NZ-OK" END-IF.

            EVALUATE WS-F1
                WHEN 0.1 DISPLAY "EV-F1-OK"
                WHEN OTHER DISPLAY "EV-F1-BAD"
            END-EVALUATE.
            EVALUATE WS-F3
                WHEN 0.1 THRU 0.3 DISPLAY "EV-RNG-OK"
                WHEN OTHER DISPLAY "EV-RNG-BAD"
            END-EVALUATE.
            EVALUATE WS-F1
                WHEN WS-D2 DISPLAY "EV-D2-BAD"
                WHEN OTHER DISPLAY "EV-D2-OK"
            END-EVALUATE.
            EVALUATE 0.1
                WHEN WS-F1 DISPLAY "EV-REV-OK"
                WHEN OTHER DISPLAY "EV-REV-BAD"
            END-EVALUATE.

            MOVE 0.1 TO WS-K(1). MOVE "K1" TO WS-V(1).
            MOVE 0.2 TO WS-K(2). MOVE "K2" TO WS-V(2).
            MOVE 0.3 TO WS-K(3). MOVE "K3" TO WS-V(3).
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA1-BAD"
                WHEN WS-K(K-IDX) = 0.1 DISPLAY "SA1=" WS-V(K-IDX)
            END-SEARCH.
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA2-BAD"
                WHEN WS-K(K-IDX) = 0.3 DISPLAY "SA2=" WS-V(K-IDX)
            END-SEARCH.
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA3-D2-OK"
                WHEN WS-K(K-IDX) = WS-D2 DISPLAY "SA3-BAD"
            END-SEARCH.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals(
        String.join(
            "\n",
            "L88-EQ-OK",
            "L88-RNG-OK",
            "IF-EQ-OK",
            "IF-ADD-OK",
            "SIGN-OK",
            "IF-D2-OK",
            "IF-NZ-OK",
            "EV-F1-OK",
            "EV-RNG-OK",
            "EV-D2-OK",
            "EV-REV-OK",
            "SA1=K1",
            "SA2=K3",
            "SA3-D2-OK",
            ""),
        res.stdout());
  }

  @Test
  void wideIntegerFunctionCountersVaryingAndClampedPointer() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M42-WIDE-CTR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG-POS   PIC S9(20)V99 VALUE 10000000000000000000.75.
        01 WS-BIG-NEG   PIC S9(20)V99 VALUE -10000000000000000000.25.
        01 WS-BIG-OUT   PIC S9(21) VALUE 0.
        01 WS-D2        USAGE COMP-2 VALUE 0.
        01 WS-FRAC-CNT  PIC 9(5)V99 VALUE 10.25.
        01 WS-WIDE-CNT  PIC 9(20) VALUE 10000000000000000000.
        01 WS-FLT-CNT   USAGE COMP-2 VALUE 1.5.
        01 WS-UN-CNT    PIC 9(20) VALUE 10000000000000000000.
        01 WS-SV-CNT    PIC 9(20) VALUE 10000000000000000000.
        01 WS-INSP-STR  PIC X(6) VALUE "ABABAB".
        01 WS-SRC       PIC X(8) VALUE "A,B,C   ".
        01 WS-P1        PIC X(4) VALUE SPACES.
        01 WS-P2        PIC X(4) VALUE SPACES.
        01 WS-DST       PIC X(6) VALUE "KEEPME".
        01 WS-PTR-POS   PIC 9(12) VALUE 4294967297.
        01 WS-PTR-NEG   PIC S9(12) VALUE -4294967295.
        01 WS-PTR-BIG   PIC 9(20) VALUE 18446744073709551617.
        01 WS-PTR-MID   PIC 9(4) VALUE 1.
        01 WS-OVF       PIC X(2) VALUE "NO".
        01 WS-STBL.
           05 WS-SROW OCCURS 3 TIMES INDEXED BY S-IDX PIC X(2).
        PROCEDURE DIVISION.
            COMPUTE WS-BIG-OUT = FUNCTION INTEGER(WS-BIG-POS).
            DISPLAY "IPOS=" WS-BIG-OUT "|" FUNCTION INTEGER(WS-BIG-POS).
            COMPUTE WS-BIG-OUT = FUNCTION INTEGER(WS-BIG-NEG).
            DISPLAY "INEG=" WS-BIG-OUT "|" FUNCTION INTEGER(WS-BIG-NEG).
            IF FUNCTION INTEGER(WS-BIG-POS) = 10000000000000000000
                DISPLAY "IIF-OK"
            END-IF.
            EVALUATE FUNCTION INTEGER(WS-BIG-NEG)
                WHEN -10000000000000000001 DISPLAY "IEV-OK"
                WHEN OTHER DISPLAY "IEV-BAD"
            END-EVALUATE.
            COMPUTE WS-D2 = FUNCTION INTEGER(WS-BIG-POS).
            IF WS-D2 > 0 DISPLAY "ID2-OK" END-IF.

            INSPECT WS-INSP-STR TALLYING WS-FRAC-CNT FOR ALL "A".
            INSPECT WS-INSP-STR TALLYING WS-WIDE-CNT FOR ALL "A".
            INSPECT WS-INSP-STR TALLYING WS-FRAC-CNT FOR ALL "B"
                                         WS-FLT-CNT FOR ALL "A".
            DISPLAY "INSP=" WS-FRAC-CNT "|" WS-WIDE-CNT "|" WS-FLT-CNT.

            UNSTRING WS-SRC DELIMITED BY ","
                INTO WS-P1 WS-P2
                TALLYING IN WS-UN-CNT.
            DISPLAY "UNT=" WS-UN-CNT.

            MOVE "AA" TO WS-SROW(1).
            MOVE "BB" TO WS-SROW(2).
            MOVE "CC" TO WS-SROW(3).
            SET S-IDX TO 1.
            SEARCH WS-SROW VARYING WS-SV-CNT
                WHEN WS-SROW(S-IDX) = "CC" DISPLAY "SV=" WS-SV-CNT
            END-SEARCH.

            MOVE "NO" TO WS-OVF.
            STRING "XY" DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-PTR-POS
                ON OVERFLOW MOVE "OV" TO WS-OVF
            END-STRING.
            DISPLAY "SP1=" WS-OVF "|" WS-DST "|" WS-PTR-POS.

            MOVE "NO" TO WS-OVF.
            STRING "XY" DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-PTR-NEG
                ON OVERFLOW MOVE "OV" TO WS-OVF
            END-STRING.
            DISPLAY "SP2=" WS-OVF "|" WS-DST "|" WS-PTR-NEG.

            MOVE "NO" TO WS-OVF.
            UNSTRING WS-SRC DELIMITED BY "," INTO WS-P1 WITH POINTER WS-PTR-BIG
                ON OVERFLOW MOVE "OV" TO WS-OVF
            END-UNSTRING.
            DISPLAY "UP3=" WS-OVF "|" WS-PTR-BIG.

            MOVE "NO" TO WS-OVF.
            STRING "12345678" DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-PTR-MID
                ON OVERFLOW MOVE "OV" TO WS-OVF
            END-STRING.
            DISPLAY "SPM=" WS-OVF "|" WS-DST "|" WS-PTR-MID.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals(
        String.join(
            "\n",
            "IPOS=010000000000000000000|10000000000000000000",
            "INEG=-010000000000000000001|-10000000000000000001",
            "IIF-OK",
            "IEV-OK",
            "ID2-OK",
            "INSP=00016.25|10000000000000000003|4.5",
            "UNT=10000000000000000002",
            "SV=10000000000000000002",
            "SP1=OV|KEEPME|004294967297",
            "SP2=OV|KEEPME|-004294967295",
            "UP3=OV|18446744073709551617",
            "SPM=OV|123456|0007",
            ""),
        res.stdout());

    // Verify DISPLAY FUNCTION INTEGER(FUNCTION NUMVAL(...)) has no unused BigDecimal import.
    String dispIntCobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M42-DISP-INT.
        PROCEDURE DIVISION.
            DISPLAY FUNCTION INTEGER(FUNCTION NUMVAL("12345678901234567890.7")).
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = FixedFormatPreprocessor.preprocess("disp_int.cbl", dispIntCobol, bag);
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(pre, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> bag.all().toString());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertFalse(
        gen.sourceCode().contains("import java.math.BigDecimal;"),
        () -> "Unexpected unused BigDecimal import in:\n" + gen.sourceCode());
    assertEquals("12345678901234567890\n", compileAndRun(dispIntCobol).stdout());
  }

  @Test
  void allFigurativeShortPeerAndUnaryIntMinRegression() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-G4-G5.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C1        PIC X VALUE SPACE.
           88 IS-AB     VALUE ALL "AB".
           88 IS-AB-RNG VALUE ALL "AA" THRU ALL "AC".
           88 IS-AB-EQ  VALUE ALL "AZ" THRU ALL "AA".
        01 WS-C2        PIC X(2) VALUE "AB".
           88 IS-C2-AB  VALUE ALL "AB".
        01 WS-C1-REF    PIC X(3) VALUE "A  ".
        01 WS-MIN       PIC S9(18) COMP-5 VALUE -9223372036854775808.
        01 WS-BIG       PIC S9(20)V9 VALUE 18446744073709551621.7.
        01 WS-NEG-INT   PIC S9(20) VALUE 0.
        01 WS-TBL.
           05 WS-ROW OCCURS 2 TIMES
                     ASCENDING KEY IS WS-K
                     INDEXED BY K-IDX.
              10 WS-K   PIC X.
              10 WS-V   PIC X(2).
        PROCEDURE DIVISION.
            SET IS-AB TO TRUE.
            IF IS-AB AND IS-AB-RNG AND IS-AB-EQ
                DISPLAY "L88-OK=" WS-C1
            ELSE
                DISPLAY "L88-BAD=" WS-C1
            END-IF.
            IF IS-C2-AB
                DISPLAY "L88-C2-OK"
            END-IF.
            IF WS-C1 = ALL "AB" AND ALL "AB" = WS-C1
                DISPLAY "IF1-OK"
            ELSE
                DISPLAY "IF1-BAD"
            END-IF.
            IF "A" = ALL "AB" AND ALL "AB" = "A" AND ALL "AB" < "B"
                DISPLAY "IF2-OK"
            END-IF.
            IF WS-C2 = ALL "AB"
                DISPLAY "IF3-OK"
            END-IF.
            IF WS-C1-REF(1:1) = ALL "AB" AND ALL "AB" = WS-C1-REF(1:1)
               AND WS-C1-REF(1:2) < ALL "AB"
                DISPLAY "IF4-OK"
            END-IF.
            EVALUATE WS-C1
                WHEN ALL "AB" DISPLAY "EV1-OK"
                WHEN OTHER DISPLAY "EV1-BAD"
            END-EVALUATE.
            EVALUATE ALL "AB"
                WHEN WS-C1 DISPLAY "EV2-OK"
                WHEN OTHER DISPLAY "EV2-BAD"
            END-EVALUATE.
            EVALUATE ALL "AB"
                WHEN "A" DISPLAY "EV3-OK"
                WHEN OTHER DISPLAY "EV3-BAD"
            END-EVALUATE.
            EVALUATE ALL "AB"
                WHEN WS-C2 DISPLAY "EV4-OK"
                WHEN OTHER DISPLAY "EV4-BAD"
            END-EVALUATE.
            MOVE "A" TO WS-K(1). MOVE "K1" TO WS-V(1).
            MOVE "B" TO WS-K(2). MOVE "K2" TO WS-V(2).
            SEARCH ALL WS-ROW
                AT END DISPLAY "SA-BAD"
                WHEN WS-K(K-IDX) = ALL "AB" DISPLAY "SA-OK=" WS-V(K-IDX)
            END-SEARCH.
            MOVE FUNCTION INTEGER(-WS-MIN) TO WS-NEG-INT.
            DISPLAY "NEGMIN=" WS-NEG-INT "|" FUNCTION INTEGER(-WS-MIN) "|"
                    FUNCTION INTEGER(-FUNCTION INTEGER(WS-MIN)).
            STOP RUN RETURNING FUNCTION INTEGER(WS-BIG).
        """;

    RunResult res = compileAndRun(cobol);
    assertEquals(
        String.join(
            "\n",
            "L88-OK=A",
            "L88-C2-OK",
            "IF1-OK",
            "IF2-OK",
            "IF3-OK",
            "IF4-OK",
            "EV1-OK",
            "EV2-OK",
            "EV3-OK",
            "EV4-OK",
            "SA-OK=K1",
            "NEGMIN=09223372036854775808|9223372036854775808|9223372036854775808",
            ""),
        res.stdout());
    assertEquals(5, res.returnCode());
  }

  @Test
  void nestedSearchAllOuterSubscriptAliasSignedStringSetEditedAndComp1IntegerLong()
      throws Exception {
    // 1. SET <cond-name> TO TRUE with SPACES on NUMERIC_EDITED must emit zero unused imports.
    String setEdCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SET-ED-IMP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ED PIC ZZZ9.
           88 ED-BLANK VALUE SPACES.
        PROCEDURE DIVISION.
            SET ED-BLANK TO TRUE.
            DISPLAY "[" WS-ED "]".
            STOP RUN.
        """;
    DiagnosticBag edBag = new DiagnosticBag();
    AnalyzedProgram edAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    dev.cblang.frontend.SourcePreprocessor.preprocess(
                        "set_ed.cbl", setEdCobol, dev.cblang.frontend.SourceFormat.FREE, edBag),
                    edBag),
                edBag),
            edBag);
    assertFalse(edBag.hasErrors(), () -> "Errors: " + edBag.all());
    GeneratedJava edGen = JavaCodeGenerator.generate(edAnalyzed);
    assertFalse(
        edGen.sourceCode().contains("import dev.cblang.runtime.data.CblEdit;"),
        () -> "Unexpected unused CblEdit import:\n" + edGen.sourceCode());

    // 2. Nested SEARCH ALL with outer subscript aliasing IN-IDX, STRING with negative PIC S9(4)
    //    (IBM zoned trailing overpunch storage representation: -42 -> "004K"), and SET IDX TO
    //    FUNCTION INTEGER(COMP-1 * 10).
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M33-EDGE-FIXES.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL.
           05 WS-OUTER OCCURS 2 TIMES.
              10 WS-INNER OCCURS 6 TIMES ASCENDING KEY IS WS-K INDEXED BY IN-IDX.
                 15 WS-K PIC 99.
                 15 WS-V PIC X(2).
        01 WS-S4  PIC S9(4) VALUE -42.
        01 WS-OUT PIC X(6) VALUE SPACES.
        01 WS-F1  USAGE COMP-1 VALUE 0.7.
        01 WS-IX  USAGE INDEX.
        PROCEDURE DIVISION.
            MOVE 10 TO WS-K(1, 1). MOVE "A1" TO WS-V(1, 1).
            MOVE 20 TO WS-K(1, 2). MOVE "A2" TO WS-V(1, 2).
            MOVE 30 TO WS-K(1, 3). MOVE "A3" TO WS-V(1, 3).
            MOVE 40 TO WS-K(1, 4). MOVE "A4" TO WS-V(1, 4).
            MOVE 50 TO WS-K(1, 5). MOVE "A5" TO WS-V(1, 5).
            MOVE 60 TO WS-K(1, 6). MOVE "A6" TO WS-V(1, 6).
            SET IN-IDX TO 1.
            SEARCH ALL WS-INNER(IN-IDX)
                AT END DISPLAY "SA-MISS"
                WHEN WS-K(IN-IDX, IN-IDX) = 40
                    DISPLAY "SA-HIT=" WS-V(1, IN-IDX)
            END-SEARCH.
            STRING WS-S4 DELIMITED BY SIZE INTO WS-OUT END-STRING.
            SET WS-IX TO FUNCTION INTEGER(WS-F1 * 10).
            DISPLAY "STR=[" WS-OUT "]|IX=" WS-IX.
            STOP RUN.
        """;
    RunResult res = compileAndRun(cobol);
    assertEquals("SA-HIT=A4\nSTR=[004K  ]|IX=7\n", res.stdout());
  }

  @Test
  void inspectDynamicEmptyDelimitersPatternsAndCombinedTallyingReplacingFailBeforeMutation()
      throws Exception {
    String baseHeader =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INSPECT-EMPTY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CT PIC 9 VALUE 0.
        01 PAT.
           05 CH PIC X OCCURS 0 TO 3 DEPENDING ON CT.
        01 TXT PIC X(3) VALUE "ABC".
        01 CNT PIC 9(2) VALUE 5.
        PROCEDURE DIVISION.
        """;

    for (String stmt :
        List.of(
            "INSPECT TXT REPLACING CHARACTERS BY \"Z\" AFTER INITIAL PAT.",
            "INSPECT TXT REPLACING CHARACTERS BY \"Z\" BEFORE INITIAL PAT.",
            "INSPECT TXT REPLACING CHARACTERS BY \"Z\" BEFORE INITIAL PAT AFTER INITIAL \"Q\".",
            "INSPECT TXT TALLYING CNT FOR ALL PAT.",
            "INSPECT TXT CONVERTING PAT TO SPACES.")) {
      InvocationTargetException ex =
          assertThrows(
              InvocationTargetException.class,
              () -> compileAndRun(baseHeader + "    " + stmt + "\n    STOP RUN.\n"));
      assertInstanceOf(IllegalArgumentException.class, ex.getCause(), stmt);
    }

    // Combined TALLYING ... REPLACING with a bad dynamic bound must fail before mutating CNT/TXT.
    String combined =
        baseHeader
            + """
                INSPECT TXT
                    TALLYING CNT FOR ALL "A"
                    REPLACING CHARACTERS BY "Z" AFTER INITIAL PAT.
                STOP RUN.
            """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(FixedFormatPreprocessor.preprocess("m33.cbl", combined, bag), bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    Path outDir = tempDir.resolve(gen.className() + "_" + System.nanoTime());
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(compiled.success(), () -> "javac failed:\n" + compiled.diagnostics());
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> cls = loader.loadClass(gen.className());
      Object instance = cls.getConstructor().newInstance();
      InvocationTargetException ex =
          assertThrows(
              InvocationTargetException.class, () -> cls.getMethod("run").invoke(instance));
      assertInstanceOf(IllegalArgumentException.class, ex.getCause());
      var cntField = cls.getDeclaredField("cnt");
      cntField.setAccessible(true);
      assertEquals(5L, cntField.get(instance));
      var txtField = cls.getDeclaredField("txt");
      txtField.setAccessible(true);
      assertEquals("ABC", txtField.get(instance));
    }
  }

  @Test
  void unsignedEightByteComp5TalliesRejectOverflowWithoutWrapping() throws Exception {
    for (String stmt :
        List.of(
            "INSPECT SRC TALLYING CNT FOR CHARACTERS.",
            "INSPECT ONE TALLYING CNT FOR CHARACTERS.",
            "UNSTRING SRC INTO A B C TALLYING IN CNT.")) {
      String cobol =
          """
          >>SOURCE FORMAT FREE
          IDENTIFICATION DIVISION.
          PROGRAM-ID. COMP5-TALLY-OV.
          DATA DIVISION.
          WORKING-STORAGE SECTION.
          01 SRC PIC X(3) VALUE "ABC".
          01 ONE PIC X VALUE "A".
          01 A PIC X.
          01 B PIC X.
          01 C PIC X.
          01 CNT PIC 9(18) COMP-5 VALUE 9223372036854775807.
          PROCEDURE DIVISION.
          """
              + "    "
              + stmt
              + "\n    STOP RUN.\n";
      InvocationTargetException ex =
          assertThrows(InvocationTargetException.class, () -> compileAndRun(cobol), stmt);
      assertInstanceOf(ArithmeticException.class, ex.getCause(), stmt);
      assertEquals("Size error", ex.getCause().getMessage(), stmt);
    }

    // Zero delta on unsigned 8-byte COMP-5 and wraparound on 2/4-byte unsigned and 8-byte signed.
    String okCobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-TALLY-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC PIC X(3) VALUE "ABC".
        01 A PIC X.
        01 B PIC X.
        01 C PIC X.
        01 U8 PIC 9(18) COMP-5 VALUE 9223372036854775807.
        01 S8 PIC S9(18) COMP-5 VALUE 9223372036854775807.
        01 U2 PIC 9(4) COMP-5 VALUE 65535.
        01 U4 PIC 9(9) COMP-5 VALUE 4294967295.
        PROCEDURE DIVISION.
            INSPECT SRC TALLYING U8 FOR ALL "Q".
            INSPECT SRC TALLYING S8 FOR CHARACTERS.
            INSPECT SRC TALLYING U2 FOR CHARACTERS.
            UNSTRING SRC INTO A B C TALLYING IN U4.
            DISPLAY U8 "|" S8 "|" U2 "|" U4.
            STOP RUN.
        """;
    assertEquals(
        "9223372036854775807|-9223372036854775806|0002|000000002\n",
        compileAndRun(okCobol).stdout());
  }

  @Test
  void fractionalComp5DisplayAndAcceptDateTimeUseNativeCapacity() throws Exception {
    String displayCobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-FRAC-DISP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 AMT PIC SV99 COMP-5 VALUE 123.45.
        01 WIDE-AMT PIC S999V99.
        01 VAL-PIC PIC SV99 VALUE .23.
        01 GR.
           05 RAW-AMT PIC SV99 COMP-5.
        01 RAW-FLD REDEFINES GR PIC XX.
        01 U4 PIC 9(4) COMP-5 VALUE 65535.
        01 ALPHA-OUT PIC X(5).
        PROCEDURE DIVISION.
            MOVE AMT TO WIDE-AMT.
            DISPLAY AMT ":" WIDE-AMT ":" VAL-PIC.
            COMPUTE AMT = -127.99.
            MOVE AMT TO WIDE-AMT.
            DISPLAY AMT ":" WIDE-AMT.
            MOVE "09" TO RAW-FLD.
            MOVE RAW-AMT TO WIDE-AMT.
            DISPLAY RAW-AMT ":" WIDE-AMT.
            MOVE U4 TO ALPHA-OUT.
            DISPLAY "[" ALPHA-OUT "]".
            STOP RUN.
        """;
    assertEquals(
        "123.45:123.45:.23\n-127.99:-127.99\n123.45:123.45\n[5535 ]\n",
        compileAndRun(displayCobol).stdout());

    String acceptCobol =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-ACCEPT-DT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 D-BEFORE PIC 9(6).
        01 D-DIRECT PIC 9(5)V9 COMP-5.
        01 D-AFTER PIC 9(6).
        01 M-BEFORE PIC 9(5)V9 COMP-5.
        01 M-AFTER PIC 9(5)V9 COMP-5.
        01 Y1 PIC 9(7)V9 COMP-5.
        01 J1 PIC 9(6)V9 COMP-5.
        01 T1 PIC 9(7)V9 COMP-5.
        PROCEDURE DIVISION.
            ACCEPT D-BEFORE FROM DATE.
            ACCEPT D-DIRECT FROM DATE.
            ACCEPT D-AFTER FROM DATE.
            MOVE D-BEFORE TO M-BEFORE.
            MOVE D-AFTER TO M-AFTER.
            ACCEPT Y1 FROM DATE YYYYMMDD.
            ACCEPT J1 FROM DAY YYYYDDD.
            ACCEPT T1 FROM TIME.
            IF D-DIRECT = M-BEFORE OR D-DIRECT = M-AFTER
                DISPLAY "MATCH"
            ELSE
                DISPLAY "MISMATCH:" D-DIRECT ":" M-BEFORE ":" M-AFTER
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = FixedFormatPreprocessor.preprocess("m33.cbl", acceptCobol, bag);
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(pre, bag), bag), bag);
    assertFalse(bag.hasErrors());
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    assertTrue(
        generated
            .sourceCode()
            .contains("CblData.fixComp5Dec(BigDecimal.valueOf(CblConsole.acceptDate())"),
        "ACCEPT FROM DATE into fractional COMP-5 must use fixComp5Dec");
    assertTrue(
        generated
            .sourceCode()
            .contains("CblData.fixComp5Dec(BigDecimal.valueOf(CblConsole.acceptDateYyyymmdd())"),
        "ACCEPT FROM DATE YYYYMMDD into fractional COMP-5 must use fixComp5Dec");
    assertTrue(
        generated
            .sourceCode()
            .contains("CblData.fixComp5Dec(BigDecimal.valueOf(CblConsole.acceptDayYyyyddd())"),
        "ACCEPT FROM DAY YYYYDDD into fractional COMP-5 must use fixComp5Dec");
    assertTrue(
        generated
            .sourceCode()
            .contains("CblData.fixComp5Dec(BigDecimal.valueOf(CblConsole.acceptTime())"),
        "ACCEPT FROM TIME into fractional COMP-5 must use fixComp5Dec");
    assertEquals("MATCH\n", compileAndRun(acceptCobol).stdout());
  }

  @Test
  void level88SetToTrueAtNativeComp5AndScaledPicBoundaries() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L88-BOUNDS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S2    PIC S9(4) COMP-5.
           88 S2-MIN VALUE -32768.
           88 S2-MAX VALUE 32767.
        01 WS-F2    PIC S99V99 COMP-5.
           88 F2-MIN VALUE -327.68.
           88 F2-MAX VALUE 327.67.
        01 WS-U8    PIC 9(18) COMP-5.
           88 U8-MAX VALUE 9223372036854775807.
        01 WS-TP    PIC 9(3)PP.
           88 TP-MAX VALUE 99900.
        01 WS-LP    PIC VPP99.
           88 LP-MAX VALUE 0.0099.
        PROCEDURE DIVISION.
            SET S2-MIN TO TRUE.
            IF S2-MIN DISPLAY "S2-MIN" END-IF.
            SET S2-MAX TO TRUE.
            IF S2-MAX DISPLAY "S2-MAX" END-IF.
            SET F2-MIN TO TRUE.
            IF F2-MIN DISPLAY "F2-MIN" END-IF.
            SET F2-MAX TO TRUE.
            IF F2-MAX DISPLAY "F2-MAX" END-IF.
            SET U8-MAX TO TRUE.
            IF U8-MAX DISPLAY "U8-MAX" END-IF.
            SET TP-MAX TO TRUE.
            IF TP-MAX DISPLAY "TP-MAX" END-IF.
            SET LP-MAX TO TRUE.
            IF LP-MAX DISPLAY "LP-MAX" END-IF.
            STOP RUN.
        """;
    assertEquals(
        "S2-MIN\nS2-MAX\nF2-MIN\nF2-MAX\nU8-MAX\nTP-MAX\nLP-MAX\n", compileAndRun(cobol).stdout());
  }

  @Test
  void floatingPointIntegerFunctionFloorsExactBinaryValueAndPreservesPrecision() throws Exception {
    String cobol =
        """
               >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FP-INT-EXACT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ONE   USAGE COMP-1 VALUE 1073741824.
        01 WS-TWO   USAGE COMP-2 VALUE 1152921504606846976.
        01 WS-D03   USAGE COMP-2 VALUE 0.3.
        01 WS-D01   USAGE COMP-2 VALUE 0.1.
        01 WS-F24   USAGE COMP-1 VALUE 16777216.
        01 WS-BIG   USAGE COMP-2 VALUE 18446744073709551616.
        01 WS-A     PIC 9(10).
        01 WS-B     PIC 9(19).
        01 WS-DIV-A PIC 9.
        01 WS-DIV-B PIC 9.
        01 WS-FADD  PIC 9(8).
        01 WS-WIDE  PIC 9(20).
        PROCEDURE DIVISION.
            COMPUTE WS-A = FUNCTION INTEGER(WS-ONE).
            COMPUTE WS-B = FUNCTION INTEGER(WS-TWO).
            DISPLAY WS-A ":" WS-B.
            DISPLAY FUNCTION INTEGER(WS-ONE) ":" FUNCTION INTEGER(WS-TWO).
            COMPUTE WS-A = WS-ONE.
            COMPUTE WS-B = WS-TWO.
            DISPLAY WS-A ":" WS-B.
            ADD 0 TO WS-ONE GIVING WS-A.
            ADD 0 TO WS-TWO GIVING WS-B.
            DISPLAY WS-A ":" WS-B.
            COMPUTE WS-DIV-A = WS-D03 / WS-D01.
            COMPUTE WS-DIV-B = FUNCTION INTEGER(WS-D03 / WS-D01).
            DISPLAY WS-DIV-A ":" WS-DIV-B ":" FUNCTION INTEGER(WS-D03 / WS-D01).
            COMPUTE WS-FADD = FUNCTION INTEGER(WS-F24 + 1).
            DISPLAY WS-FADD ":" FUNCTION INTEGER(WS-F24 + 1).
            COMPUTE WS-WIDE = FUNCTION INTEGER(WS-BIG).
            DISPLAY WS-WIDE ":" FUNCTION INTEGER(WS-BIG).
            STOP RUN.
        """;
    assertEquals(
        String.join(
            "\n",
            "1073741824:1152921504606846976",
            "1073741824:1152921504606846976",
            "1073741824:1152921504606846976",
            "1073741824:1152921504606846976",
            "2:2:2",
            "16777216:16777216",
            "18446744073709551616:18446744073709551616",
            ""),
        compileAndRun(cobol).stdout());
  }
}
