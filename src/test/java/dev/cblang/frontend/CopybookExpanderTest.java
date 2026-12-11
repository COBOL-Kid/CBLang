package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.parser.Parser;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CopybookExpanderTest {

  @TempDir Path tempDir;

  @Test
  void expandsBasicNestedAndDiamondCopiesWithReplacing() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    writeFile(
        incDir.resolve("LEAF.cpy"),
        """
        05 :TAG:-VAL PIC 9(4) VALUE 7.
        """);
    writeFile(
        incDir.resolve("OUTER.cpy"),
        """
        01 :TAG:-REC.
           COPY LEAF.
        """);

    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXP-DEMO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY OUTER SUPPRESS REPLACING ==:TAG:-== BY ==WS-A-==.
        COPY OUTER REPLACING LEADING ==:TAG:== BY ==WS-B==.
        PROCEDURE DIVISION.
            DISPLAY WS-A-VAL.
            DISPLAY WS-B-VAL.
            STOP RUN.
        """;

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("main.cbl", mainSrc, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    assertTrue(expanded.text().contains("WS-A-REC"));
    assertTrue(expanded.text().contains("WS-A-VAL"));
    assertTrue(expanded.text().contains("WS-B-REC"));
    assertTrue(expanded.text().contains("WS-B-VAL"));

    // Verify full parse + semantic analysis succeeds on the expanded stream.
    List<Token> tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected parse/semantic errors: " + diag.all());
  }

  @Test
  void supportsPseudoTextMultiWordWordLiteralTrailingAndDeletion() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    writeFile(
        incDir.resolve("BODY.cpy"),
        """
        01 OLD-NAME PIC X(10) VALUE "HELLO".
        01 REC-IN PIC 9(3) VALUE 123.
        01 EXTRA-WORD PIC 9 VALUE 1.
        DISPLAY OLD-NAME.
        """);

    String mainSrc =
        """
        COPY BODY REPLACING
            ==OLD-NAME== BY ==NEW-NAME==
            "HELLO" BY "WORLD"
            TRAILING ==-IN== BY ==-OUT==
            ==01 EXTRA-WORD PIC 9 VALUE 1.== BY ====
            ==A== BY ==B==.
        """;

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("main.cbl", mainSrc, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("NEW-NAME"), text);
    assertTrue(text.contains("\"WORLD\""), text);
    assertTrue(text.contains("REC-OUT"), text);
    assertFalse(text.contains("EXTRA-WORD"), text);
    // Plain single-letter ==A== BY ==B== must NOT corrupt DISPLAY into DISPLBY.
    assertTrue(text.contains("DISPLAY"), text);
  }

  @Test
  void supportsStandaloneReplaceAlsoLastOffAndNonLoopingSelfReplace() {
    String src =
        """
        REPLACE ==FOO== BY ==FOO + 1==.
        COMPUTE X = FOO.
        REPLACE ALSO ==BAR== BY ==99==.
        COMPUTE Y = FOO + BAR.
        REPLACE LAST OFF.
        COMPUTE Z = FOO + BAR.
        REPLACE OFF.
        COMPUTE W = FOO.
        """;

    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("rep.cbl", src, SourceFormat.FREE, null, null, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("COMPUTE X = FOO + 1."), text);
    assertTrue(text.contains("COMPUTE Y = FOO + 1 + 99."), text);
    assertTrue(text.contains("COMPUTE Z = FOO + 1 + BAR."), text);
    assertTrue(text.contains("COMPUTE W = FOO."), text);
  }

  @Test
  void ignoresCopyKeywordInsideStandaloneReplacePseudoText() {
    String lhsSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REP-COPY-LHS.
        PROCEDURE DIVISION.
        REPLACE ==COPY FAKE.== BY ==DISPLAY "SAFE".==.
            DISPLAY "AFTER-REPLACE".
        REPLACE OFF.
            STOP RUN.
        """;
    DiagnosticBag lhsDiag = new DiagnosticBag();
    PreprocessedSource lhsExpanded =
        CopybookExpander.expand("lhs.cbl", lhsSrc, SourceFormat.FREE, null, null, lhsDiag);
    assertFalse(lhsDiag.hasErrors(), () -> "Unexpected LHS errors: " + lhsDiag.all());
    assertTrue(lhsExpanded.text().contains("DISPLAY \"AFTER-REPLACE\"."), lhsExpanded.text());

    String rhsSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REP-COPY-RHS.
        PROCEDURE DIVISION.
        REPLACE ==FOO== BY ==COPY BAR.==.
            DISPLAY "AFTER-RHS".
        REPLACE OFF.
            STOP RUN.
        """;
    DiagnosticBag rhsDiag = new DiagnosticBag();
    PreprocessedSource rhsExpanded =
        CopybookExpander.expand("rhs.cbl", rhsSrc, SourceFormat.FREE, null, null, rhsDiag);
    assertFalse(rhsDiag.hasErrors(), () -> "Unexpected RHS errors: " + rhsDiag.all());
    assertTrue(rhsExpanded.text().contains("DISPLAY \"AFTER-RHS\"."), rhsExpanded.text());
  }

  @Test
  void detectsCircularCopyWithIncludeChainAndAllowsFormatIsolation() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    writeFile(incDir.resolve("A.cpy"), "COPY B.\n");
    writeFile(incDir.resolve("B.cpy"), "COPY A.\n");

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag cycleDiag = new DiagnosticBag();
    CopybookExpander.expand("root.cbl", "COPY A.\n", SourceFormat.FREE, null, resolver, cycleDiag);
    assertTrue(cycleDiag.hasErrors());
    Diagnostic err = cycleDiag.errors().get(0);
    assertTrue(err.message().contains("Circular COPY detected"), err.format());
    assertTrue(err.message().contains("->"), err.format());
    assertNotNull(err.position().includedFrom());

    // >>SOURCE FORMAT FREE inside a copybook must NOT leak back into FIXED parent.
    writeFile(
        incDir.resolve("FREEBOOK.cpy"),
        """
        >>SOURCE FORMAT FREE
        01 WS-FREE PIC 9 VALUE 5.
        """);
    String fixedParent =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. FMT-ISO.",
            "000300 DATA DIVISION.",
            "000400 WORKING-STORAGE SECTION.",
            "000500     COPY FREEBOOK.",
            "000600 01 WS-FIXED PIC 9 VALUE 7.",
            "000700 PROCEDURE DIVISION.",
            "000800     DISPLAY WS-FREE.",
            "000900     DISPLAY WS-FIXED.",
            "001000     STOP RUN.");
    DiagnosticBag fmtDiag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand(
            "fixed.cbl", fixedParent, SourceFormat.FIXED, null, resolver, fmtDiag);
    assertFalse(fmtDiag.hasErrors(), () -> "Unexpected errors: " + fmtDiag.all());
    int wsFreeIdx = expanded.text().indexOf("WS-FREE");
    int wsFixedIdx = expanded.text().indexOf("WS-FIXED");
    assertTrue(wsFreeIdx >= 0 && wsFixedIdx >= 0);
    assertTrue(expanded.isFreeFormatAt(wsFreeIdx), "Copybook content should be FREE");
    assertFalse(expanded.isFreeFormatAt(wsFixedIdx), "Parent after COPY must remain FIXED");

    SourcePosition wsFreePos = expanded.positionAt(wsFreeIdx);
    assertNotNull(wsFreePos.includedFrom());
    assertEquals("fixed.cbl", wsFreePos.includedFrom().sourceName());
    assertEquals(5, wsFreePos.includedFrom().line());
  }

  private static void writeFile(Path path, String content) throws IOException {
    Files.writeString(path, content, StandardCharsets.UTF_8);
  }
}
