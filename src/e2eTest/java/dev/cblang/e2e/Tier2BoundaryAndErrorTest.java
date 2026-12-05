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
import org.junit.jupiter.params.provider.MethodSource;

import static dev.cblang.e2e.CblangCliHarness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tier 2: Boundary, corner, and negative error tests across all 14 feature areas (A01-A14),
 * covering all 27 edge cases (E01-E27) and all 11 deferred Phase 2/3 non-goals.
 */
@Tag("tier2")
class Tier2BoundaryAndErrorTest {

    // =========================================================================
    // A01: CLI build Boundaries & Negative Errors (11 cases)
    // =========================================================================

    @Test
    void a01_buildAutoCreatesNestedOutputDirectory(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "auto_dir.cbl", minimalProgram(
                "AUTO-DIR",
                areaB("DISPLAY \"NESTED-OK\"."),
                areaB("STOP RUN.")
        ));
        Path nestedOut = tmp.resolve("deep/nested/out");
        assertFalse(Files.exists(nestedOut));

        StandaloneResult res = buildCompileAndRunStandalone(cbl, nestedOut, tmp, "AutoDir", true, false);
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("NESTED-OK\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a01_buildHandlesPathsWithSpaces(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp.resolve("src dir"), "my prog.cbl", minimalProgram(
                "SPACE-PATH",
                areaB("DISPLAY \"SPACES-OK\"."),
                areaB("STOP RUN.")
        ));
        Path outDir = tmp.resolve("out dir/gen files");
        StandaloneResult res = buildCompileAndRunStandalone(cbl, outDir, tmp, "SpacePath", true, false);
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("SPACES-OK\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a01_buildWithOutBeforeAndAfterIntoMissingDirs(@TempDir Path tmp) throws Exception {
        Path cbl = writeCobol(tmp, "order_flag.cbl", minimalProgram(
                "FLAG-ORDER",
                areaB("DISPLAY \"FLAG-OK\"."),
                areaB("STOP RUN.")
        ));

        Path outBefore = tmp.resolve("before_out/sub");
        ProcessResult r1 = buildWithOutBefore(cbl, outBefore, tmp);
        assertEquals(0, r1.exitCode(), r1.stderr());
        assertEquals("", r1.normalizedStderr(), r1.stderr());
        Path beforeJava = outBefore.resolve("FlagOrder.java");
        assertTrue(Files.isRegularFile(beforeJava));

        Path outAfter = tmp.resolve("after_out/sub");
        StandaloneResult afterStandalone = buildCompileAndRunStandalone(
                cbl, outAfter, tmp, "FlagOrder", true, false
        );
        assertEquals(0, afterStandalone.javaResult().exitCode(), afterStandalone.javaResult().stderr());
        assertEquals("FLAG-OK\n", afterStandalone.javaResult().normalizedStdout());
        assertEquals(
                Files.readString(beforeJava, StandardCharsets.UTF_8),
                afterStandalone.javaSource()
        );
    }

    @Test
    void a01_buildWithAreaWarningStillWritesCompilableJavaAndExitsZero(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_build.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-BUILD."),
                areaA("PROCEDURE DIVISION."),
                areaA("DISPLAY \"WARN-BUILD\"."),
                areaB("STOP RUN.")
        ));

        StandaloneResult res = buildCompileAndRunStandalone(
                cbl, tmp.resolve("out"), tmp, "WarnBuild", true, true
        );
        assertDiagnosticAt(res.buildResult().stderr(), "warn_build.cbl", 4, 8, "warning");
        assertNoFormattedError(res.buildResult().stderr());
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("WARN-BUILD\n", res.javaResult().normalizedStdout());
    }

    @ParameterizedTest(name = "A01 build CLI arg error: {0}")
    @MethodSource("a01CliArgErrorCases")
    void a01_buildCliArgumentErrors(String caseName, List<String> rawArgs, @TempDir Path tmp) {
        Path valid = writeCobol(tmp.resolve("inputs"), "valid.cbl", minimalProgram(
                "VALID-PROG",
                areaB("DISPLAY \"OK\"."),
                areaB("STOP RUN.")
        ));
        Path cwd = tmp.resolve("cwd");
        try {
            Files.createDirectories(cwd);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        String[] resolved = rawArgs.stream()
                .map(arg -> arg.equals("<VALID>") ? valid.toString() : arg)
                .toArray(String[]::new);

        ProcessResult res = runRawCli(cwd, resolved);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit for " + caseName);
        assertFalse(res.stderr().isBlank(), "Expected error message on stderr for " + caseName);
        assertNoUnhandledJavaCrash(res.stderr());
        assertNoJavaFiles(cwd);
    }

    static Stream<Arguments> a01CliArgErrorCases() {
        return Stream.of(
                Arguments.of("missingFileArg", List.of("build")),
                Arguments.of("nonexistentFile", List.of("build", "does_not_exist.cbl")),
                Arguments.of("unknownFlag", List.of("build", "--bogus", "<VALID>")),
                Arguments.of("outputFlagMissingValue", List.of("build", "<VALID>", "-o")),
                Arguments.of("extraPositionalArg", List.of("build", "<VALID>", "extra.cbl"))
        );
    }

    @ParameterizedTest(name = "A01 build source error writes zero .java: {0}")
    @MethodSource("a01BuildSourceErrorCases")
    void a01_buildSourceErrorsWriteZeroJavaFiles(String caseName, String source, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", source);
        Path outDir = tmp.resolve("out");
        ProcessResult res = build(cbl, outDir, tmp);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit for " + caseName);
        assertHasFormattedError(res.stderr());
        assertNoUnhandledJavaCrash(res.stderr());
        assertNoJavaFiles(outDir);
    }

    static Stream<Arguments> a01BuildSourceErrorCases() {
        return Stream.of(
                Arguments.of(
                        "syntax_error",
                        minimalProgram("BAD-SYN", areaB("DIVIDE 10 BY 2."), areaB("STOP RUN."))
                ),
                Arguments.of(
                        "semantic_error",
                        minimalProgram("BAD-SEM", areaB("DISPLAY WS-UNDEFINED."), areaB("STOP RUN."))
                )
        );
    }

    // =========================================================================
    // A02: CLI run Boundaries & Negative Errors (10 cases)
    // =========================================================================

    @Test
    void a02_runWithAreaWarningIsolatesStdoutAndExitsZero(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_run.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-RUN."),
                areaA("PROCEDURE DIVISION."),
                areaA("DISPLAY \"WARN-RUN\"."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("WARN-RUN\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_run.cbl", 4, 8, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a02_runHandlesFilePathWithSpaces(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp.resolve("dir with spaces"), "hello prog.cbl", minimalProgram(
                "RUN-SPACE",
                areaB("DISPLAY \"RUN-SPACES\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "RUN-SPACES\n");
    }

    @ParameterizedTest(name = "A02 CLI subcommand/run arg error: {0}")
    @MethodSource("a02CliErrorCases")
    void a02_runCliSubcommandAndArgumentErrors(String caseName, List<String> rawArgs, @TempDir Path tmp) {
        Path valid = writeCobol(tmp, "valid.cbl", minimalProgram(
                "VALID-RUN",
                areaB("DISPLAY \"OK\"."),
                areaB("STOP RUN.")
        ));
        String[] resolved = rawArgs.stream()
                .map(arg -> arg.equals("<VALID>") ? valid.toString() : arg)
                .toArray(String[]::new);

        ProcessResult res = runRawCli(tmp, resolved);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit for " + caseName);
        assertFalse(res.stderr().isBlank(), "Expected stderr message for " + caseName);
        assertNoUnhandledJavaCrash(res.stderr());
    }

    static Stream<Arguments> a02CliErrorCases() {
        return Stream.of(
                Arguments.of("noArgs", List.of()),
                Arguments.of("unknownSubcommand", List.of("compile", "<VALID>")),
                Arguments.of("runMissingFile", List.of("run")),
                Arguments.of("runUnknownFlag", List.of("run", "--bogus", "<VALID>")),
                Arguments.of("runNonexistentFile", List.of("run", "missing.cbl"))
        );
    }

    @ParameterizedTest(name = "A02 run error cleans temp dir: {0}")
    @MethodSource("a02RunErrorCleanupCases")
    void a02_runErrorsCleanTempDirAndExitNonZero(
            String caseName,
            String source,
            boolean expectFormattedSourceError,
            @TempDir Path tmp
    ) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", source);
        ProcessResult res = runClean(cbl, tmp);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit for " + caseName);
        assertFalse(res.stderr().isBlank(), "Expected error output on stderr for " + caseName);
        if (expectFormattedSourceError) {
            assertHasFormattedError(res.stderr());
            assertNoUnhandledJavaCrash(res.stderr());
        } else {
            assertRuntimeDivideByZeroStderr(res.stderr(), "A02 " + caseName);
        }
    }

    static Stream<Arguments> a02RunErrorCleanupCases() {
        return Stream.of(
                Arguments.of(
                        "syntax_error",
                        minimalProgram("RUN-BAD-SYN", areaB("MOVEX 1 TO 2."), areaB("STOP RUN.")),
                        true
                ),
                Arguments.of(
                        "semantic_error",
                        minimalProgram("RUN-BAD-SEM", areaB("DISPLAY WS-NO-SUCH-VAR."), areaB("STOP RUN.")),
                        true
                ),
                Arguments.of(
                        "runtime_divide_by_zero",
                        programWithData(
                                "RUN-DIV-ZERO",
                                List.of(
                                        areaA("01 WS-Z PIC 9 VALUE 0."),
                                        areaA("01 WS-Q PIC 9 VALUE 0.")
                                ),
                                List.of(
                                        areaB("DIVIDE 10 BY WS-Z GIVING WS-Q."),
                                        areaB("STOP RUN.")
                                )
                        ),
                        false
                )
        );
    }

    // =========================================================================
    // A03: Fixed-Format Column 72/73, Short/Blank/CRLF, Continuations & Indicators (10 cases)
    // =========================================================================

    @Test
    void a03_col72IncludedAndCol73Stripped(@TempDir Path tmp) {
        String col72PeriodWithJunk = withSeqAndIdAreaB(
                "000400",
                "DISPLAY \"COL72\"" + " ".repeat(45) + ".",
                "BAD!TEXT"
        );
        assertEquals(80, col72PeriodWithJunk.length());
        assertEquals('.', col72PeriodWithJunk.charAt(71));

        Path cbl = writeCobol(tmp, "col72_ok.cbl", lines(
                withSeqAndIdAreaA("000100", "IDENTIFICATION DIVISION.", "HDR00001"),
                withSeqAndIdAreaA("000200", "PROGRAM-ID. COL72-OK.", "HDR00002"),
                withSeqAndIdAreaA("000300", "PROCEDURE DIVISION.", "HDR00003"),
                col72PeriodWithJunk,
                withSeqAndIdAreaB("000500", "STOP RUN.", "END00005")
        ));
        runAndAssertExactStdout(cbl, tmp, "COL72\n");
    }

    @Test
    void a03_periodPushedToCol73CausesParseError(@TempDir Path tmp) {
        String pidPrefix = areaA("PROGRAM-ID. COL73-ERR");
        String pidDotAtCol73 = pidPrefix + " ".repeat(72 - pidPrefix.length()) + ".";
        assertEquals(73, pidDotAtCol73.length());
        assertEquals('.', pidDotAtCol73.charAt(72));

        Path cbl = writeCobol(tmp, "col73_err.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                pidDotAtCol73,
                areaA("PROCEDURE DIVISION."),
                areaB("DISPLAY \"NO\"."),
                areaB("STOP RUN.")
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    @Test
    void a03_shortBlankCrlfAndIgnoredIndicators(@TempDir Path tmp) {
        String crlfSource = String.join("\r\n", List.of(
                "",
                "123",
                "      ",
                comment("star comment"),
                areaA("IDENTIFICATION DIVISION."),
                pageComment("slash comment"),
                areaA("PROGRAM-ID. CRLF-OK."),
                "0001",
                areaA("PROCEDURE DIVISION."),
                debugLine("    DISPLAY \"DBG-UP\"."),
                debugLineLower("    DISPLAY \"DBG-LO\"."),
                areaB("DISPLAY \"CRLF-OK\"."),
                "",
                areaB("STOP RUN.")
        )) + "\r\n";

        Path cbl = writeCobol(tmp, "crlf_short.cbl", crlfSource);
        runAndAssertExactStdout(cbl, tmp, "CRLF-OK\n");
    }

    @Test
    void a03_continuedStringShortLinePadsToCol72WithInterveningComments(@TempDir Path tmp) {
        String shortLine = areaB("DISPLAY \"HELLO");
        assertEquals(25, shortLine.length(), "Line 1 must end at col 25 so 47 spaces pad to col 72");

        Path cbl = writeCobol(tmp, "cont_short.cbl", minimalProgram(
                "CONT-SHORT",
                shortLine,
                comment("Intervening star comment"),
                pageComment("Intervening slash comment"),
                "",
                cont("\"WORLD\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "HELLO" + " ".repeat(47) + "WORLD\n");
    }

    @Test
    void a03_continuedStringFullLineStripsCols73To80(@TempDir Path tmp) {
        String fullLine = areaB("DISPLAY \"1234567890123456789012345678901234567890123456789012") + "IGNORED8";
        assertEquals(80, fullLine.length());
        assertEquals('2', fullLine.charAt(71));

        Path cbl = writeCobol(tmp, "cont_full.cbl", minimalProgram(
                "CONT-FULL",
                fullLine,
                cont("\"END\"."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "1234567890123456789012345678901234567890123456789012END\n");
    }

    @Test
    void a03_continuedNonLiteralWordAcrossLines(@TempDir Path tmp) {
        String splitLine = areaB("DISPLAY" + " ".repeat(45) + "WS-SPLIT-");
        assertEquals(72, splitLine.length());

        Path cbl = writeCobol(tmp, "cont_word.cbl", programWithData(
                "CONT-WORD",
                List.of(areaA("01 WS-SPLIT-NAME PIC 9(3) VALUE 789.")),
                List.of(
                        splitLine,
                        comment("comment between continued identifier parts"),
                        cont("NAME."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "789\n");
    }

    @Test
    void a03_invalidCol7IndicatorError(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "bad_ind.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. BAD-IND."),
                areaA("PROCEDURE DIVISION."),
                "      X    DISPLAY \"BAD\".",
                areaB("STOP RUN.")
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
        ProcessResult res = runClean(cbl, tmp);
        assertDiagnosticAt(res.stderr(), "bad_ind.cbl", 4, 7, "error");
    }

    @Test
    void a03_orphanContinuationOnLine1Error(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "orphan_cont.cbl", lines(
                cont("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. ORPHAN-CONT."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
        ProcessResult res = runClean(cbl, tmp);
        assertDiagnosticAt(res.stderr(), "orphan_cont.cbl", 1, 7, "error");
    }

    @ParameterizedTest(name = "A03 bad string continuation: {0}")
    @MethodSource("a03BadStringContinuationCases")
    void a03_continuedStringMissingOrMismatchedQuoteErrors(String caseName, String contLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", minimalProgram(
                "BAD-CONT",
                areaB("DISPLAY \"HELLO"),
                contLine,
                areaB("STOP RUN.")
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a03BadStringContinuationCases() {
        return Stream.of(
                Arguments.of("missing_opening_quote", cont("WORLD\".")),
                Arguments.of("mismatched_quote_delimiter", cont("'WORLD\"."))
        );
    }

    // =========================================================================
    // A04: Area A & Area B Diagnostic Boundaries (7 cases)
    // =========================================================================

    @Test
    void a04_divisionInAreaBWarnsAtExactCoords(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_div.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-DIV."),
                atCol(12, "PROCEDURE DIVISION."),
                areaB("DISPLAY \"OK\"."),
                areaB("STOP RUN.")
        ));
        ProcessResult runRes = runClean(cbl, tmp);
        assertEquals(0, runRes.exitCode(), runRes.stderr());
        assertEquals("OK\n", runRes.normalizedStdout());
        assertDiagnosticAt(runRes.stderr(), "warn_div.cbl", 3, 12, "warning");
        assertNoFormattedError(runRes.stderr());

        StandaloneResult standalone = buildCompileAndRunStandalone(
                cbl, tmp.resolve("out"), tmp, "WarnDiv", true, true
        );
        assertDiagnosticAt(standalone.buildResult().stderr(), "warn_div.cbl", 3, 12, "warning");
        assertEquals(0, standalone.javaResult().exitCode(), standalone.javaResult().stderr());
        assertEquals("OK\n", standalone.javaResult().normalizedStdout());
    }

    @Test
    void a04_programIdInAreaBWarnsAtExactCoords(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_pid.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                atCol(12, "PROGRAM-ID. WARN-PID."),
                areaA("PROCEDURE DIVISION."),
                areaB("DISPLAY \"PID\"."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("PID\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_pid.cbl", 2, 12, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a04_workingStorageSectionInAreaBWarnsAtExactCoords(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_ws.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-WS."),
                areaA("DATA DIVISION."),
                atCol(12, "WORKING-STORAGE SECTION."),
                areaA("01 WS-X PIC 9 VALUE 1."),
                areaA("PROCEDURE DIVISION."),
                areaB("DISPLAY WS-X."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("1\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_ws.cbl", 4, 12, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a04_level01And77InAreaBWarnsAtExactCoords(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_lvl.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-LVL."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                atCol(12, "01 WS-A PIC 9 VALUE 2."),
                atCol(14, "77 WS-B PIC 9 VALUE 3."),
                areaA("PROCEDURE DIVISION."),
                areaB("DISPLAY WS-A WS-B."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("23\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_lvl.cbl", 5, 12, "warning");
        assertDiagnosticAt(res.stderr(), "warn_lvl.cbl", 6, 14, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a04_statementsInAreaAWarnsAtExactCoords(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_stmt.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-STMT."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 WS-X PIC 9 VALUE 0."),
                areaA("PROCEDURE DIVISION."),
                atCol(8, "MOVE 5 TO WS-X."),
                atCol(10, "DISPLAY WS-X."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("5\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_stmt.cbl", 7, 8, "warning");
        assertDiagnosticAt(res.stderr(), "warn_stmt.cbl", 8, 10, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a04_continuationContentInAreaAWarnsAndSucceeds(@TempDir Path tmp) {
        String l4 = areaB("DISPLAY \"ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOP");
        String l5 = "      -\"XY\".";
        assertEquals(72, l4.length());
        assertEquals('"', l5.charAt(7));

        Path cbl = writeCobol(tmp, "warn_cont.cbl", lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-CONT."),
                areaA("PROCEDURE DIVISION."),
                l4,
                l5,
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOPXY\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_cont.cbl", 5, 8, "warning");
        assertNoFormattedError(res.stderr());
    }

    @Test
    void a04_exactLineColTrackingAcrossCommentsBlankAndShortLinesWithZeroFalsePositive(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "warn_track.cbl", lines(
                "",
                "123",
                comment("comment line"),
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. WARN-TRACK."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 WS-OK PIC 9 VALUE 7."),
                areaA("PROCEDURE DIVISION."),
                pageComment("slash comment"),
                atCol(9, "DISPLAY WS-OK."),
                areaB("STOP RUN.")
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertEquals(0, res.exitCode(), res.stderr());
        assertEquals("7\n", res.normalizedStdout());
        assertDiagnosticAt(res.stderr(), "warn_track.cbl", 11, 9, "warning");
        assertFalse(
                res.stderr().contains("warn_track.cbl:8:"),
                "No false positive expected for 01 WS-OK on line 8:\n" + res.stderr()
        );
        assertNoFormattedError(res.stderr());
    }

    // =========================================================================
    // A05: Lexer Boundaries & Errors (9 cases)
    // =========================================================================

    @Test
    void a05_decimalDotVsSentencePeriodPositive(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "dot_pos.cbl", programWithData(
                "DOT-POS",
                List.of(
                        areaA("01 WS-A PIC 9V99."),
                        areaA("01 WS-B PIC 9V99.")
                ),
                List.of(
                        areaB("MOVE .25 TO WS-A."),
                        areaB("MOVE 5 TO WS-B."),
                        areaB("DISPLAY 3.14 \"|\" WS-A \"|\" WS-B."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "3.14|0.25|5.00\n");
    }

    @Test
    void a05_periodAfterNumberSplitsSentenceError(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "dot_split.cbl", programWithData(
                "DOT-SPLIT",
                List.of(areaA("01 WS-X PIC 9(2).")),
                List.of(
                        areaB("MOVE 5. TO WS-X."),
                        areaB("STOP RUN.")
                )
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    @Test
    void a05_javaKeywordsDigitLeadingAndMethodCollisionIdentifiers(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "java_kw.cbl", programWithData(
                "JAVA-KW-TEST",
                List.of(
                        areaA("01 CLASS PIC X(2) VALUE \"C1\"."),
                        areaA("01 INT PIC 9(2) VALUE 10."),
                        areaA("01 DEFAULT PIC 9(2) VALUE 20."),
                        areaA("01 1ST-VAL PIC 9(2) VALUE 30."),
                        areaA("01 SWITCH PIC X(2) VALUE \"SW\"."),
                        areaA("01 MAIN PIC X(2) VALUE \"MN\".")
                ),
                List.of(
                        areaB("ADD INT TO DEFAULT."),
                        areaB("DISPLAY CLASS \"|\" DEFAULT \"|\" 1ST-VAL \"|\""),
                        areaB("    SWITCH \"|\" MAIN."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "JavaKwTest");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("C1|30|30|SW|MN\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a05_stringsWithBackslashesAndDoubledQuotes(@TempDir Path tmp) {
        // In COBOL, backslash is a literal character (not an escape), so "C:\n\t\" has 7 literal chars.
        Path cbl = writeCobol(tmp, "str_esc.cbl", minimalProgram(
                "STR-ESC",
                areaB("DISPLAY \"C:\\n\\t\\\" \"|\" \"A\"\"B\" \"|\" 'X''Y'."),
                areaB("STOP RUN.")
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "StrEsc");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("C:\\n\\t\\|A\"B|X'Y\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a05_hyphenatedVarMinusVarAndUnaryMinus(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "hyphen_sub.cbl", programWithData(
                "HYPHEN-SUB",
                List.of(
                        areaA("01 WS-A-1 PIC S9(3) VALUE 50."),
                        areaA("01 WS-B-1 PIC S9(3) VALUE 12."),
                        areaA("01 R1 PIC S9(3)."),
                        areaA("01 R2 PIC S9(3).")
                ),
                List.of(
                        areaB("COMPUTE R1 = WS-A-1 - WS-B-1."),
                        areaB("COMPUTE R2 = -WS-B-1."),
                        areaB("DISPLAY R1 \"|\" R2."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "038|-012\n");
    }

    @ParameterizedTest(name = "A05 lexer error: {0}")
    @MethodSource("a05LexerErrorCases")
    void a05_lexerErrors(String caseName, String source, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", source);
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a05LexerErrorCases() {
        return Stream.of(
                Arguments.of(
                        "leading_hyphen_id",
                        programWithData("LEAD-HYP", List.of(areaA("01 -BAD PIC 9.")), List.of(areaB("STOP RUN.")))
                ),
                Arguments.of(
                        "trailing_hyphen_id",
                        programWithData("TRAIL-HYP", List.of(areaA("01 BAD- PIC 9.")), List.of(areaB("STOP RUN.")))
                ),
                Arguments.of(
                        "unterminated_string",
                        minimalProgram("UNTERM-STR", areaB("DISPLAY \"UNTERMINATED."), areaB("STOP RUN."))
                ),
                Arguments.of(
                        "illegal_character",
                        minimalProgram("BAD-CHAR", areaB("DISPLAY @BAD."), areaB("STOP RUN."))
                )
        );
    }

    // =========================================================================
    // A06: Program Structure Boundaries & Errors (8 cases)
    // =========================================================================

    @Test
    void a06_emptyWorkingStorageSection(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "empty_ws.cbl", programWithData(
                "EMPTY-WS",
                List.of(),
                List.of(
                        areaB("DISPLAY \"EMPTY-WS\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "EMPTY-WS\n");
    }

    @Test
    void a06_emptyProcedureDivision(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "empty_proc.cbl", minimalProgram("EMPTY-PROC"));
        runAndAssertExactStdout(cbl, tmp, "");
    }

    @ParameterizedTest(name = "A06 program structure error: {0}")
    @MethodSource("a06StructureErrorCases")
    void a06_structureErrors(String caseName, String source, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", source);
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a06StructureErrorCases() {
        return Stream.of(
                Arguments.of(
                        "missing_identification_division",
                        lines(
                                areaA("PROGRAM-ID. NO-ID-DIV."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "missing_program_id",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "missing_procedure_division",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. NO-PROC.")
                        )
                ),
                Arguments.of(
                        "out_of_order_divisions",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. BAD-ORDER."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN."),
                                areaA("DATA DIVISION."),
                                areaA("WORKING-STORAGE SECTION.")
                        )
                ),
                Arguments.of(
                        "missing_period_after_division",
                        lines(
                                areaA("IDENTIFICATION DIVISION"),
                                areaA("PROGRAM-ID. NO-DOT-DIV."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "missing_period_after_program_id",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. NO-DOT-PID"),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN.")
                        )
                )
        );
    }

    // =========================================================================
    // A07: WORKING-STORAGE, PIC, USAGE, VALUE Boundaries & Errors (27 cases)
    // =========================================================================

    @Test
    void a07_pic9Of18Vs19Boundary(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "width_18_19.cbl", programWithData(
                "WIDTH-BOUNDARY",
                List.of(
                        areaA("01 WS-18 PIC 9(18) VALUE 999999999999999999."),
                        areaA("01 WS-19 PIC 9(19) VALUE 9223372036854775808.")
                ),
                List.of(
                        areaB("ADD 1 TO WS-19."),
                        areaB("DISPLAY WS-18 \"|\" WS-19."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "WidthBoundary");
        assertFieldType(res.javaSource(), "ws18", "long");
        assertFieldType(res.javaSource(), "ws19", "(?:java\\.math\\.)?BigDecimal");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("999999999999999999|9223372036854775809\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a07_comp3AndPackedDecimalSmallIntegersMapToBigDecimal(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "comp3_bd.cbl", programWithData(
                "COMP3-BD",
                List.of(
                        areaA("01 WS-C3 PIC S9(5) COMP-3 VALUE 123."),
                        areaA("01 WS-PD PIC 9(4) PACKED-DECIMAL VALUE 45.")
                ),
                List.of(
                        areaB("DISPLAY WS-C3 \"|\" WS-PD."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "Comp3Bd");
        assertFieldType(res.javaSource(), "wsC3", "(?:java\\.math\\.)?BigDecimal");
        assertFieldType(res.javaSource(), "wsPd", "(?:java\\.math\\.)?BigDecimal");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("00123|0045\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a07_zeroIntegerDigitPicMixedPicAndFloatDefaults(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "pic_edges.cbl", programWithData(
                "PIC-EDGES",
                List.of(
                        areaA("01 P-FRAC PIC V9(2) VALUE .25."),
                        areaA("01 P-SFRAC PIC SV9(2) VALUE -.75."),
                        areaA("01 P-MIX PIC 99(3) VALUE 89."),
                        areaA("01 F-DEF USAGE COMP-1."),
                        areaA("01 D-DEF USAGE COMP-2.")
                ),
                List.of(
                        areaB("DISPLAY P-FRAC \"|\" P-SFRAC \"|\" P-MIX \"|\""),
                        areaB("    F-DEF \"|\" D-DEF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, ".25|-.75|0089|0.0|0.0\n");
    }

    @ParameterizedTest(name = "A07 PIC/USAGE validation error: {0}")
    @MethodSource("a07PicUsageErrorCases")
    void a07_picUsageCrossValidationErrors(String caseName, String declLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-USAGE",
                List.of(areaA(declLine)),
                List.of(areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a07PicUsageErrorCases() {
        return Stream.of(
                Arguments.of("comp1_with_pic", "01 WS-X PIC 9(4) USAGE COMP-1."),
                Arguments.of("comp2_with_pic", "01 WS-X PIC 9(4) USAGE COMP-2."),
                Arguments.of("display_missing_pic", "01 WS-X USAGE DISPLAY."),
                Arguments.of("comp_missing_pic", "01 WS-X USAGE COMP."),
                Arguments.of("comp3_missing_pic", "01 WS-X USAGE COMP-3."),
                Arguments.of("binary_missing_pic", "01 WS-X USAGE BINARY."),
                Arguments.of("comp_with_pic_x", "01 WS-X PIC X(4) USAGE COMP."),
                Arguments.of("comp3_with_pic_x", "01 WS-X PIC X(4) USAGE COMP-3."),
                Arguments.of("binary_with_pic_a", "01 WS-X PIC A(4) USAGE BINARY."),
                Arguments.of("packed_decimal_with_pic_x", "01 WS-X PIC X(4) USAGE PACKED-DECIMAL.")
        );
    }

    @ParameterizedTest(name = "A07 invalid PIC syntax error: {0}")
    @MethodSource("a07InvalidPicCases")
    void a07_invalidPicSyntaxErrors(String caseName, String declLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-PIC",
                List.of(areaA(declLine)),
                List.of(areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a07InvalidPicCases() {
        return Stream.of(
                Arguments.of("zero_repeat", "01 WS-X PIC 9(0)."),
                Arguments.of("sign_not_leading", "01 WS-X PIC 9S9."),
                Arguments.of("multiple_v", "01 WS-X PIC 9V9V9."),
                Arguments.of("edited_mask_z", "01 WS-X PIC Z(5)."),
                Arguments.of("sign_on_alphanum", "01 WS-X PIC SX(5)."),
                Arguments.of("v_on_alphanum", "01 WS-X PIC XV9.")
        );
    }

    @ParameterizedTest(name = "A07 symbol/VALUE error: {0}")
    @MethodSource("a07SymbolAndValueErrorCases")
    void a07_symbolAndValueValidationErrors(
            String caseName,
            List<String> dataLines,
            List<String> procLines,
            @TempDir Path tmp
    ) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData("BAD-VAL", dataLines, procLines));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a07SymbolAndValueErrorCases() {
        List<String> stopOnly = List.of(areaB("STOP RUN."));
        return Stream.of(
                Arguments.of(
                        "duplicate_exact",
                        List.of(areaA("01 WS-DUP PIC 9."), areaA("01 WS-DUP PIC 9.")),
                        stopOnly
                ),
                Arguments.of(
                        "duplicate_case_insensitive",
                        List.of(areaA("01 WS-X PIC 9."), areaA("01 ws-x PIC 9.")),
                        stopOnly
                ),
                Arguments.of(
                        "undefined_variable",
                        List.of(areaA("01 WS-A PIC 9 VALUE 1.")),
                        List.of(areaB("DISPLAY WS-NOPE."), areaB("STOP RUN."))
                ),
                Arguments.of(
                        "value_string_on_numeric",
                        List.of(areaA("01 WS-N PIC 9(3) VALUE \"ABC\".")),
                        stopOnly
                ),
                Arguments.of(
                        "value_negative_on_unsigned",
                        List.of(areaA("01 WS-N PIC 9(3) VALUE -1.")),
                        stopOnly
                ),
                Arguments.of(
                        "value_space_on_numeric",
                        List.of(areaA("01 WS-N PIC 9(3) VALUE SPACE.")),
                        stopOnly
                ),
                Arguments.of(
                        "value_zero_on_alphabetic",
                        List.of(areaA("01 WS-A PIC A(3) VALUE ZERO.")),
                        stopOnly
                ),
                Arguments.of(
                        "value_number_on_alphanum",
                        List.of(areaA("01 WS-X PIC X(3) VALUE 123.")),
                        stopOnly
                )
        );
    }

    // =========================================================================
    // A08: DISPLAY Boundaries & Errors (8 cases)
    // =========================================================================

    @Test
    void a08_signedNegativeZeroPaddingNotWidthConsuming(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "disp_sign.cbl", programWithData(
                "DISP-SIGN",
                List.of(
                        areaA("01 N-NEG PIC S9(4) VALUE -42."),
                        areaA("01 N-ZERO PIC S9(4) VALUE 0."),
                        areaA("01 N-POS PIC S9(4) VALUE 42."),
                        areaA("01 N-1D PIC S9(1) VALUE -7.")
                ),
                List.of(
                        areaB("DISPLAY N-NEG \"|\" N-ZERO \"|\" N-POS \"|\" N-1D."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "-0042|0000|0042|-7\n");
    }

    @Test
    void a08_decimalAndZeroIntegerDigitFormatting(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "disp_frac.cbl", programWithData(
                "DISP-FRAC",
                List.of(
                        areaA("01 D1 PIC V9(2) VALUE .25."),
                        areaA("01 D2 PIC SV9(2) VALUE -.25."),
                        areaA("01 D3 PIC V9(2) VALUE 0."),
                        areaA("01 D4 PIC 9(3)V99 VALUE 12.34."),
                        areaA("01 D5 PIC S9(3)V99 VALUE -12.34.")
                ),
                List.of(
                        areaB("DISPLAY D1 \"|\" D2 \"|\" D3 \"|\" D4 \"|\" D5."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, ".25|-.25|.00|012.34|-012.34\n");
    }

    @Test
    void a08_comp3IntegerDisplaysZeroPaddedWithoutDecimalPoint(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "disp_c3int.cbl", programWithData(
                "DISP-C3INT",
                List.of(
                        areaA("01 C3-POS PIC 9(4) COMP-3 VALUE 7."),
                        areaA("01 C3-NEG PIC S9(4) COMP-3 VALUE -7.")
                ),
                List.of(
                        areaB("DISPLAY C3-POS \"|\" C3-NEG."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "0007|-0007\n");
    }

    @Test
    void a08_uninitializedAlphaWithNoAdvancing(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "disp_uninit.cbl", programWithData(
                "DISP-UNINIT",
                List.of(
                        areaA("01 U-X PIC X(4)."),
                        areaA("01 U-A PIC A(3).")
                ),
                List.of(
                        areaB("DISPLAY \"[\" U-X \"][\" U-A \"]\" WITH NO ADVANCING."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "[    ][   ]");
    }

    @Test
    void a08_literalsAndFigurativesNoPadding(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "disp_lits.cbl", minimalProgram(
                "DISP-LITS",
                areaB("DISPLAY 0 \"|\" 42 \"|\" -3.14 \"|\" SPACE \"|\""),
                areaB("    ZERO \"|\" ZEROS \"|\" ZEROES."),
                areaB("STOP RUN.")
        ));
        runAndAssertExactStdout(cbl, tmp, "0|42|-3.14| |0|0|0\n");
    }

    @ParameterizedTest(name = "A08 DISPLAY error: {0}")
    @MethodSource("a08DisplayErrorCases")
    void a08_displayErrors(String caseName, String stmtLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", minimalProgram(
                "BAD-DISP",
                areaB(stmtLine),
                areaB("STOP RUN.")
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a08DisplayErrorCases() {
        return Stream.of(
                Arguments.of("zero_operands", "DISPLAY."),
                Arguments.of("zero_operands_with_no_advancing", "DISPLAY WITH NO ADVANCING."),
                Arguments.of("undefined_operand", "DISPLAY WS-UNKNOWN.")
        );
    }

    // =========================================================================
    // A09: MOVE Boundaries & Errors (9 cases)
    // =========================================================================

    @Test
    void a09_alphanumericAndAlphabeticRightPadAndRightTruncate(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "move_pad.cbl", programWithData(
                "MOVE-PAD",
                List.of(
                        areaA("01 S-X PIC X(5) VALUE \"HI\"."),
                        areaA("01 S-A PIC A(3) VALUE \"ABCDEF\".")
                ),
                List.of(
                        areaB("DISPLAY \"[\" S-X \"]|\" WITH NO ADVANCING."),
                        areaB("MOVE \"1234567\" TO S-X."),
                        areaB("DISPLAY \"[\" S-X \"][\" S-A \"]\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "[HI   ]|[12345][ABC]\n");
    }

    @Test
    void a09_numericLeftTruncationAndUnsignedAbs(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "move_abs.cbl", programWithData(
                "MOVE-ABS",
                List.of(
                        areaA("01 U-INT PIC 9(3)."),
                        areaA("01 U-DEC PIC 9(2)V99.")
                ),
                List.of(
                        areaB("MOVE 12345 TO U-INT."),
                        areaB("DISPLAY U-INT \"|\" WITH NO ADVANCING."),
                        areaB("MOVE -42 TO U-INT."),
                        areaB("MOVE -123.456 TO U-DEC."),
                        areaB("DISPLAY U-INT \"|\" U-DEC."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "345|042|23.45\n");
    }

    @Test
    void a09_fractionalTruncationDownNeverRounds(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "move_down.cbl", programWithData(
                "MOVE-DOWN",
                List.of(
                        areaA("01 D-POS PIC 9(2)V99."),
                        areaA("01 D-NEG PIC S9(2)V99."),
                        areaA("01 D-FRAC PIC V9(2).")
                ),
                List.of(
                        areaB("MOVE 1.999 TO D-POS."),
                        areaB("MOVE -1.999 TO D-NEG."),
                        areaB("MOVE 12.999 TO D-FRAC."),
                        areaB("DISPLAY D-POS \"|\" D-NEG \"|\" D-FRAC."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "01.99|-01.99|.99\n");
    }

    @Test
    void a09_moveFigurativesZeroesAndSpacesToAlphaNum(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "move_fig_x.cbl", programWithData(
                "MOVE-FIG-X",
                List.of(
                        areaA("01 S1 PIC X(5) VALUE \"HELLO\"."),
                        areaA("01 S2 PIC X(5) VALUE \"HELLO\".")
                ),
                List.of(
                        areaB("MOVE ZEROES TO S1."),
                        areaB("MOVE SPACES TO S2."),
                        areaB("DISPLAY \"[\" S1 \"][\" S2 \"]\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "[00000][     ]\n");
    }

    @Test
    void a09_multiTargetNonChainingMove(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "move_alias.cbl", programWithData(
                "MOVE-ALIAS",
                List.of(
                        areaA("01 A PIC 9(4) VALUE 1234."),
                        areaA("01 B PIC 9(2) VALUE 99."),
                        areaA("01 C PIC 9(4) VALUE 0.")
                ),
                List.of(
                        areaB("MOVE A TO B C."),
                        areaB("DISPLAY B \"|\" C."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "34|1234\n");
    }

    @ParameterizedTest(name = "A09 MOVE error: {0}")
    @MethodSource("a09MoveErrorCases")
    void a09_moveErrors(String caseName, String stmtLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-MOVE",
                List.of(areaA("01 WS-N PIC 9(3) VALUE 0.")),
                List.of(areaB(stmtLine), areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a09MoveErrorCases() {
        return Stream.of(
                Arguments.of("literal_numeric_target", "MOVE 5 TO 10."),
                Arguments.of("literal_string_target", "MOVE \"A\" TO \"B\"."),
                Arguments.of("spaces_to_numeric", "MOVE SPACES TO WS-N."),
                Arguments.of("string_to_numeric", "MOVE \"ABC\" TO WS-N.")
        );
    }

    // =========================================================================
    // A10: ADD / SUBTRACT / MULTIPLY Boundaries & Errors (10 cases)
    // =========================================================================

    @Test
    void a10_aliasingSafetyAddSubtractMultiply(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "arith_alias.cbl", programWithData(
                "ARITH-ALIAS",
                List.of(
                        areaA("01 A PIC S9(3) VALUE 5."),
                        areaA("01 B PIC S9(3) VALUE 10."),
                        areaA("01 M PIC 9(3) VALUE 4."),
                        areaA("01 N PIC 9(3) VALUE 3.")
                ),
                List.of(
                        areaB("ADD A TO A B."),
                        areaB("SUBTRACT A FROM A B."),
                        areaB("MULTIPLY M BY M N."),
                        areaB("DISPLAY A \"|\" B \"|\" M \"|\" N."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "000|005|016|012\n");
    }

    @Test
    void a10_literalOperandsWithGiving(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "arith_lit_giv.cbl", programWithData(
                "ARITH-LIT-GIV",
                List.of(
                        areaA("01 R1 PIC 9(3)."),
                        areaA("01 R2 PIC 9(3)."),
                        areaA("01 R3 PIC 9(3).")
                ),
                List.of(
                        areaB("ADD 1 TO 2 GIVING R1."),
                        areaB("SUBTRACT 3 FROM 10 GIVING R2."),
                        areaB("MULTIPLY 6 BY 7 GIVING R3."),
                        areaB("DISPLAY R1 \"|\" R2 \"|\" R3."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "003|007|042\n");
    }

    @Test
    void a10_negativeSubtractionUnsignedVsSigned(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "sub_sign.cbl", programWithData(
                "SUB-SIGN",
                List.of(
                        areaA("01 U PIC 9(3) VALUE 345."),
                        areaA("01 S PIC S9(3) VALUE 345.")
                ),
                List.of(
                        areaB("SUBTRACT 500 FROM U S."),
                        areaB("DISPLAY U \"|\" S."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "155|-155\n");
    }

    @Test
    void a10_leftTruncationAndRoundingModeDown(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "arith_trunc.cbl", programWithData(
                "ARITH-TRUNC",
                List.of(
                        areaA("01 U PIC 9(3) VALUE 900."),
                        areaA("01 D PIC S9(3)V99 COMP-3 VALUE -10.55.")
                ),
                List.of(
                        areaB("ADD 250 TO U."),
                        areaB("MULTIPLY 1.999 BY D."),
                        areaB("DISPLAY U \"|\" D."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "150|-021.08\n");
    }

    @ParameterizedTest(name = "A10 arithmetic error: {0}")
    @MethodSource("a10ArithmeticErrorCases")
    void a10_arithmeticErrors(String caseName, String stmtLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-ARITH",
                List.of(
                        areaA("01 WS-N PIC 9(3) VALUE 10."),
                        areaA("01 WS-STR PIC X(3) VALUE \"ABC\".")
                ),
                List.of(areaB(stmtLine), areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a10ArithmeticErrorCases() {
        return Stream.of(
                Arguments.of("add_literal_target", "ADD 1 TO 5."),
                Arguments.of("subtract_literal_target", "SUBTRACT 1 FROM 5."),
                Arguments.of("multiply_literal_target", "MULTIPLY 2 BY 5."),
                Arguments.of("add_alphanum_operand", "ADD WS-STR TO WS-N."),
                Arguments.of("subtract_alphanum_target", "SUBTRACT 1 FROM WS-STR."),
                Arguments.of("multiply_alphanum_operand", "MULTIPLY WS-STR BY WS-N.")
        );
    }

    // =========================================================================
    // A11: DIVIDE & REMAINDER Boundaries & Errors (9 cases)
    // =========================================================================

    @Test
    void a11_divideIntoVsByIntegerAndDecimalRemainder(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "div_rem.cbl", programWithData(
                "DIV-REM",
                List.of(
                        areaA("01 Q1 PIC 9(2)."),
                        areaA("01 R1 PIC 9(2)."),
                        areaA("01 Q2 PIC 9(2)."),
                        areaA("01 R2 PIC 9(2)."),
                        areaA("01 QD PIC 9V99."),
                        areaA("01 RD PIC 9V99.")
                ),
                List.of(
                        areaB("DIVIDE 10 BY 3 GIVING Q1 REMAINDER R1."),
                        areaB("DIVIDE 3 INTO 10 GIVING Q2 REMAINDER R2."),
                        areaB("DIVIDE 10 BY 3 GIVING QD REMAINDER RD."),
                        areaB("DISPLAY Q1 \"|\" R1 \"|\" Q2 \"|\" R2 \"|\" QD \"|\" RD."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "03|01|03|01|3.33|0.01\n");
    }

    @Test
    void a11_negativeDividendAndDivisorRemainder(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "div_neg_rem.cbl", programWithData(
                "DIV-NEG-REM",
                List.of(
                        areaA("01 Q1 PIC S9(2)."),
                        areaA("01 R1 PIC S9(2)."),
                        areaA("01 Q2 PIC S9(2)."),
                        areaA("01 R2 PIC S9(2)."),
                        areaA("01 Q3 PIC S9(2)."),
                        areaA("01 R3 PIC S9(2)."),
                        areaA("01 QD PIC S9V99."),
                        areaA("01 RD PIC S9V99.")
                ),
                List.of(
                        areaB("DIVIDE -10 BY 3 GIVING Q1 REMAINDER R1."),
                        areaB("DIVIDE 10 BY -3 GIVING Q2 REMAINDER R2."),
                        areaB("DIVIDE -10 BY -3 GIVING Q3 REMAINDER R3."),
                        areaB("DIVIDE -10 BY 3 GIVING QD REMAINDER RD."),
                        areaB("DISPLAY Q1 \"|\" R1 \"|\" Q2 \"|\" R2 \"|\""),
                        areaB("    Q3 \"|\" R3 \"|\" QD \"|\" RD."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "-03|-01|-03|01|03|-01|-3.33|-0.01\n");
    }

    @Test
    void a11_aliasingDivideIntoSelfAndOther(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "div_alias.cbl", programWithData(
                "DIV-ALIAS",
                List.of(
                        areaA("01 A PIC 9(3) VALUE 4."),
                        areaA("01 B PIC 9(3) VALUE 20.")
                ),
                List.of(
                        areaB("DIVIDE A INTO A B."),
                        areaB("DISPLAY A \"|\" B."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "001|005\n");
    }

    @ParameterizedTest(name = "A11 DIVIDE compile error: {0}")
    @MethodSource("a11DivideCompileErrorCases")
    void a11_divideCompileErrors(String caseName, String stmtLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-DIV",
                List.of(
                        areaA("01 WS-N PIC 9(3) VALUE 10."),
                        areaA("01 WS-STR PIC X(3) VALUE \"ABC\".")
                ),
                List.of(areaB(stmtLine), areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a11DivideCompileErrorCases() {
        return Stream.of(
                Arguments.of("divide_by_without_giving", "DIVIDE 10 BY 2."),
                Arguments.of("divide_into_literal_target", "DIVIDE 2 INTO 10."),
                Arguments.of("divide_non_numeric_operand", "DIVIDE WS-STR INTO WS-N."),
                Arguments.of("divide_non_numeric_remainder", "DIVIDE 10 BY 3 GIVING WS-N REMAINDER WS-STR.")
        );
    }

    @ParameterizedTest(name = "A11 DIVIDE by zero cleans temp dir: {0}")
    @MethodSource("a11DivideByZeroCases")
    void a11_divideByZeroRuntimeCleansTempDir(String caseName, List<String> dataLines, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "DIV-ZERO",
                dataLines,
                List.of(
                        areaB("DIVIDE 10 BY WS-Z GIVING WS-Q."),
                        areaB("STOP RUN.")
                )
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit on divide-by-zero (" + caseName + ")");
        assertRuntimeDivideByZeroStderr(res.stderr(), "A11 " + caseName);
    }

    static Stream<Arguments> a11DivideByZeroCases() {
        return Stream.of(
                Arguments.of(
                        "long_div_zero",
                        List.of(areaA("01 WS-Z PIC 9 VALUE 0."), areaA("01 WS-Q PIC 9 VALUE 0."))
                ),
                Arguments.of(
                        "bigdecimal_div_zero",
                        List.of(
                                areaA("01 WS-Z PIC 9V99 COMP-3 VALUE 0."),
                                areaA("01 WS-Q PIC 9V99 COMP-3 VALUE 0.")
                        )
                )
        );
    }

    // =========================================================================
    // A12: COMPUTE Boundaries & Errors (9 cases)
    // =========================================================================

    @Test
    void a12_decimalIntermediateDivisionPrecision(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "cmp_div_prec.cbl", programWithData(
                "CMP-DIV-PREC",
                List.of(
                        areaA("01 N PIC 9(2)."),
                        areaA("01 D1 PIC 9(2)V99."),
                        areaA("01 D2 PIC 9(2)V99.")
                ),
                List.of(
                        areaB("COMPUTE N = 10 / 4 * 2."),
                        areaB("COMPUTE D1 = 1 / 3."),
                        areaB("COMPUTE D2 = 10 / 4."),
                        areaB("DISPLAY N \"|\" D1 \"|\" D2."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "05|00.33|02.50\n");
    }

    @Test
    void a12_cobol85PrecedenceAndAssociativity(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "cmp_prec.cbl", programWithData(
                "CMP-PREC",
                List.of(
                        areaA("01 R1 PIC S9(4)."),
                        areaA("01 R2 PIC S9(4)."),
                        areaA("01 R3 PIC S9(4)."),
                        areaA("01 R4 PIC S9(4)."),
                        areaA("01 R5 PIC 9V999."),
                        areaA("01 R6 PIC S9(4).")
                ),
                List.of(
                        areaB("COMPUTE R1 = -2 ** 2."),
                        areaB("COMPUTE R2 = -(2 ** 2)."),
                        areaB("COMPUTE R3 = 2 ** 3 ** 2."),
                        areaB("COMPUTE R4 = 2 ** (3 ** 2)."),
                        areaB("COMPUTE R5 = 2 ** -3."),
                        areaB("COMPUTE R6 = +2 + 3 * 4 - 6 / 2."),
                        areaB("DISPLAY R1 \"|\" R2 \"|\" R3 \"|\" R4 \"|\" R5 \"|\" R6."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "0004|-0004|0064|0512|0.125|0011\n");
    }

    @Test
    void a12_hyphenatedSubtractionTruncationAndAliasing(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "cmp_edge.cbl", programWithData(
                "CMP-EDGE",
                List.of(
                        areaA("01 WS-A-1 PIC S9(3) VALUE 50."),
                        areaA("01 WS-B-1 PIC S9(3) VALUE 12."),
                        areaA("01 T1 PIC 9(2)."),
                        areaA("01 T2 PIC 9(2)V99.")
                ),
                List.of(
                        areaB("COMPUTE WS-A-1 T1 = WS-A-1 - WS-B-1 + 100."),
                        areaB("COMPUTE T2 = 1999 / 1000."),
                        areaB("DISPLAY WS-A-1 \"|\" T1 \"|\" T2."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "138|38|01.99\n");
    }

    @ParameterizedTest(name = "A12 COMPUTE compile error: {0}")
    @MethodSource("a12ComputeErrorCases")
    void a12_computeCompileErrors(String caseName, String stmtLine, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-CMP",
                List.of(
                        areaA("01 WS-N PIC 9(3) VALUE 10."),
                        areaA("01 WS-STR PIC X(3) VALUE \"ABC\".")
                ),
                List.of(areaB(stmtLine), areaB("STOP RUN."))
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a12ComputeErrorCases() {
        return Stream.of(
                Arguments.of("missing_equals", "COMPUTE WS-N 1 + 2."),
                Arguments.of("unbalanced_open_paren", "COMPUTE WS-N = (1 + 2."),
                Arguments.of("unbalanced_close_paren", "COMPUTE WS-N = 1 + 2)."),
                Arguments.of("non_numeric_target", "COMPUTE WS-STR = 1 + 2."),
                Arguments.of("non_numeric_operand", "COMPUTE WS-N = WS-STR + 1.")
        );
    }

    @Test
    void a12_computeDivideByZeroCleansTempDir(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "cmp_div_zero.cbl", programWithData(
                "CMP-DIV-ZERO",
                List.of(
                        areaA("01 Z PIC 9 VALUE 0."),
                        areaA("01 R PIC 9(2).")
                ),
                List.of(
                        areaB("COMPUTE R = 10 / Z."),
                        areaB("STOP RUN.")
                )
        ));
        ProcessResult res = runClean(cbl, tmp);
        assertNotEquals(0, res.exitCode(), "Expected non-zero exit on COMPUTE divide-by-zero");
        assertRuntimeDivideByZeroStderr(res.stderr(), "A12 COMPUTE divide-by-zero");
    }

    // =========================================================================
    // A13: IF & Conditions Boundaries & Errors (11 cases)
    // =========================================================================

    @Test
    void a13_singlePeriodClosesMultipleNestedIfs(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "if_multi_dot.cbl", programWithData(
                "IF-MULTI-DOT",
                List.of(
                        areaA("01 A PIC 9 VALUE 0."),
                        areaA("01 B PIC 9 VALUE 1."),
                        areaA("01 C PIC 9 VALUE 1.")
                ),
                List.of(
                        areaB("IF A = 1"),
                        areaB("    IF B = 1"),
                        areaB("        DISPLAY \"IN2\"."),
                        areaB("DISPLAY \"OUT2\"."),
                        areaB("IF A = 1"),
                        areaB("    IF B = 1"),
                        areaB("        IF C = 1"),
                        areaB("            DISPLAY \"IN3\"."),
                        areaB("DISPLAY \"OUT3\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "OUT2\nOUT3\n");
    }

    @Test
    void a13_endIfInsidePeriodTerminatedIf(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "if_mixed.cbl", programWithData(
                "IF-MIXED",
                List.of(
                        areaA("01 A PIC 9 VALUE 1."),
                        areaA("01 B PIC 9 VALUE 0.")
                ),
                List.of(
                        areaB("IF A = 1"),
                        areaB("    IF B = 1"),
                        areaB("        DISPLAY \"IN-T\""),
                        areaB("    ELSE"),
                        areaB("        DISPLAY \"IN-F\""),
                        areaB("    END-IF"),
                        areaB("    DISPLAY \"STILL-OUTER\"."),
                        areaB("DISPLAY \"AFTER\"."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "IN-F\nSTILL-OUTER\nAFTER\n");
    }

    @Test
    void a13_greaterOrLessThanFollowedByBooleanOrNotSwallowed(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "if_or_disamb.cbl", programWithData(
                "IF-OR-DISAMB",
                List.of(
                        areaA("01 A PIC 9 VALUE 1."),
                        areaA("01 B PIC 9 VALUE 5."),
                        areaA("01 C PIC 9 VALUE 3."),
                        areaA("01 D PIC 9 VALUE 3.")
                ),
                List.of(
                        areaB("IF A GREATER THAN B OR C = D"),
                        areaB("    DISPLAY \"GT-OR-OK\""),
                        areaB("END-IF."),
                        areaB("IF B LESS THAN A OR C = D"),
                        areaB("    DISPLAY \"LT-OR-OK\""),
                        areaB("END-IF."),
                        areaB("IF A GREATER THAN OR EQUAL TO 1"),
                        areaB("    DISPLAY \"GE-OK\""),
                        areaB("END-IF."),
                        areaB("IF A LESS OR EQUAL 1"),
                        areaB("    DISPLAY \"LE-OK\""),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "GT-OR-OK\nLT-OR-OK\nGE-OK\nLE-OK\n");
    }

    @Test
    void a13_booleanPrecedenceNotOverAndOverOr(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "if_bool_prec.cbl", programWithData(
                "IF-BOOL-PREC",
                List.of(
                        areaA("01 T PIC 9 VALUE 1."),
                        areaA("01 F PIC 9 VALUE 0.")
                ),
                List.of(
                        areaB("IF T = 1 OR F = 1 AND F = 9"),
                        areaB("    DISPLAY \"P1-OK\""),
                        areaB("END-IF."),
                        areaB("IF NOT F = 1 AND T = 1"),
                        areaB("    DISPLAY \"P2-OK\""),
                        areaB("END-IF."),
                        areaB("IF NOT T = 1 AND F = 1"),
                        areaB("    DISPLAY \"P3-BAD\""),
                        areaB("ELSE"),
                        areaB("    DISPLAY \"P3-OK\""),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "P1-OK\nP2-OK\nP3-OK\n");
    }

    @Test
    void a13_bigDecimalCrossScaleAndRightSpacePaddedStringComparisons(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "if_cmp_sem.cbl", programWithData(
                "IF-CMP-SEM",
                List.of(
                        areaA("01 N-INT PIC 9(2) VALUE 5."),
                        areaA("01 N-D2 PIC 9(2)V99 VALUE 5.00."),
                        areaA("01 N-D4 PIC 9(2)V9999 COMP-3 VALUE 5.0000."),
                        areaA("01 S-HI PIC X(5) VALUE \"HI\"."),
                        areaA("01 S-BL PIC X(4) VALUE SPACES."),
                        areaA("01 S-AB PIC X(5) VALUE \"AB\".")
                ),
                List.of(
                        areaB("IF N-INT = N-D2 AND N-D2 = N-D4"),
                        areaB("    DISPLAY \"DEC-EQ\""),
                        areaB("END-IF."),
                        areaB("IF S-HI = \"HI\" AND \"HI\" = S-HI"),
                        areaB("    DISPLAY \"STR-EQ\""),
                        areaB("END-IF."),
                        areaB("IF S-BL = SPACES"),
                        areaB("    DISPLAY \"SPC-EQ\""),
                        areaB("END-IF."),
                        areaB("IF S-AB < \"AB!\""),
                        areaB("    DISPLAY \"STR-LT\""),
                        areaB("END-IF."),
                        areaB("STOP RUN.")
                )
        ));
        runAndAssertExactStdout(cbl, tmp, "DEC-EQ\nSTR-EQ\nSPC-EQ\nSTR-LT\n");
    }

    @ParameterizedTest(name = "A13 IF/condition error: {0}")
    @MethodSource("a13ConditionalErrorCases")
    void a13_conditionalErrors(String caseName, List<String> procLines, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, caseName + ".cbl", programWithData(
                "BAD-IF",
                List.of(
                        areaA("01 X PIC 9 VALUE 1."),
                        areaA("01 WS-STR PIC X(3) VALUE \"ABC\".")
                ),
                procLines
        ));
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a13ConditionalErrorCases() {
        return Stream.of(
                Arguments.of("stray_else", List.of(areaB("ELSE DISPLAY \"X\"."), areaB("STOP RUN."))),
                Arguments.of("stray_end_if", List.of(areaB("END-IF."), areaB("STOP RUN."))),
                Arguments.of(
                        "duplicate_else",
                        List.of(
                                areaB("IF X = 1 DISPLAY \"A\" ELSE DISPLAY \"B\""),
                                areaB("ELSE DISPLAY \"C\" END-IF."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of("unclosed_if_at_eof", List.of(areaB("IF X = 1 DISPLAY \"NO-DOT\""))),
                Arguments.of(
                        "numeric_vs_string_literal",
                        List.of(areaB("IF X = \"ABC\" DISPLAY \"BAD\" END-IF."), areaB("STOP RUN."))
                ),
                Arguments.of(
                        "numeric_vs_alphanum_var",
                        List.of(areaB("IF X = WS-STR DISPLAY \"BAD\" END-IF."), areaB("STOP RUN."))
                )
        );
    }

    // =========================================================================
    // A14: STOP RUN Dead-Code Safety & 11 Deferred Phase 2/3 Non-Goals (14 cases)
    // =========================================================================

    @Test
    void a14_stopRunTopLevelWithDeadStatements(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "stop_top_dead.cbl", programWithData(
                "STOP-TOP-DEAD",
                List.of(areaA("01 WS-X PIC 9 VALUE 0.")),
                List.of(
                        areaB("DISPLAY \"ALIVE\"."),
                        areaB("STOP RUN."),
                        areaB("DISPLAY \"DEAD-1\"."),
                        areaB("MOVE 1 TO WS-X."),
                        areaB("DISPLAY WS-X.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "StopTopDead");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("ALIVE\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a14_stopRunInsideIfWithDeadCodeInSameBranch(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "stop_branch_dead.cbl", programWithData(
                "STOP-BRANCH-DEAD",
                List.of(
                        areaA("01 A PIC 9 VALUE 0."),
                        areaA("01 B PIC 9 VALUE 1.")
                ),
                List.of(
                        areaB("IF A = 1"),
                        areaB("    DISPLAY \"NO\""),
                        areaB("    STOP RUN"),
                        areaB("    DISPLAY \"DEAD-A\""),
                        areaB("END-IF."),
                        areaB("DISPLAY \"MID\"."),
                        areaB("IF B = 1"),
                        areaB("    DISPLAY \"HIT\""),
                        areaB("    STOP RUN"),
                        areaB("    DISPLAY \"DEAD-B\""),
                        areaB("END-IF."),
                        areaB("DISPLAY \"NEVER\"."),
                        areaB("STOP RUN.")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "StopBranchDead");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("MID\nHIT\n", res.javaResult().normalizedStdout());
    }

    @Test
    void a14_stopRunInBothIfAndElseWithTrailingDeadCode(@TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "stop_both_dead.cbl", programWithData(
                "STOP-BOTH-DEAD",
                List.of(areaA("01 X PIC 9 VALUE 2.")),
                List.of(
                        areaB("IF X = 1"),
                        areaB("    DISPLAY \"T\""),
                        areaB("    STOP RUN"),
                        areaB("ELSE"),
                        areaB("    DISPLAY \"F\""),
                        areaB("    STOP RUN"),
                        areaB("END-IF."),
                        areaB("DISPLAY \"AFTER-BOTH-DEAD\".")
                )
        ));
        StandaloneResult res = buildCompileAndRunStandalone(cbl, tmp.resolve("out"), tmp, "StopBothDead");
        assertEquals(0, res.javaResult().exitCode(), res.javaResult().stderr());
        assertEquals("F\n", res.javaResult().normalizedStdout());
    }

    @ParameterizedTest(name = "A14 deferred Phase 2/3 non-goal rejected: {0}")
    @MethodSource("a14DeferredNonGoalCases")
    void a14_deferredPhase2And3NonGoalsRejected(String caseName, String source, @TempDir Path tmp) {
        Path cbl = writeCobol(tmp, "nongoal_" + caseName + ".cbl", source);
        assertSourceErrorOnBuildAndRun(cbl, tmp);
    }

    static Stream<Arguments> a14DeferredNonGoalCases() {
        return Stream.of(
                Arguments.of(
                        "group_item_05",
                        programWithData(
                                "NG-GROUP",
                                List.of(
                                        areaA("01 WS-REC."),
                                        areaB("05 WS-FIELD PIC X(4).")
                                ),
                                List.of(areaB("STOP RUN."))
                        )
                ),
                Arguments.of(
                        "level_88_condition",
                        programWithData(
                                "NG-88",
                                List.of(
                                        areaA("01 WS-FLAG PIC 9 VALUE 1."),
                                        areaB("88 IS-ON VALUE 1.")
                                ),
                                List.of(areaB("STOP RUN."))
                        )
                ),
                Arguments.of(
                        "perform_statement",
                        minimalProgram(
                                "NG-PERFORM",
                                areaB("PERFORM 3 TIMES"),
                                areaB("    DISPLAY \"X\""),
                                areaB("END-PERFORM."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "rounded_clause",
                        programWithData(
                                "NG-ROUNDED",
                                List.of(areaA("01 WS-N PIC 9(2) VALUE 0.")),
                                List.of(
                                        areaB("ADD 1.6 TO WS-N ROUNDED."),
                                        areaB("STOP RUN.")
                                )
                        )
                ),
                Arguments.of(
                        "on_size_error_clause",
                        programWithData(
                                "NG-SIZE-ERR",
                                List.of(areaA("01 WS-N PIC 9(2) VALUE 0.")),
                                List.of(
                                        areaB("ADD 999 TO WS-N ON SIZE ERROR DISPLAY \"OVF\"."),
                                        areaB("STOP RUN.")
                                )
                        )
                ),
                Arguments.of(
                        "file_section",
                        lines(
                                areaA("IDENTIFICATION DIVISION."),
                                areaA("PROGRAM-ID. NG-FILE."),
                                areaA("DATA DIVISION."),
                                areaA("FILE SECTION."),
                                areaA("PROCEDURE DIVISION."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "occurs_clause",
                        programWithData(
                                "NG-OCCURS",
                                List.of(areaA("01 WS-ARR PIC 9(2) OCCURS 5 TIMES.")),
                                List.of(areaB("STOP RUN."))
                        )
                ),
                Arguments.of(
                        "redefines_clause",
                        programWithData(
                                "NG-REDEF",
                                List.of(
                                        areaA("01 WS-A PIC 9(4)."),
                                        areaA("01 WS-B REDEFINES WS-A PIC X(4).")
                                ),
                                List.of(areaB("STOP RUN."))
                        )
                ),
                Arguments.of(
                        "go_to_statement",
                        minimalProgram(
                                "NG-GOTO",
                                areaB("GO TO DONE-PARA."),
                                areaB("STOP RUN.")
                        )
                ),
                Arguments.of(
                        "evaluate_statement",
                        programWithData(
                                "NG-EVAL",
                                List.of(areaA("01 WS-N PIC 9 VALUE 1.")),
                                List.of(
                                        areaB("EVALUATE WS-N WHEN 1 DISPLAY \"ONE\" END-EVALUATE."),
                                        areaB("STOP RUN.")
                                )
                        )
                ),
                Arguments.of(
                        "accept_statement",
                        programWithData(
                                "NG-ACCEPT",
                                List.of(areaA("01 WS-N PIC 9 VALUE 0.")),
                                List.of(
                                        areaB("ACCEPT WS-N."),
                                        areaB("STOP RUN.")
                                )
                        )
                )
        );
    }
}
