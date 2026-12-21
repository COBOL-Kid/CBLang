package dev.cblang.codegen;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.areaA;
import static dev.cblang.support.CobolTestHarness.areaB;
import static dev.cblang.support.CobolTestHarness.lines;
import static dev.cblang.support.CobolTestHarness.minimalProgram;
import static dev.cblang.support.CobolTestHarness.programWithWs;
import static dev.cblang.support.CobolTestHarness.run;
import static dev.cblang.support.CobolTestHarness.runExpectingThrowable;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.support.CobolTestHarness.RunResult;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Fast in-process codegen and parser hardening tests migrated from the former CLI-subprocess Tier 5
 * suite. Exercises JLS escaping, chunking, depth limits, dead-code pruning, JDK-shadowing
 * identifiers, 64-bit arithmetic overflow immunity, and IEEE-754 non-finite traps under {@code
 * -Xlint:all -Werror}.
 */
class CodegenHardeningTest {

  @TempDir Path tempDir;

  @Test
  void jls33EscapesControlCharsChunkingAndHugePicX() throws Exception {
    // Mixed CR / CRLF / LF with no trailing newline.
    String mixedEol =
        areaA("IDENTIFICATION DIVISION.")
            + "\r"
            + areaA("PROGRAM-ID. T5-MIXED-EOL.")
            + "\r\n"
            + areaA("PROCEDURE DIVISION.")
            + "\n"
            + areaB("DISPLAY \"EOL-OK\".")
            + "\r"
            + areaB("STOP RUN.");
    assertEquals("EOL-OK\n", run(mixedEol, tempDir).normalizedStdout());

    String jlsLiteral = "\\u0041|\\uuuu0041|\\u|\\uZZZZ|\"\"\"|\\";
    String ctrlAndUtf8 = "\u0000\u0001\u001f\u007f\t\u00e9\u65e5\u672c\uD83D\uDE00";
    // Surrogate pair straddling index 16,000 tests chunk boundary safety.
    String surrogateLong = "A".repeat(15_999) + "\uD83D\uDE00" + "B".repeat(50);

    List<String> proc = new ArrayList<>();
    proc.add(areaB("DISPLAY '" + jlsLiteral + "'."));
    proc.add(areaB("DISPLAY \"" + ctrlAndUtf8 + "\"."));
    proc.addAll(continuedDisplayLiteral(surrogateLong));
    proc.add(areaB("IF WS-HUGE = \"HELLO\" DISPLAY \"H1\" END-IF."));
    proc.add(areaB("IF WS-HUGE-Z = ZERO DISPLAY \"H2\" END-IF."));
    proc.add(areaB("MOVE SPACE TO WS-HUGE."));
    proc.add(areaB("IF WS-HUGE = SPACE DISPLAY \"H3\" END-IF."));
    proc.add(areaB("STOP RUN."));

    String cobol =
        programWithWs(
            "T5-UNICODE-CHUNK",
            List.of(
                areaA("01 WS-HUGE PIC X(70000) VALUE \"HELLO\"."),
                areaA("01 WS-HUGE-Z PIC X(70000) VALUE ZERO.")),
            proc);
    String expected = jlsLiteral + "\n" + ctrlAndUtf8 + "\n" + surrogateLong + "\nH1\nH2\nH3\n";
    RunResult res = run(cobol, tempDir);
    assertEquals(expected, res.normalizedStdout());
    assertTrue(
        res.javaSource().contains("String.join(\"\", "),
        "Long >16KB string must use String.join chunking");
  }

  static Stream<Arguments> depthBoundaryCases() {
    return Stream.of(
        Arguments.of("nested_if", 128, 129, "OK\n"),
        Arguments.of("paren_compute", 128, 129, "0001\n"),
        Arguments.of("paren_if_cond", 127, 128, "OK\n"),
        Arguments.of("chained_not", 127, 128, "OK\n"),
        Arguments.of("chained_unary_minus", 128, 129, "0001\n"),
        Arguments.of("flat_plus_chain", 128, 129, "0129\n"),
        Arguments.of("flat_or_chain", 127, 128, "OK\n"),
        Arguments.of("flat_pow_bigdec", 128, 129, "0001\n"),
        Arguments.of("flat_pow_comp2", 128, 129, "1.0\n"),
        Arguments.of("flat_div_comp2", 128, 129, "1.0\n"),
        Arguments.of("if_pow_bigdec", 127, 128, "OK\n"));
  }

  @ParameterizedTest(name = "{0} (pass={1}, fail={2})")
  @MethodSource("depthBoundaryCases")
  void nestingAndChainDepthBoundary128Vs129(
      String kind, int passCount, int failCount, String expected) throws Exception {
    RunResult ok = run(buildDepthProgram("T5-D-OK", kind, passCount), tempDir);
    assertEquals(expected, ok.normalizedStdout());

    DiagnosticBag failBag = analyze(buildDepthProgram("T5-D-FAIL", kind, failCount));
    assertTrue(
        failBag.errors().stream()
            .anyMatch(d -> d.message().toLowerCase(Locale.ROOT).contains("nesting depth")),
        () ->
            "Expected nesting depth error for "
                + kind
                + " at "
                + failCount
                + ": "
                + failBag.errors());
  }

  @Test
  void adversarial3000OpChainsAndFlat500OperandArithmetic() throws Exception {
    for (String ok :
        List.of(
            buildMixedPrecProgram("T5-MIX-OK", 3, 3, 3),
            buildCompoundedParenExprProgram("T5-P3X3-OK", 3, 3),
            buildCompoundedParenCondProgram("T5-C3X3-OK", 3, 3))) {
      assertFalse(analyze(ok).hasErrors(), () -> "Expected valid program:\n" + ok);
    }
    for (String bad :
        List.of(
            buildDepthProgram("T5-P3000", "flat_plus_chain", 3000),
            buildDepthProgram("T5-O3000", "flat_or_chain", 3000),
            buildMixedPrecProgram("T5-MIXED", 100, 100, 100),
            buildCompoundedParenExprProgram("T5-P10X20", 10, 20),
            buildCompoundedParenExprProgram("T5-P20X20", 20, 20),
            buildCompoundedParenCondProgram("T5-C20X20", 20, 20))) {
      DiagnosticBag badBag = analyze(bad);
      assertTrue(
          badBag.errors().stream()
              .anyMatch(d -> d.message().toLowerCase(Locale.ROOT).contains("nesting depth")),
          () -> "Expected nesting depth error, got: " + badBag.errors());
    }

    List<String> ones500 = new ArrayList<>(500);
    List<String> aliasOps = new ArrayList<>(500);
    aliasOps.add("WS-A");
    for (int i = 0; i < 500; i++) {
      ones500.add("1");
      if (i > 0) {
        aliasOps.add("1");
      }
    }

    List<String> proc = new ArrayList<>();
    proc.addAll(wrapTokens("ADD", ones500, "TO WS-SUM."));
    proc.addAll(wrapTokens("ADD", aliasOps, "TO WS-A WS-ALIAS."));
    proc.addAll(wrapTokens("SUBTRACT", ones500, "FROM WS-SUB."));
    proc.addAll(wrapTokens("ADD", ones500, "TO WS-FLT."));
    proc.addAll(wrapTokens("SUBTRACT", ones500, "FROM 1000.5 GIVING WS-FLT2."));
    proc.add(areaB("DISPLAY WS-SUM \"|\" WS-A \"|\" WS-ALIAS \"|\""));
    proc.add(areaB("    WS-SUB \"|\" WS-FLT \"|\" WS-FLT2."));
    proc.add(areaB("STOP RUN."));

    String cobol =
        programWithWs(
            "T5-FLAT-ARITH-500",
            List.of(
                areaA("01 WS-SUM PIC 9(4) VALUE 0."),
                areaA("01 WS-A PIC 9(4) VALUE 10."),
                areaA("01 WS-ALIAS PIC 9(4) VALUE 0."),
                areaA("01 WS-SUB PIC 9(4) VALUE 700."),
                areaA("01 WS-FLT COMP-2 VALUE 0.5."),
                areaA("01 WS-FLT2 COMP-2.")),
            proc);
    assertEquals("0500|0519|0509|0200|500.5|500.5\n", run(cobol, tempDir).normalizedStdout());
  }

  @Test
  void zeroUnusedImportsAndMultiLevelStopRunDeadHelperPruning() throws Exception {
    String all14 =
        programWithWs(
            "T5-ALL-14-HELPERS",
            List.of(
                areaA("01 WS-X4 PIC X(4) VALUE \"ABCD\"."),
                areaA("01 WS-X6 PIC X(6)."),
                areaA("01 WS-L6 PIC S9(6) VALUE 123456."),
                areaA("01 WS-L3 PIC 9(3)."),
                areaA("01 WS-D42 PIC S9(4)V9(2) VALUE 12.50."),
                areaA("01 WS-C3I PIC 9(4) COMP-3 VALUE 77."),
                areaA("01 WS-F1 COMP-1 VALUE 2.5."),
                areaA("01 WS-F2 COMP-2 VALUE 4.0.")),
            List.of(
                areaB("MOVE WS-X4 TO WS-X6."),
                areaB("MOVE WS-L6 TO WS-L3."),
                areaB("MOVE WS-D42 TO WS-L3."),
                areaB("MOVE WS-L3 TO WS-X6."),
                areaB("MOVE WS-C3I TO WS-X6."),
                areaB("MOVE WS-F1 TO WS-D42."),
                areaB("MOVE WS-F2 TO WS-D42."),
                areaB("COMPUTE WS-D42 = WS-D42 ** 2."),
                areaB("COMPUTE WS-F2 = (WS-F2 / 2.0) ** 3.0."),
                areaB("MOVE WS-X4 TO WS-X4."),
                areaB("MOVE WS-L6 TO WS-L6."),
                areaB("MOVE WS-D42 TO WS-D42."),
                areaB("MOVE WS-F1 TO WS-F1."),
                areaB("MOVE WS-F2 TO WS-F2."),
                areaB("MOVE WS-L3 TO WS-F1."),
                areaB("MOVE WS-L3 TO WS-F2."),
                areaB("IF WS-X4 = \"ABCD\""),
                areaB("    DISPLAY WS-L3 \"|\" WS-D42 \"|\" WS-X6 \"|\" WS-F1 \"|\" WS-F2"),
                areaB("END-IF."),
                areaB("STOP RUN.")));
    RunResult allRes = run(all14, tempDir);
    assertEquals("012|0016.00|0077  |12.0|12.0\n", allRes.normalizedStdout());
    for (String helper :
        List.of(
            "CblData.fixAlpha",
            "CblData.fixLong",
            "CblData.decToLong",
            "CblData.fixDec",
            "CblData.fmtLong",
            "CblData.fmtDec",
            "CblData.cmpAlpha",
            "CblData.intToAlpha",
            "CblData.decIntToAlpha",
            "CblData.floatToDec",
            "CblData.doubleToDec",
            "CblData.divDouble",
            "CblData.pow",
            "CblData.powDouble")) {
      assertTrue(allRes.javaSource().contains(helper), "Expected helper call " + helper);
    }

    RunResult pureLong =
        run(
            programWithWs(
                "T5-PURE-LONG",
                areaA("01 A PIC 9(4) VALUE 9."),
                lines(areaB("IF A = 9 DISPLAY A END-IF."), areaB("STOP RUN."))),
            tempDir);
    assertEquals("0009\n", pureLong.normalizedStdout());
    assertFalse(pureLong.javaSource().contains("import java."));

    RunResult pureComp2 =
        run(
            programWithWs(
                "T5-PURE-COMP2",
                areaA("01 F COMP-2 VALUE 2.5."),
                lines(areaB("COMPUTE F = F + 1.5."), areaB("DISPLAY F."), areaB("STOP RUN."))),
            tempDir);
    assertEquals("4.0\n", pureComp2.normalizedStdout());
    assertFalse(pureComp2.javaSource().contains("import java."));
    assertFalse(pureComp2.javaSource().contains("import dev.cblang.runtime.data."));

    String multiLevel =
        programWithWs(
            "T5-STOP-4LVL",
            List.of(
                areaA("01 A PIC 9 VALUE 1."),
                areaA("01 B PIC 9 VALUE 2."),
                areaA("01 C PIC 9 VALUE 3."),
                areaA("01 D PIC 9 VALUE 4."),
                areaA("01 Z PIC 9(3)V99 VALUE 1.00.")),
            List.of(
                areaB("IF A = 1"),
                areaB("  IF B = 2"),
                areaB("    IF C = 3"),
                areaB("      IF D = 4 DISPLAY \"LEAF-4\" STOP RUN ELSE STOP RUN END-IF"),
                areaB("    ELSE STOP RUN END-IF"),
                areaB("  ELSE STOP RUN END-IF"),
                areaB("ELSE"),
                areaB("  IF B = 2 STOP RUN ELSE STOP RUN."),
                areaB("COMPUTE Z = Z ** 2."),
                areaB("DISPLAY \"DEAD-UNREACHABLE\" Z.")));
    RunResult multiRes = run(multiLevel, tempDir);
    assertEquals("LEAF-4\n", multiRes.normalizedStdout());
    assertFalse(multiRes.javaSource().contains("DEAD-UNREACHABLE"));
    assertFalse(multiRes.javaSource().contains("CblData.pow"));

    RunResult constIf =
        run(
            minimalProgram(
                "T5-STOP-CONST",
                areaB("DISPLAY \"BEFORE\"."),
                areaB("IF 1 = 1 STOP RUN END-IF."),
                areaB("DISPLAY \"AFTER-CONST-IF\".")),
            tempDir);
    assertEquals("BEFORE\n", constIf.normalizedStdout());
  }

  @Test
  void display32Vs33ThresholdAndJdkShadowingProgramIds() throws Exception {
    List<String> ops32 = new ArrayList<>();
    for (int i = 0; i < 32; i++) {
      ops32.add("\"A\"");
    }
    RunResult d32 =
        run(
            minimalProgram("T5-DISP-32", wrapTokens("DISPLAY", ops32, ".").toArray(String[]::new)),
            tempDir);
    assertEquals("A".repeat(32) + "\n", d32.normalizedStdout());
    assertFalse(
        d32.javaSource().contains("StringBuilder"),
        "32-operand DISPLAY must stay '+' concatenation");

    List<String> disp33 = new ArrayList<>();
    for (int i = 0; i < 33; i++) {
      disp33.add("\"X\"");
    }
    for (String programId :
        List.of(
            "STRING",
            "SYSTEM",
            "BIG-DECIMAL",
            "OBJECT",
            "MATH",
            "ARITHMETIC-EXCEPTION",
            "RECORD",
            "VAR",
            "CLASS",
            "123-PROG")) {
      List<String> proc = new ArrayList<>();
      proc.add(areaB("COMPUTE WS-D = WS-D ** 2 / 2."));
      proc.add(areaB("IF JAVA = \"JDK\""));
      proc.add(areaB("    DISPLAY JAVA \"|\" STRING-BUILDER \"|\" WS-D END-IF."));
      proc.addAll(wrapTokens("DISPLAY", disp33, "WITH NO ADVANCING."));
      proc.add(areaB("DISPLAY \"!\"."));
      proc.add(areaB("STOP RUN."));

      RunResult res =
          run(
              programWithWs(
                  programId,
                  List.of(
                      areaA("01 JAVA PIC X(3) VALUE \"JDK\"."),
                      areaA("01 STRING-BUILDER PIC X(2) VALUE \"SB\"."),
                      areaA("01 WS-D PIC 9(3)V99 VALUE 4.00.")),
                  proc),
              tempDir);
      assertEquals("JDK|SB|008.00\n" + "X".repeat(33) + "!\n", res.normalizedStdout());
      assertTrue(res.javaSource().contains("StringBuilder"));
    }

    // Field collision cascade & Java 21 contextual/reserved keyword fields.
    List<String> fields =
        List.of(
            "A-1",
            "A1",
            "A--1",
            "1A",
            "1-A",
            "1--A",
            "RECORD",
            "VAR",
            "SEALED",
            "YIELD",
            "PERMITS",
            "ASSERT",
            "ENUM",
            "MAIN",
            "ARGS",
            "JAVA",
            "STRING",
            "BIG-DECIMAL",
            "TO-STRING");
    List<String> ws = new ArrayList<>();
    List<String> dispTokens = new ArrayList<>();
    StringBuilder expected = new StringBuilder();
    for (int i = 0; i < fields.size(); i++) {
      int val = i + 1;
      ws.add(areaA("01 " + fields.get(i) + " PIC 9(2) VALUE " + val + "."));
      dispTokens.add(fields.get(i));
      expected.append(String.format(Locale.ROOT, "%02d", val));
    }
    expected.append('\n');
    List<String> collProc = new ArrayList<>(wrapTokens("DISPLAY", dispTokens, "."));
    collProc.add(areaB("STOP RUN."));
    assertEquals(
        expected.toString(),
        run(programWithWs("T5-FIELD-COLL", ws, collProc), tempDir).normalizedStdout());
  }

  @Test
  void pic18OverflowImmunityDivideRemainder8BranchesAndFloatNonFiniteTraps() throws Exception {
    String arithMatrix =
        programWithWs(
            "T5-ARITH-MATRIX",
            List.of(
                areaA("01 WS-U18 PIC 9(18) VALUE 999999999999999999."),
                areaA("01 WS-R18 PIC 9(18)."),
                areaA("01 WS-S18 PIC S9(18) VALUE -999999999999999999."),
                areaA("01 WS-POW PIC S9(4)V9(2)."),
                areaA("01 WS-O1 PIC 9(4)."),
                areaA("01 WS-Q2 PIC 9(2)."),
                areaA("01 WS-R4 PIC 9(4)."),
                areaA("01 WS-SELF PIC 9(4)."),
                areaA("01 WS-FX-N PIC 9(4) VALUE 10."),
                areaA("01 WS-FX-D PIC 9(4) VALUE 3."),
                areaA("01 WS-FP-N COMP-2 VALUE 10.0."),
                areaA("01 WS-FP-D COMP-2 VALUE 4.0."),
                areaA("01 WS-Q-FX PIC 9(2)V9(1)."),
                areaA("01 WS-R-FX PIC 9(2)V9(1)."),
                areaA("01 WS-Q-F1 COMP-1."),
                areaA("01 WS-R-F1 COMP-1."),
                areaA("01 WS-Q-F2 COMP-2."),
                areaA("01 WS-R-F2 COMP-2.")),
            List.of(
                areaB("ADD WS-U18 TO WS-U18 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                areaB("MULTIPLY WS-U18 BY 10 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                areaB("MULTIPLY WS-U18 BY WS-U18 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                areaB("IF WS-S18 > -9223372036854775808"),
                areaB("    AND WS-U18 < 9223372036854775807"),
                areaB("    DISPLAY \"LONG-BND-OK\" END-IF."),
                areaB("COMPUTE WS-POW = 0 ** 0."),
                areaB("DISPLAY WS-POW \"|\" WITH NO ADVANCING."),
                areaB("COMPUTE WS-POW = (-2) ** 3."),
                areaB("DISPLAY WS-POW \"|\" WITH NO ADVANCING."),
                areaB("COMPUTE WS-POW = (-1) ** -2000000001."),
                areaB("COMPUTE WS-O1 = 10 ** 999999999."),
                areaB("DISPLAY WS-POW \"|\" WS-O1."),
                areaB("DIVIDE 3 INTO 1000 GIVING WS-Q2 REMAINDER WS-R4."),
                areaB("DIVIDE 10 BY 3 GIVING WS-SELF REMAINDER WS-SELF."),
                areaB("DISPLAY WS-Q2 \"|\" WS-R4 \"|\" WS-SELF."),
                areaB("DIVIDE WS-FX-N BY WS-FX-D GIVING WS-Q-FX REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-FX."),
                areaB("DIVIDE WS-FX-N BY WS-FX-D GIVING WS-Q-FX REMAINDER WS-R-F1."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-F1."),
                areaB("DIVIDE 10 BY 4 GIVING WS-Q-F1 REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-F1 \"|\" WS-R-FX."),
                areaB("DIVIDE 10 BY 4 GIVING WS-Q-F2 REMAINDER WS-R-F2."),
                areaB("DISPLAY WS-Q-F2 \"|\" WS-R-F2."),
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-FX REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-FX."),
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-FX REMAINDER WS-R-F2."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-F2."),
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-F1 REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-F1 \"|\" WS-R-FX."),
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-F2 REMAINDER WS-R-F1."),
                areaB("DISPLAY WS-Q-F2 \"|\" WS-R-F1."),
                areaB("STOP RUN.")));
    assertEquals(
        lines(
            "999999999999999998",
            "999999999999999990",
            "000000000000000001",
            "LONG-BND-OK",
            "0001.00|-0008.00|-0001.00|0000",
            "33|0001|0001",
            "03.3|00.1",
            "03.3|0.1",
            "2.5|00.0",
            "2.5|0.0",
            "02.5|00.0",
            "02.5|0.0",
            "2.5|00.0",
            "2.5|0.0"),
        run(arithMatrix, tempDir).normalizedStdout());

    for (String powStmt :
        List.of(
            "COMPUTE WS-R = 0 ** -1.",
            "COMPUTE WS-R = (-2) ** 0.5.",
            "COMPUTE WS-R = 10 ** 1000000000.",
            "COMPUTE WS-R = 1000 ** 999999999.")) {
      Throwable thrown =
          runExpectingThrowable(
              programWithWs(
                  "T5-POW-TRAP",
                  areaA("01 WS-R PIC S9(6)V9(2)."),
                  lines(areaB(powStmt), areaB("STOP RUN."))),
              tempDir);
      assertInstanceOf(ArithmeticException.class, thrown, powStmt);
    }

    String negTiny50 = "-0." + "0".repeat(49) + "1";
    String bigNeg40 = "-" + "9".repeat(40);
    String fpEdge =
        programWithWs(
            "T5-FP-EDGE",
            List.of(
                areaA("01 WS-F1 COMP-1 VALUE -0.0."),
                areaA("01 WS-F2 COMP-2 VALUE -0.0."),
                areaA("01 WS-F-SUB COMP-2 VALUE 2.5."),
                areaA("01 WS-F-TINY COMP-1."),
                areaA("01 WS-F-NINF COMP-1."),
                areaA("01 WS-INF COMP-2."),
                areaA("01 WS-NAN COMP-2."),
                areaA("01 WS-SV2 PIC SV9(2)."),
                areaA("01 WS-S40 PIC S9(40)"),
                areaB("VALUE " + bigNeg40 + ".")),
            List.of(
                areaB("MOVE " + negTiny50),
                areaB("    TO WS-F-TINY."),
                areaB("COMPUTE WS-F-SUB = -(WS-F-SUB - WS-F-SUB)."),
                areaB("MOVE -.001 TO WS-SV2."),
                areaB("MOVE WS-S40 TO WS-F-NINF."),
                areaB("COMPUTE WS-INF = 10.0 ** 400."),
                areaB("COMPUTE WS-NAN = WS-INF - WS-INF."),
                areaB("IF WS-INF > 1000 AND NOT (WS-NAN = WS-NAN)"),
                areaB("    DISPLAY \"IEEE-OK\" END-IF."),
                areaB("DISPLAY WS-F1 \"|\" WS-F2 \"|\" WS-F-SUB \"|\""),
                areaB("    WS-F-TINY \"|\" WS-SV2 \"|\" WS-F-NINF."),
                areaB("STOP RUN.")));
    assertEquals(
        "IEEE-OK\n0.0|0.0|0.0|0.0|.00|-Infinity\n", run(fpEdge, tempDir).normalizedStdout());

    for (List<String> trap :
        List.of(
            List.of(areaB("COMPUTE WS-INF = 10.0 ** 400."), areaB("MOVE WS-INF TO WS-N4.")),
            List.of(areaB("COMPUTE WS-INF = -(10.0 ** 400)."), areaB("MOVE WS-INF TO WS-D42.")),
            List.of(
                areaB("COMPUTE WS-INF = 10.0 ** 400."),
                areaB("COMPUTE WS-NAN = WS-INF - WS-INF."),
                areaB("MOVE WS-NAN TO WS-N4.")),
            List.of(areaB("DIVIDE 0 INTO WS-F1.")),
            List.of(areaB("COMPUTE WS-F2 = (WS-F2 - WS-F2) / (WS-F2 - WS-F2).")),
            List.of(areaB("COMPUTE WS-F2 = 1.0 / (WS-F2 - WS-F2).")))) {
      List<String> proc = new ArrayList<>(trap);
      proc.add(areaB("STOP RUN."));
      Throwable thrown =
          runExpectingThrowable(
              programWithWs(
                  "T5-FP-TRAP",
                  List.of(
                      areaA("01 WS-F1 COMP-1 VALUE 5.0."),
                      areaA("01 WS-F2 COMP-2 VALUE 5.0."),
                      areaA("01 WS-INF COMP-2."),
                      areaA("01 WS-NAN COMP-2."),
                      areaA("01 WS-N4 PIC 9(4)."),
                      areaA("01 WS-D42 PIC 9(4)V9(2).")),
                  proc),
              tempDir);
      assertInstanceOf(ArithmeticException.class, thrown);
    }
  }

  @Test
  void extremePicPrecisionAnd500DigitLiteralExecution() throws Exception {
    String big500 = "9".repeat(500);
    String tiny65 = "0." + "0".repeat(64) + "1";
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T5-EXTREME-PIC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-V34  PIC V9(34) VALUE 0.1234567890123456789012345678901234.
        01 WS-30V6 PIC S9(30)V9(6) VALUE -123456789012345678901234567890.123456.
        01 WS-1V65 PIC 9(1)V9(65) VALUE %s.
        01 WS-1000 PIC 9(1000) VALUE 12.
        01 WS-X1M  PIC X(1000000) VALUE "OK".
        01 WS-F1   COMP-1.
        01 WS-N4   PIC 9(4).
        PROCEDURE DIVISION.
           ADD 3 TO WS-1000.
           IF WS-1000 = 15 AND WS-X1M = "OK"
              DISPLAY "BIG-OK"
           END-IF.
           MOVE %s TO WS-F1.
           MOVE %s TO WS-N4.
           DISPLAY WS-V34.
           DISPLAY WS-30V6.
           DISPLAY WS-1V65.
           DISPLAY WS-F1 "|" WS-N4.
           STOP RUN.
        """
            .formatted(tiny65, big500, big500);
    assertEquals(
        lines(
            "BIG-OK",
            ".1234567890123456789012345678901234",
            "-123456789012345678901234567890.123456",
            "0." + "0".repeat(64) + "1",
            "Infinity|9999"),
        runFree(cobol, tempDir).normalizedStdout());
  }

  private static List<String> continuedDisplayLiteral(String text) {
    List<String> out = new ArrayList<>();
    int firstMax = 72 - 20;
    if (text.length() <= firstMax - 2) {
      out.add(areaB("DISPLAY \"" + text + "\"."));
      return out;
    }
    out.add("           DISPLAY \"" + text.substring(0, firstMax));
    int pos = firstMax;
    int contMax = 72 - 12;
    while (pos < text.length()) {
      int remaining = text.length() - pos;
      if (remaining <= contMax - 2) {
        out.add("      -    \"" + text.substring(pos) + "\".");
        break;
      }
      out.add("      -    \"" + text.substring(pos, pos + contMax));
      pos += contMax;
    }
    return out;
  }

  private static List<String> wrapTokens(String prefix, List<String> tokens, String suffix) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder(prefix);
    for (String tok : tokens) {
      if (cur.length() + 1 + tok.length() > 60) {
        out.add(areaB(cur.toString()));
        cur = new StringBuilder("    ").append(tok);
      } else {
        if (!cur.isEmpty()) {
          cur.append(' ');
        }
        cur.append(tok);
      }
    }
    String tail = suffix.startsWith(".") ? suffix : " " + suffix;
    if (cur.length() + tail.length() > 61) {
      out.add(areaB(cur.toString()));
      out.add(areaB("    " + suffix));
    } else {
      cur.append(tail);
      out.add(areaB(cur.toString()));
    }
    return out;
  }

  private static String buildDepthProgram(String programId, String kind, int count) {
    List<String> ws =
        List.of(areaA("01 WS-A PIC S9(4) VALUE 1."), areaA("01 WS-F COMP-2 VALUE 1.0."));
    List<String> proc = new ArrayList<>();
    switch (kind) {
      case "nested_if" -> {
        for (int i = 0; i < count; i++) {
          proc.add(areaB("IF WS-A = 1"));
        }
        proc.add(areaB("DISPLAY \"OK\"."));
        proc.add(areaB("STOP RUN."));
      }
      case "paren_compute" -> {
        List<String> toks = new ArrayList<>(count * 2 + 1);
        for (int i = 0; i < count; i++) {
          toks.add("(");
        }
        toks.add("1");
        for (int i = 0; i < count; i++) {
          toks.add(")");
        }
        proc.addAll(wrapTokens("COMPUTE WS-A =", toks, "."));
        proc.add(areaB("DISPLAY WS-A."));
        proc.add(areaB("STOP RUN."));
      }
      case "paren_if_cond" -> {
        List<String> toks = new ArrayList<>(count * 2 + 3);
        for (int i = 0; i < count; i++) {
          toks.add("(");
        }
        toks.addAll(List.of("WS-A", "=", "1"));
        for (int i = 0; i < count; i++) {
          toks.add(")");
        }
        proc.addAll(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
        proc.add(areaB("STOP RUN."));
      }
      case "chained_not" -> {
        List<String> toks = new ArrayList<>(count + 3);
        for (int i = 0; i < count; i++) {
          toks.add("NOT");
        }
        toks.addAll(List.of("WS-A", "=", count % 2 == 1 ? "0" : "1"));
        proc.addAll(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
        proc.add(areaB("STOP RUN."));
      }
      case "chained_unary_minus" -> {
        List<String> toks = new ArrayList<>(count + 1);
        for (int i = 0; i < count; i++) {
          toks.add("-");
        }
        toks.add("1");
        proc.addAll(wrapTokens("COMPUTE WS-A =", toks, "."));
        proc.add(areaB("DISPLAY WS-A."));
        proc.add(areaB("STOP RUN."));
      }
      case "flat_plus_chain" -> {
        List<String> toks = new ArrayList<>(count * 2 + 1);
        toks.add("1");
        for (int i = 0; i < count; i++) {
          toks.add("+");
          toks.add("1");
        }
        proc.addAll(wrapTokens("COMPUTE WS-A =", toks, "."));
        proc.add(areaB("DISPLAY WS-A."));
        proc.add(areaB("STOP RUN."));
      }
      case "flat_or_chain" -> {
        List<String> toks = new ArrayList<>(count * 4 + 3);
        toks.addAll(List.of("WS-A", "=", "1"));
        for (int i = 0; i < count; i++) {
          toks.addAll(List.of("OR", "WS-A", "=", "0"));
        }
        proc.addAll(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
        proc.add(areaB("STOP RUN."));
      }
      case "flat_pow_bigdec" -> {
        List<String> toks = new ArrayList<>(count * 2 + 1);
        toks.add("WS-A");
        for (int i = 0; i < count; i++) {
          toks.add("**");
          toks.add("WS-A");
        }
        proc.addAll(wrapTokens("COMPUTE WS-A =", toks, "."));
        proc.add(areaB("DISPLAY WS-A."));
        proc.add(areaB("STOP RUN."));
      }
      case "flat_pow_comp2" -> {
        List<String> toks = new ArrayList<>(count * 2 + 1);
        toks.add("WS-F");
        for (int i = 0; i < count; i++) {
          toks.add("**");
          toks.add("WS-F");
        }
        proc.addAll(wrapTokens("COMPUTE WS-F =", toks, "."));
        proc.add(areaB("DISPLAY WS-F."));
        proc.add(areaB("STOP RUN."));
      }
      case "flat_div_comp2" -> {
        List<String> toks = new ArrayList<>(count * 2 + 1);
        toks.add("WS-F");
        for (int i = 0; i < count; i++) {
          toks.add("/");
          toks.add("WS-F");
        }
        proc.addAll(wrapTokens("COMPUTE WS-F =", toks, "."));
        proc.add(areaB("DISPLAY WS-F."));
        proc.add(areaB("STOP RUN."));
      }
      case "if_pow_bigdec" -> {
        List<String> toks = new ArrayList<>(count * 2 + 3);
        toks.add("1");
        for (int i = 0; i < count; i++) {
          toks.add("**");
          toks.add("1");
        }
        toks.addAll(List.of("=", "1"));
        proc.addAll(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
        proc.add(areaB("STOP RUN."));
      }
      default -> throw new IllegalArgumentException("Unknown depth kind: " + kind);
    }
    return programWithWs(programId, ws, proc);
  }

  private static String buildMixedPrecProgram(
      String programId, int powCount, int mulCount, int addCount) {
    List<String> toks = new ArrayList<>((powCount + mulCount + addCount) * 2 + 1);
    toks.add("1");
    for (int i = 0; i < powCount; i++) {
      toks.add("**");
      toks.add("1");
    }
    for (int i = 0; i < mulCount; i++) {
      toks.add("*");
      toks.add("1");
    }
    for (int i = 0; i < addCount; i++) {
      toks.add("+");
      toks.add("1");
    }
    List<String> proc = new ArrayList<>(wrapTokens("COMPUTE WS-A =", toks, "."));
    proc.add(areaB("STOP RUN."));
    return programWithWs(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
  }

  private static String buildCompoundedParenExprProgram(
      String programId, int parenLevels, int opsPerLevel) {
    List<String> toks = new ArrayList<>(parenLevels * (opsPerLevel * 2 + 2) + 1);
    for (int i = 0; i < parenLevels; i++) {
      toks.add("(");
    }
    toks.add("1");
    for (int level = 0; level < parenLevels; level++) {
      for (int i = 0; i < opsPerLevel; i++) {
        toks.add("+");
        toks.add("1");
      }
      toks.add(")");
    }
    List<String> proc = new ArrayList<>(wrapTokens("COMPUTE WS-A =", toks, "."));
    proc.add(areaB("STOP RUN."));
    return programWithWs(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
  }

  private static String buildCompoundedParenCondProgram(
      String programId, int parenLevels, int opsPerLevel) {
    List<String> toks = new ArrayList<>(parenLevels * (opsPerLevel * 4 + 2) + 3);
    for (int i = 0; i < parenLevels; i++) {
      toks.add("(");
    }
    toks.addAll(List.of("WS-A", "=", "1"));
    for (int level = 0; level < parenLevels; level++) {
      for (int i = 0; i < opsPerLevel; i++) {
        toks.addAll(List.of("OR", "WS-A", "=", "0"));
      }
      toks.add(")");
    }
    List<String> proc = new ArrayList<>(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
    proc.add(areaB("STOP RUN."));
    return programWithWs(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
  }
}
