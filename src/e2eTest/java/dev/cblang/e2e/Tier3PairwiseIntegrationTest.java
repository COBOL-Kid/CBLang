package dev.cblang.e2e;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tier 3: Cross-feature pairwise integration tests (P01-P18) exercising non-trivial
 * interactions across all 14 user-facing feature areas (A01-A14).
 */
@Tag("tier3")
class Tier3PairwiseIntegrationTest {

    @Test
    void p01_shortLineStringContinuationCommentMoveAndDisplay(@TempDir Path tmp) {
        String moveLine = areaB("MOVE \"ALPHA");
        assertEquals(22, moveLine.length(), "Line 1 must end at col 22 so 50 spaces pad to col 72");

        Path cbl = writeCobol(tmp, "p01.cbl", programWithData(
                "PAIR-01",
                List.of(
                        areaA("01 WS-LONG PIC X(60)."),
                        areaA("01 WS-SHORT PIC X(8).")
                ),
                List.of(
                        moveLine,
                        comment("Intervening comment inside continued string literal"),
                        cont("\"BETA-\" TO WS-LONG WS-SHORT."),
                        areaB("DISPLAY \"[\" WS-LONG \"]\"."),
                        areaB("DISPLAY \"[\" WS-SHORT \"]\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "[" + "ALPHA" + " ".repeat(50) + "BETA-]\n[ALPHA   ]\n");
    }

    @Test
    void p02_col72WordContinuationDebugSlashCommentAndCompute(@TempDir Path tmp) {
        String computeLine = areaB("COMPUTE" + " ".repeat(47) + "WS-CONT");
        assertEquals(72, computeLine.length(), "Word continuation line must end flush at col 72");

        Path cbl = writeCobol(tmp, "p02.cbl", programWithData(
                "PAIR-02",
                List.of(areaA("01 WS-CONTINUED-TOTAL PIC 9(5)V99 COMP-3 VALUE 0.")),
                List.of(
                        computeLine,
                        debugLine("    DISPLAY \"DEBUG-IGNORED\"."),
                        pageComment("Slash comment between continued word parts"),
                        cont("INUED-TOTAL = 75 / 2."),
                        areaB("DISPLAY WS-CONTINUED-TOTAL."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "00037.50\n");
    }

    @Test
    void p03_comp3PackedDecimalComputeAndCrossScaleIf(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p03.cbl", programWithData(
                "PAIR-03",
                List.of(
                        areaA("01 A-INT PIC 9(4) COMP-3 VALUE 0."),
                        areaA("01 B-DEC PIC 9(4)V99 PACKED-DECIMAL VALUE 0."),
                        areaA("01 C-THIRD PIC 9V99 COMP-3 VALUE 0.")
                ),
                List.of(
                        areaB("COMPUTE A-INT = 10 / 4 * 2."),
                        areaB("COMPUTE B-DEC = 10 / 4 * 2."),
                        areaB("COMPUTE C-THIRD = 1 / 3."),
                        areaB("IF A-INT = B-DEC"),
                        areaB("    DISPLAY \"MATCH:\" A-INT \":\" B-DEC \":\" C-THIRD"),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "MATCH:0005:0005.00:0.33\n");
    }

    @Test
    void p04_decimalAndNegativeDivideRemainderIfEarlyStopRunStandalone(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p04.cbl", programWithData(
                "PAIR-04",
                List.of(
                        areaA("01 QD PIC 9V99."),
                        areaA("01 RD PIC 9V99."),
                        areaA("01 QN PIC S9(2)."),
                        areaA("01 RN PIC S9(2).")
                ),
                List.of(
                        areaB("DIVIDE 10 BY 3 GIVING QD REMAINDER RD."),
                        areaB("DIVIDE -17 BY 5 GIVING QN REMAINDER RN."),
                        areaB("IF RD = 0.01 AND RN = -2"),
                        areaB("    DISPLAY QD \",\" RD \",\" QN \",\" RN"),
                        areaB("    STOP RUN"),
                        areaB("    DISPLAY \"DEAD-INNER\""),
                        areaB("END-IF."),
                        areaB("DISPLAY \"DEAD-OUTER\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "3.33,0.01,-03,-02\n");

        StandaloneResult standalone = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "Pair04");
        assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
        assertEquals("3.33,0.01,-03,-02\n", standalone.javaResult().normalizedStdout());
    }

    @Test
    void p05_binaryCompAliasingUnsignedAbsAndLeftTruncation(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p05.cbl", programWithData(
                "PAIR-05",
                List.of(
                        areaA("01 A PIC 9(3) BINARY VALUE 100."),
                        areaA("01 B PIC 9(3) COMP VALUE 25."),
                        areaA("01 C PIC S9(3) COMP-4 VALUE 25.")
                ),
                List.of(
                        areaB("ADD A TO A C."),
                        areaB("SUBTRACT 400 FROM A."),
                        areaB("MULTIPLY B BY B."),
                        areaB("ADD 1000 TO B."),
                        areaB("SUBTRACT 700 FROM C."),
                        areaB("DISPLAY A \"|\" B \"|\" C."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "200|625|-575\n");
    }

    @Test
    void p06_periodTerminatedNestedIfWithAreaWarningsOnBuildAndRun(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_nested_if.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-NESTED-IF."),
                atCol(12, "DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 A PIC 9 VALUE 0."),
                areaA("01 B PIC 9 VALUE 1."),
                areaA("PROCEDURE DIVISION."),
                atCol(8, "IF A = 1"),
                areaB("    IF B = 1 DISPLAY \"NEVER\"."),
                areaB("DISPLAY \"AFTER-BOTH\"."),
                areaB("STOP RUN.")
        ));

        ProcessResult runRes = runClean(cbl, tmp);
        assertEquals(0, runRes.exitCode(), runRes.stderr());
        assertEquals("AFTER-BOTH\n", runRes.normalizedStdout());
        assertDiagnosticAt(runRes.stderr(), "warn_nested_if.cbl", 3, 12, "warning");
        assertDiagnosticAt(runRes.stderr(), "warn_nested_if.cbl", 8, 8, "warning");
        assertNoFormattedError(runRes.stderr());

        StandaloneResult standalone = buildCompileAndRunStandalone(
                cbl, tmp.resolve("out"), tmp, "WarnNestedIf", false, true
        );
        assertDiagnosticAt(standalone.buildResult().stderr(), "warn_nested_if.cbl", 3, 12, "warning");
        assertDiagnosticAt(standalone.buildResult().stderr(), "warn_nested_if.cbl", 8, 8, "warning");
        assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
        assertEquals("AFTER-BOTH\n", standalone.javaResult().normalizedStdout());
    }

    @Test
    void p07_javaKeywordAndDigitLeadingIdentifiersComputeMoveStandaloneJavac(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p07.cbl", programWithData(
                "JAVA-ID-COMBO",
                List.of(
                        areaA("01 CLASS PIC 9(4) VALUE 10."),
                        areaA("01 FINAL PIC 9(4) VALUE 20."),
                        areaA("01 RETURN PIC 9(4) VALUE 0."),
                        areaA("01 1ST-VAL PIC 9(4) VALUE 5."),
                        areaA("01 2ND-VAL PIC 9(4) VALUE 2."),
                        areaA("01 MAIN PIC X(4) VALUE \"OK\".")
                ),
                List.of(
                        areaB("compute return = class + final + 1st-val + 2nd-val."),
                        areaB("move RETURN to CLASS."),
                        areaB("display main \":\" return \":\" class."),
                        areaB("stop run.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "JavaIdCombo");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("OK  :0037:0037\n", res.javaResult().normalizedStdout());
    }

    @Test
    void p08_comp1Comp2ComputeIfAndDisplayWithNoAdvancing(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p08.cbl", programWithData(
                "PAIR-08",
                List.of(
                        areaA("01 F USAGE COMP-1 VALUE 1.5."),
                        areaA("01 D USAGE COMP-2 VALUE 2.25."),
                        areaA("01 R USAGE COMP-2.")
                ),
                List.of(
                        areaB("COMPUTE R = F * 2 + D * 2."),
                        areaB("IF R > 7 AND F < D"),
                        areaB("    DISPLAY \"F=\" F WITH NO ADVANCING"),
                        areaB("    DISPLAY \"|D=\" R"),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "F=1.5|D=7.5\n");
    }

    @Test
    void p09_zeroIntegerDigitPicArithmeticMoveAndDisplay(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p09.cbl", programWithData(
                "PAIR-09",
                List.of(
                        areaA("01 P-U PIC V9(2) VALUE .10."),
                        areaA("01 P-S PIC SV9(2) VALUE -.25.")
                ),
                List.of(
                        areaB("ADD .20 TO P-U."),
                        areaB("SUBTRACT .35 FROM P-S."),
                        areaB("DISPLAY P-U \",\" P-S."),
                        areaB("MOVE 2.999 TO P-U."),
                        areaB("DISPLAY P-U."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, ".30,-.60\n.99\n");
    }

    @Test
    void p10_mixedCaseSeparatorsEnglishRelopsAndBooleanPrecedence(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p10.cbl", programWithData(
                "PAIR-10",
                List.of(
                        areaA("01 a pic 9(2) value 2."),
                        areaA("01 b pic 9(2) value 5."),
                        areaA("01 c pic 9(2) value 3."),
                        areaA("01 d pic 9(2) value 3."),
                        areaA("01 s pic 9(2) value 0.")
                ),
                List.of(
                        areaB("add a, b; c, d to s."),
                        areaB("if a is greater than b or c is equal to d"),
                        areaB("    display \"C1=PASS;\", s"),
                        areaB("end-if."),
                        areaB("if not a = 9 and b greater than or equal to 5"),
                        areaB("    display \"C2=PASS\""),
                        areaB("end-if."),
                        areaB("if c = 3 or a = 9 and b = 99"),
                        areaB("    display \"C3=PASS\""),
                        areaB("end-if."),
                        areaB("stop run.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "C1=PASS;13\nC2=PASS\nC3=PASS\n");
    }

    @Test
    void p11_pic18LongVsPic19BigDecimalMixedArithmeticIfAndJavaTypes(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p11.cbl", programWithData(
                "PAIR-11",
                List.of(
                        areaA("01 W18 PIC 9(18) VALUE 999999999999999999."),
                        areaA("01 W19 PIC 9(19) VALUE 999999999999999999."),
                        areaA("01 W19B PIC 9(19) VALUE 1000000000000000000.")
                ),
                List.of(
                        areaB("ADD W18 TO W19B."),
                        areaB("IF W18 = W19 AND W19B > W18"),
                        areaB("    DISPLAY W18"),
                        areaB("    DISPLAY W19"),
                        areaB("    DISPLAY W19B"),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "Pair11");
        assertFieldType(res.javaSource(), "w18", "long");
        assertFieldType(res.javaSource(), "w19", "(?:java\\.math\\.)?BigDecimal");
        assertFieldType(res.javaSource(), "w19b", "(?:java\\.math\\.)?BigDecimal");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals(
                "999999999999999999\n0999999999999999999\n1999999999999999999\n",
                res.javaResult().normalizedStdout()
        );
    }

    @Test
    void p12_moveFigurativesRightPaddedStringIfAndDisplayFiguratives(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p12.cbl", programWithData(
                "PAIR-12",
                List.of(
                        areaA("01 TIER PIC X(8) VALUE \"GOLD\"."),
                        areaA("01 CODE-X PIC X(5) VALUE \"XXXXX\"."),
                        areaA("01 NUM-Z PIC 9(4) VALUE 9999."),
                        areaA("01 BLANK-X PIC X(4) VALUE \"TEMP\".")
                ),
                List.of(
                        areaB("MOVE ZEROES TO CODE-X."),
                        areaB("MOVE ZERO TO NUM-Z."),
                        areaB("MOVE SPACES TO BLANK-X."),
                        areaB("IF TIER = \"GOLD\" AND BLANK-X = SPACES"),
                        areaB("    AND CODE-X = \"00000\""),
                        areaB("    DISPLAY \"[\" TIER \"][\" CODE-X \"][\" NUM-Z \"][\""),
                        areaB("        SPACE \"][\" ZERO \"]\""),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "[GOLD    ][00000][0000][ ][0]\n");
    }

    @Test
    void p13_doubledQuotesBackslashLiteralIfAndStandaloneJavac(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p13.cbl", programWithData(
                "PAIR-13",
                List.of(
                        areaA("01 S1 PIC X(12)."),
                        areaA("01 S2 PIC X(10).")
                ),
                List.of(
                        areaB("MOVE \"A\"\"B\\nC\" TO S1."),
                        areaB("MOVE 'IT''S OK' TO S2."),
                        areaB("IF S1 = \"A\"\"B\\nC\" AND S2 = 'IT''S OK'"),
                        areaB("    DISPLAY \"[\" S1 \"]|[\" S2 \"]\""),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "Pair13");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("[A\"B\\nC      ]|[IT'S OK   ]\n", res.javaResult().normalizedStdout());
    }

    @Test
    void p14_hyphenatedSubtractionCobol85PrecedenceAndMultiTargetCompute(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p14.cbl", programWithData(
                "PAIR-14",
                List.of(
                        areaA("01 WS-A-1 PIC S9(3) VALUE 50."),
                        areaA("01 WS-B-1 PIC S9(3) VALUE 12."),
                        areaA("01 T-INT PIC 9(2)."),
                        areaA("01 T-DEC PIC 9(3)V999."),
                        areaA("01 T-POW PIC 9(3)V999.")
                ),
                List.of(
                        areaB("COMPUTE T-INT T-DEC ="),
                        areaB("    (WS-A-1 - WS-B-1) + (-2 ** 2 + 2 ** 3 ** 2) + 32."),
                        areaB("COMPUTE T-POW = 2 ** -3."),
                        areaB("DISPLAY T-INT \"|\" T-DEC \"|\" T-POW."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "38|138.000|000.125\n");
    }

    @Test
    void p15_endIfNestedInsidePeriodTerminatedIfElse(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p15.cbl", programWithData(
                "PAIR-15",
                List.of(
                        areaA("01 A PIC 9 VALUE 1."),
                        areaA("01 B PIC 9 VALUE 0."),
                        areaA("01 TAG PIC X(6) VALUE SPACES.")
                ),
                List.of(
                        areaB("IF A = 1"),
                        areaB("    IF B = 1"),
                        areaB("        MOVE \"B-TRUE\" TO TAG"),
                        areaB("    END-IF"),
                        areaB("    DISPLAY \"OUT-T:\" TAG"),
                        areaB("ELSE"),
                        areaB("    DISPLAY \"NO-ELSE\"."),
                        areaB("IF A = 9"),
                        areaB("    DISPLAY \"NO-THEN\""),
                        areaB("ELSE"),
                        areaB("    IF B = 0"),
                        areaB("        MOVE \"B-OUTF\" TO TAG"),
                        areaB("    END-IF"),
                        areaB("    DISPLAY \"OUT-F:\" TAG."),
                        areaB("DISPLAY \"DONE\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "OUT-T:      \nOUT-F:B-OUTF\nDONE\n");
    }

    @Test
    void p16_reorderedClausesMixedPicAndAllEightUsagesInArithmetic(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "p16.cbl", programWithData(
                "PAIR-16",
                List.of(
                        areaA("01 U1 VALUE 1 PIC 99(2) USAGE DISPLAY."),
                        areaA("77 U2 USAGE COMP VALUE 2 PIC 9(3)."),
                        areaA("01 U3 COMP-4 PIC 9(3) VALUE 3."),
                        areaA("77 U4 VALUE 4 BINARY PIC 9(3)."),
                        areaA("01 U5 VALUE 5.50 COMP-3 PIC S99V9(2)."),
                        areaA("77 U6 PACKED-DECIMAL VALUE 12 PIC 9(3)."),
                        areaA("01 U7 VALUE 0.5 COMP-1."),
                        areaA("77 U8 VALUE 1.25 USAGE IS COMP-2."),
                        areaA("01 SUM-DEC PIC 9(4)V99 COMP-3."),
                        areaA("01 SUM-FLT USAGE COMP-2.")
                ),
                List.of(
                        areaB("ADD U1 U2 U3 U4 U5 U6 GIVING SUM-DEC."),
                        areaB("COMPUTE SUM-FLT = U7 + U8."),
                        areaB("DISPLAY SUM-DEC \"|\" SUM-FLT."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "0027.50|1.75\n");
    }

    @Test
    void p17_crlfCol72TokenAndPeriodWithIdTagsIfDisplay(@TempDir Path tmp) {
        String ifLine = withSeqAndIdAreaB(
                "000600",
                "IF WS-K = 72 DISPLAY \"OK72\"" + " ".repeat(33) + ".",
                "CRLF0006"
        );
        assertEquals(80, ifLine.length());
        assertEquals('.', ifLine.charAt(71));

        String crlfProgram = String.join("\r\n", List.of(
                withSeqAndIdAreaA("000100", "IDENTIFICATION DIVISION.", "CRLF0001"),
                withSeqAndIdAreaA("000200", "PROGRAM-ID. PAIR-17.", "CRLF0002"),
                withSeqAndIdAreaA("000300", "DATA DIVISION.", "CRLF0003"),
                withSeqAndIdAreaA("000400", "WORKING-STORAGE SECTION.", "CRLF0004"),
                withSeqAndIdAreaA("000450", "01 WS-K PIC 9(2) VALUE 72.", "CRLF0045"),
                withSeqAndIdAreaA("000500", "PROCEDURE DIVISION.", "CRLF0005"),
                ifLine,
                withSeqAndIdAreaB("000700", "STOP RUN.", "CRLF0007")
        )) + "\r\n";

        Path cbl = writeCobol(tmp, "p17.cbl", crlfProgram);
        runAndAssertExactStdout(cbl, tmp, "OK72\n");
    }

    @Test
    void p18_runtimeDivideByZeroCleanupAndBuildSemanticErrorZeroJava(@TempDir Path tmp) {
        // Part A: runtime divide-by-zero via cblang run leaves CWD and isolated temp dir completely clean.
        Path divZeroCbl = writeCobol(tmp, "div_zero.cbl", programWithData(
                "PAIR-18-RUN",
                List.of(
                        areaA("01 WS-Z PIC 9 VALUE 0."),
                        areaA("01 WS-Q PIC 9 VALUE 0.")
                ),
                List.of(
                        areaB("DIVIDE 5 BY WS-Z GIVING WS-Q."),
                        areaB("STOP RUN.")
                )
        ));
        ProcessResult runRes = runClean(divZeroCbl, tmp);
        assertNotEquals(0, runRes.exitCode(), "Expected non-zero exit on runtime divide-by-zero");
        assertRuntimeDivideByZeroStderr(runRes.stderr(), "P18 runtime divide-by-zero");

        // Part B: semantic errors on cblang build emit formatted diagnostics and write zero .java files.
        Path badCbl = writeCobol(tmp, "bad.cbl", programWithData(
                "PAIR-18-BAD",
                List.of(areaA("01 WS-F PIC 9(3) USAGE COMP-1.")),
                List.of(
                        areaB("DISPLAY WS-NOPE."),
                        areaB("STOP RUN.")
                )
        ));
        Path outDir = tmp.resolve("out");
        ProcessResult buildRes = build(badCbl, outDir, tmp);
        assertNotEquals(0, buildRes.exitCode(), "Expected non-zero exit on semantic error");
        assertTrue(
                Pattern.compile("(?m)^.*bad\\.cbl:\\d+:\\d+:\\s+error:\\s+.+$")
                        .matcher(buildRes.normalizedStderr())
                        .find(),
                () -> "Expected formatted bad.cbl:<line>:<col>: error: on stderr, got:\n" + buildRes.stderr()
        );
        assertNoUnhandledJavaCrash(buildRes.stderr());
        assertNoJavaFiles(outDir);
    }
}
