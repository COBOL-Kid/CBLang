package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import org.junit.jupiter.api.Test;

class SourcePreprocessorTest {

  @Test
  void handlesFreeFormatBasicsLongLinesAndProvenance() {
    String longLiteral = "X".repeat(90);
    String raw =
        "IDENTIFICATION DIVISION.\r\n"
            + "PROGRAM-ID. FREE-LONG.\r\n"
            + "PROCEDURE DIVISION.\n"
            + "DISPLAY \""
            + longLiteral
            + "\".\r"
            + "STOP RUN.";

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource out = SourcePreprocessor.preprocess("free.cbl", raw, SourceFormat.FREE, bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertTrue(out.text().contains(longLiteral), "Free-format must not truncate past column 72");
    assertEquals(1, out.lineAt(0));
    assertEquals(1, out.columnAt(0));
    for (int i = 0; i < out.length(); i++) {
      assertTrue(out.isFreeFormatAt(i), "Expected freeFormat=true at index " + i);
    }

    // 6-arg PreprocessedSource validation.
    SourcePosition eof = new SourcePosition("p.cbl", 1, 3);
    PreprocessedSource custom =
        new PreprocessedSource(
            "p.cbl", "AB", new int[] {1, 1}, new int[] {1, 2}, new boolean[] {false, true}, eof);
    assertFalse(custom.isFreeFormatAt(0));
    assertTrue(custom.isFreeFormatAt(1));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new PreprocessedSource(
                "p.cbl", "AB", new int[] {1, 1}, new int[] {1, 2}, new boolean[] {true}, eof));
  }

  @Test
  void handlesSourceFormatDirectivesAndMidFileToggling() {
    String raw =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200*>>SOURCE FORMAT FREE",
            "      *>>SOURCE FORMAT FREE",
            ">>source format free",
            "PROGRAM-ID. MIXED-MODE. *> free comment",
            "PROCEDURE DIVISION.",
            "  >>SOURCE FORMAT IS FIXED",
            "000800     DISPLAY \"OK\".                                                IGNORED",
            "       >>SOURCE FREE",
            "STOP RUN.");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource out =
        SourcePreprocessor.preprocess("mixed.cbl", raw, SourceFormat.FIXED, bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertFalse(out.text().contains("IGNORED"));
    assertFalse(out.text().contains("free comment"));
    assertFalse(out.text().contains(">>"));

    int idIdx = out.text().indexOf("IDENTIFICATION");
    int progIdx = out.text().indexOf("PROGRAM-ID");
    int dispIdx = out.text().indexOf("DISPLAY");
    int stopIdx = out.text().indexOf("STOP");

    assertFalse(out.isFreeFormatAt(idIdx));
    assertEquals(8, out.columnAt(idIdx));
    assertTrue(out.isFreeFormatAt(progIdx));
    assertEquals(1, out.columnAt(progIdx));
    assertFalse(out.isFreeFormatAt(dispIdx));
    assertEquals(12, out.columnAt(dispIdx));
    assertTrue(out.isFreeFormatAt(stopIdx));
    assertEquals(1, out.columnAt(stopIdx));
  }

  @Test
  void reportsMalformedAndUnsupportedCompilerDirectives() {
    String raw =
        String.join(
            "\n",
            ">>SOURCE",
            ">>SOURCE FORMAT BOGUS",
            ">>UNKNOWN DIRECTIVE",
            ">>",
            ">>SOURCE FORMAT FREE",
            "STOP RUN.");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource out = SourcePreprocessor.preprocess("bad.cbl", raw, SourceFormat.FIXED, bag);

    assertEquals(4, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertEquals(1, bag.errors().get(0).position().line());
    assertEquals(2, bag.errors().get(1).position().line());
    assertEquals(3, bag.errors().get(2).position().line());
    assertEquals(4, bag.errors().get(3).position().line());
    assertTrue(out.text().contains("STOP RUN."));
  }

  @Test
  void stripsInlineCommentsInBothModesWithoutBreakingStringsOrCol72() {
    // Fixed mode: *> stripped in cols 8-72, preserved inside string, * at col 72 + > at col 73
    // preserved, and *> on continuation lines respects open string state.
    String col72StarLine = "000100     COMPUTE X = A " + " ".repeat(46) + "*>COL73";
    assertEquals(72, col72StarLine.indexOf('*') + 1);

    String fixedRaw =
        String.join(
            "\n",
            col72StarLine,
            "000200     DISPLAY \"A *> B\" \"\"\"*>\" *> trailing comment",
            "000300     *> comment-only fixed line",
            "000400     DISPLAY \"PART1",
            "000500-    \"*>PART2\" *> comment after continued string",
            "000600     STOP RUN.");

    DiagnosticBag fixedBag = new DiagnosticBag();
    PreprocessedSource fixedOut =
        SourcePreprocessor.preprocess("fixed.cbl", fixedRaw, SourceFormat.FIXED, fixedBag);

    assertFalse(fixedBag.hasErrors(), () -> "Errors: " + fixedBag.errors());
    assertTrue(fixedOut.text().contains("*"));
    assertFalse(fixedOut.text().contains("COL73"));
    assertTrue(fixedOut.text().contains("\"A *> B\""));
    assertFalse(fixedOut.text().contains("trailing comment"));
    assertFalse(fixedOut.text().contains("comment-only"));
    assertTrue(fixedOut.text().contains("*>PART2\""));
    assertFalse(fixedOut.text().contains("comment after continued string"));

    // Free mode: full-line and trailing *> comments, strings preserved, * > unaffected.
    String freeRaw =
        String.join(
            "\n",
            "*> leading comment",
            "   *> indented comment",
            "DISPLAY \"hi *> there\" 'ok *> too'. *> trailing",
            "COMPUTE X = A * B. *> multiply unaffected");

    DiagnosticBag freeBag = new DiagnosticBag();
    PreprocessedSource freeOut =
        SourcePreprocessor.preprocess("free.cbl", freeRaw, SourceFormat.FREE, freeBag);

    assertFalse(freeBag.hasErrors(), () -> "Errors: " + freeBag.errors());
    assertTrue(freeOut.text().contains("\"hi *> there\" 'ok *> too'."));
    assertTrue(freeOut.text().contains("COMPUTE X = A * B."));
    assertFalse(freeOut.text().contains("leading comment"));
    assertFalse(freeOut.text().contains("trailing"));
  }

  @Test
  void handlesFreeFormatStringContinuationsAndEdgeCases() {
    String raw =
        String.join(
            "\n",
            "DISPLAY \"Hello, \"- *> trailing comment",
            "*> comment between continuation lines",
            "",
            "        \"World\"-",
            "        \"!\".",
            "DISPLAY 'Single '-",
            "        'Quote'.",
            "DISPLAY \"Quote \"\"\"-",
            "        \"inside\".",
            "DISPLAY \"\"-",
            "        \"EmptyFirst\".");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource out = SourcePreprocessor.preprocess("cont.cbl", raw, SourceFormat.FREE, bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertTrue(out.text().contains("\"Hello, World!\""));
    assertTrue(out.text().contains("'Single Quote'"));
    assertTrue(out.text().contains("\"Quote \"\"inside\""));
    assertTrue(out.text().contains("\"EmptyFirst\""));

    // Doubled quote before '-' ("A""-) is an unclosed string, NOT a continuation.
    DiagnosticBag unclosedBag = new DiagnosticBag();
    PreprocessedSource unclosed =
        SourcePreprocessor.preprocess(
            "unclosed.cbl", "DISPLAY \"A\"\"-\n\"B\".", SourceFormat.FREE, unclosedBag);
    assertFalse(unclosedBag.hasErrors());
    assertTrue(unclosed.text().contains("\"A\"\"-\n\"B\"."));
  }

  @Test
  void reportsErrorsForBrokenFreeFormatContinuations() {
    // Mismatched quote on continuation line.
    DiagnosticBag mismatchBag = new DiagnosticBag();
    SourcePreprocessor.preprocess(
        "m.cbl", "DISPLAY \"A\"-\n        'B'.", SourceFormat.FREE, mismatchBag);
    assertEquals(1, mismatchBag.errors().size());
    Diagnostic err1 = mismatchBag.errors().get(0);
    assertEquals(2, err1.position().line());
    assertEquals(9, err1.position().column());

    // Unterminated continuation at EOF.
    DiagnosticBag eofBag = new DiagnosticBag();
    SourcePreprocessor.preprocess("e.cbl", "DISPLAY \"A\"-", SourceFormat.FREE, eofBag);
    assertEquals(1, eofBag.errors().size());
    assertTrue(
        eofBag.errors().get(0).message().contains("Unterminated string literal continuation"));

    // Switching format mid-continuation.
    DiagnosticBag switchBag = new DiagnosticBag();
    SourcePreprocessor.preprocess(
        "s.cbl",
        "DISPLAY \"A\"-\n>>SOURCE FORMAT FIXED\n000300     STOP RUN.",
        SourceFormat.FREE,
        switchBag);
    assertEquals(1, switchBag.errors().size());
    assertTrue(
        switchBag
            .errors()
            .get(0)
            .message()
            .contains("Cannot switch source format during an active string literal continuation"));
  }

  @Test
  void segmentedPreprocessedSourceMapsPositionsAndClampsCrossSegmentSpans() {
    dev.cblang.diagnostic.SourcePosition rootCopySite =
        new dev.cblang.diagnostic.SourcePosition("main.cbl", 10, 8);
    java.util.List<PreprocessedSource.Segment> segments =
        java.util.List.of(
            new PreprocessedSource.Segment(0, "main.cbl", null),
            new PreprocessedSource.Segment(3, "inc.cpy", rootCopySite),
            new PreprocessedSource.Segment(6, "main.cbl", null));
    // Notice line resets from 10 -> 1 at segment 1 and back to 11 at segment 2.
    int[] lines = new int[] {9, 9, 9, 1, 1, 2, 11, 11};
    int[] cols = new int[] {8, 9, 10, 12, 13, 8, 8, 9};
    boolean[] free = new boolean[] {false, false, false, true, true, true, false, false};
    PreprocessedSource src =
        new PreprocessedSource(
            "main.cbl",
            "ABCDEFGH",
            lines,
            cols,
            free,
            new dev.cblang.diagnostic.SourcePosition("main.cbl", 12, 1),
            segments);

    assertEquals(
        new dev.cblang.diagnostic.SourcePosition("main.cbl", 9, 8, null), src.positionAt(0));
    assertEquals(
        new dev.cblang.diagnostic.SourcePosition("inc.cpy", 1, 12, rootCopySite),
        src.positionAt(3));
    assertEquals(
        new dev.cblang.diagnostic.SourcePosition("inc.cpy", 2, 8, rootCopySite), src.positionAt(5));
    assertEquals(
        new dev.cblang.diagnostic.SourcePosition("main.cbl", 11, 9, null), src.positionAt(7));

    // Same-segment span inside copybook preserves includedFrom.
    dev.cblang.diagnostic.SourceSpan innerSpan = src.span(3, 6);
    assertEquals("inc.cpy", innerSpan.sourceName());
    assertEquals(rootCopySite, innerSpan.includedFrom());
    assertEquals(1, innerSpan.startLine());
    assertEquals(2, innerSpan.endLine());

    // Cross-segment span clamps to end of starting segment without throwing.
    dev.cblang.diagnostic.SourceSpan crossSpan = src.span(1, 5);
    assertEquals("main.cbl", crossSpan.sourceName());
    assertEquals(9, crossSpan.startLine());
    assertEquals(9, crossSpan.startColumn());
    assertEquals(9, crossSpan.endLine());
    assertEquals(10, crossSpan.endColumn());

    // Non-monotonic coordinates within a single segment are still rejected.
    int[] badLines = new int[] {9, 9, 8, 1, 1, 2, 11, 11};
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            new PreprocessedSource(
                "main.cbl",
                "ABCDEFGH",
                badLines,
                cols,
                free,
                new dev.cblang.diagnostic.SourcePosition("main.cbl", 12, 1),
                segments));
  }
}
