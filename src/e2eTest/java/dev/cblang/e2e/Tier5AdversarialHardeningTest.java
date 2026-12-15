package dev.cblang.e2e;

import static dev.cblang.e2e.CblangCliHarness.ProcessResult;
import static dev.cblang.e2e.CblangCliHarness.areaA;
import static dev.cblang.e2e.CblangCliHarness.areaB;
import static dev.cblang.e2e.CblangCliHarness.assertDiagnosticAt;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedError;
import static dev.cblang.e2e.CblangCliHarness.assertHasFormattedWarning;
import static dev.cblang.e2e.CblangCliHarness.assertNoFormattedError;
import static dev.cblang.e2e.CblangCliHarness.assertNoJavaFiles;
import static dev.cblang.e2e.CblangCliHarness.assertNoUnhandledJavaCrash;
import static dev.cblang.e2e.CblangCliHarness.assertSourceErrorOnBuildAndRun;
import static dev.cblang.e2e.CblangCliHarness.assertStandaloneJavaContract;
import static dev.cblang.e2e.CblangCliHarness.build;
import static dev.cblang.e2e.CblangCliHarness.buildWithOutAfter;
import static dev.cblang.e2e.CblangCliHarness.buildWithOutBefore;
import static dev.cblang.e2e.CblangCliHarness.cont;
import static dev.cblang.e2e.CblangCliHarness.deleteQuietly;
import static dev.cblang.e2e.CblangCliHarness.exec;
import static dev.cblang.e2e.CblangCliHarness.javaStandalone;
import static dev.cblang.e2e.CblangCliHarness.lines;
import static dev.cblang.e2e.CblangCliHarness.minimalProgram;
import static dev.cblang.e2e.CblangCliHarness.programWithData;
import static dev.cblang.e2e.CblangCliHarness.resolveCblangBin;
import static dev.cblang.e2e.CblangCliHarness.resolveJdkTool;
import static dev.cblang.e2e.CblangCliHarness.runAndAssertExactStdout;
import static dev.cblang.e2e.CblangCliHarness.runClean;
import static dev.cblang.e2e.CblangCliHarness.runRawCli;
import static dev.cblang.e2e.CblangCliHarness.runWithIsolatedTmp;
import static dev.cblang.e2e.CblangCliHarness.writeCobol;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Tier 5 — White-Box Adversarial Coverage Hardening (100% Opaque-Box CLI &amp; Standalone JDK
 * Suite). Interacts exclusively with the packaged {@code cblang} CLI and standalone JDK 21 {@code
 * javac}/{@code java}.
 */
@Tag("tier5")
class Tier5AdversarialHardeningTest {

  @TempDir Path tempDir;

  private record StrictStandaloneResult(
      ProcessResult buildResult,
      Path javaFile,
      String javaSource,
      ProcessResult javacResult,
      ProcessResult javaResult) {}

  // -------------------------------------------------------------------------
  // 1. Fixed-Format Continuation Hardening (Tabs, Area A Non-Quote, Col-72 Split Quote)
  // -------------------------------------------------------------------------

  @Test
  void t5_01_fixedFormatContinuationHardeningPositive() {
    // Col-72 split doubled-quotes (" and ', trailing """, 3-line split), col-72 normal close,
    // trailing tab word continuation, Area B tab before quote, and literal tab preservation.
    String splitD1 = padTo71("000100     DISPLAY \"D") + "\"";
    String splitD2 = "000200-    \"\"B\".";
    String splitS1 = padTo71("000300     DISPLAY 'S") + "'";
    String splitS2 = "000400-    ''B'.";
    String splitQ3_1 = padTo71("000500     DISPLAY \"Q") + "\"";
    String splitQ3_2 = "000600-    \"\"\".";
    String split3L1 = padTo71("000700     DISPLAY \"M") + "\"";
    String split3L2 = "000800-    \"\"";
    String split3L3 = "000900-    \"C\".";
    String close72 = padTo71("001000     DISPLAY \"CL") + "\"";
    String close72Dot = "001100     .";
    String close72Cont = padTo71("001150     DISPLAY \"CC") + "\"";
    String close72ContDot = "001160-    .";
    String tabWord1 = "001200     DISPLAY WS-\t";
    String tabWord2 = "001300-    X.";
    String tabStr1 = padTo72("001400     DISPLAY \"T\t");
    String tabStr2 = "001500-    \t\"END\".";

    String cobol =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-CONT-OK."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-X PIC X(3) VALUE \"TAB\"."),
            areaA("PROCEDURE DIVISION."),
            splitD1,
            splitD2,
            splitS1,
            splitS2,
            splitQ3_1,
            splitQ3_2,
            split3L1,
            split3L2,
            split3L3,
            close72,
            close72Dot,
            close72Cont,
            close72ContDot,
            tabWord1,
            tabWord2,
            tabStr1,
            tabStr2,
            areaB("STOP RUN."));

    String expected =
        lines(
            "D" + " ".repeat(50) + "\"B",
            "S" + " ".repeat(50) + "'B",
            "Q" + " ".repeat(50) + "\"",
            "M" + " ".repeat(50) + "\"" + " ".repeat(59) + "C",
            "CL" + " ".repeat(49),
            "CC" + " ".repeat(49),
            "TAB",
            "T\t" + " ".repeat(50) + "END");

    Path src = writeCobol(tempDir, "cont_ok.cbl", cobol);
    verifyRunAndStrictStandalone(src, "T5ContOk", expected, false);

    // Matching opening quote itself in Area A MUST still emit an Area A warning and succeed.
    String areaAQuote =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-AREAA-QUOTE."),
            areaA("PROCEDURE DIVISION."),
            padTo72("           DISPLAY \"HI"),
            "      -  \"WORLD\".",
            areaB("STOP RUN."));
    Path warnSrc = writeCobol(tempDir, "area_a_quote.cbl", areaAQuote);
    String expectedWarnOut = "HI" + " ".repeat(50) + "WORLD\n";
    ProcessResult warnRun = runClean(warnSrc, tempDir);
    assertEquals(0, warnRun.exitCode(), warnRun.stderr());
    assertEquals(expectedWarnOut, warnRun.normalizedStdout());
    assertDiagnosticAt(warnRun.stderr(), "area_a_quote.cbl", 5, 10, "warning");
    assertNoFormattedError(warnRun.stderr());
    StrictStandaloneResult warnStandalone =
        buildCompileStrictAndRun(
            warnSrc, tempDir.resolve("out-areaa"), tempDir, "T5AreaaQuote", true);
    assertEquals(0, warnStandalone.javaResult().exitCode(), warnStandalone.javaResult().stderr());
    assertEquals(expectedWarnOut, warnStandalone.javaResult().normalizedStdout());
  }

  static Stream<Arguments> t5_01_invalidContinuations() {
    String openHi = padTo72("           DISPLAY \"HELLO");
    return Stream.of(
        Arguments.of(
            "tab_only_before_orphan_cont",
            lines(
                "       \t",
                "      -    IDENTIFICATION DIVISION.",
                areaA("PROGRAM-ID. TAB-ORPHAN."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            2,
            7),
        Arguments.of(
            "stray_areaA_text_before_quote",
            minimalProgram("T5-STRAY-1", openHi, "      -BAD \"WORLD\".", areaB("STOP RUN.")),
            5,
            8),
        Arguments.of(
            "stray_areaA_quote_fragment_before_quote",
            minimalProgram("T5-STRAY-2", openHi, "      -B\"C \"WORLD\".", areaB("STOP RUN.")),
            5,
            8),
        Arguments.of(
            "tab_in_col7_indicator",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. TAB-IND."),
                areaA("PROCEDURE DIVISION."),
                "      \t    DISPLAY \"BAD\".",
                areaB("STOP RUN.")),
            4,
            7),
        Arguments.of(
            "unclosed_string_at_eof_no_newline",
            areaA("IDENTIFICATION DIVISION.")
                + "\n"
                + areaA("PROGRAM-ID. EOF-STR.")
                + "\n"
                + areaA("PROCEDURE DIVISION.")
                + "\n"
                + "           DISPLAY \"UNCLOSED",
            4,
            20),
        Arguments.of(
            "col72_close_double_quote_single_cont",
            minimalProgram(
                "T5-C72-DQ1",
                padTo71("           DISPLAY \"A") + "\"",
                "      -    \"B\".",
                areaB("STOP RUN.")),
            5,
            12),
        Arguments.of(
            "col72_close_single_quote_single_cont",
            minimalProgram(
                "T5-C72-SQ1",
                padTo71("           DISPLAY 'A") + "'",
                "      -    'B'.",
                areaB("STOP RUN.")),
            5,
            12),
        Arguments.of(
            "col72_empty_literal_single_cont",
            minimalProgram(
                "T5-C72-EMP",
                "           DISPLAY " + " ".repeat(51) + "\"\"",
                "      -    \"B\".",
                areaB("STOP RUN.")),
            5,
            12),
        Arguments.of(
            "pre_col72_closed_quote_fusion",
            minimalProgram(
                "T5-CLOSED-GLUE", areaB("DISPLAY \"A\""), "      -    \"B\".", areaB("STOP RUN.")),
            5,
            12));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_01_invalidContinuations")
  void t5_01_fixedFormatContinuationHardeningNegative(
      String name, String cobolSource, int expectedLine, int expectedCol) {
    Path caseDir = tempDir.resolve("t501-" + name);
    String fileName = name + ".cbl";
    Path src = writeCobol(caseDir, fileName, cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
    ProcessResult buildRes = build(src, caseDir.resolve("out-check"), caseDir);
    assertDiagnosticAt(buildRes.stderr(), fileName, expectedLine, expectedCol, "error");
  }

  // -------------------------------------------------------------------------
  // 2. Encoding, Line Endings, JLS 3.3 Escapes, Control Chars, Chunking & Huge PIC X
  // -------------------------------------------------------------------------

  @Test
  void t5_02_encodingLineEndingsJls33EscapesChunkingAndHugePicX() throws Exception {
    // CR-only and mixed CR/CRLF/LF with no trailing newline.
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
    Path eolSrc = writeCobol(tempDir, "mixed_eol.cbl", mixedEol);
    verifyRunAndStrictStandalone(eolSrc, "T5MixedEol", "EOL-OK\n", false);

    // JLS 3.3 escapes, control chars (NUL/0x01/0x1F/0x7F/tab), UTF-8/CJK/emoji,
    // >16,000-char continued string with surrogate pair straddling index 16,000, and PIC X(70000).
    String jlsLiteral = "\\u0041|\\uuuu0041|\\u|\\uZZZZ|\"\"\"|\\";
    String ctrlAndUtf8 = "\u0000\u0001\u001f\u007f\t\u00e9\u65e5\u672c\uD83D\uDE00";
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
        programWithData(
            "T5-UNICODE-CHUNK",
            List.of(
                areaA("01 WS-HUGE PIC X(70000) VALUE \"HELLO\"."),
                areaA("01 WS-HUGE-Z PIC X(70000) VALUE ZERO.")),
            proc);
    Path src = writeCobol(tempDir, "unicode_chunk.cbl", cobol);
    String expected = jlsLiteral + "\n" + ctrlAndUtf8 + "\n" + surrogateLong + "\nH1\nH2\nH3\n";

    StrictStandaloneResult standalone =
        verifyRunAndStrictStandalone(src, "T5UnicodeChunk", expected, false);
    assertTrue(
        standalone.javaSource().contains("String.join(\"\", "),
        "Long >16KB string must use String.join chunking");

    // Also verify UTF-8 / emoji fidelity under LC_ALL=C locale!
    Path cLocaleTmp = Files.createTempDirectory(tempDir, "lc-c-tmp-");
    try {
      Map<String, String> env = new HashMap<>();
      env.put("LC_ALL", "C");
      env.put("LANG", "C");
      String tmpArg = "-Djava.io.tmpdir=" + cLocaleTmp.toAbsolutePath().normalize();
      env.put("JAVA_OPTS", tmpArg);
      env.put("CBLANG_OPTS", tmpArg);
      ProcessResult cLocaleRes =
          exec(
              List.of(resolveCblangBin().toString(), "run", src.toString()),
              tempDir,
              env,
              false,
              CblangCliHarness.DEFAULT_TIMEOUT);
      assertEquals(0, cLocaleRes.exitCode(), cLocaleRes.stderr());
      assertEquals("", cLocaleRes.normalizedStderr());
      assertEquals(expected, cLocaleRes.normalizedStdout());
    } finally {
      deleteQuietly(cLocaleTmp);
    }
  }

  static Stream<Arguments> t5_02_invalidLexicalChars() {
    return Stream.of(
        Arguments.of(
            "non_ascii_ident",
            programWithData(
                "T5-BAD-ID1",
                List.of(areaA("01 CAF\u00c9 PIC 9(2).")),
                List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "control_char_outside_string",
            minimalProgram("T5-BAD-CTRL", areaB("DISPLAY \"A\" \u0007."), areaB("STOP RUN."))),
        Arguments.of(
            "fullwidth_digits",
            programWithData(
                "T5-BAD-FW",
                List.of(areaA("01 WS-N PIC 9(3) VALUE \uFF11\uFF12\uFF13.")),
                List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "underscore_ident",
            programWithData(
                "T5-BAD-US1", List.of(areaA("01 WS_A PIC 9(2).")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "bare_underscore_ident",
            programWithData(
                "T5-BAD-US2", List.of(areaA("01 _ PIC 9(2).")), List.of(areaB("STOP RUN.")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_02_invalidLexicalChars")
  void t5_02_encodingAndLexicalNegative(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t502-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  // -------------------------------------------------------------------------
  // 3. Lexer Numeric & PIC Mode Edge Cases
  // -------------------------------------------------------------------------

  @Test
  void t5_03_lexerNumericAndPicModeEdgesPositive() {
    String cobol =
        programWithData(
            "T5-LEX-PIC-OK",
            List.of(
                areaA("01 1E5 PIC 9(3) VALUE 42."),
                areaA("01 WS-P1 PIC IS, 9(3) VALUE 7."),
                areaA("01 WS-P2 PIC 9(3), VALUE 8."),
                areaA("01 WS-P3 PIC 9(3); VALUE 9."),
                areaA("01 WS-P4 PIC I"),
                cont("S 9(3) VALUE 11."),
                areaA("01 WS-TRV PIC 9(3)V VALUE 123."),
                areaA("01 WS-X5 PIC X(5)."),
                areaA("01 WS-R1 PIC S9(3)V9(2)."),
                areaA("01 WS-R2 PIC S9(3)V9(2)."),
                areaA("01 WS-R3 PIC 9(3).")),
            List.of(
                areaB("COMPUTE WS-R1 = 12.34-5."),
                areaB("COMPUTE WS-R2 = .5-2."),
                areaB("COMPUTE WS-R3 = 12+5."),
                areaB("MOVE WS-TRV TO WS-X5."),
                areaB("DISPLAY 1E5 \"|\" WS-P1 \"|\" WS-P2 \"|\" WS-P3 \"|\" WS-P4."),
                areaB("DISPLAY WS-R1 \"|\" WS-R2 \"|\" WS-R3 \"|[\" WS-X5 \"]\"."),
                areaB("STOP RUN.")));
    Path src = writeCobol(tempDir, "lex_pic_ok.cbl", cobol);
    String expected = "042|007|008|009|011\n007.34|-001.50|017|[123  ]\n";
    verifyRunAndStrictStandalone(src, "T5LexPicOk", expected, false);
  }

  static Stream<Arguments> t5_03_invalidNumericAndPicEdges() {
    return Stream.of(
        Arguments.of(
            "spaceless_12_minus_5",
            programWithData(
                "T5-NP1", List.of(areaA("01 R PIC S9(3).")), List.of(areaB("COMPUTE R = 12-5.")))),
        Arguments.of(
            "sci_literal_1_5E2",
            programWithData(
                "T5-NP2", List.of(areaA("01 R PIC 9(4).")), List.of(areaB("COMPUTE R = 1.5E2.")))),
        Arguments.of(
            "double_dot_1_2_3",
            programWithData(
                "T5-NP3", List.of(areaA("01 R PIC 9(4).")), List.of(areaB("COMPUTE R = 1.2.3.")))),
        Arguments.of(
            "consecutive_dots_1_dotdot_2",
            programWithData(
                "T5-NP4", List.of(areaA("01 R PIC 9(4).")), List.of(areaB("COMPUTE R = 1..2.")))),
        Arguments.of(
            "pic_dot",
            programWithData("T5-NP5", List.of(areaA("01 X PIC .")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_is_dot",
            programWithData("T5-NP6", List.of(areaA("01 X PIC IS.")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_double_period",
            programWithData(
                "T5-NP7", List.of(areaA("01 X PIC 9(3)..")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_repeat_overflow",
            programWithData(
                "T5-NP8",
                List.of(areaA("01 X PIC 9(99999999999999999999).")),
                List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_negative_repeat",
            programWithData(
                "T5-NP9", List.of(areaA("01 X PIC 9(-1).")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_no_space_before_value",
            programWithData(
                "T5-NP10", List.of(areaA("01 X PIC 9(3)VALUE 7.")), List.of(areaB("STOP RUN.")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_03_invalidNumericAndPicEdges")
  void t5_03_lexerNumericAndPicModeEdgesNegative(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t503-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  // -------------------------------------------------------------------------
  // 4. Nesting & Flat Chain Depth Boundary (128 vs 129, Bypass Attacks & 3000) + 500-Op Flat
  // ADD/SUBTRACT
  // -------------------------------------------------------------------------

  static Stream<Arguments> t5_04_depthBoundaryCases() {
    return Stream.of(
        Arguments.of("nested_if", 128, 129),
        Arguments.of("paren_compute", 128, 129),
        Arguments.of("paren_if_cond", 127, 128),
        Arguments.of("chained_not", 127, 128),
        Arguments.of("chained_unary_minus", 128, 129),
        Arguments.of("flat_plus_chain", 128, 129),
        Arguments.of("flat_or_chain", 127, 128),
        Arguments.of("flat_pow_bigdec", 128, 129),
        Arguments.of("flat_pow_comp2", 128, 129),
        Arguments.of("flat_div_comp2", 128, 129),
        Arguments.of("if_pow_bigdec", 127, 128));
  }

  @ParameterizedTest(name = "{0} (pass={1}, fail={2})")
  @MethodSource("t5_04_depthBoundaryCases")
  void t5_04_nestingAndChainDepthBoundary128Vs129(String kind, int passCount, int failCount) {
    Path passDir = tempDir.resolve("t504-pass-" + kind);
    String passProgramId = "T5-D-OK";
    Path passSrc =
        writeCobol(passDir, kind + "_pass.cbl", buildDepthProgram(passProgramId, kind, passCount));
    String expected =
        switch (kind) {
          case "nested_if", "paren_if_cond", "flat_or_chain", "chained_not", "if_pow_bigdec" ->
              "OK\n";
          case "paren_compute", "chained_unary_minus", "flat_pow_bigdec" -> "0001\n";
          case "flat_plus_chain" -> "0129\n";
          case "flat_pow_comp2", "flat_div_comp2" -> "1.0\n";
          default -> throw new IllegalArgumentException(kind);
        };
    verifyRunAndStrictStandalone(passSrc, "T5DOk", expected, false);

    Path failDir = tempDir.resolve("t504-fail-" + kind);
    Path failSrc =
        writeCobol(failDir, kind + "_fail.cbl", buildDepthProgram("T5-D-FAIL", kind, failCount));
    assertSourceErrorOnBuildAndRun(failSrc, failDir);
  }

  @Test
  void t5_04_adversarial3000OpFlatChainsAnd500OperandAddSubtract() {
    // 3,000-op flat '+' and 'OR' chains plus mixed-precedence & parenthesized left-spine
    // compounding
    // must all fail cleanly on build & run with formatted error and zero StackOverflowError.
    Path plus3000Dir = tempDir.resolve("t504-plus-3000");
    Path plus3000 =
        writeCobol(
            plus3000Dir, "plus3000.cbl", buildDepthProgram("T5-P3000", "flat_plus_chain", 3000));
    assertSourceErrorOnBuildAndRun(plus3000, plus3000Dir);

    Path or3000Dir = tempDir.resolve("t504-or-3000");
    Path or3000 =
        writeCobol(or3000Dir, "or3000.cbl", buildDepthProgram("T5-O3000", "flat_or_chain", 3000));
    assertSourceErrorOnBuildAndRun(or3000, or3000Dir);

    Path mixedDir = tempDir.resolve("t504-mixed-prec");
    Path mixedSrc =
        writeCobol(mixedDir, "mixed_prec.cbl", buildMixedPrecProgram("T5-MIXED", 100, 100, 100));
    assertSourceErrorOnBuildAndRun(mixedSrc, mixedDir);

    Path paren10x20Dir = tempDir.resolve("t504-paren-10x20");
    Path paren10x20Src =
        writeCobol(
            paren10x20Dir, "paren10x20.cbl", buildCompoundedParenExprProgram("T5-P10X20", 10, 20));
    assertSourceErrorOnBuildAndRun(paren10x20Src, paren10x20Dir);

    Path paren20x20Dir = tempDir.resolve("t504-paren-20x20");
    Path paren20x20Src =
        writeCobol(
            paren20x20Dir, "paren20x20.cbl", buildCompoundedParenExprProgram("T5-P20X20", 20, 20));
    assertSourceErrorOnBuildAndRun(paren20x20Src, paren20x20Dir);

    Path cond20x20Dir = tempDir.resolve("t504-cond-20x20");
    Path cond20x20Src =
        writeCobol(
            cond20x20Dir, "cond20x20.cbl", buildCompoundedParenCondProgram("T5-C20X20", 20, 20));
    assertSourceErrorOnBuildAndRun(cond20x20Src, cond20x20Dir);

    // 500-operand flat ADD / SUBTRACT (fixed-point, COMP-2, GIVING, and multi-target aliasing)
    // must compile cleanly under standalone javac -Xlint:all -Werror and execute accurately.
    List<String> ones500 = new ArrayList<>(500);
    for (int i = 0; i < 500; i++) {
      ones500.add("1");
    }
    List<String> aliasOps = new ArrayList<>(500);
    aliasOps.add("WS-A");
    for (int i = 1; i < 500; i++) {
      aliasOps.add("1");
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
        programWithData(
            "T5-FLAT-ARITH-500",
            List.of(
                areaA("01 WS-SUM PIC 9(4) VALUE 0."),
                areaA("01 WS-A PIC 9(4) VALUE 10."),
                areaA("01 WS-ALIAS PIC 9(4) VALUE 0."),
                areaA("01 WS-SUB PIC 9(4) VALUE 700."),
                areaA("01 WS-FLT COMP-2 VALUE 0.5."),
                areaA("01 WS-FLT2 COMP-2.")),
            proc);
    Path src = writeCobol(tempDir, "flat_arith_500.cbl", cobol);
    // WS-SUM=500; alias sum = 10 + 499 = 509 -> WS-A = 519, WS-ALIAS = 509; WS-SUB=200;
    // WS-FLT=500.5; WS-FLT2=500.5
    verifyRunAndStrictStandalone(src, "T5FlatArith500", "0500|0519|0509|0200|500.5|500.5\n", false);
  }

  // -------------------------------------------------------------------------
  // 5. Parser Conditional Edges, `01 STRING` Identifier & All 8 Deferred Verbs
  // -------------------------------------------------------------------------

  @Test
  void t5_05_parserConditionalEdgesAndStringIdentPositive() {
    String cobol =
        programWithData(
            "T5-PARSER-EDGES",
            List.of(
                areaA("01 STRING PIC X(4) VALUE \"OK\"."),
                areaA("01 WS-A PIC S9(3) VALUE 1."),
                areaA("01 WS-B PIC S9(3) VALUE 2."),
                areaA("01 WS-R PIC S9(4).")),
            List.of(
                areaB(".."),
                areaB("IF STRING = \"OK\" MOVE \"YES\" TO STRING END-IF."),
                areaB("IF NOT NOT WS-A = 1 AND NOT WS-A NOT = 1 DISPLAY \"NN\" END-IF."),
                areaB("IF (WS-A + 1) * 2 = 4 AND ((WS-A + 1) * 2 = 4)"),
                areaB("    AND NOT (WS-A + 1) * 2 = 5"),
                areaB("    AND ((NOT WS-A = 2) AND WS-B = 2)"),
                areaB("    AND (-(WS-A + 1) = -2)"),
                areaB("    DISPLAY \"PAREN-OK\""),
                areaB("END-IF."),
                // Inner IF...ELSE closed by outer ELSE (period-terminated and END-IF)
                areaB("IF WS-A = 1"),
                areaB("    IF WS-B = 9 DISPLAY \"X\" ELSE DISPLAY \"P-IN-ELSE\""),
                areaB("ELSE"),
                areaB("    DISPLAY \"P-OUT-ELSE\"."),
                areaB("IF WS-A = 9"),
                areaB("    IF WS-B = 2 DISPLAY \"Y\" ELSE DISPLAY \"Z\""),
                areaB("ELSE"),
                areaB("    DISPLAY \"E-OUT-ELSE\""),
                areaB("END-IF."),
                areaB("COMPUTE WS-R EQUAL WS-A + WS-B * 3."),
                areaB("DISPLAY STRING \"|\" WS-R."),
                areaB("STOP RUN.")));
    Path src = writeCobol(tempDir, "parser_edges.cbl", cobol);
    String expected = "NN\nPAREN-OK\nP-IN-ELSE\nE-OUT-ELSE\nYES |0007\n";
    verifyRunAndStrictStandalone(src, "T5ParserEdges", expected, false);
  }

  static Stream<Arguments> t5_05_parserNegativeAndDeferredVerbs() {
    return Stream.of(
        Arguments.of(
            "empty_then_endif",
            programWithData(
                "T5-P1", List.of(areaA("01 A PIC 9.")), List.of(areaB("IF A = 1 END-IF.")))),
        Arguments.of(
            "empty_then_else",
            programWithData(
                "T5-P2",
                List.of(areaA("01 A PIC 9.")),
                List.of(areaB("IF A = 1 ELSE DISPLAY \"E\" END-IF.")))),
        Arguments.of(
            "empty_then_period",
            programWithData("T5-P3", List.of(areaA("01 A PIC 9.")), List.of(areaB("IF A = 1.")))),
        Arguments.of(
            "empty_else_endif",
            programWithData(
                "T5-P4",
                List.of(areaA("01 A PIC 9.")),
                List.of(areaB("IF A = 1 DISPLAY \"T\" ELSE END-IF.")))),
        Arguments.of(
            "empty_else_period",
            programWithData(
                "T5-P5",
                List.of(areaA("01 A PIC 9.")),
                List.of(areaB("IF A = 1 DISPLAY \"T\" ELSE.")))),
        Arguments.of("missing_final_period", minimalProgram("T5-P6", areaB("DISPLAY \"NO-DOT\""))),
        Arguments.of(
            "out_of_order_env_sections",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-P7."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("CONFIGURATION SECTION."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "duplicate_working_storage",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-P8."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 A PIC 9."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 B PIC 9."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "add_single_operand_giving",
            programWithData(
                "T5-P9", List.of(areaA("01 R PIC 9(4).")), List.of(areaB("ADD 1 GIVING R.")))),
        Arguments.of(
            "divide_multi_giving_remainder",
            programWithData(
                "T5-P10",
                List.of(
                    areaA("01 Q1 PIC 9(2)."), areaA("01 Q2 PIC 9(2)."), areaA("01 R PIC 9(2).")),
                List.of(areaB("DIVIDE 10 BY 3 GIVING Q1 Q2 REMAINDER R.")))),
        Arguments.of(
            "deferred_OPEN", minimalProgram("T5-V1", areaB("OPEN INPUT F1."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_READ", minimalProgram("T5-V2", areaB("READ F1."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_WRITE", minimalProgram("T5-V3", areaB("WRITE R1."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_CLOSE", minimalProgram("T5-V4", areaB("CLOSE F1."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_CALL",
            minimalProgram("T5-V7", areaB("CALL \"SUBPROG\"."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_COPY_proc",
            minimalProgram("T5-V8", areaB("COPY MYBOOK."), areaB("STOP RUN."))),
        Arguments.of(
            "deferred_COPY_ws",
            programWithData("T5-V9", List.of(areaA("COPY MYBOOK.")), List.of(areaB("STOP RUN.")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_05_parserNegativeAndDeferredVerbs")
  void t5_05_parserNegativeAndDeferredVerbs(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t505-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  // -------------------------------------------------------------------------
  // 6. Semantic Extreme PIC Precision, Matrix & Oversized PIC Crash Guards
  // -------------------------------------------------------------------------

  @Test
  void t5_06_semanticExtremePicPrecisionAndMatrixPositive() {
    String lit500 = "9".repeat(500);
    List<String> ws = new ArrayList<>();
    ws.add(areaA("01 WS-V34 PIC V9(34) VALUE .1234567890123456789012345678901234."));
    ws.add(areaA("01 WS-S30V6 PIC S9(30)V9(6)"));
    ws.add(areaB("VALUE -123456789012345678901234567890.123456."));
    ws.add(areaA("01 WS-S65 PIC 9(1)V9(65) VALUE 1.5."));
    ws.add(areaA("01 WS-X100K PIC X(100000) VALUE \"HELLO\"."));
    ws.add(areaA("01 WS-N1000 PIC 9(1000) VALUE 7."));
    ws.add(areaA("01 WS-X1M PIC X(1000000) VALUE \"MAX1M\"."));
    ws.add(areaA("01 WS-UZ1 PIC 9(3) VALUE -0."));
    ws.add(areaA("01 WS-UZ2 PIC 9(2)V9(2) VALUE -.00."));
    ws.add(areaA("01 WS-S4 PIC S9(4) VALUE -42."));
    ws.add(areaA("01 WS-S20 PIC S9(20) VALUE -12345."));
    ws.add(areaA("01 WS-X6 PIC X(6)."));
    ws.add(areaA("01 WS-X22 PIC X(22)."));
    ws.add(areaA("01 WS-A5 PIC A(5) VALUE \"Hi Ok\"."));
    ws.add(areaA("01 WS-F1 COMP-1."));
    ws.add(areaA("01 WS-N4 PIC 9(4)."));

    List<String> proc = new ArrayList<>();
    proc.addAll(continuedMoveNumber(lit500, "WS-F1"));
    proc.addAll(continuedMoveNumber(lit500, "WS-N4"));
    proc.add(areaB("MOVE WS-S4 TO WS-X6."));
    proc.add(areaB("MOVE WS-S20 TO WS-X22."));
    proc.add(areaB("ADD 3 TO WS-N1000."));
    proc.add(areaB("IF WS-X100K = \"HELLO\" DISPLAY \"X100K\" END-IF."));
    proc.add(areaB("IF WS-N1000 = 10 AND WS-X1M = \"MAX1M\""));
    proc.add(areaB("    DISPLAY \"MAX-PIC-OK\" END-IF."));
    proc.add(areaB("IF \"\" = SPACES AND \"000\" = ZERO AND NOT \"\" = ZERO"));
    proc.add(areaB("    DISPLAY \"FIG-OK\" END-IF."));
    proc.add(areaB("DISPLAY WS-V34."));
    proc.add(areaB("DISPLAY WS-S30V6."));
    proc.add(areaB("DISPLAY WS-S65."));
    proc.add(areaB("DISPLAY WS-UZ1 \"|\" WS-UZ2 \"|[\" WS-X6 \"]|[\" WS-X22 \"]\"."));
    proc.add(areaB("DISPLAY WS-A5 \"|\" WS-F1 \"|\" WS-N4."));
    proc.add(areaB("STOP RUN."));

    Path src = writeCobol(tempDir, "extreme_pic.cbl", programWithData("T5-EXTREME-PIC", ws, proc));
    String expected =
        lines(
            "X100K",
            "MAX-PIC-OK",
            "FIG-OK",
            ".1234567890123456789012345678901234",
            "-123456789012345678901234567890.123456",
            "1.5" + "0".repeat(64),
            "000|00.00|[0042  ]|[00000000000000012345  ]",
            "Hi Ok|Infinity|9999");
    verifyRunAndStrictStandalone(src, "T5ExtremePic", expected, false);
  }

  static Stream<Arguments> t5_06_semanticErrorsAndOversizedPicGuards() {
    return Stream.of(
        // Oversized PIC crash guards & exact over-limit boundaries (1001 numeric / 1000001 alpha)
        Arguments.of(
            "pic_9_1001_rejected",
            programWithData(
                "T5-HP0A", List.of(areaA("01 N PIC 9(1001).")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "pic_x_1000001_rejected",
            programWithData(
                "T5-HP0B", List.of(areaA("01 X PIC X(1000001).")), List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "huge_pic_v9_1e9_val",
            programWithData(
                "T5-HP1",
                List.of(areaA("01 N PIC V9(1000000000) VALUE .1.")),
                List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "huge_pic_9v9_1e9_val",
            programWithData(
                "T5-HP2",
                List.of(areaA("01 N PIC 9(1)V9(1000000000) VALUE 1.")),
                List.of(areaB("STOP RUN.")))),
        Arguments.of(
            "huge_pic_9v9_1e9_move",
            programWithData(
                "T5-HP3",
                List.of(areaA("01 N PIC 9(1)V9(1000000000).")),
                List.of(areaB("MOVE 1 TO N."), areaB("STOP RUN.")))),
        Arguments.of(
            "huge_pic_x_maxint",
            programWithData(
                "T5-HP4", List.of(areaA("01 X PIC X(2147483647).")), List.of(areaB("STOP RUN.")))),
        // Semantic PIC A & comparison/MOVE negative matrix
        Arguments.of(
            "cmp_picA_zero",
            programWithData(
                "T5-SM1",
                List.of(areaA("01 A PIC A(4).")),
                List.of(areaB("IF A = ZERO DISPLAY A END-IF.")))),
        Arguments.of(
            "cmp_pic9_space",
            programWithData(
                "T5-SM2",
                List.of(areaA("01 N PIC 9(4).")),
                List.of(areaB("IF N = SPACE DISPLAY N END-IF.")))),
        Arguments.of(
            "cmp_space_zero",
            minimalProgram("T5-SM3", areaB("IF SPACE = ZERO DISPLAY \"NO\" END-IF."))),
        Arguments.of(
            "cmp_unary_plus_zero_picX",
            programWithData(
                "T5-SM4",
                List.of(areaA("01 X PIC X(4).")),
                List.of(areaB("IF +ZERO = X DISPLAY X END-IF.")))),
        Arguments.of(
            "move_frac_to_picX",
            programWithData(
                "T5-SM5",
                List.of(areaA("01 D PIC V9(2)."), areaA("01 X PIC X(4).")),
                List.of(areaB("MOVE D TO X.")))),
        Arguments.of(
            "move_comp1_to_picX",
            programWithData(
                "T5-SM6",
                List.of(areaA("01 F COMP-1."), areaA("01 X PIC X(4).")),
                List.of(areaB("MOVE F TO X.")))),
        Arguments.of(
            "move_digit_str_to_picA",
            programWithData(
                "T5-SM7", List.of(areaA("01 A PIC A(4).")), List.of(areaB("MOVE \"A1\" TO A.")))),
        Arguments.of(
            "move_zero_to_picA",
            programWithData(
                "T5-SM8", List.of(areaA("01 A PIC A(4).")), List.of(areaB("MOVE ZERO TO A.")))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_06_semanticErrorsAndOversizedPicGuards")
  void t5_06_semanticErrorsAndOversizedPicGuards(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t506-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  // -------------------------------------------------------------------------
  // 7. Codegen All 14 Helpers, Self-MOVE, Widening & Zero-Unused-Imports
  // -------------------------------------------------------------------------

  @Test
  void t5_07_codegenAll14HelpersSelfMoveAndZeroUnusedImports() {
    String all14 =
        programWithData(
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
                // Trigger all 14 helpers: FIX_ALPHA, FIX_LONG, DEC_TO_LONG, FIX_DEC, FMT_LONG,
                // FMT_DEC,
                // CMP_ALPHA, INT_TO_ALPHA, DEC_INT_TO_ALPHA, FLOAT_TO_DEC, DOUBLE_TO_DEC,
                // DIV_DOUBLE, POW, POW_DOUBLE.
                areaB("MOVE WS-X4 TO WS-X6."),
                areaB("MOVE WS-L6 TO WS-L3."),
                areaB("MOVE WS-D42 TO WS-L3."),
                areaB("MOVE WS-L3 TO WS-X6."),
                areaB("MOVE WS-C3I TO WS-X6."),
                areaB("MOVE WS-F1 TO WS-D42."),
                areaB("MOVE WS-F2 TO WS-D42."),
                areaB("COMPUTE WS-D42 = WS-D42 ** 2."),
                areaB("COMPUTE WS-F2 = (WS-F2 / 2.0) ** 3.0."),
                // Self-MOVE across all 5 types + long -> COMP-1/COMP-2 widening.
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
    Path all14Src = writeCobol(tempDir, "all14.cbl", all14);
    StrictStandaloneResult res =
        verifyRunAndStrictStandalone(
            all14Src, "T5All14Helpers", "012|0016.00|0077  |12.0|12.0\n", false);
    assertNoUnusedImports(res.javaSource());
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
      assertTrue(res.javaSource().contains(helper), "Expected emitted runtime call " + helper);
    }

    // Specialized programs must emit zero unused imports.
    Path pureLongSrc =
        writeCobol(
            tempDir,
            "pure_long.cbl",
            programWithData(
                "T5-PURE-LONG",
                List.of(areaA("01 A PIC 9(4) VALUE 9.")),
                List.of(areaB("IF A = 9 DISPLAY A END-IF."), areaB("STOP RUN."))));
    StrictStandaloneResult longRes =
        verifyRunAndStrictStandalone(pureLongSrc, "T5PureLong", "0009\n", false);
    assertFalse(
        longRes.javaSource().contains("import java."), "Pure-long program must have 0 JDK imports");
    assertNoUnusedImports(longRes.javaSource());

    Path pureComp2Src =
        writeCobol(
            tempDir,
            "pure_comp2.cbl",
            programWithData(
                "T5-PURE-COMP2",
                List.of(areaA("01 F COMP-2 VALUE 2.5.")),
                List.of(areaB("COMPUTE F = F + 1.5."), areaB("DISPLAY F."), areaB("STOP RUN."))));
    StrictStandaloneResult comp2Res =
        verifyRunAndStrictStandalone(pureComp2Src, "T5PureComp2", "4.0\n", false);
    assertFalse(
        comp2Res.javaSource().contains("import java."),
        "Pure-COMP-2 program must have 0 JDK imports");
    assertFalse(
        comp2Res.javaSource().contains("import dev.cblang.runtime.data."),
        "Pure-COMP-2 program must not import CblData");
    assertNoUnusedImports(comp2Res.javaSource());
  }

  // -------------------------------------------------------------------------
  // 8. JLS 14.22 Multi-Level STOP RUN Definite Termination & Dead-Helper Pruning
  // -------------------------------------------------------------------------

  @Test
  void t5_08_stopRunMultiLevelDefiniteTerminationAndDeadHelperPruning() {
    // 4-level nested dual-branch IF/ELSE + period-terminated dual-branch IF/ELSE where every leaf
    // terminates via STOP RUN, followed by dead COMPUTE ** and DISPLAY statements.
    String multiLevel =
        programWithData(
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
    Path multiSrc = writeCobol(tempDir, "stop_4lvl.cbl", multiLevel);
    StrictStandaloneResult multiRes =
        verifyRunAndStrictStandalone(multiSrc, "T5Stop4lvl", "LEAF-4\n", false);
    assertFalse(multiRes.javaSource().contains("DEAD-UNREACHABLE"));
    assertFalse(multiRes.javaSource().contains("_cblPow"), "Dead COMPUTE ** must not emit _cblPow");
    assertNoUnusedImports(multiRes.javaSource());

    // Constant IF 1 = 1 STOP RUN END-IF (no ELSE) must compile cleanly under -Xlint:all -Werror.
    String constIf =
        minimalProgram(
            "T5-STOP-CONST",
            areaB("DISPLAY \"BEFORE\"."),
            areaB("IF 1 = 1 STOP RUN END-IF."),
            areaB("DISPLAY \"AFTER-CONST-IF\"."));
    Path constSrc = writeCobol(tempDir, "stop_const.cbl", constIf);
    verifyRunAndStrictStandalone(constSrc, "T5StopConst", "BEFORE\n", false);
  }

  // -------------------------------------------------------------------------
  // 9. DISPLAY 32 vs 33+ Threshold, JDK Shadowing, Keywords & Field Collisions
  // -------------------------------------------------------------------------

  static Stream<Arguments> t5_09_jdkShadowingProgramIds() {
    return Stream.of(
        Arguments.of("FLOAT", "FloatProgram"),
        Arguments.of("DOUBLE", "DoubleProgram"),
        Arguments.of("LONG", "LongProgram"),
        Arguments.of("STRING-BUILDER", "StringBuilderProgram"),
        Arguments.of("ARITHMETIC-EXCEPTION", "ArithmeticException"),
        Arguments.of("BIG-DECIMAL", "BigDecimalProgram"),
        Arguments.of("MATH", "MathProgram"),
        Arguments.of("MATH-CONTEXT", "MathContextProgram"),
        Arguments.of("ROUNDING-MODE", "RoundingModeProgram"),
        Arguments.of("SYSTEM", "SystemProgram"),
        Arguments.of("STRING", "StringProgram"),
        Arguments.of("OBJECT", "ObjectProgram"),
        Arguments.of("JAVA", "Java"),
        Arguments.of("RECORD", "RecordProgram"),
        Arguments.of("VAR", "VarProgram"),
        Arguments.of("SEALED", "SealedProgram"),
        Arguments.of("YIELD", "YieldProgram"),
        Arguments.of("PERMITS", "PermitsProgram"),
        Arguments.of("CLASS", "ClassProgram"),
        Arguments.of("123-PROG", "P123Prog"));
  }

  @ParameterizedTest(name = "PROGRAM-ID {0} -> {1}")
  @MethodSource("t5_09_jdkShadowingProgramIds")
  void t5_09_jdkShadowingProgramIdsWithFieldsAnd33OperandDisplay(
      String programId, String expectedClassName) {
    Path caseDir = tempDir.resolve("t509-" + programId);
    List<String> disp33 = new ArrayList<>();
    for (int i = 0; i < 33; i++) {
      disp33.add("\"X\"");
    }
    List<String> proc = new ArrayList<>();
    proc.add(areaB("COMPUTE WS-D = WS-D ** 2 / 2."));
    proc.add(areaB("IF JAVA = \"JDK\""));
    proc.add(areaB("    DISPLAY JAVA \"|\" STRING-BUILDER \"|\" WS-D END-IF."));
    proc.addAll(wrapTokens("DISPLAY", disp33, "WITH NO ADVANCING."));
    proc.add(areaB("DISPLAY \"!\"."));
    proc.add(areaB("STOP RUN."));

    String cobol =
        programWithData(
            programId,
            List.of(
                areaA("01 JAVA PIC X(3) VALUE \"JDK\"."),
                areaA("01 STRING-BUILDER PIC X(2) VALUE \"SB\"."),
                areaA("01 WS-D PIC 9(3)V99 VALUE 4.00.")),
            proc);
    Path src = writeCobol(caseDir, "shadow.cbl", cobol);
    String expected = "JDK|SB|008.00\n" + "X".repeat(33) + "!\n";
    StrictStandaloneResult res =
        verifyRunAndStrictStandalone(src, expectedClassName, expected, false);
    assertTrue(
        res.javaSource().contains("StringBuilder"), "33-operand DISPLAY must use StringBuilder");
    assertNoUnusedImports(res.javaSource());
  }

  @Test
  void t5_09_display32Vs33FieldCollisionsDivZeroShadowAndRejectedProgramIds() {
    // Exact 32 (+) vs 33 (StringBuilder) DISPLAY transition.
    List<String> ops32 = new ArrayList<>();
    for (int i = 0; i < 32; i++) {
      ops32.add("\"A\"");
    }
    Path d32Src =
        writeCobol(
            tempDir,
            "disp32.cbl",
            minimalProgram("T5-DISP-32", wrapTokens("DISPLAY", ops32, ".").toArray(String[]::new)));
    StrictStandaloneResult d32 =
        verifyRunAndStrictStandalone(d32Src, "T5Disp32", "A".repeat(32) + "\n", false);
    assertFalse(
        d32.javaSource().contains("StringBuilder"),
        "32-operand DISPLAY must stay '+' concatenation");

    // ARITHMETIC-EXCEPTION + 01 JAVA throwing java.lang.ArithmeticException at runtime.
    Path aeDivZero =
        writeCobol(
            tempDir,
            "ae_divzero.cbl",
            programWithData(
                "ARITHMETIC-EXCEPTION",
                List.of(
                    areaA("01 JAVA PIC X(2) VALUE \"OK\"."),
                    areaA("01 WS-A COMP-2 VALUE 10.0."),
                    areaA("01 WS-Z COMP-2 VALUE 0.0.")),
                List.of(areaB("DIVIDE WS-Z INTO WS-A."), areaB("STOP RUN."))));
    StrictStandaloneResult aeStandalone =
        buildCompileStrictAndRun(
            aeDivZero, tempDir.resolve("out-ae-divzero"), tempDir, "ArithmeticException", false);
    assertRuntimeArithmeticException(
        aeStandalone.javaResult(), "standalone ARITHMETIC-EXCEPTION div/0");
    ProcessResult aeRun = runClean(aeDivZero, tempDir);
    assertRuntimeArithmeticException(aeRun, "cblang run ARITHMETIC-EXCEPTION div/0");

    // Field collision cascade & Java 21 contextual/reserved keyword field matrix in one program.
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
      expected.append(String.format("%02d", val));
    }
    expected.append('\n');
    List<String> proc = new ArrayList<>(wrapTokens("DISPLAY", dispTokens, "."));
    proc.add(areaB("STOP RUN."));
    Path collSrc =
        writeCobol(tempDir, "field_collisions.cbl", programWithData("T5-FIELD-COLL", ws, proc));
    verifyRunAndStrictStandalone(collSrc, "T5FieldColl", expected.toString(), false);

    // Rejected PROGRAM-IDs: pure number and reserved COBOL keywords.
    for (String badPid : List.of("100", "DISPLAY", "RUN")) {
      Path badDir = tempDir.resolve("t509-badpid-" + badPid);
      Path badSrc = writeCobol(badDir, "bad_pid.cbl", minimalProgram(badPid, areaB("STOP RUN.")));
      assertSourceErrorOnBuildAndRun(badSrc, badDir);
    }
  }

  // -------------------------------------------------------------------------
  // 10. PIC [S]9(18) Overflow Immunity, COMPUTE ** Edges & DIVIDE REMAINDER 8-Branch Matrix
  // -------------------------------------------------------------------------

  @Test
  void t5_10_arithmeticPic18OverflowPowEdgesAndDivideRemainder8Branches() {
    String cobol =
        programWithData(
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
                // 8-branch DIVIDE ... REMAINDER matrix targets (useDouble x qFloat x rFloat)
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
                // PIC 9(18) 64-bit long overflow immunity: (10^18-1)+(10^18-1) mod 10^18 =
                // 999999999999999998; *10 mod = 999999999999999990; sq mod = 1
                areaB("ADD WS-U18 TO WS-U18 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                areaB("MULTIPLY WS-U18 BY 10 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                areaB("MULTIPLY WS-U18 BY WS-U18 GIVING WS-R18."),
                areaB("DISPLAY WS-R18."),
                // Long.MIN_VALUE / Long.MAX_VALUE boundary comparisons
                areaB("IF WS-S18 > -9223372036854775808"),
                areaB("    AND WS-U18 < 9223372036854775807"),
                areaB("    DISPLAY \"LONG-BND-OK\" END-IF."),
                // COMPUTE ** valid edges incl. O(1) 10**999999999 & (-1)**-2000000001
                areaB("COMPUTE WS-POW = 0 ** 0."),
                areaB("DISPLAY WS-POW \"|\" WITH NO ADVANCING."),
                areaB("COMPUTE WS-POW = (-2) ** 3."),
                areaB("DISPLAY WS-POW \"|\" WITH NO ADVANCING."),
                areaB("COMPUTE WS-POW = (-1) ** -2000000001."),
                areaB("COMPUTE WS-O1 = 10 ** 999999999."),
                areaB("DISPLAY WS-POW \"|\" WS-O1."),
                // Narrow GIVING truncation + self-aliasing GIVING Q REMAINDER Q
                areaB("DIVIDE 3 INTO 1000 GIVING WS-Q2 REMAINDER WS-R4."),
                areaB("DIVIDE 10 BY 3 GIVING WS-SELF REMAINDER WS-SELF."),
                areaB("DISPLAY WS-Q2 \"|\" WS-R4 \"|\" WS-SELF."),
                // All 8 (useDouble x qFloat x rFloat) DIVIDE ... REMAINDER branches:
                // 1. (F, F, F)
                areaB("DIVIDE WS-FX-N BY WS-FX-D GIVING WS-Q-FX REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-FX."),
                // 2. (F, F, T)
                areaB("DIVIDE WS-FX-N BY WS-FX-D GIVING WS-Q-FX REMAINDER WS-R-F1."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-F1."),
                // 3. (F, T, F)
                areaB("DIVIDE 10 BY 4 GIVING WS-Q-F1 REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-F1 \"|\" WS-R-FX."),
                // 4. (F, T, T)
                areaB("DIVIDE 10 BY 4 GIVING WS-Q-F2 REMAINDER WS-R-F2."),
                areaB("DISPLAY WS-Q-F2 \"|\" WS-R-F2."),
                // 5. (T, F, F)
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-FX REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-FX."),
                // 6. (T, F, T)
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-FX REMAINDER WS-R-F2."),
                areaB("DISPLAY WS-Q-FX \"|\" WS-R-F2."),
                // 7. (T, T, F)
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-F1 REMAINDER WS-R-FX."),
                areaB("DISPLAY WS-Q-F1 \"|\" WS-R-FX."),
                // 8. (T, T, T)
                areaB("DIVIDE WS-FP-N BY WS-FP-D GIVING WS-Q-F2 REMAINDER WS-R-F1."),
                areaB("DISPLAY WS-Q-F2 \"|\" WS-R-F1."),
                areaB("STOP RUN.")));
    Path src = writeCobol(tempDir, "arith_matrix.cbl", cobol);
    String expected =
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
            "2.5|0.0");
    verifyRunAndStrictStandalone(src, "T5ArithMatrix", expected, false);
  }

  static Stream<Arguments> t5_10_invalidPowTraps() {
    return Stream.of(
        Arguments.of("zero_neg_pow", "COMPUTE WS-R = 0 ** -1."),
        Arguments.of("neg_base_frac_exp", "COMPUTE WS-R = (-2) ** 0.5."),
        Arguments.of("exp_above_999999999", "COMPUTE WS-R = 10 ** 1000000000."),
        Arguments.of("scale_overflow_pow", "COMPUTE WS-R = 1000 ** 999999999."));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_10_invalidPowTraps")
  void t5_10_invalidPowRuntimeTraps(String name, String stmt) {
    Path caseDir = tempDir.resolve("t510-" + name);
    Path src =
        writeCobol(
            caseDir,
            name + ".cbl",
            programWithData(
                "T5-POW-TRAP",
                List.of(areaA("01 WS-R PIC S9(6)V9(2).")),
                List.of(areaB(stmt), areaB("STOP RUN."))));
    ProcessResult res = runClean(src, caseDir);
    assertRuntimeArithmeticException(res, name);
  }

  // -------------------------------------------------------------------------
  // 11. Floating-Point -0.0 Normalization, NaN/Infinity & Space-in-Tmpdir Cleanup
  // -------------------------------------------------------------------------

  @Test
  void t5_11_floatingPointNegZeroNormalizationAndNonFiniteIfSemantics() {
    String negTiny50 = "-0." + "0".repeat(49) + "1";
    String bigNeg40 = "-" + "9".repeat(40);
    String cobol =
        programWithData(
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
    Path src = writeCobol(tempDir, "fp_edge.cbl", cobol);
    verifyRunAndStrictStandalone(
        src, "T5FpEdge", "IEEE-OK\n0.0|0.0|0.0|0.0|.00|-Infinity\n", false);
  }

  static Stream<Arguments> t5_11_nonFiniteAndFloatDivZeroTraps() {
    return Stream.of(
        Arguments.of(
            "inf_to_pic9",
            List.of(areaB("COMPUTE WS-INF = 10.0 ** 400."), areaB("MOVE WS-INF TO WS-N4."))),
        Arguments.of(
            "neg_inf_to_bigdec",
            List.of(areaB("COMPUTE WS-INF = -(10.0 ** 400)."), areaB("MOVE WS-INF TO WS-D42."))),
        Arguments.of(
            "nan_to_pic9",
            List.of(
                areaB("COMPUTE WS-INF = 10.0 ** 400."),
                areaB("COMPUTE WS-NAN = WS-INF - WS-INF."),
                areaB("MOVE WS-NAN TO WS-N4."))),
        Arguments.of(
            "nan_to_bigdec",
            List.of(
                areaB("COMPUTE WS-INF = 10.0 ** 400."),
                areaB("COMPUTE WS-NAN = WS-INF - WS-INF."),
                areaB("MOVE WS-NAN TO WS-D42."))),
        Arguments.of("divide_0_into_comp1", List.of(areaB("DIVIDE 0 INTO WS-F1."))),
        Arguments.of("divide_0_into_comp2", List.of(areaB("DIVIDE 0 INTO WS-F2."))),
        Arguments.of(
            "compute_0_div_0_double",
            List.of(areaB("COMPUTE WS-F2 = (WS-F2 - WS-F2) / (WS-F2 - WS-F2)."))),
        Arguments.of(
            "compute_1_div_0_double", List.of(areaB("COMPUTE WS-F2 = 1.0 / (WS-F2 - WS-F2)."))),
        Arguments.of(
            "divide_inf_into_10_remainder",
            List.of(
                areaB("COMPUTE WS-INF = 10.0 ** 400."),
                areaB("DIVIDE WS-INF INTO 10 GIVING WS-N4 REMAINDER WS-D42."))));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_11_nonFiniteAndFloatDivZeroTraps")
  void t5_11_nonFiniteTrapsAndSpaceInTmpdirCleanup(String name, List<String> trapStmts)
      throws Exception {
    Path caseDir = tempDir.resolve("t511-" + name);
    List<String> proc = new ArrayList<>(trapStmts);
    proc.add(areaB("STOP RUN."));
    Path src =
        writeCobol(
            caseDir,
            name + ".cbl",
            programWithData(
                "T5-FP-TRAP",
                List.of(
                    areaA("01 WS-F1 COMP-1 VALUE 5.0."),
                    areaA("01 WS-F2 COMP-2 VALUE 5.0."),
                    areaA("01 WS-INF COMP-2."),
                    areaA("01 WS-NAN COMP-2."),
                    areaA("01 WS-N4 PIC 9(4)."),
                    areaA("01 WS-D42 PIC 9(4)V9(2).")),
                proc));

    // Use an isolated tmpdir WITH SPACES in its path to prove JAVA_OPTS/CBLANG_OPTS quoting &
    // cleanup!
    Path spaceTmp = Files.createDirectories(caseDir.resolve("cblang tmp with spaces"));
    ProcessResult res = runWithIsolatedTmp(src, caseDir, spaceTmp);
    assertRuntimeArithmeticException(res, name);
    try (Stream<Path> left = Files.list(spaceTmp)) {
      assertTrue(left.findAny().isEmpty(), "Leaked files in space-containing tmpdir " + spaceTmp);
    }
  }

  // -------------------------------------------------------------------------
  // 12. Adversarial CLI, Paths, BOM, Binary, Isolation & Error Hygiene
  // -------------------------------------------------------------------------

  @Test
  void t5_12_cliAdversarialPathsBomPollutedCwdAndSentinelPreservation() throws Exception {
    // 1. UTF-8 BOM Line-1 exact col-8 & col-72 alignment (0 warnings, exact stdout).
    String bomLine1 = "000100    IDENTIFICATION" + " ".repeat(39) + "DIVISION.";
    assertEquals(72, bomLine1.length());
    String bomText =
        lines(
            bomLine1,
            "000200 PROGRAM-ID. T5-BOM-OK.",
            "000300 PROCEDURE DIVISION.",
            "000400     DISPLAY \"BOM-ALIGN-OK\".",
            "000500     STOP RUN.");
    Path bomSrc = tempDir.resolve("bom_align.cbl");
    byte[] bomPrefix = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    byte[] body = bomText.getBytes(StandardCharsets.UTF_8);
    byte[] all = new byte[bomPrefix.length + body.length];
    System.arraycopy(bomPrefix, 0, all, 0, bomPrefix.length);
    System.arraycopy(body, 0, all, bomPrefix.length, body.length);
    Files.write(bomSrc, all);
    verifyRunAndStrictStandalone(bomSrc, "T5BomOk", "BOM-ALIGN-OK\n", false);

    // 2. -o ./-dashdir (before & after), ./-dashfile.cbl, shell metacharacters, and non-ASCII
    // paths.
    Path pathWork = Files.createDirectories(tempDir.resolve("path-work"));
    Path dashFile =
        writeCobol(
            pathWork,
            "-dashfile.cbl",
            minimalProgram("T5-PATH-OK", areaB("DISPLAY \"PATH-OK\"."), areaB("STOP RUN.")));
    ProcessResult dashBefore =
        buildWithOutBefore(Path.of("./-dashfile.cbl"), Path.of("./-dashdir-before"), pathWork);
    assertEquals(0, dashBefore.exitCode(), dashBefore.stderr());
    assertTrue(Files.isRegularFile(pathWork.resolve("-dashdir-before/T5PathOk.java")));

    ProcessResult dashAfter =
        buildWithOutAfter(Path.of("./-dashfile.cbl"), Path.of("./-dashdir-after"), pathWork);
    assertEquals(0, dashAfter.exitCode(), dashAfter.stderr());
    assertTrue(Files.isRegularFile(pathWork.resolve("-dashdir-after/T5PathOk.java")));
    runAndAssertExactStdout(dashFile, pathWork, "PATH-OK\n");

    Path weirdDir = Files.createDirectories(tempDir.resolve("dir$a'b(c);d_caf\u00e9_\u65e5\u672c"));
    Path weirdSrc =
        writeCobol(
            weirdDir,
            "prog$1'2(3);caf\u00e9.cbl",
            minimalProgram("T5-WEIRD-PATH", areaB("DISPLAY \"WEIRD-OK\"."), areaB("STOP RUN.")));
    Path weirdOut = weirdDir.resolve("out$1'2_caf\u00e9");
    ProcessResult weirdBuild = build(weirdSrc, weirdOut, weirdDir);
    assertEquals(0, weirdBuild.exitCode(), weirdBuild.stderr());
    assertTrue(Files.isRegularFile(weirdOut.resolve("T5WeirdPath.java")));
    runAndAssertExactStdout(weirdSrc, weirdDir, "WEIRD-OK\n");

    // 3. Polluted CWD isolation: rogue HelloWorld.class + broken BigDecimal.java + hostile
    // CLASSPATH!
    Path polluted = Files.createDirectories(tempDir.resolve("polluted-cwd"));
    Path rogueJava = polluted.resolve("HelloWorld.java");
    Files.writeString(
        rogueJava,
        "public class HelloWorld { public static void main(String[] args) { System.out.println(\"HIJACKED\"); } }\n",
        StandardCharsets.UTF_8);
    ProcessResult rogueJavac =
        exec(
            List.of(resolveJdkTool("javac").toString(), "-cp", "", "HelloWorld.java"),
            polluted,
            Map.of(),
            true,
            CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(0, rogueJavac.exitCode(), rogueJavac.stderr());
    Files.writeString(
        polluted.resolve("BigDecimal.java"),
        "public class BigDecimal { BROKEN SYNTAX",
        StandardCharsets.UTF_8);

    Path realCobol =
        writeCobol(
            polluted,
            "real_hello.cbl",
            programWithData(
                "HELLO-WORLD",
                List.of(areaA("01 WS-D PIC 9(3)V99 VALUE 12.34.")),
                List.of(areaB("DISPLAY \"REAL-\" WS-D."), areaB("STOP RUN."))));
    Path isolatedTmp = Files.createTempDirectory(tempDir, "polluted-tmp-");
    try {
      Map<String, String> hostileEnv = new HashMap<>();
      hostileEnv.put("CLASSPATH", polluted.toAbsolutePath().toString());
      String tmpArg = "-Djava.io.tmpdir=" + isolatedTmp.toAbsolutePath().normalize();
      hostileEnv.put("JAVA_OPTS", tmpArg);
      hostileEnv.put("CBLANG_OPTS", tmpArg);
      ProcessResult isolatedRun =
          exec(
              List.of(resolveCblangBin().toString(), "run", realCobol.toString()),
              polluted,
              hostileEnv,
              false,
              CblangCliHarness.DEFAULT_TIMEOUT);
      assertEquals(0, isolatedRun.exitCode(), isolatedRun.stderr());
      assertEquals("", isolatedRun.normalizedStderr());
      assertEquals("REAL-012.34\n", isolatedRun.normalizedStdout());
    } finally {
      deleteQuietly(isolatedTmp);
    }

    // 4. Pre-existing .java sentinel preserved untouched on compile error.
    Path sentinelDir = Files.createDirectories(tempDir.resolve("sentinel-out"));
    Path sentinel = sentinelDir.resolve("T5KeepMe.java");
    Files.writeString(sentinel, "// SENTINEL-KEEP", StandardCharsets.UTF_8);
    Path brokenSrc =
        writeCobol(
            tempDir,
            "keep_broken.cbl",
            minimalProgram("T5-KEEP-ME", areaB("DISPLAY WS-UNDEF."), areaB("STOP RUN.")));
    ProcessResult failBuild = build(brokenSrc, sentinelDir, tempDir);
    assertNotEquals(0, failBuild.exitCode());
    assertHasFormattedError(failBuild.stderr());
    assertNoUnhandledJavaCrash(failBuild.stderr());
    assertEquals("// SENTINEL-KEEP", Files.readString(sentinel, StandardCharsets.UTF_8));
  }

  static Stream<Arguments> t5_12_adversarialNegativeCliCases() {
    return Stream.of(
        Arguments.of("dash_out_dir_rejected_with_hint"),
        Arguments.of("duplicate_dash_o"),
        Arguments.of("run_with_dash_o"),
        Arguments.of("bom_only_file"),
        Arguments.of("non_utf8_binary"),
        Arguments.of("nul_outside_string"),
        Arguments.of("directory_as_source"),
        Arguments.of("dev_null_as_source"),
        Arguments.of("broken_symlink_as_source"),
        Arguments.of("dash_o_is_regular_file"),
        Arguments.of("target_java_is_directory"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_12_adversarialNegativeCliCases")
  void t5_12_cliAdversarialNegativeCases(String kind) throws Exception {
    Path caseDir = Files.createDirectories(tempDir.resolve("t512-" + kind));
    Path validSrc =
        writeCobol(
            caseDir,
            "ok.cbl",
            minimalProgram("T5-CLI-OK", areaB("DISPLAY \"OK\"."), areaB("STOP RUN.")));
    ProcessResult res;
    switch (kind) {
      case "dash_out_dir_rejected_with_hint" -> {
        res = runRawCli(caseDir, "build", "-o", "-dashdir", validSrc.toString());
        assertTrue(res.stderr().contains("./"), "Expected './' hint in stderr: " + res.stderr());
      }
      case "duplicate_dash_o" ->
          res = runRawCli(caseDir, "build", "-o", "d1", "-o", "d2", validSrc.toString());
      case "run_with_dash_o" -> res = runRawCli(caseDir, "run", "-o", "out", validSrc.toString());
      case "bom_only_file" -> {
        Path f = caseDir.resolve("bom_only.cbl");
        Files.write(f, new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        res = build(f, caseDir.resolve("out"), caseDir);
        assertNoJavaFiles(caseDir.resolve("out"));
      }
      case "non_utf8_binary" -> {
        Path f = caseDir.resolve("binary.cbl");
        Files.write(f, new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0x80, 0x00});
        res = build(f, caseDir.resolve("out"), caseDir);
        assertNoJavaFiles(caseDir.resolve("out"));
      }
      case "nul_outside_string" -> {
        Path f =
            writeCobol(
                caseDir,
                "nul_out.cbl",
                minimalProgram("T5-NUL", areaB("DISPLAY \"A\"\u0000."), areaB("STOP RUN.")));
        res = build(f, caseDir.resolve("out"), caseDir);
        assertHasFormattedError(res.stderr());
        assertNoJavaFiles(caseDir.resolve("out"));
      }
      case "directory_as_source" -> {
        Path dir = Files.createDirectory(caseDir.resolve("src_dir"));
        res = runRawCli(caseDir, "build", dir.toString());
      }
      case "dev_null_as_source" -> {
        Path devNull = Path.of("/dev/null");
        if (!Files.exists(devNull)) {
          return;
        }
        res = runRawCli(caseDir, "build", devNull.toString());
      }
      case "broken_symlink_as_source" -> {
        Path link =
            Files.createSymbolicLink(caseDir.resolve("broken.cbl"), caseDir.resolve("missing.cbl"));
        res = runRawCli(caseDir, "build", link.toString());
      }
      case "dash_o_is_regular_file" -> {
        Path reg = caseDir.resolve("regular_out");
        Files.writeString(reg, "KEEP", StandardCharsets.UTF_8);
        res = build(validSrc, reg, caseDir);
        assertEquals("KEEP", Files.readString(reg, StandardCharsets.UTF_8));
      }
      case "target_java_is_directory" -> {
        Path out = Files.createDirectory(caseDir.resolve("out_collide"));
        Files.createDirectory(out.resolve("T5CliOk.java"));
        res = build(validSrc, out, caseDir);
      }
      default -> throw new IllegalArgumentException("Unknown case: " + kind);
    }

    assertNotEquals(
        0, res.exitCode(), () -> kind + ": expected non-zero exit\nstderr:\n" + res.stderr());
    assertFalse(res.stderr().isBlank(), () -> kind + ": expected error message on stderr");
    assertNoUnhandledJavaCrash(res.stderr());
  }

  @Test
  @Tag("phase3")
  void t5_13_helpFlagsExitZeroWithUsageOnStdout() throws Exception {
    for (List<String> args :
        List.of(
            List.of("--help"), List.of("-h"), List.of("build", "--help"), List.of("run", "-h"))) {
      ProcessResult res = runRawCli(tempDir, args.toArray(String[]::new));
      assertEquals(0, res.exitCode(), () -> args + " stderr:\n" + res.stderr());
      assertTrue(res.stdout().contains("Usage:"), () -> args + " stdout:\n" + res.stdout());
      assertTrue(res.stderr().isBlank(), () -> args + " unexpected stderr:\n" + res.stderr());
    }
  }

  // -------------------------------------------------------------------------
  // 14. Missing Identifier Parser Crash Guards Across All File I/O & PERFORM Sites (P2.4)
  // -------------------------------------------------------------------------

  static Stream<Arguments> t5_14_missingIdentifierParserSites() {
    String seqFileHdr =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-MISSID."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("INPUT-OUTPUT SECTION."),
            areaA("FILE-CONTROL."),
            areaB("SELECT F ASSIGN TO \"f.dat\""),
            areaB("    ORGANIZATION IS SEQUENTIAL."),
            areaA("DATA DIVISION."),
            areaA("FILE SECTION."),
            areaA("FD F."));
    String seqFileVarHdr =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-MISSID."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("INPUT-OUTPUT SECTION."),
            areaA("FILE-CONTROL."),
            areaB("SELECT F ASSIGN TO \"f.dat\""),
            areaB("    ORGANIZATION IS SEQUENTIAL."),
            areaA("DATA DIVISION."),
            areaA("FILE SECTION."),
            areaA("FD F"));
    String idxFileHdr =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-MISSID."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("INPUT-OUTPUT SECTION."),
            areaA("FILE-CONTROL."),
            areaB("SELECT F ASSIGN TO \"f.idx\""),
            areaB("    ORGANIZATION IS INDEXED"),
            areaB("    ACCESS MODE IS DYNAMIC"),
            areaB("    RECORD KEY IS RK."),
            areaA("DATA DIVISION."),
            areaA("FILE SECTION."),
            areaA("FD F."),
            areaA("01 R."),
            areaB("05 RK PIC X(4)."),
            areaA("PROCEDURE DIVISION."));
    String relFileHdr =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-MISSID."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("INPUT-OUTPUT SECTION."),
            areaA("FILE-CONTROL."),
            areaB("SELECT F ASSIGN TO \"f.rel\""),
            areaB("    ORGANIZATION IS RELATIVE"),
            areaB("    ACCESS MODE IS DYNAMIC"),
            areaB("    RELATIVE KEY IS RK."),
            areaA("DATA DIVISION."),
            areaA("FILE SECTION."),
            areaA("FD F."),
            areaA("01 R PIC X(4)."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 RK PIC 9(4) VALUE 1."),
            areaA("PROCEDURE DIVISION."));
    String seqProcHdr =
        lines(seqFileHdr.stripTrailing(), areaA("01 R PIC X(4)."), areaA("PROCEDURE DIVISION."));

    return Stream.of(
        Arguments.of(
            "file_status_dot",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-FS1."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.dat\" FILE STATUS IS ."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "file_status_str",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-FS2."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.dat\" FILE STATUS IS \"\"."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "file_status_eof",
            lines(
                    areaA("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. T5-FS3."),
                    areaA("ENVIRONMENT DIVISION."),
                    areaA("INPUT-OUTPUT SECTION."),
                    areaA("FILE-CONTROL."),
                    areaB("SELECT F ASSIGN TO \"f.dat\" FILE STATUS IS"))
                .stripTrailing()),
        Arguments.of(
            "relative_key_dot",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-RK1."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.dat\" ORGANIZATION IS RELATIVE"),
                areaB("    ACCESS MODE IS DYNAMIC RELATIVE KEY IS ."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "relative_key_str",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-RK2."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.dat\" ORGANIZATION IS RELATIVE"),
                areaB("    ACCESS MODE IS DYNAMIC RELATIVE KEY IS \"\"."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "relative_key_eof",
            lines(
                    areaA("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. T5-RK3."),
                    areaA("ENVIRONMENT DIVISION."),
                    areaA("INPUT-OUTPUT SECTION."),
                    areaA("FILE-CONTROL."),
                    areaB("SELECT F ASSIGN TO \"f.dat\" ORGANIZATION IS RELATIVE"),
                    areaB("    ACCESS MODE IS DYNAMIC RELATIVE KEY IS"))
                .stripTrailing()),
        Arguments.of(
            "record_key_dot",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-PK1."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                areaB("    RECORD KEY IS ."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "record_key_str",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-PK2."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                areaB("    RECORD KEY IS \"\"."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "record_key_eof",
            lines(
                    areaA("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. T5-PK3."),
                    areaA("ENVIRONMENT DIVISION."),
                    areaA("INPUT-OUTPUT SECTION."),
                    areaA("FILE-CONTROL."),
                    areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                    areaB("    RECORD KEY IS"))
                .stripTrailing()),
        Arguments.of(
            "alt_record_key_dot",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-AK1."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                areaB("    RECORD KEY IS RK ALTERNATE RECORD KEY IS ."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R."),
                areaB("05 RK PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "alt_record_key_dup_dot",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-AK2."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                areaB("    RECORD KEY IS RK"),
                areaB("    ALTERNATE RECORD KEY IS WITH DUPLICATES."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R."),
                areaB("05 RK PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "alt_record_key_str",
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. T5-AK3."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("INPUT-OUTPUT SECTION."),
                areaA("FILE-CONTROL."),
                areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                areaB("    RECORD KEY IS RK"),
                areaB("    ALTERNATE RECORD KEY IS \"\" WITH DUPLICATES."),
                areaA("DATA DIVISION."),
                areaA("FILE SECTION."),
                areaA("FD F."),
                areaA("01 R."),
                areaB("05 RK PIC X(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "alt_record_key_eof",
            lines(
                    areaA("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. T5-AK4."),
                    areaA("ENVIRONMENT DIVISION."),
                    areaA("INPUT-OUTPUT SECTION."),
                    areaA("FILE-CONTROL."),
                    areaB("SELECT F ASSIGN TO \"f.idx\" ORGANIZATION IS INDEXED"),
                    areaB("    RECORD KEY IS RK"),
                    areaB("    ALTERNATE RECORD KEY IS"))
                .stripTrailing()),
        Arguments.of(
            "depending_on_dot",
            lines(
                seqFileVarHdr.stripTrailing(),
                areaB("    RECORD IS VARYING FROM 2 TO 10 DEPENDING ON ."),
                areaA("01 R PIC X(10)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "depending_on_str",
            lines(
                seqFileVarHdr.stripTrailing(),
                areaB("    RECORD IS VARYING FROM 2 TO 10 DEPENDING ON \"\"."),
                areaA("01 R PIC X(10)."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."))),
        Arguments.of(
            "depending_on_eof",
            seqFileVarHdr + areaB("    RECORD IS VARYING FROM 2 TO 10 DEPENDING ON")),
        Arguments.of("read_into_dot", seqProcHdr + areaB("READ F INTO .") + "\n"),
        Arguments.of("read_into_str", seqProcHdr + areaB("READ F INTO \"\".") + "\n"),
        Arguments.of("read_into_eof", seqProcHdr + areaB("READ F INTO")),
        Arguments.of("read_key_dot", idxFileHdr + areaB("READ F KEY IS .") + "\n"),
        Arguments.of("read_key_str", idxFileHdr + areaB("READ F KEY IS \"\".") + "\n"),
        Arguments.of("read_key_eof", idxFileHdr + areaB("READ F KEY IS")),
        Arguments.of("write_dot", seqProcHdr + areaB("WRITE .") + "\n"),
        Arguments.of("write_str", seqProcHdr + areaB("WRITE \"\".") + "\n"),
        Arguments.of("write_eof", seqProcHdr + areaB("WRITE")),
        Arguments.of("rewrite_dot", seqProcHdr + areaB("REWRITE .") + "\n"),
        Arguments.of("rewrite_str", seqProcHdr + areaB("REWRITE \"\".") + "\n"),
        Arguments.of("rewrite_eof", seqProcHdr + areaB("REWRITE")),
        Arguments.of("start_key_dot", relFileHdr + areaB("START F KEY IS EQUAL TO .") + "\n"),
        Arguments.of("start_key_str", relFileHdr + areaB("START F KEY = \"\".") + "\n"),
        Arguments.of("start_key_eof", relFileHdr + areaB("START F KEY =")),
        Arguments.of(
            "perform_varying_dot",
            programWithData(
                "T5-PV1",
                List.of(areaA("01 WS-I PIC 9.")),
                List.of(areaB("PERFORM VARYING ."), areaB("STOP RUN.")))),
        Arguments.of(
            "perform_varying_str",
            programWithData(
                "T5-PV3",
                List.of(areaA("01 WS-I PIC 9.")),
                List.of(areaB("PERFORM VARYING \"\"."), areaB("STOP RUN.")))),
        Arguments.of(
            "perform_varying_eof",
            programWithData(
                    "T5-PV4", List.of(areaA("01 WS-I PIC 9.")), List.of(areaB("PERFORM VARYING")))
                .stripTrailing()),
        Arguments.of(
            "perform_after_dot",
            programWithData(
                "T5-PV2",
                List.of(areaA("01 WS-I PIC 9.")),
                List.of(
                    areaB("PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 2"),
                    areaB("    AFTER ."),
                    areaB("STOP RUN.")))),
        Arguments.of(
            "perform_after_str",
            programWithData(
                "T5-PV5",
                List.of(areaA("01 WS-I PIC 9.")),
                List.of(
                    areaB("PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 2"),
                    areaB("    AFTER \"\"."),
                    areaB("STOP RUN.")))),
        Arguments.of(
            "perform_after_eof",
            programWithData(
                    "T5-PV6",
                    List.of(areaA("01 WS-I PIC 9.")),
                    List.of(
                        areaB("PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 2"),
                        areaB("    AFTER")))
                .stripTrailing()));
  }

  @Tag("phase3")
  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_14_missingIdentifierParserSites")
  void t5_14_missingIdentifierAtAll10ParserSitesDoesNotCrash(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t514-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);

    ProcessResult diagRes = build(src, caseDir.resolve("out-diag"), caseDir);
    String stderr = diagRes.normalizedStderr();
    assertFalse(
        stderr.contains("Undefined variable"),
        () -> name + ": expected parser error before semantic analysis:\n" + stderr);
    if (name.endsWith("_dot")) {
      assertFalse(
          stderr.contains("Expected '.'"),
          () -> name + ": parser swallowed sentence period '.':\n" + stderr);
    }
    if (name.startsWith("depending_on_")) {
      assertFalse(
          stderr.contains("Expected level number in FILE SECTION")
              || stderr.contains("found 'RECORD'"),
          () -> name + ": failed on FD header before DEPENDING ON:\n" + stderr);
    }
  }

  // -------------------------------------------------------------------------
  // 15. Bare Division Keywords in PROCEDURE DIVISION & ID DIVISION Parity (P2.5)
  // -------------------------------------------------------------------------

  @Test
  @Tag("phase3")
  void t5_15_bareDivisionKeywordsInProcedureDivisionAndIdDivisionParity() {
    String negSource =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-BARE-DIV."),
            areaA("PROCEDURE DIVISION."),
            areaB("DATA."),
            areaB("ENVIRONMENT."),
            areaB("IF 1 = 1 END-IF."),
            areaB("STOP RUN."));
    Path negDir = tempDir.resolve("t515-neg");
    Path negSrc = writeCobol(negDir, "bare_div.cbl", negSource);
    assertSourceErrorOnBuildAndRun(negSrc, negDir);

    ProcessResult buildRes = build(negSrc, negDir.resolve("out-check"), negDir);
    String stderr = buildRes.normalizedStderr();
    assertDiagnosticAt(stderr, "bare_div.cbl", 4, 12, "error");
    assertDiagnosticAt(stderr, "bare_div.cbl", 5, 12, "error");
    assertTrue(
        stderr.contains("bare_div.cbl:6:"),
        () ->
            "Expected parser to stay inside PROCEDURE DIVISION and report error on line 6:\n"
                + stderr);
    assertFalse(stderr.contains("Expected 'DIVISION'"), stderr);
    assertFalse(stderr.contains("out of order"), stderr);
    assertFalse(stderr.contains("in ENVIRONMENT DIVISION"), stderr);
    assertFalse(stderr.contains("bare_div.cbl:7:"), stderr);

    String posSource =
        lines(
            areaA("ID DIVISION."),
            areaA("PROGRAM-ID. T5-ID-DIV."),
            areaA("AUTHOR. CBLANG ' $ 2026-."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-OK PIC X(5) VALUE \"ID-OK\"."),
            areaA("PROCEDURE DIVISION."),
            areaB("DISPLAY WS-OK."),
            areaB("STOP RUN."));
    Path posSrc = writeCobol(tempDir, "id_div_parity.cbl", posSource);
    verifyRunAndStrictStandalone(posSrc, "T5IdDiv", "ID-OK\n", false);
  }

  // -------------------------------------------------------------------------
  // 16. STRING/UNSTRING Overflow & INVOKE Exception Clause Hardening (P2.6)
  // -------------------------------------------------------------------------

  static Stream<Arguments> t5_16_overflowAndExceptionNegativeCases() {
    String strHdr =
        programWithData(
            "T5-OV-NEG",
            List.of(areaA("01 WS-OUT PIC X(10)."), areaA("01 WS-P1 PIC X(4).")),
            List.of());
    String strPrefix = strHdr.substring(0, strHdr.length());

    String invHdr =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-EX-NEG."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("CONFIGURATION SECTION."),
            areaA("REPOSITORY."),
            areaB("CLASS JSTR IS \"java.lang.String\"."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-OUT PIC X(10)."),
            areaA("PROCEDURE DIVISION."));

    return Stream.of(
        Arguments.of(
            "unterm_string_on_overflow_eof",
            strPrefix
                + lines(
                        areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                        areaB("    ON OVERFLOW DISPLAY \"X\""))
                    .stripTrailing()),
        Arguments.of(
            "unterm_unstring_not_on_overflow_eof",
            strPrefix
                + lines(
                        areaB("UNSTRING WS-OUT DELIMITED BY \",\" INTO WS-P1"),
                        areaB("    NOT ON OVERFLOW DISPLAY \"X\""))
                    .stripTrailing()),
        Arguments.of(
            "unterm_string_on_overflow_end_program",
            lines(
                strPrefix.stripTrailing(),
                areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                areaB("    ON OVERFLOW DISPLAY \"X\""),
                areaA("END PROGRAM T5-OV-NEG."))),
        Arguments.of(
            "unterm_invoke_on_exception_eof",
            invHdr
                + lines(
                        areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                        areaB("    ON EXCEPTION DISPLAY \"X\""))
                    .stripTrailing()),
        Arguments.of(
            "unterm_invoke_on_exception_end_program",
            lines(
                invHdr.stripTrailing(),
                areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                areaB("    ON EXCEPTION DISPLAY \"X\""),
                areaA("END PROGRAM T5-EX-NEG."))),
        Arguments.of(
            "reversed_not_on_overflow",
            strPrefix
                + lines(
                    areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                    areaB("    NOT ON OVERFLOW DISPLAY \"N\""),
                    areaB("    ON OVERFLOW DISPLAY \"O\" END-STRING."))),
        Arguments.of(
            "reversed_not_on_exception",
            invHdr
                + lines(
                    areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                    areaB("    NOT ON EXCEPTION DISPLAY \"N\""),
                    areaB("    ON EXCEPTION DISPLAY \"E\" END-INVOKE."))),
        Arguments.of(
            "empty_on_overflow_end_string",
            strPrefix
                + lines(
                    areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                    areaB("    ON OVERFLOW END-STRING."))),
        Arguments.of(
            "empty_not_on_overflow_period",
            strPrefix
                + areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT NOT ON OVERFLOW.")
                + "\n"),
        Arguments.of(
            "empty_on_exception_end_invoke",
            invHdr
                + lines(
                    areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                    areaB("    ON EXCEPTION END-INVOKE."))),
        Arguments.of(
            "empty_not_on_exception_end_invoke",
            invHdr
                + lines(
                    areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                    areaB("    NOT ON EXCEPTION END-INVOKE."))),
        Arguments.of(
            "dup_on_overflow",
            strPrefix
                + lines(
                    areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                    areaB("    ON OVERFLOW DISPLAY \"1\""),
                    areaB("    ON OVERFLOW DISPLAY \"2\" END-STRING."))),
        Arguments.of(
            "dup_not_on_overflow",
            strPrefix
                + lines(
                    areaB("STRING \"A\" DELIMITED BY SIZE INTO WS-OUT"),
                    areaB("    NOT ON OVERFLOW DISPLAY \"1\""),
                    areaB("    NOT ON OVERFLOW DISPLAY \"2\" END-STRING."))),
        Arguments.of(
            "dup_on_exception",
            invHdr
                + lines(
                    areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                    areaB("    ON EXCEPTION DISPLAY \"1\""),
                    areaB("    ON EXCEPTION DISPLAY \"2\" END-INVOKE."))),
        Arguments.of(
            "dup_not_on_exception",
            invHdr
                + lines(
                    areaB("INVOKE JSTR \"valueOf\" USING 1 RETURNING WS-OUT"),
                    areaB("    NOT ON EXCEPTION DISPLAY \"1\""),
                    areaB("    NOT ON EXCEPTION DISPLAY \"2\" END-INVOKE."))));
  }

  @Tag("phase3")
  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_16_overflowAndExceptionNegativeCases")
  void t5_16_overflowAndExceptionClauseHardening(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t516-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource);
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  @Test
  @Tag("phase3")
  void t5_16_overflowAndExceptionNestingPositive() {
    String cobol =
        programWithData(
            "T5-OV-NEST",
            List.of(
                areaA("01 WS-OUT PIC X(3) VALUE SPACES."),
                areaA("01 WS-U1  PIC X(3) VALUE SPACES."),
                areaA("01 WS-USRC PIC X(2) VALUE \"AB\"."),
                areaA("01 WS-FLG PIC 9 VALUE 0."),
                areaA("01 WS-PTR PIC 9 VALUE 1.")),
            List.of(
                areaB("STRING \"ABCD\" DELIMITED BY SIZE INTO WS-OUT"),
                areaB("    ON OVERFLOW"),
                areaB("        DISPLAY \"S-OVF\""),
                areaB("        IF WS-FLG = 1"),
                areaB("            DISPLAY \"S-IN\""),
                areaB("    NOT ON OVERFLOW"),
                areaB("        DISPLAY \"S-BAD\""),
                areaB("END-STRING."),
                areaB("MOVE 9 TO WS-PTR."),
                areaB("UNSTRING WS-USRC DELIMITED BY \",\" INTO WS-U1"),
                areaB("    WITH POINTER WS-PTR"),
                areaB("    ON OVERFLOW"),
                areaB("        DISPLAY \"U-OVF\""),
                areaB("        IF WS-FLG = 1"),
                areaB("            DISPLAY \"U-IN\""),
                areaB("    NOT ON OVERFLOW"),
                areaB("        DISPLAY \"U-BAD\""),
                areaB("END-UNSTRING."),
                areaB("STRING \"X\" DELIMITED BY SIZE INTO WS-OUT"),
                areaB("    ON OVERFLOW"),
                areaB("        IF WS-FLG = 1"),
                areaB("            DISPLAY \"S2-IN\""),
                areaB("    NOT ON OVERFLOW"),
                areaB("        DISPLAY \"S2-OK\""),
                areaB("END-STRING."),
                areaB("STOP RUN.")));
    Path src = writeCobol(tempDir, "ov_nest.cbl", cobol);
    verifyRunAndStrictStandalone(src, "T5OvNest", "S-OVF\nU-OVF\nS2-OK\n", false);
  }

  // -------------------------------------------------------------------------
  // 17. Semantic Operand Validation Matrix (P1.2 Neg, P3.2 Neg, P3.3 Neg)
  // -------------------------------------------------------------------------

  static Stream<Arguments> t5_17_semanticValidationErrorCases() {
    String baseHeader =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. T5-SEM-NEG."),
            areaA("ENVIRONMENT DIVISION."),
            areaA("CONFIGURATION SECTION."),
            areaA("REPOSITORY."),
            areaB("CLASS JSTR IS \"java.lang.String\"."),
            areaA("INPUT-OUTPUT SECTION."),
            areaA("FILE-CONTROL."),
            areaB("SELECT IO-F ASSIGN TO \"io.dat\""),
            areaB("    ORGANIZATION IS SEQUENTIAL."),
            areaA("DATA DIVISION."),
            areaA("FILE SECTION."),
            areaA("FD IO-F."),
            areaA("01 IO-REC PIC X(8)."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-OBJ USAGE OBJECT REFERENCE JSTR VALUE NULL."),
            areaA("01 WS-UIX USAGE INDEX."),
            areaA("01 WS-F1  USAGE COMP-1 VALUE 1.0."),
            areaA("01 WS-F2  USAGE COMP-2 VALUE 2.0."),
            areaA("01 WS-DEC PIC 9(2)V99 VALUE 1.25."),
            areaA("01 WS-N   PIC 9(4) VALUE 1."),
            areaA("01 WS-CNT PIC 9(4) VALUE 0."),
            areaA("01 WS-STR PIC X(10) VALUE \"A,B\"."),
            areaA("01 WS-U1  PIC X(4)."),
            areaA("01 WS-ED  PIC $$$9.99."),
            areaA("01 WS-BWZ PIC 9(4) BLANK WHEN ZERO."),
            areaA("01 WS-GRP."),
            areaB("05 GA PIC A(4)."),
            areaB("05 GX PIC X(4)."),
            areaA("01 WS-TBL."),
            areaB("05 TBL-EL PIC X(2) OCCURS 5 TIMES INDEXED BY TBL-IX."),
            areaA("PROCEDURE DIVISION."));

    return Stream.of(
        // #2 negative: figurative SPACE vs ZERO
        Arguments.of(
            "cmp_space_vs_zero", baseHeader + areaB("IF SPACE = ZERO DISPLAY \"NO\" END-IF.")),
        // #13 negative: in-place NUMERIC_EDITED / BLANK WHEN ZERO
        Arguments.of("add_inplace_ed", baseHeader + areaB("ADD 1 TO WS-ED.")),
        Arguments.of("sub_inplace_ed", baseHeader + areaB("SUBTRACT 1 FROM WS-ED.")),
        Arguments.of("mul_inplace_ed", baseHeader + areaB("MULTIPLY 2 BY WS-ED.")),
        Arguments.of("div_inplace_ed", baseHeader + areaB("DIVIDE 2 INTO WS-ED.")),
        Arguments.of("add_inplace_bwz", baseHeader + areaB("ADD 1 TO WS-BWZ.")),
        // #14 negative: WRITE / REWRITE FROM
        Arguments.of("write_from_null", baseHeader + areaB("WRITE IO-REC FROM NULL.")),
        Arguments.of("write_from_obj", baseHeader + areaB("WRITE IO-REC FROM WS-OBJ.")),
        Arguments.of("write_from_ix", baseHeader + areaB("WRITE IO-REC FROM TBL-IX.")),
        Arguments.of("write_from_uix", baseHeader + areaB("WRITE IO-REC FROM WS-UIX.")),
        Arguments.of(
            "write_from_numval", baseHeader + areaB("WRITE IO-REC FROM FUNCTION NUMVAL(\"1.5\").")),
        Arguments.of("rewrite_from_null", baseHeader + areaB("REWRITE IO-REC FROM NULL.")),
        Arguments.of("rewrite_from_obj", baseHeader + areaB("REWRITE IO-REC FROM WS-OBJ.")),
        Arguments.of(
            "rewrite_from_numval",
            baseHeader + areaB("REWRITE IO-REC FROM FUNCTION NUMVAL(\"1.5\").")),
        // #14 negative: STRING sources & delimiters
        Arguments.of(
            "string_src_obj", baseHeader + areaB("STRING WS-OBJ DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_uix", baseHeader + areaB("STRING WS-UIX DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_ix", baseHeader + areaB("STRING TBL-IX DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_f1", baseHeader + areaB("STRING WS-F1 DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_f2", baseHeader + areaB("STRING WS-F2 DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_dec", baseHeader + areaB("STRING WS-DEC DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_len_fn",
            baseHeader + areaB("STRING FUNCTION LENGTH(\"A\") DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_src_numval_fn",
            baseHeader + areaB("STRING FUNCTION NUMVAL(\"1\") DELIMITED BY SIZE INTO WS-STR.")),
        Arguments.of(
            "string_delim_obj",
            baseHeader + areaB("STRING \"A\" DELIMITED BY WS-OBJ INTO WS-STR.")),
        Arguments.of(
            "string_delim_int_fn",
            baseHeader + areaB("STRING \"A\" DELIMITED BY FUNCTION INTEGER(1) INTO WS-STR.")),
        Arguments.of(
            "string_delim_f1", baseHeader + areaB("STRING \"A\" DELIMITED BY WS-F1 INTO WS-STR.")),
        // #14 negative: UNSTRING DELIMITED BY
        Arguments.of(
            "unstring_delim_obj",
            baseHeader + areaB("UNSTRING WS-STR DELIMITED BY WS-OBJ INTO WS-U1.")),
        Arguments.of(
            "unstring_delim_fn",
            baseHeader + areaB("UNSTRING WS-STR DELIMITED BY FUNCTION LENGTH(\"A\") INTO WS-U1.")),
        Arguments.of(
            "unstring_delim_ix",
            baseHeader + areaB("UNSTRING WS-STR DELIMITED BY TBL-IX INTO WS-U1.")),
        Arguments.of(
            "unstring_delim_f1",
            baseHeader + areaB("UNSTRING WS-STR DELIMITED BY WS-F1 INTO WS-U1.")),
        // #14 negative: INSPECT operands & delimiters
        Arguments.of(
            "inspect_tally_fn",
            baseHeader + areaB("INSPECT WS-STR TALLYING WS-CNT FOR ALL FUNCTION LENGTH(\"A\").")),
        Arguments.of(
            "inspect_tally_obj",
            baseHeader + areaB("INSPECT WS-STR TALLYING WS-CNT FOR ALL WS-OBJ.")),
        Arguments.of(
            "inspect_tally_ix",
            baseHeader + areaB("INSPECT WS-STR TALLYING WS-CNT FOR ALL TBL-IX.")),
        Arguments.of(
            "inspect_bound_obj",
            baseHeader
                + lines(
                        areaB("INSPECT WS-STR TALLYING WS-CNT FOR ALL \"A\""),
                        areaB("    BEFORE INITIAL WS-OBJ."))
                    .stripTrailing()),
        Arguments.of(
            "inspect_repl_fn",
            baseHeader + areaB("INSPECT WS-STR REPLACING ALL FUNCTION LENGTH(\"A\") BY \"B\".")),
        Arguments.of(
            "inspect_conv_f1", baseHeader + areaB("INSPECT WS-STR CONVERTING WS-F1 TO \"A\".")),
        // #14 negative: intrinsic string & LENGTH FUNCTION arguments
        Arguments.of("fn_trim_num", baseHeader + areaB("DISPLAY FUNCTION TRIM(WS-N).")),
        Arguments.of("fn_upper_f1", baseHeader + areaB("DISPLAY FUNCTION UPPER-CASE(WS-F1).")),
        Arguments.of("fn_lower_uix", baseHeader + areaB("DISPLAY FUNCTION LOWER-CASE(WS-UIX).")),
        Arguments.of("fn_rev_lit", baseHeader + areaB("DISPLAY FUNCTION REVERSE(123).")),
        Arguments.of("fn_numval_lit", baseHeader + areaB("COMPUTE WS-N = FUNCTION NUMVAL(123).")),
        Arguments.of(
            "fn_numvalc_num", baseHeader + areaB("COMPUTE WS-N = FUNCTION NUMVAL-C(WS-N).")),
        Arguments.of(
            "fn_length_expr", baseHeader + areaB("COMPUTE WS-N = FUNCTION LENGTH(1 + 2).")),
        Arguments.of(
            "fn_length_obj", baseHeader + areaB("COMPUTE WS-N = FUNCTION LENGTH(WS-OBJ).")),
        Arguments.of("fn_length_ix", baseHeader + areaB("COMPUTE WS-N = FUNCTION LENGTH(TBL-IX).")),
        // #14 negative: ClassCondition
        Arguments.of(
            "cls_obj_num", baseHeader + areaB("IF WS-OBJ IS NUMERIC DISPLAY \"NO\" END-IF.")),
        Arguments.of(
            "cls_null_num", baseHeader + areaB("IF NULL IS NUMERIC DISPLAY \"NO\" END-IF.")),
        Arguments.of(
            "cls_f1_num", baseHeader + areaB("IF WS-F1 IS NUMERIC DISPLAY \"NO\" END-IF.")),
        Arguments.of(
            "cls_uix_num", baseHeader + areaB("IF WS-UIX IS NUMERIC DISPLAY \"NO\" END-IF.")),
        Arguments.of(
            "cls_ix_alpha", baseHeader + areaB("IF TBL-IX IS ALPHABETIC DISPLAY \"NO\" END-IF.")),
        Arguments.of(
            "cls_fn_num",
            baseHeader + areaB("IF FUNCTION LENGTH(\"A\") IS NUMERIC DISPLAY \"NO\" END-IF.")),
        // #14 negative: INITIALIZE REPLACING ALPHABETIC
        Arguments.of(
            "init_alpha_numed",
            baseHeader + areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY WS-ED.")),
        Arguments.of(
            "init_alpha_all_digits",
            baseHeader + areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY ALL \"A1\".")),
        // #14 negative: SET index with non-integer FUNCTION
        Arguments.of(
            "set_ix_numval", baseHeader + areaB("SET TBL-IX TO FUNCTION NUMVAL(\"1.5\").")),
        Arguments.of(
            "set_up_mod_frac", baseHeader + areaB("SET TBL-IX UP BY FUNCTION MOD(5.5, 2).")),
        Arguments.of(
            "set_uix_max_frac", baseHeader + areaB("SET WS-UIX TO FUNCTION MAX(1.5, 2).")));
  }

  @Tag("phase3")
  @ParameterizedTest(name = "{0}")
  @MethodSource("t5_17_semanticValidationErrorCases")
  void t5_17_semanticOperandValidationErrors(String name, String cobolSource) {
    Path caseDir = tempDir.resolve("t517-" + name);
    Path src = writeCobol(caseDir, name + ".cbl", cobolSource + "\n");
    assertSourceErrorOnBuildAndRun(src, caseDir);
  }

  // -------------------------------------------------------------------------
  // Private Opaque-Box Helpers (Strict -Xlint:all -Werror & COBOL Formatting)
  // -------------------------------------------------------------------------

  private StrictStandaloneResult verifyRunAndStrictStandalone(
      Path cobolFile, String expectedClassName, String expectedStdout, boolean allowWarnings) {
    ProcessResult runRes = runClean(cobolFile, tempDir);
    assertEquals(0, runRes.exitCode(), () -> "cblang run failed:\n" + runRes.stderr());
    if (!allowWarnings) {
      assertEquals("", runRes.normalizedStderr(), () -> "Unexpected stderr:\n" + runRes.stderr());
    } else {
      assertHasFormattedWarning(runRes.stderr());
      assertNoFormattedError(runRes.stderr());
    }
    assertEquals(expectedStdout, runRes.normalizedStdout());

    Path outDir;
    try {
      outDir = Files.createTempDirectory(tempDir, "strict-" + expectedClassName + "-");
    } catch (IOException e) {
      return fail("Failed to create outDir", e);
    }
    StrictStandaloneResult standalone =
        buildCompileStrictAndRun(cobolFile, outDir, tempDir, expectedClassName, allowWarnings);
    assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
    assertEquals("", standalone.javaResult().normalizedStderr());
    assertEquals(expectedStdout, standalone.javaResult().normalizedStdout());
    return standalone;
  }

  private static StrictStandaloneResult buildCompileStrictAndRun(
      Path cobolFile, Path outDir, Path workDir, String expectedClassName, boolean allowWarnings) {
    ProcessResult buildRes = build(cobolFile, outDir, workDir);
    assertEquals(0, buildRes.exitCode(), () -> "cblang build failed:\n" + buildRes.stderr());
    if (!allowWarnings) {
      assertEquals(
          "",
          buildRes.normalizedStderr(),
          () -> "Expected empty build stderr:\n" + buildRes.stderr());
    }
    Path javaFile = outDir.resolve(expectedClassName + ".java");
    assertTrue(Files.isRegularFile(javaFile), () -> "Missing generated Java file: " + javaFile);

    String javaSource;
    try {
      javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return fail("Failed to read " + javaFile, e);
    }
    assertStandaloneJavaContract(javaSource, expectedClassName, false);

    List<String> javacCmd =
        List.of(
            resolveJdkTool("javac").toString(),
            "-encoding",
            "UTF-8",
            "-cp",
            CblangCliHarness.resolveRuntimeClasspath(),
            "-Xlint:all",
            "-Werror",
            javaFile.getFileName().toString());
    ProcessResult javacRes =
        exec(javacCmd, outDir, Map.of(), true, CblangCliHarness.DEFAULT_TIMEOUT);
    assertEquals(
        0,
        javacRes.exitCode(),
        () ->
            "Strict javac -Xlint:all -Werror failed for "
                + expectedClassName
                + ":\n"
                + javacRes.stderr()
                + "\n--- source ---\n"
                + javaSource);
    assertEquals(
        "", javacRes.normalizedStderr(), () -> "Unexpected javac warnings:\n" + javacRes.stderr());

    ProcessResult javaRes = javaStandalone(expectedClassName, outDir);
    return new StrictStandaloneResult(buildRes, javaFile, javaSource, javacRes, javaRes);
  }

  private static void assertNoUnusedImports(String javaSource) {
    int classIdx = javaSource.indexOf("public class ");
    assertTrue(classIdx >= 0, "Missing public class declaration");
    String header = javaSource.substring(0, classIdx);
    String body = javaSource.substring(classIdx);
    for (String line : header.split("\n")) {
      String trimmed = line.trim();
      if (trimmed.startsWith("import ") && trimmed.endsWith(";")) {
        String fqn = trimmed.substring("import ".length(), trimmed.length() - 1).trim();
        String simple = fqn.substring(fqn.lastIndexOf('.') + 1);
        assertTrue(body.contains(simple), () -> "Unused import '" + fqn + "' in:\n" + javaSource);
      }
    }
  }

  private static void assertRuntimeArithmeticException(ProcessResult res, String label) {
    assertNotEquals(0, res.exitCode(), () -> label + ": expected non-zero exit");
    assertEquals("", res.normalizedStdout(), () -> label + ": expected empty stdout");
    assertTrue(
        res.stderr().contains("ArithmeticException"),
        () -> label + ": expected ArithmeticException in stderr, got:\n" + res.stderr());
    assertNoFormattedError(res.stderr());
    assertFalse(res.stderr().contains("NullPointerException"), res.stderr());
    assertFalse(res.stderr().contains("StackOverflowError"), res.stderr());
  }

  private static String padTo71(String line) {
    if (line.length() > 71) {
      throw new IllegalArgumentException("Line exceeds 71 chars: " + line.length());
    }
    return line + " ".repeat(71 - line.length());
  }

  private static String padTo72(String line) {
    if (line.length() > 72) {
      throw new IllegalArgumentException("Line exceeds 72 chars: " + line.length());
    }
    return line + " ".repeat(72 - line.length());
  }

  private static List<String> continuedDisplayLiteral(String text) {
    List<String> out = new ArrayList<>();
    int firstMax = 72 - 20; // "           DISPLAY \"" is 20 chars -> 52 chars fit through col 72
    if (text.length() <= firstMax - 2) {
      out.add(areaB("DISPLAY \"" + text + "\"."));
      return out;
    }
    out.add("           DISPLAY \"" + text.substring(0, firstMax));
    int pos = firstMax;
    int contMax = 72 - 12; // "      -    \"" is 12 chars -> 60 chars fit through col 72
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

  private static List<String> continuedMoveNumber(String digits, String target) {
    List<String> out = new ArrayList<>();
    int firstMax = 72 - 16; // "           MOVE " is 16 chars
    out.add("           MOVE " + digits.substring(0, Math.min(firstMax, digits.length())));
    int pos = firstMax;
    while (pos < digits.length()) {
      int end = Math.min(digits.length(), pos + 55);
      out.add("      -    " + digits.substring(pos, end));
      pos = end;
    }
    out.add(areaB("    TO " + target + "."));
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
        toks.add("WS-A");
        toks.add("=");
        toks.add("1");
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
        toks.add("WS-A");
        toks.add("=");
        toks.add(count % 2 == 1 ? "0" : "1");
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
        toks.add("WS-A");
        toks.add("=");
        toks.add("1");
        for (int i = 0; i < count; i++) {
          toks.add("OR");
          toks.add("WS-A");
          toks.add("=");
          toks.add("0");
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
        toks.add("=");
        toks.add("1");
        proc.addAll(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
        proc.add(areaB("STOP RUN."));
      }
      default -> throw new IllegalArgumentException("Unknown depth kind: " + kind);
    }
    return programWithData(programId, ws, proc);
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
    return programWithData(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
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
    return programWithData(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
  }

  private static String buildCompoundedParenCondProgram(
      String programId, int parenLevels, int opsPerLevel) {
    List<String> toks = new ArrayList<>(parenLevels * (opsPerLevel * 4 + 2) + 3);
    for (int i = 0; i < parenLevels; i++) {
      toks.add("(");
    }
    toks.add("WS-A");
    toks.add("=");
    toks.add("1");
    for (int level = 0; level < parenLevels; level++) {
      for (int i = 0; i < opsPerLevel; i++) {
        toks.add("OR");
        toks.add("WS-A");
        toks.add("=");
        toks.add("0");
      }
      toks.add(")");
    }
    List<String> proc = new ArrayList<>(wrapTokens("IF", toks, "DISPLAY \"OK\" END-IF."));
    proc.add(areaB("STOP RUN."));
    return programWithData(programId, List.of(areaA("01 WS-A PIC S9(4) VALUE 1.")), proc);
  }
}
