package dev.cblang.e2e;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tier 1: Happy-path feature coverage across all 14 user-facing feature areas (A01-A14).
 * 100% opaque-box via the {@code cblang} CLI and standalone JDK {@code javac}/{@code java}.
 */
@Tag("tier1")
class Tier1FeatureCoverageTest {

    // =========================================================================
    // A01: CLI build & Standalone Java Contract (8 cases)
    // =========================================================================

    @Test
    void a01_buildDefaultCwdAndMinimalStandaloneContract(@TempDir Path tmp) throws Exception {
        Path srcDir = tmp.resolve("src");
        Path cwd = tmp.resolve("cwd");
        Files.createDirectories(cwd);

        Path cbl = writeCobol(srcDir, "hello.cbl", minimalProgram(
                "HELLO-WORLD",
                areaB("DISPLAY \"Hello, World!\"."),
                areaB("STOP RUN.")
        ));

        ProcessResult buildRes = buildInCwd(cbl, cwd);
        assertEquals(0, buildRes.exitCode(), buildRes.stderr());
        assertEquals("", buildRes.normalizedStderr());

        Path javaFile = cwd.resolve("HelloWorld.java");
        assertTrue(Files.isRegularFile(javaFile), "Expected HelloWorld.java in CWD");
        String javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
        assertStandaloneJavaContract(javaSource, "HelloWorld", true);

        ProcessResult javacRes = javacStandalone(javaFile, cwd);
        assertEquals(0, javacRes.exitCode(), javacRes.stderr());
        ProcessResult javaRes = javaStandalone("HelloWorld", cwd);
        assertEquals(0, javaRes.exitCode(), javaRes.stderr());
        assertEquals("Hello, World!\n", javaRes.normalizedStdout());
    }

    @Test
    void a01_buildWithOutputDirAfterFile(@TempDir Path tmp) throws Exception {
        Path cwd = tmp.resolve("cwd");
        Path outDir = tmp.resolve("out");
        Files.createDirectories(cwd);
        Files.createDirectories(outDir);

        Path cbl = writeCobol(tmp.resolve("src"), "after.cbl", minimalProgram(
                "OUT-AFTER",
                areaB("DISPLAY \"AFTER-OK\"."),
                areaB("STOP RUN.")
        ));

        ProcessResult buildRes = buildWithOutAfter(cbl, outDir, cwd);
        assertEquals(0, buildRes.exitCode(), buildRes.stderr());
        assertEquals("", buildRes.normalizedStderr());
        assertNoJavaFiles(cwd);

        Path javaFile = outDir.resolve("OutAfter.java");
        assertTrue(Files.isRegularFile(javaFile));
        assertStandaloneJavaContract(Files.readString(javaFile, StandardCharsets.UTF_8), "OutAfter", true);
        ProcessResult javacRes = javacStandalone(javaFile, outDir);
        assertEquals(0, javacRes.exitCode(), javacRes.stderr());
        ProcessResult runRes = javaStandalone("OutAfter", outDir);
        assertEquals(0, runRes.exitCode(), runRes.stderr());
        assertEquals("AFTER-OK\n", runRes.normalizedStdout());
    }

    @Test
    void a01_buildWithOutputDirBeforeFile(@TempDir Path tmp) throws Exception {
        Path cwd = tmp.resolve("cwd");
        Path outDir = tmp.resolve("out");
        Files.createDirectories(cwd);
        Files.createDirectories(outDir);

        Path cbl = writeCobol(tmp.resolve("src"), "before.cbl", minimalProgram(
                "OUT-BEFORE",
                areaB("DISPLAY \"BEFORE-OK\"."),
                areaB("STOP RUN.")
        ));

        ProcessResult buildRes = buildWithOutBefore(cbl, outDir, cwd);
        assertEquals(0, buildRes.exitCode(), buildRes.stderr());
        assertEquals("", buildRes.normalizedStderr());
        assertNoJavaFiles(cwd);

        Path javaFile = outDir.resolve("OutBefore.java");
        assertTrue(Files.isRegularFile(javaFile));
        assertStandaloneJavaContract(Files.readString(javaFile, StandardCharsets.UTF_8), "OutBefore", true);
        ProcessResult javacRes = javacStandalone(javaFile, outDir);
        assertEquals(0, javacRes.exitCode(), javacRes.stderr());
        ProcessResult runRes = javaStandalone("OutBefore", outDir);
        assertEquals(0, runRes.exitCode(), runRes.stderr());
        assertEquals("BEFORE-OK\n", runRes.normalizedStdout());
    }

    @ParameterizedTest(name = "A01 PascalCase PROGRAM-ID {0} -> {1}")
    @CsvSource({
            "HELLO-WORLD, HelloWorld",
            "INVOICE-CALC-V2, InvoiceCalcV2",
            "simple, Simple"
    })
    void a01_pascalCaseClassNaming(String programId, String expectedClass, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "prog.cbl", minimalProgram(
                programId,
                areaB("DISPLAY \"OK\"."),
                areaB("STOP RUN.")
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, expectedClass, true, false);
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("OK\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a01_instanceRunMethodHasNoStaticStateLeak(@TempDir Path tmp) throws Exception {
        Path outDir = tmp.resolve("out");
        Path cbl = writeCobol(tmp, "counter.cbl", programWithData(
                "COUNTER-DEMO",
                List.of(areaA("01 WS-CNT PIC 9(2) VALUE 0.")),
                List.of(
                        areaB("ADD 1 TO WS-CNT."),
                        areaB("DISPLAY WS-CNT."),
                        areaB("STOP RUN.")
                )
        ));

        ProcessResult buildRes = build(cbl, outDir, tmp);
        assertEquals(0, buildRes.exitCode(), buildRes.stderr());
        Path generated = outDir.resolve("CounterDemo.java");
        assertTrue(Files.isRegularFile(generated));
        assertStandaloneJavaContract(Files.readString(generated, StandardCharsets.UTF_8), "CounterDemo", false);

        Path driver = outDir.resolve("Driver.java");
        Files.writeString(driver, """
                public class Driver {
                    public static void main(String[] args) {
                        new CounterDemo().run();
                        new CounterDemo().run();
                    }
                }
                """, StandardCharsets.UTF_8);

        ProcessResult javacRes = exec(
                List.of(resolveJdkTool("javac").toString(), "-encoding", "UTF-8", "-cp", "", "CounterDemo.java", "Driver.java"),
                outDir,
                java.util.Map.of(),
                true,
                DEFAULT_TIMEOUT
        );
        assertEquals(0, javacRes.exitCode(), javacRes.stderr());

        ProcessResult runRes = javaStandalone("Driver", outDir);
        assertEquals(0, runRes.exitCode(), runRes.stderr());
        assertEquals("01\n01\n", runRes.normalizedStdout());
    }

    @Test
    void a01_programWithHelpersRemainsStandaloneJdkOnly(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "helpers.cbl", programWithData(
                "HELPER-CHECK",
                List.of(
                        areaA("01 WS-STR PIC X(5) VALUE \"HI\"."),
                        areaA("01 WS-NUM PIC 9(4) VALUE 42."),
                        areaA("01 WS-DEC PIC 9(2)V99 VALUE 1.25.")
                ),
                List.of(
                        areaB("DISPLAY WS-STR \"|\" WS-NUM \"|\" WS-DEC."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "HelperCheck");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("HI   |0042|01.25\n", res.javaResult().normalizedStdout());
    }

    // =========================================================================
    // A02: CLI run & Temp-Dir Lifecycle (5 cases)
    // =========================================================================

    @Test
    void a02_runBasicProgram(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "run_basic.cbl", minimalProgram(
                "RUN-BASIC",
                areaB("DISPLAY \"Hello from run!\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "Hello from run!\n");
    }

    @Test
    void a02_runMultilineStdoutIsolatedFromStderr(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "run_multi.cbl", minimalProgram(
                "RUN-MULTI",
                areaB("DISPLAY \"LINE-1\"."),
                areaB("DISPLAY \"LINE-2\"."),
                areaB("DISPLAY \"LINE-3\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "LINE-1\nLINE-2\nLINE-3\n");
    }

    @Test
    void a02_runLeavesEmptyWorkingDirectoryUntouched(@TempDir Path tmp) throws Exception {
        Path srcDir = tmp.resolve("src");
        Path emptyCwd = tmp.resolve("empty_cwd");
        Files.createDirectories(emptyCwd);

        Path cbl = writeCobol(srcDir, "cwd_check.cbl", minimalProgram(
                "CWD-CHECK",
                areaB("DISPLAY \"CLEAN-CWD\"."),
                areaB("STOP RUN.")
        ));

        runAndAssertExactStdout(cbl, emptyCwd, "CLEAN-CWD\n");
        try (Stream<Path> entries = Files.list(emptyCwd)) {
            assertEquals(0L, entries.count(), "Expected CWD to remain completely empty after cblang run");
        }
    }

    @Test
    void a02_runCleansExplicitIsolatedTempDir(@TempDir Path tmp) throws Exception {
        Path isolatedTmp = Files.createTempDirectory("cblang-a02-tmp-");
        try {
            Path cbl = writeCobol(tmp, "tmp_check.cbl", minimalProgram(
                    "TMP-CHECK",
                    areaB("DISPLAY \"TMP-OK\"."),
                    areaB("STOP RUN.")
            ));
            ProcessResult res = runWithIsolatedTmp(cbl, tmp, isolatedTmp);
            assertEquals(0, res.exitCode(), res.stderr());
            assertEquals("", res.normalizedStderr());
            assertEquals("TMP-OK\n", res.normalizedStdout());
            try (Stream<Path> remaining = Files.walk(isolatedTmp)) {
                List<Path> leaked = remaining.filter(p -> !p.equals(isolatedTmp)).toList();
                assertTrue(leaked.isEmpty(), () -> "Temp dir was not cleaned up: " + leaked);
            }
        } finally {
            deleteQuietly(isolatedTmp);
        }
    }

    @Test
    void a02_runSequentialSameProgramIdHasNoStaleCollision(@TempDir Path tmp) {
        Path first = writeCobol(tmp, "first.cbl", minimalProgram(
                "SAME-PROG",
                areaB("DISPLAY \"FIRST-RUN\"."),
                areaB("STOP RUN.")
        ));
        Path second = writeCobol(tmp, "second.cbl", minimalProgram(
                "SAME-PROG",
                areaB("DISPLAY \"SECOND-RUN\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(first, tmp, "FIRST-RUN\n");
        runAndAssertExactStdout(second, tmp, "SECOND-RUN\n");
    }

    // =========================================================================
    // A03: Fixed-Format Columns 1-6, 7, 73+ & Continuations (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A03 Fixed-Format: {0}")
    @MethodSource("a03FixedFormatCases")
    void a03_fixedFormatHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a03FixedFormatCases() {
        String col72StrLine1 = areaB("DISPLAY \"ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOP");
        assertEquals(72, col72StrLine1.length(), "A03-5 line 1 must end at exact column 72");

        String col72WordLine1 = areaB("DISPLAY" + " ".repeat(42) + "WS-VERY-LONG");
        assertEquals(72, col72WordLine1.length(), "A03-6 line 1 must end at exact column 72");

        return Stream.of(
                Arguments.of(
                        "seq_nums",
                        lines(
                                "000100 IDENTIFICATION DIVISION.",
                                "ABCDEF PROGRAM-ID. SEQ-DEMO.",
                                "000300 PROCEDURE DIVISION.",
                                "999999     DISPLAY \"SEQ-OK\".",
                                "000500     STOP RUN."
                        ),
                        "SEQ-OK\n"
                ),
                Arguments.of(
                        "id_area_73_80",
                        lines(
                                withSeqAndIdAreaA("000100", "IDENTIFICATION DIVISION.", "ID000001"),
                                withSeqAndIdAreaA("000200", "PROGRAM-ID. ID-AREA.", "TRAIL!@#"),
                                withSeqAndIdAreaA("000300", "PROCEDURE DIVISION.", "00012345"),
                                withSeqAndIdAreaB("000400", "DISPLAY \"ID-OK\".", "IGNORED!"),
                                withSeqAndIdAreaB("000500", "STOP RUN.", "ENDTAG99")
                        ),
                        "ID-OK\n"
                ),
                Arguments.of(
                        "star_and_slash_comments",
                        lines(
                                comment("Leading star comment with @@@ invalid tokens"),
                                areaA("IDENTIFICATION DIVISION."),
                                pageComment("Page-eject slash comment: DISPLAY \"NO\""),
                                areaA("PROGRAM-ID. CMT-DEMO."),
                                areaA("PROCEDURE DIVISION."),
                                comment("DISPLAY \"NOT-EXECUTED\"."),
                                areaB("DISPLAY \"COMMENTS-OK\"."),
                                pageComment("Trailing slash comment"),
                                areaB("STOP RUN.")
                        ),
                        "COMMENTS-OK\n"
                ),
                Arguments.of(
                        "debug_lines_upper_lower",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. DBG-DEMO."),
                                areaA("PROCEDURE DIVISION."),
                                debugLine("    DISPLAY \"DEBUG-UPPER\"."),
                                debugLineLower("    DISPLAY \"DEBUG-LOWER\"."),
                                areaB("DISPLAY \"PROD\"."),
                                areaB("STOP RUN.")
                        ),
                        "PROD\n"
                ),
                Arguments.of(
                        "string_continuation_col72",
                        minimalProgram(
                                "STR-CONT",
                                col72StrLine1,
                                cont("\"QRSTUV\"."),
                                areaB("STOP RUN.")
                        ),
                        "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOPQRSTUV\n"
                ),
                Arguments.of(
                        "word_continuation_col72",
                        programWithData(
                                "WORD-CONT",
                                List.of(areaA("01 WS-VERY-LONG-IDENTIFIER PIC 9(3) VALUE 123.")),
                                List.of(
                                        col72WordLine1,
                                        cont("-IDENTIFIER."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "123\n"
                )
        );
    }

    // =========================================================================
    // A04: Area A (8-11) & Area B (12-72) Diagnostics (5 cases)
    // =========================================================================

    @ParameterizedTest(name = "A04 Clean Area Placement: {0}")
    @MethodSource("a04CleanCases")
    void a04_cleanAreaPlacementZeroWarnings(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a04CleanCases() {
        return Stream.of(
                Arguments.of(
                        "area_a_col8",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. CLEAN-COL8."),
                                areaA("ENVIRONMENT DIVISION."),
                                areaA("DATA DIVISION."),
                                areaA("WORKING-STORAGE SECTION."),
                                areaA("01  WS-A PIC X(3) VALUE \"OK\"."),
                                areaA("77  WS-N PIC 9(2) VALUE 12."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("IF WS-N = 12"),
                                areaB("    IF WS-A = \"OK\""),
                                areaB("        DISPLAY WS-N \"-\" WS-A"),
                                areaB("    END-IF"),
                                areaB("END-IF."),
                                areaB("STOP RUN.")
                        ),
                        "12-OK \n"
                ),
                Arguments.of(
                        "area_a_cols9_to_11",
                        lines(
                                atCol(9, "IDENTIFICATION DIVISION."),
                                atCol(10, "PROGRAM-ID. CLEAN-9-11."),
                                atCol(11, "DATA DIVISION."),
                                atCol(9, "WORKING-STORAGE SECTION."),
                                atCol(10, "01 WS-V PIC 9(2) VALUE 9."),
                                atCol(11, "77 WS-W PIC 9(2) VALUE 11."),
                                atCol(11, "PROCEDURE DIVISION."),
                                atCol(12, "DISPLAY WS-V \"-\" WS-W."),
                                atCol(16, "STOP RUN.")
                        ),
                        "09-11\n"
                ),
                Arguments.of(
                        "multiline_area_b_clauses",
                        programWithData(
                                "MULTI-CLAUSE",
                                List.of(
                                        areaA("01 WS-ITEM"),
                                        atCol(12, "PIC 9(4)"),
                                        atCol(16, "USAGE DISPLAY"),
                                        atCol(14, "VALUE 42.")
                                ),
                                List.of(
                                        areaB("DISPLAY WS-ITEM."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "0042\n"
                ),
                Arguments.of(
                        "level_col8_name_col11_no_false_positive",
                        programWithData(
                                "LEVEL-COL8",
                                List.of(
                                        areaA("01 WS-A PIC 9(2) VALUE 11."),
                                        areaA("77 WS-B PIC X(2) VALUE \"HI\"."),
                                        areaA("01 A PIC 9 VALUE 5.")
                                ),
                                List.of(
                                        areaB("DISPLAY WS-A \"|\" WS-B \"|\" A."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "11|HI|5\n"
                )
        );
    }

    @Test
    void a04_areaViolationEmitsFormattedWarningAndSucceeds(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_fmt.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-FMT."),
                areaA("PROCEDURE DIVISION."),
                areaA("DISPLAY \"WARN-OK\"."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("WARN-OK\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_fmt.cbl", 4, 8, "warning");
        assertNoFormattedError(res.stderr());
    }

    // =========================================================================
    // A05: Lexer: Case-Insensitivity, Identifiers, Literals & Separators (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A05 Lexer: {0}")
    @MethodSource("a05LexerCases")
    void a05_lexerHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a05LexerCases() {
        return Stream.of(
                Arguments.of(
                        "case_insensitivity",
                        lines(
                                areaA("identification division."),
                                areaA("Program-Id. mixed-Case."),
                                areaA("data division."),
                                areaA("Working-Storage Section."),
                                areaA("01 ws-Total pic 9(3) usage binary value 42."),
                                areaA("procedure division."),
                                areaB("display WS-TOTAL."),
                                areaB("stop run.")
                        ),
                        "042\n"
                ),
                Arguments.of(
                        "hyphenated_ids_with_digits",
                        programWithData(
                                "HYPHEN-IDS",
                                List.of(
                                        areaA("01 WS-TOTAL-AMT PIC 9(3) VALUE 10."),
                                        areaA("01 WS-A-1 PIC 9(3) VALUE 20."),
                                        areaA("01 A1-B2-C3 PIC 9(3) VALUE 0.")
                                ),
                                List.of(
                                        areaB("ADD WS-TOTAL-AMT WS-A-1 GIVING A1-B2-C3."),
                                        areaB("DISPLAY WS-TOTAL-AMT \"|\" WS-A-1 \"|\" A1-B2-C3."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "010|020|030\n"
                ),
                Arguments.of(
                        "single_and_double_strings",
                        minimalProgram(
                                "QUOTES-DEMO",
                                areaB("DISPLAY \"DOUBLE\" '|' 'SINGLE'."),
                                areaB("STOP RUN.")
                        ),
                        "DOUBLE|SINGLE\n"
                ),
                Arguments.of(
                        "doubled_quote_escaping",
                        minimalProgram(
                                "ESC-QUOTES",
                                areaB("DISPLAY \"He said \"\"hi\"\"\"."),
                                areaB("DISPLAY 'It''s ok'."),
                                areaB("STOP RUN.")
                        ),
                        "He said \"hi\"\nIt's ok\n"
                ),
                Arguments.of(
                        "numeric_literals",
                        programWithData(
                                "NUM-LITS",
                                List.of(
                                        areaA("01 WS-POS PIC S9(2) VALUE +15."),
                                        areaA("01 WS-HALF PIC 9V9 VALUE .5."),
                                        areaA("01 WS-NEG PIC S9(2)V9 VALUE -0.5.")
                                ),
                                List.of(
                                        areaB("DISPLAY 42 \"|\" -3.14 \"|\" WS-POS \"|\" WS-HALF \"|\" WS-NEG."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "42|-3.14|15|0.5|-00.5\n"
                ),
                Arguments.of(
                        "comma_semicolon_separators",
                        programWithData(
                                "SEP-DEMO",
                                List.of(areaA("01 WS-SUM PIC 9(3) VALUE 0.")),
                                List.of(
                                        areaB("ADD 10, 20; 30 TO WS-SUM."),
                                        areaB("DISPLAY \"A\", WS-SUM; \"Z\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "A060Z\n"
                )
        );
    }

    // =========================================================================
    // A06: Program Structure & Optional Divisions (5 cases)
    // =========================================================================

    @ParameterizedTest(name = "A06 Program Structure: {0}")
    @MethodSource("a06StructureCases")
    void a06_programStructureHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a06StructureCases() {
        return Stream.of(
                Arguments.of(
                        "minimal_id_proc",
                        minimalProgram(
                                "MIN-PROG",
                                areaB("DISPLAY \"MINIMAL\"."),
                                areaB("STOP RUN.")
                        ),
                        "MINIMAL\n"
                ),
                Arguments.of(
                        "with_empty_env",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. ENV-ONLY."),
                                areaA("ENVIRONMENT DIVISION."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("DISPLAY \"WITH-ENV\"."),
                                areaB("STOP RUN.")
                        ),
                        "WITH-ENV\n"
                ),
                Arguments.of(
                        "with_data_ws",
                        programWithData(
                                "DATA-WS",
                                List.of(areaA("01 WS-MSG PIC X(7) VALUE \"DATA-OK\".")),
                                List.of(
                                        areaB("DISPLAY WS-MSG."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "DATA-OK\n"
                ),
                Arguments.of(
                        "all_four_divisions",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. ALL-FOUR."),
                                areaA("ENVIRONMENT DIVISION."),
                                areaA("DATA DIVISION."),
                                areaA("WORKING-STORAGE SECTION."),
                                areaA("01 WS-FLAG PIC X(8) VALUE \"ALL-FOUR\"."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("DISPLAY WS-FLAG."),
                                areaB("STOP RUN.")
                        ),
                        "ALL-FOUR\n"
                )
        );
    }

    @Test
    void a06_multiHyphenProgramIdStandalone(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "order_proc.cbl", minimalProgram(
                "ORDER-LINE-PROCESSOR",
                areaB("DISPLAY \"PROC-OK\"."),
                areaB("STOP RUN.")
        ));
        StandaloneResult res = buildCompileAndRunStandalone(
                cbl, tmp.resolve("out"), tmp, "OrderLineProcessor", true, false
        );
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("PROC-OK\n", res.javaResult().normalizedStdout());
    }

    // =========================================================================
    // A07: WORKING-STORAGE Data Items (01/77), PIC, USAGE, VALUE & Type Mapping (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A07 Data Definitions: {0}")
    @MethodSource("a07DataDefinitionCases")
    void a07_dataDefinitionsAndValues(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a07DataDefinitionCases() {
        return Stream.of(
                Arguments.of(
                        "pic_repeated_paren_mixed",
                        programWithData(
                                "PIC-FORMS",
                                List.of(
                                        areaA("01 WS-REP-NUM PIC 999 VALUE 7."),
                                        areaA("01 WS-REP-ALNUM PIC XXX VALUE \"HI\"."),
                                        areaA("01 WS-REP-ALPHA PIC AAA VALUE \"AB\"."),
                                        areaA("01 WS-REP-DEC PIC S999V99 VALUE -12.5."),
                                        areaA("77 WS-PAR-NUM PICTURE IS 9(4) VALUE IS 42."),
                                        areaA("77 WS-MIX-DEC PIC 9(3)V99 VALUE 5.25."),
                                        areaA("77 WS-MIX-REP PIC 99(3) VALUE 45.")
                                ),
                                List.of(
                                        areaB("DISPLAY WS-REP-NUM \"|\" WS-REP-ALNUM \"|\" WS-REP-ALPHA"),
                                        areaB("    \"|\" WS-REP-DEC \"|\" WS-PAR-NUM \"|\" WS-MIX-DEC"),
                                        areaB("    \"|\" WS-MIX-REP."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "007|HI |AB |-012.50|0042|005.25|0045\n"
                ),
                Arguments.of(
                        "all_eight_usages",
                        programWithData(
                                "ALL-USAGES",
                                List.of(
                                        areaA("01 U-DISP PIC 9(3) USAGE DISPLAY VALUE 1."),
                                        areaA("01 U-COMP PIC 9(3) USAGE IS COMP VALUE 2."),
                                        areaA("01 U-COMP4 PIC 9(3) COMP-4 VALUE 3."),
                                        areaA("01 U-BIN PIC S9(3) BINARY VALUE -4."),
                                        areaA("01 U-COMP3 PIC 9(3)V99 COMP-3 VALUE 5.5."),
                                        areaA("01 U-PACK PIC 9(3) USAGE IS PACKED-DECIMAL VALUE 6."),
                                        areaA("01 U-FLT USAGE COMP-1 VALUE 1.5."),
                                        areaA("01 U-DBL USAGE IS COMP-2 VALUE -2.25.")
                                ),
                                List.of(
                                        areaB("DISPLAY U-DISP \"|\" U-COMP \"|\" U-COMP4 \"|\" U-BIN"),
                                        areaB("    \"|\" U-COMP3 \"|\" U-PACK \"|\" U-FLT \"|\" U-DBL."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "001|002|003|-004|005.50|006|1.5|-2.25\n"
                ),
                Arguments.of(
                        "clauses_any_order",
                        programWithData(
                                "CLAUSE-ORDER",
                                List.of(
                                        areaA("01 C-ORD1 VALUE 12 USAGE COMP PIC 9(3)."),
                                        areaA("01 C-ORD2 USAGE BINARY VALUE 34 PIC 9(3)."),
                                        areaA("01 C-ORD3 VALUE 5.5 PIC 9(2)V9 COMP-3."),
                                        areaA("01 C-ORD4 VALUE 0.5 COMP-1."),
                                        areaA("01 C-ORD5 VALUE \"HI\" PIC X(4) USAGE DISPLAY.")
                                ),
                                List.of(
                                        areaB("DISPLAY C-ORD1 \"|\" C-ORD2 \"|\" C-ORD3 \"|\""),
                                        areaB("    C-ORD4 \"|\" C-ORD5."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "012|034|05.5|0.5|HI  \n"
                ),
                Arguments.of(
                        "figuratives_and_defaults",
                        programWithData(
                                "FIG-DEFAULTS",
                                List.of(
                                        areaA("01 F-SPC PIC X(3) VALUE SPACE."),
                                        areaA("01 F-SPCS PIC A(4) VALUE SPACES."),
                                        areaA("01 F-Z1 PIC 9(3) VALUE ZERO."),
                                        areaA("01 F-Z2 PIC 9(2)V99 VALUE ZEROS."),
                                        areaA("01 F-Z3 PIC 9(3) COMP-3 VALUE ZEROES."),
                                        areaA("01 D-STR PIC X(2)."),
                                        areaA("01 D-NUM PIC 9(2).")
                                ),
                                List.of(
                                        areaB("DISPLAY \"[\" F-SPC \"][\" F-SPCS \"][\" F-Z1 \"][\""),
                                        areaB("    F-Z2 \"][\" F-Z3 \"][\" D-STR \"][\" D-NUM \"]\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "[   ][    ][000][00.00][000][  ][00]\n"
                )
        );
    }

    @Test
    void a07_emittedJavaTypeMappingMatchesSpec(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "type_map.cbl", programWithData(
                "TYPE-MAP-CHECK",
                List.of(
                        areaA("01 WS-TEXT PIC X(10) VALUE \"HELLO\"."),
                        areaA("01 WS-INT PIC 9(9) VALUE 100."),
                        areaA("01 WS-DEC PIC 9(5)V99 VALUE 12.34."),
                        areaA("01 WS-PACKED PIC 9(4) USAGE COMP-3 VALUE 56."),
                        areaA("01 WS-HUGE PIC 9(19) VALUE 1234567890123456789."),
                        areaA("01 WS-FLT USAGE COMP-1 VALUE 2.5."),
                        areaA("01 WS-DBL USAGE COMP-2 VALUE 12.25.")
                ),
                List.of(
                        areaB("DISPLAY WS-TEXT \"|\" WS-INT \"|\" WS-DEC \"|\" WS-PACKED"),
                        areaB("    \"|\" WS-HUGE \"|\" WS-FLT \"|\" WS-DBL."),
                        areaB("STOP RUN.")
                )
        ));

        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "TypeMapCheck");
        assertFieldType(res.javaSource(), "wsText", "(?:java\\.lang\\.)?String");
        assertFieldType(res.javaSource(), "wsInt", "long");
        assertFieldType(res.javaSource(), "wsDec", "(?:java\\.math\\.)?BigDecimal");
        assertFieldType(res.javaSource(), "wsPacked", "(?:java\\.math\\.)?BigDecimal");
        assertFieldType(res.javaSource(), "wsHuge", "(?:java\\.math\\.)?BigDecimal");
        assertFieldType(res.javaSource(), "wsFlt", "float");
        assertFieldType(res.javaSource(), "wsDbl", "double");

        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals(
                "HELLO     |000000100|00012.34|0056|1234567890123456789|2.5|12.25\n",
                res.javaResult().normalizedStdout()
        );
    }

    @Test
    void a07_pic9Of18MapsToLong(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "long18.cbl", programWithData(
                "LONG-LIMIT",
                List.of(areaA("01 WS-MAX18 PIC 9(18) VALUE 999999999999999999.")),
                List.of(
                        areaB("DISPLAY WS-MAX18."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "LongLimit");
        assertFieldType(res.javaSource(), "wsMax18", "long");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("999999999999999999\n", res.javaResult().normalizedStdout());
    }

    // =========================================================================
    // A08: DISPLAY Formatting & WITH NO ADVANCING (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A08 DISPLAY: {0}")
    @MethodSource("a08DisplayCases")
    void a08_displayFormattingHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a08DisplayCases() {
        return Stream.of(
                Arguments.of(
                        "direct_concat",
                        minimalProgram(
                                "DISP-CONCAT",
                                areaB("DISPLAY \"A\" \"B\" 123 \"C\"."),
                                areaB("STOP RUN.")
                        ),
                        "AB123C\n"
                ),
                Arguments.of(
                        "with_no_advancing_chaining",
                        minimalProgram(
                                "DISP-NO-ADV",
                                areaB("DISPLAY \"PART1-\" WITH NO ADVANCING."),
                                areaB("DISPLAY \"PART2-\" WITH NO ADVANCING."),
                                areaB("DISPLAY \"END\" WITH NO ADVANCING."),
                                areaB("STOP RUN.")
                        ),
                        "PART1-PART2-END"
                ),
                Arguments.of(
                        "alphanumeric_trailing_spaces",
                        programWithData(
                                "DISP-SPACES",
                                List.of(
                                        areaA("01 WS-X PIC X(6) VALUE \"HI\"."),
                                        areaA("01 WS-A PIC A(5) VALUE \"AB\".")
                                ),
                                List.of(
                                        areaB("DISPLAY \"[\" WS-X \"][\" WS-A \"]\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "[HI    ][AB   ]\n"
                ),
                Arguments.of(
                        "integer_zero_padding_and_sign",
                        programWithData(
                                "DISP-INT",
                                List.of(
                                        areaA("01 U-VAL PIC 9(4) VALUE 42."),
                                        areaA("01 U-ZERO PIC 9(4) VALUE 0."),
                                        areaA("01 S-POS PIC S9(4) VALUE 42."),
                                        areaA("01 S-ZERO PIC S9(4) VALUE 0."),
                                        areaA("01 S-NEG PIC S9(4) VALUE -42.")
                                ),
                                List.of(
                                        areaB("DISPLAY U-VAL \"|\" U-ZERO \"|\" S-POS \"|\""),
                                        areaB("    S-ZERO \"|\" S-NEG."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "0042|0000|0042|0000|-0042\n"
                ),
                Arguments.of(
                        "fixed_point_decimals",
                        programWithData(
                                "DISP-DEC",
                                List.of(
                                        areaA("01 D-POS PIC 9(3)V99 VALUE 12.34."),
                                        areaA("01 D-NEG PIC S9(3)V99 VALUE -12.34."),
                                        areaA("01 D-FRAC PIC V9(2) VALUE .25.")
                                ),
                                List.of(
                                        areaB("DISPLAY D-POS \"|\" D-NEG \"|\" D-FRAC."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "012.34|-012.34|.25\n"
                ),
                Arguments.of(
                        "comp1_comp2_literals_figuratives",
                        programWithData(
                                "DISP-MISC",
                                List.of(
                                        areaA("01 F-V USAGE COMP-1 VALUE 1.5."),
                                        areaA("01 D-V USAGE COMP-2 VALUE -3.75.")
                                ),
                                List.of(
                                        areaB("DISPLAY F-V \"|\" D-V \"|\" 42 \"|\" -3.14 \"|\""),
                                        areaB("    SPACE \"|\" SPACES \"|\" ZERO \"|\" ZEROES."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "1.5|-3.75|42|-3.14| | |0|0\n"
                )
        );
    }

    // =========================================================================
    // A09: MOVE, Padding, Truncation & Sign Rules (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A09 MOVE: {0}")
    @MethodSource("a09MoveCases")
    void a09_moveHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a09MoveCases() {
        return Stream.of(
                Arguments.of(
                        "string_pad_and_truncate",
                        programWithData(
                                "MOVE-STR",
                                List.of(
                                        areaA("01 S-PAD PIC X(6)."),
                                        areaA("01 S-TRUNC PIC X(4)."),
                                        areaA("01 A-PAD PIC A(5).")
                                ),
                                List.of(
                                        areaB("MOVE \"CAT\" TO S-PAD."),
                                        areaB("MOVE \"ABCDEFGH\" TO S-TRUNC."),
                                        areaB("MOVE \"GO\" TO A-PAD."),
                                        areaB("DISPLAY \"[\" S-PAD \"][\" S-TRUNC \"][\" A-PAD \"]\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "[CAT   ][ABCD][GO   ]\n"
                ),
                Arguments.of(
                        "numeric_int_and_decimal",
                        programWithData(
                                "MOVE-NUM",
                                List.of(
                                        areaA("01 N-INT PIC 9(4)."),
                                        areaA("01 N-DEC PIC S9(3)V99.")
                                ),
                                List.of(
                                        areaB("MOVE 73 TO N-INT."),
                                        areaB("MOVE -12.5 TO N-DEC."),
                                        areaB("DISPLAY N-INT \"|\" N-DEC."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "0073|-012.50\n"
                ),
                Arguments.of(
                        "multi_target",
                        programWithData(
                                "MOVE-MULTI",
                                List.of(
                                        areaA("01 T1 PIC 9(3)."),
                                        areaA("01 T2 PIC 9(4)."),
                                        areaA("01 S1 PIC X(4)."),
                                        areaA("01 S2 PIC X(2).")
                                ),
                                List.of(
                                        areaB("MOVE 25 TO T1 T2."),
                                        areaB("MOVE \"HELLO\" TO S1 S2."),
                                        areaB("DISPLAY T1 \"|\" T2 \"|[\" S1 \"][\" S2 \"]\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "025|0025|[HELL][HE]\n"
                ),
                Arguments.of(
                        "figuratives",
                        programWithData(
                                "MOVE-FIG",
                                List.of(
                                        areaA("01 S-A PIC X(4) VALUE \"ABCD\"."),
                                        areaA("01 S-B PIC X(5) VALUE \"XXXXX\"."),
                                        areaA("01 N-A PIC 9(3) VALUE 123.")
                                ),
                                List.of(
                                        areaB("MOVE SPACES TO S-A."),
                                        areaB("MOVE ZEROES TO S-B."),
                                        areaB("MOVE ZERO TO N-A."),
                                        areaB("DISPLAY \"[\" S-A \"][\" S-B \"][\" N-A \"]\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "[    ][00000][000]\n"
                ),
                Arguments.of(
                        "cross_usage",
                        programWithData(
                                "MOVE-USAGE",
                                List.of(
                                        areaA("01 U-C3 PIC S9(3)V99 COMP-3 VALUE 12.50."),
                                        areaA("01 U-D USAGE COMP-2."),
                                        areaA("01 U-F USAGE COMP-1."),
                                        areaA("01 U-DISP PIC 9(3)V99.")
                                ),
                                List.of(
                                        areaB("MOVE U-C3 TO U-D U-F U-DISP."),
                                        areaB("DISPLAY U-D \"|\" U-F \"|\" U-DISP."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "12.5|12.5|012.50\n"
                ),
                Arguments.of(
                        "numeric_truncation",
                        programWithData(
                                "MOVE-TRUNC",
                                List.of(
                                        areaA("01 N-U PIC 9(3)."),
                                        areaA("01 N-D PIC 9(2)V99.")
                                ),
                                List.of(
                                        areaB("MOVE 12345 TO N-U."),
                                        areaB("MOVE 1.999 TO N-D."),
                                        areaB("DISPLAY N-U \"|\" N-D."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "345|01.99\n"
                )
        );
    }

    // =========================================================================
    // A10: ADD, SUBTRACT, MULTIPLY (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A10 Arithmetic: {0}")
    @MethodSource("a10ArithmeticCases")
    void a10_addSubtractMultiplyHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a10ArithmeticCases() {
        return Stream.of(
                Arguments.of(
                        "add_multi_to_multi",
                        programWithData(
                                "ADD-MULTI",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 10."),
                                        areaA("01 B PIC 9(3) VALUE 20.")
                                ),
                                List.of(
                                        areaB("ADD 5 15 TO A B."),
                                        areaB("DISPLAY A \"|\" B."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "030|040\n"
                ),
                Arguments.of(
                        "add_giving_with_and_without_to",
                        programWithData(
                                "ADD-GIVING",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 10."),
                                        areaA("01 B PIC 9(3) VALUE 25."),
                                        areaA("01 R1 PIC 9(3)."),
                                        areaA("01 R2 PIC 9(3)."),
                                        areaA("01 R3 PIC 9(3).")
                                ),
                                List.of(
                                        areaB("ADD A B GIVING R1."),
                                        areaB("ADD 5 A TO B GIVING R2 R3."),
                                        areaB("DISPLAY R1 \"|\" R2 \"|\" R3 \"|\" B."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "035|040|040|025\n"
                ),
                Arguments.of(
                        "subtract_multi_from_multi",
                        programWithData(
                                "SUB-MULTI",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 100."),
                                        areaA("01 B PIC 9(3) VALUE 50.")
                                ),
                                List.of(
                                        areaB("SUBTRACT 10 15 FROM A B."),
                                        areaB("DISPLAY A \"|\" B."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "075|025\n"
                ),
                Arguments.of(
                        "subtract_giving",
                        programWithData(
                                "SUB-GIVING",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 100."),
                                        areaA("01 R1 PIC 9(3)."),
                                        areaA("01 R2 PIC 9(3).")
                                ),
                                List.of(
                                        areaB("SUBTRACT 20 5 FROM A GIVING R1 R2."),
                                        areaB("DISPLAY A \"|\" R1 \"|\" R2."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "100|075|075\n"
                ),
                Arguments.of(
                        "multiply_inplace_and_giving",
                        programWithData(
                                "MUL-DEMO",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 4."),
                                        areaA("01 B PIC 9(3) VALUE 7."),
                                        areaA("01 C PIC 9(3).")
                                ),
                                List.of(
                                        areaB("MULTIPLY 3 BY A B."),
                                        areaB("MULTIPLY A BY B GIVING C."),
                                        areaB("DISPLAY A \"|\" B \"|\" C."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "012|021|252\n"
                ),
                Arguments.of(
                        "decimal_comp3_chain",
                        programWithData(
                                "COMP3-MATH",
                                List.of(
                                        areaA("01 P1 PIC S9(4)V99 COMP-3 VALUE 10.25."),
                                        areaA("01 P2 PIC S9(4)V99 COMP-3 VALUE 2.50."),
                                        areaA("01 RES PIC S9(4)V99 COMP-3.")
                                ),
                                List.of(
                                        areaB("ADD P1 TO P2 GIVING RES."),
                                        areaB("MULTIPLY P2 BY RES."),
                                        areaB("SUBTRACT 50.00 FROM RES."),
                                        areaB("DISPLAY RES."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "-0018.13\n"
                )
        );
    }

    // =========================================================================
    // A11: DIVIDE & REMAINDER (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A11 DIVIDE: {0}")
    @MethodSource("a11DivideCases")
    void a11_divideHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a11DivideCases() {
        return Stream.of(
                Arguments.of(
                        "divide_into_multi",
                        programWithData(
                                "DIV-INTO",
                                List.of(
                                        areaA("01 A PIC 9(3) VALUE 40."),
                                        areaA("01 B PIC 9(3) VALUE 25.")
                                ),
                                List.of(
                                        areaB("DIVIDE 5 INTO A B."),
                                        areaB("DISPLAY A \"|\" B."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "008|005\n"
                ),
                Arguments.of(
                        "divide_into_giving",
                        programWithData(
                                "DIV-INTO-GIV",
                                List.of(
                                        areaA("01 D PIC 9(3) VALUE 50."),
                                        areaA("01 Q1 PIC 9(3)."),
                                        areaA("01 Q2 PIC 9(3).")
                                ),
                                List.of(
                                        areaB("DIVIDE 4 INTO D GIVING Q1 Q2."),
                                        areaB("DISPLAY D \"|\" Q1 \"|\" Q2."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "050|012|012\n"
                ),
                Arguments.of(
                        "divide_by_giving",
                        programWithData(
                                "DIV-BY-GIV",
                                List.of(
                                        areaA("01 Q1 PIC 9(3)."),
                                        areaA("01 Q2 PIC 9(3).")
                                ),
                                List.of(
                                        areaB("DIVIDE 100 BY 7 GIVING Q1 Q2."),
                                        areaB("DISPLAY Q1 \"|\" Q2."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "014|014\n"
                ),
                Arguments.of(
                        "divide_by_giving_remainder_int",
                        programWithData(
                                "DIV-BY-REM",
                                List.of(
                                        areaA("01 Q PIC 9(2)."),
                                        areaA("01 R PIC 9(2).")
                                ),
                                List.of(
                                        areaB("DIVIDE 17 BY 5 GIVING Q REMAINDER R."),
                                        areaB("DISPLAY Q \"|\" R."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "03|02\n"
                ),
                Arguments.of(
                        "divide_into_giving_remainder_int",
                        programWithData(
                                "DIV-INTO-REM",
                                List.of(
                                        areaA("01 Q PIC 9(2)."),
                                        areaA("01 R PIC 9(2).")
                                ),
                                List.of(
                                        areaB("DIVIDE 5 INTO 17 GIVING Q REMAINDER R."),
                                        areaB("DISPLAY Q \"|\" R."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "03|02\n"
                ),
                Arguments.of(
                        "divide_decimal_giving_remainder",
                        programWithData(
                                "DIV-DEC-REM",
                                List.of(
                                        areaA("01 Q PIC 9(2)V99."),
                                        areaA("01 R PIC 9(2)V99.")
                                ),
                                List.of(
                                        areaB("DIVIDE 10 BY 3 GIVING Q REMAINDER R."),
                                        areaB("DISPLAY Q \"|\" R."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "03.33|00.01\n"
                )
        );
    }

    // =========================================================================
    // A12: COMPUTE Expressions, Precedence & Precision (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A12 COMPUTE: {0}")
    @MethodSource("a12ComputeCases")
    void a12_computeHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a12ComputeCases() {
        return Stream.of(
                Arguments.of(
                        "basic_ops_and_precedence",
                        programWithData(
                                "CMP-BASIC",
                                List.of(
                                        areaA("01 R1 PIC S9(4)."),
                                        areaA("01 R2 PIC S9(4).")
                                ),
                                List.of(
                                        areaB("COMPUTE R1 = 2 + 3 * 4 - 6 / 2."),
                                        areaB("COMPUTE R2 = 2 ** 10."),
                                        areaB("DISPLAY R1 \"|\" R2."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "0011|1024\n"
                ),
                Arguments.of(
                        "unary_and_power_precedence",
                        programWithData(
                                "CMP-UNARY",
                                List.of(
                                        areaA("01 A PIC S9(3) VALUE 5."),
                                        areaA("01 R1 PIC S9(3)."),
                                        areaA("01 R2 PIC S9(3)."),
                                        areaA("01 R3 PIC S9(3).")
                                ),
                                List.of(
                                        areaB("COMPUTE R1 = -A + 10."),
                                        areaB("COMPUTE R2 = +A * 2."),
                                        areaB("COMPUTE R3 = -2 ** 2."),
                                        areaB("DISPLAY R1 \"|\" R2 \"|\" R3."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "005|010|004\n"
                ),
                Arguments.of(
                        "nested_parentheses",
                        programWithData(
                                "CMP-PARENS",
                                List.of(areaA("01 R PIC S9(4).")),
                                List.of(
                                        areaB("COMPUTE R = ((2 + 3) * (4 + 6)) / (2 + 3)."),
                                        areaB("DISPLAY R."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "0010\n"
                ),
                Arguments.of(
                        "multi_target_compute",
                        programWithData(
                                "CMP-MULTI",
                                List.of(
                                        areaA("01 T1 PIC 9(3)."),
                                        areaA("01 T2 PIC 9(2)V99.")
                                ),
                                List.of(
                                        areaB("COMPUTE T1 T2 = 15 / 2."),
                                        areaB("DISPLAY T1 \"|\" T2."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "007|07.50\n"
                ),
                Arguments.of(
                        "decimal_intermediate_division",
                        programWithData(
                                "CMP-DEC",
                                List.of(
                                        areaA("01 N PIC 9(2)."),
                                        areaA("01 D PIC 9(2)V99 COMP-3.")
                                ),
                                List.of(
                                        areaB("COMPUTE N = 10 / 4 * 2."),
                                        areaB("COMPUTE D = 10 / 4."),
                                        areaB("DISPLAY N \"|\" D."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "05|02.50\n"
                ),
                Arguments.of(
                        "comp1_comp2_floating_compute",
                        programWithData(
                                "CMP-FLOAT",
                                List.of(
                                        areaA("01 F USAGE COMP-1 VALUE 1.5."),
                                        areaA("01 D USAGE COMP-2 VALUE 2.25."),
                                        areaA("01 RES USAGE COMP-2.")
                                ),
                                List.of(
                                        areaB("COMPUTE RES = F * 2 + D."),
                                        areaB("DISPLAY RES."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "5.25\n"
                )
        );
    }

    // =========================================================================
    // A13: IF/ELSE/END-IF, Period-Terminated IF & Conditions (6 cases)
    // =========================================================================

    @ParameterizedTest(name = "A13 IF/Conditions: {0}")
    @MethodSource("a13ConditionalCases")
    void a13_conditionalHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a13ConditionalCases() {
        return Stream.of(
                Arguments.of(
                        "if_then_else_endif",
                        programWithData(
                                "IF-STRUCT",
                                List.of(areaA("01 X PIC 9(2) VALUE 10.")),
                                List.of(
                                        areaB("IF X = 10 THEN"),
                                        areaB("    DISPLAY \"EQ\""),
                                        areaB("ELSE"),
                                        areaB("    DISPLAY \"NE\""),
                                        areaB("END-IF."),
                                        areaB("IF X = 5"),
                                        areaB("    DISPLAY \"BAD\""),
                                        areaB("ELSE"),
                                        areaB("    DISPLAY \"ELSE-OK\""),
                                        areaB("END-IF."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "EQ\nELSE-OK\n"
                ),
                Arguments.of(
                        "period_terminated_if_else",
                        programWithData(
                                "IF-PERIOD",
                                List.of(areaA("01 X PIC 9(2) VALUE 7.")),
                                List.of(
                                        areaB("IF X > 5"),
                                        areaB("    DISPLAY \"GT\""),
                                        areaB("ELSE"),
                                        areaB("    DISPLAY \"LE\"."),
                                        areaB("DISPLAY \"AFTER\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "GT\nAFTER\n"
                ),
                Arguments.of(
                        "nested_endif",
                        programWithData(
                                "IF-NESTED",
                                List.of(
                                        areaA("01 A PIC 9(2) VALUE 5."),
                                        areaA("01 B PIC 9(2) VALUE 10.")
                                ),
                                List.of(
                                        areaB("IF A = 5"),
                                        areaB("    IF B = 10"),
                                        areaB("        DISPLAY \"BOTH\""),
                                        areaB("    ELSE"),
                                        areaB("        DISPLAY \"NO\""),
                                        areaB("    END-IF"),
                                        areaB("END-IF."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "BOTH\n"
                ),
                Arguments.of(
                        "symbolic_relops",
                        programWithData(
                                "SYM-RELOPS",
                                List.of(
                                        areaA("01 A PIC 9(2) VALUE 5."),
                                        areaA("01 B PIC 9(2) VALUE 8.")
                                ),
                                List.of(
                                        areaB("IF A = 5 DISPLAY \"EQ|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A < B DISPLAY \"LT|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF B > A DISPLAY \"GT|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF B >= A DISPLAY \"GE1|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A >= 5 DISPLAY \"GE2|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A <= B DISPLAY \"LE1|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A <= 5 DISPLAY \"LE2\" END-IF."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "EQ|LT|GT|GE1|GE2|LE1|LE2\n"
                ),
                Arguments.of(
                        "english_relops",
                        programWithData(
                                "ENG-RELOPS",
                                List.of(
                                        areaA("01 A PIC 9(2) VALUE 5."),
                                        areaA("01 B PIC 9(2) VALUE 8.")
                                ),
                                List.of(
                                        areaB("IF A IS EQUAL TO 5 DISPLAY \"E1|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A NOT EQUAL B DISPLAY \"E2|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF B IS GREATER THAN A"),
                                        areaB("    DISPLAY \"E3|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A LESS B DISPLAY \"E4|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF B GREATER THAN OR EQUAL TO 8"),
                                        areaB("    DISPLAY \"E5|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A IS LESS OR EQUAL 5"),
                                        areaB("    DISPLAY \"E6|\" WITH NO ADVANCING END-IF."),
                                        areaB("IF A IS NOT GREATER THAN B DISPLAY \"E7\" END-IF."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "E1|E2|E3|E4|E5|E6|E7\n"
                ),
                Arguments.of(
                        "boolean_not_and_or_parens",
                        programWithData(
                                "BOOL-OPS",
                                List.of(
                                        areaA("01 A PIC 9(2) VALUE 5."),
                                        areaA("01 B PIC 9(2) VALUE 10.")
                                ),
                                List.of(
                                        areaB("IF NOT (A = 1) AND (B = 10 OR A = 99)"),
                                        areaB("    DISPLAY \"BOOL-OK\""),
                                        areaB("END-IF."),
                                        areaB("IF NOT A = 5 OR B = 10"),
                                        areaB("    DISPLAY \"OR-OK\""),
                                        areaB("END-IF."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "BOOL-OK\nOR-OK\n"
                )
        );
    }

    // =========================================================================
    // A14: STOP RUN (5 cases)
    // =========================================================================

    @ParameterizedTest(name = "A14 STOP RUN: {0}")
    @MethodSource("a14StopRunCases")
    void a14_stopRunHappyPaths(String name, String source, String expectedStdout, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, name + ".cbl", source);
        runAndAssertExactStdout(cbl, tmp, expectedStdout);
    }

    static Stream<Arguments> a14StopRunCases() {
        return Stream.of(
                Arguments.of(
                        "stop_run_at_end",
                        minimalProgram(
                                "STOP-END",
                                areaB("DISPLAY \"DONE\"."),
                                areaB("STOP RUN.")
                        ),
                        "DONE\n"
                ),
                Arguments.of(
                        "stop_run_inside_if",
                        programWithData(
                                "STOP-IF",
                                List.of(areaA("01 X PIC 9 VALUE 1.")),
                                List.of(
                                        areaB("IF X = 1"),
                                        areaB("    DISPLAY \"EARLY\""),
                                        areaB("    STOP RUN"),
                                        areaB("END-IF."),
                                        areaB("DISPLAY \"NEVER\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "EARLY\n"
                ),
                Arguments.of(
                        "stop_run_inside_else",
                        programWithData(
                                "STOP-ELSE",
                                List.of(areaA("01 X PIC 9 VALUE 1.")),
                                List.of(
                                        areaB("IF X = 9"),
                                        areaB("    DISPLAY \"NO\""),
                                        areaB("ELSE"),
                                        areaB("    DISPLAY \"ELSE-EXIT\""),
                                        areaB("    STOP RUN"),
                                        areaB("END-IF."),
                                        areaB("DISPLAY \"NEVER\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "ELSE-EXIT\n"
                ),
                Arguments.of(
                        "stop_run_nested_if",
                        programWithData(
                                "STOP-NESTED",
                                List.of(
                                        areaA("01 A PIC 9 VALUE 1."),
                                        areaA("01 B PIC 9 VALUE 2.")
                                ),
                                List.of(
                                        areaB("IF A = 1"),
                                        areaB("    IF B = 2"),
                                        areaB("        DISPLAY \"NESTED-STOP\""),
                                        areaB("        STOP RUN"),
                                        areaB("    END-IF"),
                                        areaB("    DISPLAY \"OUTER-DEAD\""),
                                        areaB("END-IF."),
                                        areaB("DISPLAY \"AFTER-DEAD\"."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        "NESTED-STOP\n"
                )
        );
    }

    @Test
    void a14_stopRunBeforeTrailingStatementsCompilesStandalone(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "stop_dead.cbl", minimalProgram(
                "STOP-DEAD",
                areaB("DISPLAY \"BEFORE\"."),
                areaB("STOP RUN."),
                areaB("DISPLAY \"DEAD\".")
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "StopDead");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("BEFORE\n", res.javaResult().normalizedStdout());
    }
}
