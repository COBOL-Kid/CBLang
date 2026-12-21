package dev.cblang.spec;

import static dev.cblang.support.CobolTestHarness.analyze;
import static dev.cblang.support.CobolTestHarness.areaA;
import static dev.cblang.support.CobolTestHarness.areaB;
import static dev.cblang.support.CobolTestHarness.comment;
import static dev.cblang.support.CobolTestHarness.cont;
import static dev.cblang.support.CobolTestHarness.lines;
import static dev.cblang.support.CobolTestHarness.padTo71;
import static dev.cblang.support.CobolTestHarness.padTo72;
import static dev.cblang.support.CobolTestHarness.run;
import static dev.cblang.support.CobolTestHarness.runFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.support.CobolTestHarness.RunOptions;
import dev.cblang.support.CobolTestHarness.RunResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Conformance suite for ISO COBOL / IBM Enterprise COBOL 6.4 source reference formats (fixed and
 * free), column indicators, Area A/B rules, continuations, {@code >>SOURCE FORMAT}, {@code COPY} /
 * {@code REPLACE}, and program identification headers.
 */
@Tag("spec")
class CobolSourceFormatAndCopySpecTest {

  @TempDir Path tempDir;

  @Test
  void fixedFormatColumnsIndicatorsAndAreaABWarnings() throws Exception {
    // Sequence cols 1-6 and identification cols 73-80 are ignored; '*', '/', 'D' skip lines.
    String card1 = padTo72("000100 IDENTIFICATION DIVISION.") + "SEQ00001";
    String card2 = padTo72("000200 PROGRAM-ID. FIXED-SPEC.") + "SEQ00002";
    String card3 = padTo72("000300* Comment line ignored") + "CMT00003";
    String card4 = padTo72("000400/ Page eject comment ignored") + "PGT00004";
    String card5 = padTo72("000500D    DISPLAY \"DEBUG-SKIPPED\".") + "DBG00005";
    String card6 = padTo72("000600 PROCEDURE DIVISION.") + "SEQ00006";
    String card7 = padTo72("000700     DISPLAY \"CARD-OK\".") + "SEQ00007";
    String card8 = padTo72("000800     STOP RUN.") + "SEQ00008";

    RunResult clean = run(lines(card1, card2, card3, card4, card5, card6, card7, card8), tempDir);
    assertEquals("CARD-OK\n", clean.normalizedStdout());
    assertTrue(clean.warnings().isEmpty(), () -> "Unexpected warnings: " + clean.warnings());

    // Area A/B violations warn with exact 1-based line/column coordinates without aborting.
    String warned =
        lines(
            "           IDENTIFICATION DIVISION.", // line 1, col 12 (Area B violation)
            areaA("PROGRAM-ID. AREA-WARN."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            "           01 WS-X PIC X(2) VALUE \"OK\".", // line 5, col 12 (Area B violation)
            areaA("PROCEDURE DIVISION."),
            "       DISPLAY WS-X.", // line 7, col 8 (Area A violation)
            areaB("STOP RUN."));
    RunResult warnRes = run(warned, tempDir, RunOptions.defaults().withAllowWarnings(true));
    assertEquals("OK\n", warnRes.normalizedStdout());
    List<Diagnostic> warns = warnRes.warnings();
    assertTrue(
        warns.stream().anyMatch(d -> d.position().line() == 1 && d.position().column() == 12),
        () -> "Expected line 1 col 12 Area A warning: " + warns);
    assertTrue(
        warns.stream().anyMatch(d -> d.position().line() == 5 && d.position().column() == 12),
        () -> "Expected line 5 col 12 Area A warning: " + warns);
    assertTrue(
        warns.stream().anyMatch(d -> d.position().line() == 7 && d.position().column() == 8),
        () -> "Expected line 7 col 8 Area B warning: " + warns);

    // Period pushed past column 72 is stripped, causing a parse error on the data item.
    String strippedPeriod = padTo72(areaA("01 WS-X PIC X(1)")) + ".";
    DiagnosticBag badDot =
        analyze(
            lines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. DOT-73."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                strippedPeriod,
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")));
    assertTrue(badDot.hasErrors());
  }

  @Test
  void fixedFormatStringAndWordContinuations() throws Exception {
    // Short line pads with spaces up to col 72; intervening comment lines are skipped;
    // doubled quote split across col 72 stays an escaped quote.
    String moveLine = areaB("MOVE \"ALPHA"); // length 22 -> 50 trailing spaces to col 72
    assertEquals(22, moveLine.length());
    String splitD1 = padTo71("001000     DISPLAY \"D") + "\"";
    String splitD2 = "001100-    \"\"B\".";
    String splitS1 = padTo71("001200     DISPLAY 'S") + "'";
    String splitS2 = "001300-    ''B'.";
    String wordLine = areaB("DISPLAY" + " ".repeat(49) + "WS-CO");
    assertEquals(72, wordLine.length());

    String cobol =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. CONT-SPEC."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-LONG PIC X(60)."),
            areaA("01 WS-CONTINUED PIC X(4) VALUE \"WORD\"."),
            areaA("PROCEDURE DIVISION."),
            moveLine,
            comment("Intervening comment inside literal continuation"),
            cont("\"BETA-\" TO WS-LONG."),
            areaB("DISPLAY \"[\" WS-LONG \"]\"."),
            splitD1,
            splitD2,
            splitS1,
            splitS2,
            wordLine,
            cont("NTINUED."),
            areaB("STOP RUN."));

    String expected =
        lines(
            "[ALPHA" + " ".repeat(50) + "BETA-]",
            "D" + " ".repeat(50) + "\"B",
            "S" + " ".repeat(50) + "'B",
            "WORD");
    assertEquals(expected, run(cobol, tempDir).normalizedStdout());

    // Orphan continuation on line 1 and invalid col-7 indicator must produce errors.
    assertTrue(
        analyze(
                lines(
                    cont("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. ORPHAN."),
                    areaA("PROCEDURE DIVISION."),
                    areaB("STOP RUN.")))
            .hasErrors());
    assertTrue(
        analyze(
                lines(
                    areaA("IDENTIFICATION DIVISION."),
                    areaA("PROGRAM-ID. BAD-IND."),
                    areaA("PROCEDURE DIVISION."),
                    "      ?    DISPLAY \"NO\".",
                    areaB("STOP RUN.")))
            .hasErrors());
  }

  @Test
  void freeFormatDirectivesCommentsConcatenationAndTurkishLocale() throws Exception {
    String cobol =
        """
        *> Leading free-format comment
        >>SOURCE FORMAT FREE
        ID DIVISION.
        PROGRAM-ID. FREE-SPEC.
        AUTHOR. CBLANG-CONFORMANCE.
        DATE-WRITTEN. 2026-12-20.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-MSG PIC X(20) VALUE "A *> B" & " " & 'OK'.
        PROCEDURE DIVISION.
        DISPLAY WS-MSG. *> trailing inline comment
        DISPLAY "LINE-" &
                "JOINED".
        >>SOURCE FORMAT IS FIXED
        001500     DISPLAY "FIXED-OK" *> inline fixed comment                   IGNORED
        >>SOURCE FREE
        STOP RUN.
        END PROGRAM FREE-SPEC.
        """;
    assertEquals(
        "A *> B OK           \nLINE-JOINED\nFIXED-OK\n", run(cobol, tempDir).normalizedStdout());

    // Case-insensitive keywords and identifiers must hold under Turkish locale (I/i dottedness).
    Locale original = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      String turkish =
          """
          identification division.
          program-id. if-turkish.
          data division.
          working-storage section.
          01 item-id pic 9(2) value 7.
          procedure division.
          if ITEM-ID = 7
              display "TR-OK"
          end-if.
          stop run.
          """;
      assertEquals("TR-OK\n", runFree(turkish, tempDir).normalizedStdout());
    } finally {
      Locale.setDefault(original);
    }

    // Mismatched END PROGRAM header must be rejected.
    DiagnosticBag mismatch =
        analyze(
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. ALPHA.
            PROCEDURE DIVISION.
            STOP RUN.
            END PROGRAM BETA.
            """,
            SourceFormat.FREE);
    assertTrue(mismatch.hasErrors());
  }

  @Test
  void copyReplacingAtomicPicMasksFormatNonLeakageAndStandaloneReplace() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    Path libDir = Files.createDirectories(tempDir.resolve("lib"));

    Files.writeString(
        incDir.resolve("LEAF.cpy"),
        areaB("05 :TAG:-NUM PIC 9(3) VALUE 10.\n"),
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("OUTER.cpy"),
        areaA("01 :TAG:-REC.\n") + areaB("COPY LEAF.\n"),
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FREE_BOOK.cpy"),
        ">>SOURCE FORMAT FREE\n01 WS-FREE-ITEM PIC X(4) VALUE \"FREE\".\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        libDir.resolve("MASK.cpy"),
        areaA("01 WS-MASK-VAL PIC X(4) VALUE \"INIT\".\n"),
        StandardCharsets.UTF_8);
    Files.writeString(
        libDir.resolve("ATOMIC.cpy"),
        areaA("01 WS-ATOMIC PIC X(4) VALUE \"ABCD\".\n"),
        StandardCharsets.UTF_8);

    // Fixed-format parent: >>SOURCE FORMAT FREE inside FREE_BOOK must NOT leak back.
    // Sequence numbers (cols 1-6), col-7 '*' comment, and cols 73-80 ID text after COPY
    // FREE_BOOK would fail to parse if FREE format leaked back into the parent.
    String program =
        lines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. COPY-SPEC."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("COPY OUTER REPLACING ==:TAG:-== BY ==WS-A-==."),
            areaA("COPY OUTER REPLACING LEADING ==:TAG:== BY ==WS-B==."),
            areaA("COPY FREE_BOOK."),
            padTo72("000600 COPY MASK OF MYLIB REPLACING ==X(4)== BY ==X(6)==.") + "ID000001",
            "000700* Fixed-format comment after FREE copybook must stay ignored",
            // Bare ==X== must NOT match inside PIC X(4) mask.
            padTo72("000800 COPY ATOMIC OF MYLIB REPLACING ==X== BY ==9==.") + "ID000002",
            areaA("PROCEDURE DIVISION."),
            areaB("REPLACE ==ADD-TEN== BY ==ADD 10 TO==."),
            areaB("ADD-TEN WS-A-NUM."),
            areaB("REPLACE ALSO ==BUMP-FIVE== BY ==ADD 5 TO==."),
            areaB("BUMP-FIVE WS-B-NUM."),
            areaB("REPLACE OFF."),
            areaB("DISPLAY WS-A-NUM \"|\" WS-B-NUM \"|\" WS-FREE-ITEM"),
            areaB("    \"|[\" WS-MASK-VAL \"]|\" WS-ATOMIC."),
            areaB("STOP RUN."));

    RunResult res =
        run(
            program,
            tempDir,
            RunOptions.defaults()
                .withCopybookDirs(List.of(incDir))
                .withCopybookLibraries(Map.of("MYLIB", libDir)));
    assertEquals("020|015|FREE|[INIT  ]|ABCD\n", res.normalizedStdout());
  }
}
