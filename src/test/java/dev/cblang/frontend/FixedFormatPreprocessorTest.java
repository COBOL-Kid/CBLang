package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.Severity;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import org.junit.jupiter.api.Test;

class FixedFormatPreprocessorTest {

    private static String line(String seq, char indicator, String content) {
        if (seq.length() != 6) {
            throw new IllegalArgumentException("Sequence area must be 6 chars");
        }
        return seq + indicator + content;
    }

    private static String padTo(String text, int width) {
        if (text.length() > width) {
            throw new IllegalArgumentException("Text exceeds width " + width + ": " + text.length());
        }
        return text + " ".repeat(width - text.length());
    }

    @Test
    void preprocessedSourceValidatesInvariantsDefensivelyClonesAndComputesSpans() {
        int[] lines = {1, 1, 2, 2};
        int[] cols = {60, 61, 12, 13};
        SourcePosition eof = new SourcePosition("prog.cbl", 2, 14);
        PreprocessedSource src = new PreprocessedSource("prog.cbl", "ABcd", lines, cols, eof);

        // Mutating caller arrays must not affect PreprocessedSource.
        lines[0] = 99;
        cols[0] = 99;

        assertEquals("prog.cbl", src.sourceName());
        assertEquals("ABcd", src.text());
        assertEquals(4, src.length());
        assertFalse(src.isEmpty());
        assertEquals('A', src.charAt(0));
        assertEquals(1, src.lineAt(0));
        assertEquals(60, src.columnAt(0));
        assertEquals(new SourcePosition("prog.cbl", 2, 12), src.positionAt(2));
        assertEquals("Bc", src.substring(1, 3));
        assertEquals(eof, src.eofPosition());

        assertEquals(new SourceSpan("prog.cbl", 1, 60, 1, 60), src.span(0, 1));
        assertEquals(new SourceSpan("prog.cbl", 1, 60, 2, 13), src.span(0, 4));

        assertThrows(IndexOutOfBoundsException.class, () -> src.span(-1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> src.span(0, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> src.span(5, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> src.charAt(4));
        assertThrows(IndexOutOfBoundsException.class, () -> src.lineAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> src.columnAt(4));
        assertThrows(IllegalArgumentException.class, () -> src.span(2, 2));
        assertThrows(IllegalArgumentException.class, () -> src.span(3, 1));

        assertThrows(NullPointerException.class, () -> new PreprocessedSource(null, "", new int[0], new int[0], eof));
        assertThrows(NullPointerException.class, () -> new PreprocessedSource("p.cbl", null, new int[0], new int[0], eof));
        assertThrows(NullPointerException.class, () -> new PreprocessedSource("p.cbl", "", null, new int[0], eof));
        assertThrows(NullPointerException.class, () -> new PreprocessedSource("p.cbl", "", new int[0], null, eof));
        assertThrows(NullPointerException.class, () -> new PreprocessedSource("p.cbl", "", new int[0], new int[0], null));

        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("prog.cbl", "AB", new int[] {1}, new int[] {1, 2}, eof));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("other.cbl", "", new int[0], new int[0], eof));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("prog.cbl", "A", new int[] {0}, new int[] {1}, eof));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("prog.cbl", "A", new int[] {1}, new int[] {0}, eof));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("prog.cbl", "AB", new int[] {2, 1}, new int[] {1, 5}, eof));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PreprocessedSource("prog.cbl", "AB", new int[] {1, 1}, new int[] {10, 9}, eof));
    }

    @Test
    void stripsSequenceAndIdentificationColumnsNormalizesLineEndingsAndComputesEof() {
        DiagnosticBag emptyBag = new DiagnosticBag();
        PreprocessedSource empty = FixedFormatPreprocessor.preprocess("e.cbl", "", emptyBag);
        assertTrue(empty.isEmpty());
        assertEquals(new SourcePosition("e.cbl", 1, 1), empty.eofPosition());
        assertFalse(emptyBag.hasErrors());
        assertFalse(emptyBag.hasWarnings());

        PreprocessedSource singleNl = FixedFormatPreprocessor.preprocess("nl.cbl", "\r\n", new DiagnosticBag());
        assertTrue(singleNl.isEmpty());
        assertEquals(new SourcePosition("nl.cbl", 2, 1), singleNl.eofPosition());

        String col71Line = padTo(line("000100", ' ', "IDENTIFICATION DIVISION."), 71);
        String col72WithId = padTo(line("\"00200", ' ', "    DISPLAY \"HI\"."), 72) + "\"IGNORED";
        String blankWithId = padTo(line("000300", ' ', ""), 72) + "IDENT738";
        String raw = col71Line + "\r\n"
                + "000150\r\n" // length 6: sequence only (CRLF must not leak '\r' into col 7)
                + "000160 \r" // length 7: space indicator only
                + blankWithId + "\n"
                + col72WithId;

        DiagnosticBag bag = new DiagnosticBag();
        PreprocessedSource out = FixedFormatPreprocessor.preprocess("test.cbl", raw, bag);
        assertFalse(bag.hasErrors());
        assertFalse(bag.hasWarnings());
        assertFalse(out.text().contains("\r"));

        String[] logicalLines = out.text().split("\n", -1);
        assertEquals(2, logicalLines.length);
        assertEquals(64, logicalLines[0].length()); // cols 8..71 inclusive
        assertTrue(logicalLines[0].startsWith("IDENTIFICATION DIVISION."));
        assertEquals(65, logicalLines[1].length()); // cols 8..72 inclusive
        assertTrue(logicalLines[1].startsWith("    DISPLAY \"HI\"."));
        assertFalse(logicalLines[1].contains("IGNORED"));

        // Area A starts at col 8 on line 1; Area B starts at col 12 on line 5.
        assertEquals(new SourcePosition("test.cbl", 1, 8), out.positionAt(0));
        int line2Start = logicalLines[0].length() + 1;
        assertEquals('\n', out.charAt(logicalLines[0].length()));
        assertEquals(new SourcePosition("test.cbl", 1, 72), out.positionAt(logicalLines[0].length()));
        assertEquals(new SourcePosition("test.cbl", 5, 8), out.positionAt(line2Start));
        assertEquals('D', out.charAt(line2Start + 4));
        assertEquals(new SourcePosition("test.cbl", 5, 12), out.positionAt(line2Start + 4));

        // Final line has no trailing newline (len 80 -> EOF at line 5, col 81).
        assertEquals(new SourcePosition("test.cbl", 5, 81), out.eofPosition());
    }

    @Test
    void ignoresCommentAndDebugIndicatorsAndRecoversFromInvalidIndicator() {
        String raw = String.join(
                "\n",
                "000100*",
                line("000200", '/', "FORM FEED COMMENT"),
                line("000300", 'D', "DISPLAY \"DEBUG UPPER\"."),
                "000400d",
                line("000500", ' ', "    DISPLAY \"OK1\"."),
                line("000600", 'X', "    DISPLAY \"BAD\"."),
                "000700\t    DISPLAY \"TAB\".",
                "000800?",
                line("000900", ' ', "    DISPLAY \"OK2\"."))
                + "\n";

        DiagnosticBag bag = new DiagnosticBag();
        PreprocessedSource out = FixedFormatPreprocessor.preprocess("ind.cbl", raw, bag);

        assertEquals("    DISPLAY \"OK1\".\n    DISPLAY \"OK2\".", out.text());
        assertEquals(new SourcePosition("ind.cbl", 10, 1), out.eofPosition());
        assertFalse(bag.hasWarnings());
        assertEquals(3, bag.errors().size());
        assertEquals(new SourcePosition("ind.cbl", 6, 7), bag.errors().get(0).position());
        assertEquals(new SourcePosition("ind.cbl", 7, 7), bag.errors().get(1).position());
        assertTrue(bag.errors().get(1).message().contains("\\t"));
        assertEquals(new SourcePosition("ind.cbl", 8, 7), bag.errors().get(2).position());
    }

    @Test
    void continuesStringLiteralsWithCol72PaddingQuoteTrapsAndInterveningLines() {
        // Case 1: Short line padding + intervening comment/debug/blank/short/73+-only lines + 3-line bare quote
        String line1 = line("000100", ' ', "    DISPLAY \"AB"); // len 22 -> 50 pad spaces (cols 23..72)
        String line2 = line("000200", '*', "INTERVENING COMMENT");
        String line3 = line("000300", 'd', "INTERVENING DEBUG");
        String line4 = "000400";
        String line5 = padTo(line("000500", ' ', ""), 72) + "7380TEXT";
        String line6 = line("000600", '-', "    \""); // bare quote at col 12 -> 60 pad spaces (cols 13..72)
        String line7 = line("000700", '-', "    \"\"\"CD\" WITH NO ADVANCING."); // doubled quote after opening quote
        String raw1 = String.join("\n", line1, line2, line3, line4, line5, line6, line7);

        DiagnosticBag bag1 = new DiagnosticBag();
        PreprocessedSource out1 = FixedFormatPreprocessor.preprocess("str.cbl", raw1, bag1);
        assertFalse(bag1.hasErrors());
        assertFalse(bag1.hasWarnings());

        String expected = "    DISPLAY \"AB"
                + " ".repeat(50)
                + " ".repeat(60)
                + "\"\"CD\" WITH NO ADVANCING.";
        assertEquals(expected, out1.text());

        int pad1Start = "    DISPLAY \"AB".length();
        assertEquals(new SourcePosition("str.cbl", 1, 23), out1.positionAt(pad1Start));
        assertEquals(new SourcePosition("str.cbl", 1, 72), out1.positionAt(pad1Start + 49));
        assertEquals(new SourcePosition("str.cbl", 6, 13), out1.positionAt(pad1Start + 50));
        assertEquals(new SourcePosition("str.cbl", 6, 72), out1.positionAt(pad1Start + 109));
        assertEquals(new SourcePosition("str.cbl", 7, 13), out1.positionAt(pad1Start + 110));

        // Case 2: Exact 72-col doubled-quote trap (cols 71-72 = "") stays open; quote in col 73+ ignored;
        // single-quote continuation and uncontinued unclosed string (no col-72 padding).
        String trapLine1 = padTo(line("000100", ' ', "    DISPLAY \""), 70) + "\"\"" + "\"CLOSING_IGNORED";
        String trapLine2 = line("000200", '-', "    \"END\".");
        String singleQ1 = padTo(line("000300", ' ', "    DISPLAY 'IT\"S"), 72); // exact 72 cols -> 0 pad spaces
        String singleQ2 = line("000400", '-', "    ' OK'.");
        String closedAt72 = padTo(line("000500", ' ', "    DISPLAY "), 70) + "\"\""; // empty string at cols 71-72
        String unclosed = line("000600", ' ', "    DISPLAY \"UNCLOSED");
        String nextNormal = line("000700", ' ', "    STOP RUN.");
        String raw2 = String.join("\n", trapLine1, trapLine2, singleQ1, singleQ2, closedAt72, unclosed, nextNormal);

        DiagnosticBag bag2 = new DiagnosticBag();
        PreprocessedSource out2 = FixedFormatPreprocessor.preprocess("traps.cbl", raw2, bag2);
        assertFalse(bag2.hasErrors());
        assertFalse(bag2.hasWarnings());

        String[] logical = out2.text().split("\n", -1);
        assertEquals(5, logical.length);
        assertTrue(logical[0].endsWith("\"\"END\"."));
        assertEquals(65 + "END\".".length(), logical[0].length()); // 0 extra pad spaces after col 72
        assertEquals(65 + " OK'.".length(), logical[1].length());
        assertTrue(logical[1].startsWith("    DISPLAY 'IT\"S") && logical[1].endsWith(" OK'."));
        assertTrue(logical[2].endsWith("\"\""));
        assertEquals("    DISPLAY \"UNCLOSED", logical[3]); // uncontinued unclosed string is NOT padded
        assertEquals("    STOP RUN.", logical[4]);

        // Case 3 (BUG-5): ANSI COBOL-85 split doubled-quote across col 72 -> continuation boundary:
        // double quote, single quote, trailing """ closing at col 14, and 3-line split continuing onto line 3.
        String splitD1 = padTo(line("000100", ' ', "    DISPLAY \"A"), 71) + "\""; // col 72 is '"'
        String splitD2 = line("000200", '-', "    \"\"B\".");
        String splitS1 = padTo(line("000300", ' ', "    DISPLAY 'A"), 71) + "'"; // col 72 is '\''
        String splitS2 = line("000400", '-', "    ''B'.");
        String splitClose1 = padTo(line("000500", ' ', "    DISPLAY \"Z"), 71) + "\"";
        String splitClose2 = line("000600", '-', "    \"\"\".");
        String split3L1 = padTo(line("000700", ' ', "    DISPLAY \"M"), 71) + "\"";
        String split3L2 = line("000800", '-', "    \"\""); // len 13 -> pads 59 spaces (cols 14..72) onto line 3
        String split3L3 = line("000900", '-', "    \"C\".");
        String raw3 = String.join(
                "\n",
                splitD1, splitD2, splitS1, splitS2, splitClose1, splitClose2, split3L1, split3L2, split3L3);

        DiagnosticBag bag3 = new DiagnosticBag();
        PreprocessedSource out3 = FixedFormatPreprocessor.preprocess("split72.cbl", raw3, bag3);
        assertFalse(bag3.hasErrors(), () -> "Errors: " + bag3.errors());
        assertFalse(bag3.hasWarnings(), () -> "Warnings: " + bag3.warnings());
        String[] splitLines = out3.text().split("\n", -1);
        assertEquals(4, splitLines.length);
        assertTrue(splitLines[0].endsWith(" \"\"B\".") || splitLines[0].endsWith("\"\"B\"."));
        assertEquals(65 + "\"B\".".length(), splitLines[0].length());
        assertTrue(splitLines[1].endsWith("''B'."));
        assertEquals(65 + "'B'.".length(), splitLines[1].length());
        assertTrue(splitLines[2].endsWith("\"\"\"."));
        assertEquals(65 + "\"\".".length(), splitLines[2].length());
        assertTrue(splitLines[3].endsWith("\"\"" + " ".repeat(59) + "C\"."));
        assertEquals(65 + 1 + 59 + "C\".".length(), splitLines[3].length());
        // Exact source coordinates across line 1 col 72 -> line 2 col 13.
        assertEquals(new SourcePosition("split72.cbl", 1, 72), out3.positionAt(64));
        assertEquals(new SourcePosition("split72.cbl", 2, 13), out3.positionAt(65));
        assertEquals(new SourcePosition("split72.cbl", 2, 14), out3.positionAt(66));

        // Col-72 closing quote followed by non-quote '-' continuation token (e.g. '.') still succeeds with 0 errors.
        String col72ContDotRaw = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"OK"), 71) + "\"",
                line("000200", '-', "    ."));
        DiagnosticBag col72ContDotBag = new DiagnosticBag();
        PreprocessedSource col72ContDotOut = FixedFormatPreprocessor.preprocess("c72dot.cbl", col72ContDotRaw, col72ContDotBag);
        assertFalse(col72ContDotBag.hasErrors(), () -> "Errors: " + col72ContDotBag.errors());
        assertFalse(col72ContDotBag.hasWarnings(), () -> "Warnings: " + col72ContDotBag.warnings());
        assertTrue(col72ContDotOut.text().endsWith("\"."));
        assertEquals(66, col72ContDotOut.text().length());
    }

    @Test
    void continuesNonLiteralTokensAcrossMultipleLinesAndMixedChains() {
        String line5 = line("000500", '-', "    NAME TO WS-OUT DISPLAY \"HI");
        assertEquals(37, line5.length());
        String raw = String.join(
                "\n",
                line("000100", ' ', "    MOVE WS-LONG-    "), // trailing spaces truncated before attach
                line("000200", '-', "    "), // blank non-literal continuation is a no-op
                line("000300", '*', "COMMENT"),
                line("000400", '-', "    MIDDLE-"),
                line5, // mixed: opens string on cont line
                line("000600", '-', "    \"!\" WS-A"), // closes string, leaves trailing token
                line("000700", '-', "    -B."));

        DiagnosticBag bag = new DiagnosticBag();
        PreprocessedSource out = FixedFormatPreprocessor.preprocess("cont.cbl", raw, bag);
        assertFalse(bag.hasErrors());
        assertFalse(bag.hasWarnings());

        // Line 5 is len 37 -> pads 35 spaces (cols 38..72) before line 6's '!'
        String expected = "    MOVE WS-LONG-MIDDLE-NAME TO WS-OUT DISPLAY \"HI"
                + " ".repeat(35)
                + "!\" WS-A-B.";
        assertEquals(expected, out.text());

        int idStart = out.text().indexOf("WS-LONG-MIDDLE-NAME");
        int idEnd = idStart + "WS-LONG-MIDDLE-NAME".length();
        assertEquals(new SourceSpan("cont.cbl", 1, 17, 5, 15), out.span(idStart, idEnd));
    }

    @Test
    void warnsOnNonBlankAreaAInContinuationLinesAndRecovers() {
        // Subcase 1: continuation quote placed in Area A (col 9) -> warning only, recovers cleanly.
        String raw1 = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"A"), 72),
                line("000200", '-', " \"B\"."));
        DiagnosticBag bag1 = new DiagnosticBag();
        PreprocessedSource out1 = FixedFormatPreprocessor.preprocess("a1.cbl", raw1, bag1);
        assertFalse(bag1.hasErrors());
        assertEquals(1, bag1.warnings().size());
        assertEquals(new SourcePosition("a1.cbl", 2, 9), bag1.warnings().get(0).position());
        assertTrue(out1.text().endsWith("B\"."));

        // Subcase 2 (BUG-4): stray non-quote Area A text before Area B quote MUST error at col 8 (no silent drop).
        String raw2 = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"A"), 72),
                line("000200", '-', "XX  \"B\"."));
        DiagnosticBag bag2 = new DiagnosticBag();
        FixedFormatPreprocessor.preprocess("a2.cbl", raw2, bag2);
        assertEquals(1, bag2.errors().size(), () -> "Errors: " + bag2.errors());
        assertEquals(new SourcePosition("a2.cbl", 2, 8), bag2.errors().get(0).position());
        assertTrue(bag2.errors().get(0).message().contains("Expected opening quote"));
        assertEquals(1, bag2.warnings().size());
        assertEquals(new SourcePosition("a2.cbl", 2, 8), bag2.warnings().get(0).position());

        String raw2b = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"A"), 72),
                line("000200", '-', "B\"C \"B\"."));
        DiagnosticBag bag2b = new DiagnosticBag();
        FixedFormatPreprocessor.preprocess("a2b.cbl", raw2b, bag2b);
        assertEquals(1, bag2b.errors().size(), () -> "Errors: " + bag2b.errors());
        assertEquals(new SourcePosition("a2b.cbl", 2, 8), bag2b.errors().get(0).position());

        // Subcase 3: non-literal continuation content starting in Area A (col 10) -> warning only, recovers cleanly.
        String raw3 = String.join(
                "\n",
                line("000100", ' ', "    MOVE WS-"),
                line("000200", '-', "  NAME TO WS-B."));
        DiagnosticBag bag3 = new DiagnosticBag();
        PreprocessedSource out3 = FixedFormatPreprocessor.preprocess("a3.cbl", raw3, bag3);
        assertFalse(bag3.hasErrors());
        assertEquals(1, bag3.warnings().size());
        assertEquals(new SourcePosition("a3.cbl", 2, 10), bag3.warnings().get(0).position());
        assertEquals("    MOVE WS-NAME TO WS-B.", out3.text());
    }

    @Test
    void reportsErrorsForOrphanAndMalformedContinuationsAndRejectsNulls() {
        // Orphan '-' at start (even with Area A text -> only ERROR at col 7, no Area A warning)
        // and orphan '-' after comment/debug/blank.
        String orphanRaw = String.join(
                "\n",
                line("000100", '-', "XX  \"ORPHAN\""),
                line("000200", '*', "COMMENT"),
                line("000300", 'D', "DEBUG"),
                line("000400", ' ', "    "),
                line("000500", '-', "    \"STILL-ORPHAN\""),
                line("000600", ' ', "    STOP RUN."));
        DiagnosticBag orphanBag = new DiagnosticBag();
        PreprocessedSource orphanOut = FixedFormatPreprocessor.preprocess("orphan.cbl", orphanRaw, orphanBag);
        assertEquals("    STOP RUN.", orphanOut.text());
        assertFalse(orphanBag.hasWarnings());
        assertEquals(2, orphanBag.errors().size());
        assertEquals(new SourcePosition("orphan.cbl", 1, 7), orphanBag.errors().get(0).position());
        assertEquals(new SourcePosition("orphan.cbl", 5, 7), orphanBag.errors().get(1).position());

        // BUG-3: Tab blankness consistency — tab-only line does NOT activate continuation; trailing tab
        // is stripped on word continuation; Area B tab before continuation quote is skipped; tab in string preserved.
        String tabOrphanRaw = String.join(
                "\n",
                line("000100", ' ', "\t"),
                line("000200", '-', "    DISPLAY \"NO\"."));
        DiagnosticBag tabOrphanBag = new DiagnosticBag();
        FixedFormatPreprocessor.preprocess("taborphan.cbl", tabOrphanRaw, tabOrphanBag);
        assertEquals(1, tabOrphanBag.errors().size(), () -> "Errors: " + tabOrphanBag.errors());
        assertEquals(new SourcePosition("taborphan.cbl", 2, 7), tabOrphanBag.errors().get(0).position());
        assertFalse(tabOrphanBag.hasWarnings());

        String tabContRaw = String.join(
                "\n",
                line("000100", ' ', "    DISPLAY WS-\t"),
                line("000200", '-', "    X."),
                padTo(line("000300", ' ', "    DISPLAY \"A\t"), 72),
                line("000400", '-', "    \t\"B\"."));
        DiagnosticBag tabContBag = new DiagnosticBag();
        PreprocessedSource tabContOut = FixedFormatPreprocessor.preprocess("tabcont.cbl", tabContRaw, tabContBag);
        assertFalse(tabContBag.hasErrors(), () -> "Errors: " + tabContBag.errors());
        assertFalse(tabContBag.hasWarnings(), () -> "Warnings: " + tabContBag.warnings());
        String[] tabLines = tabContOut.text().split("\n", -1);
        assertEquals("    DISPLAY WS-X.", tabLines[0]);
        assertTrue(tabLines[1].startsWith("    DISPLAY \"A\t") && tabLines[1].endsWith("B\"."));

        // Malformed string continuations: blank, wrong quote, missing quote, Area A garbage + missing quote;
        // then recovery with valid continuation on line 6.
        String badStrRaw = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"HI"), 72),
                "000200-",
                line("000300", '-', "    'WRONG'"),
                line("000400", '-', "    NOQUOTE\""),
                line("000500", '-', "XX  STILLBAD\""),
                line("000600", '-', "    \"!\"."));
        DiagnosticBag badStrBag = new DiagnosticBag();
        PreprocessedSource badStrOut = FixedFormatPreprocessor.preprocess("badstr.cbl", badStrRaw, badStrBag);

        assertEquals(4, badStrBag.errors().size());
        assertEquals(new SourcePosition("badstr.cbl", 2, 7), badStrBag.errors().get(0).position());
        assertEquals(new SourcePosition("badstr.cbl", 3, 12), badStrBag.errors().get(1).position());
        assertEquals(new SourcePosition("badstr.cbl", 4, 12), badStrBag.errors().get(2).position());
        assertEquals(new SourcePosition("badstr.cbl", 5, 8), badStrBag.errors().get(3).position());
        assertEquals(1, badStrBag.warnings().size());
        Diagnostic areaAWarn = badStrBag.warnings().get(0);
        assertEquals(Severity.WARNING, areaAWarn.severity());
        assertEquals(new SourcePosition("badstr.cbl", 5, 8), areaAWarn.position());
        assertTrue(badStrOut.text().endsWith("!\"."));

        // Col-72 closing quote followed by single matching quote on '-' continuation MUST error (no silent fusion).
        String col72SingleDQ = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY \"A"), 71) + "\"",
                line("000200", '-', "    \"B\"."));
        DiagnosticBag col72SingleDQBag = new DiagnosticBag();
        PreprocessedSource col72SingleDQOut = FixedFormatPreprocessor.preprocess("c72dq.cbl", col72SingleDQ, col72SingleDQBag);
        assertEquals(1, col72SingleDQBag.errors().size(), () -> "Errors: " + col72SingleDQBag.errors());
        assertEquals(new SourcePosition("c72dq.cbl", 2, 12), col72SingleDQBag.errors().get(0).position());
        assertTrue(col72SingleDQBag.errors().get(0).message().contains("doubled quote"));
        assertFalse(col72SingleDQOut.text().contains("\"\"B"));

        String col72SingleSQ = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY 'A"), 71) + "'",
                line("000200", '-', "    'B'."));
        DiagnosticBag col72SingleSQBag = new DiagnosticBag();
        FixedFormatPreprocessor.preprocess("c72sq.cbl", col72SingleSQ, col72SingleSQBag);
        assertEquals(1, col72SingleSQBag.errors().size(), () -> "Errors: " + col72SingleSQBag.errors());
        assertEquals(new SourcePosition("c72sq.cbl", 2, 12), col72SingleSQBag.errors().get(0).position());
        assertTrue(col72SingleSQBag.errors().get(0).message().contains("doubled quote"));

        String col72EmptySingleDQ = String.join(
                "\n",
                padTo(line("000100", ' ', "    DISPLAY "), 70) + "\"\"",
                line("000200", '-', "    \"B\"."));
        DiagnosticBag col72EmptyBag = new DiagnosticBag();
        FixedFormatPreprocessor.preprocess("c72emp.cbl", col72EmptySingleDQ, col72EmptyBag);
        assertEquals(1, col72EmptyBag.errors().size(), () -> "Errors: " + col72EmptyBag.errors());
        assertEquals(new SourcePosition("c72emp.cbl", 2, 12), col72EmptyBag.errors().get(0).position());
        assertTrue(col72EmptyBag.errors().get(0).message().contains("doubled quote"));

        // Pre-col-72 closed string literal followed by matching quote on '-' continuation MUST error (no A"B fusion).
        String preCol72Glue = String.join(
                "\n",
                line("000100", ' ', "    DISPLAY \"A\""),
                line("000200", '-', "    \"B\"."));
        DiagnosticBag preCol72GlueBag = new DiagnosticBag();
        PreprocessedSource preCol72GlueOut = FixedFormatPreprocessor.preprocess("preglue.cbl", preCol72Glue, preCol72GlueBag);
        assertEquals(1, preCol72GlueBag.errors().size(), () -> "Errors: " + preCol72GlueBag.errors());
        assertEquals(new SourcePosition("preglue.cbl", 2, 12), preCol72GlueBag.errors().get(0).position());
        assertTrue(preCol72GlueBag.errors().get(0).message().contains("Cannot continue closed string literal"));
        assertFalse(preCol72GlueOut.text().contains("\"\"B"));

        DiagnosticBag bag = new DiagnosticBag();
        assertThrows(NullPointerException.class, () -> FixedFormatPreprocessor.preprocess(null, "", bag));
        assertThrows(NullPointerException.class, () -> FixedFormatPreprocessor.preprocess("a.cbl", null, bag));
        assertThrows(NullPointerException.class, () -> FixedFormatPreprocessor.preprocess("a.cbl", "", null));
    }
}
