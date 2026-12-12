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

  @Test
  void handlesPseudoTextThreeEqualsGreaterEqualsRefModColonUnaryMinusAndPartialWordBoundaries(
      @TempDir Path tempDir) throws IOException {
    Path mod = tempDir.resolve("MOD.cpy");
    writeFile(
        mod,
        """
               01 :TAG:-BUF PIC X(10) VALUE "ABCDEFGHIJ".
               01 :TAG:-OUT PIC X(5) VALUE SPACES.
               01 :TAG:-N   PIC S9(3) VALUE 10.
               01 :TAG:-NEG PIC S9(3) VALUE 0.
               01 :TAG:-VAL PIC X(3) VALUE "AAA".
        """);

    DiagnosticBag diag = new DiagnosticBag();
    String cobol =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. EXP-EDGE.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               COPY MOD REPLACING ==:TAG:-== BY ==SRC-==.
               01 POS PIC 9 VALUE 2.
               01 LEN PIC 9 VALUE 4.
               01 X-IN PIC X(3) VALUE "OK".
               01 MY-IN-X PIC X(3) VALUE "MID".
               01 IN PIC X(3) VALUE "SOL".
               PROCEDURE DIVISION.
                   REPLACE ==:A:== BY ===X===
                           ==:GT:== BY ==>==
                           ==-IN== BY ==-OUT==.
                   MOVE SRC-BUF(POS:LEN) TO SRC-OUT.
                   MOVE "Y" TO X-IN.
                   COMPUTE SRC-NEG = -SRC-N.
                   DISPLAY SRC-OUT "|" SRC-NEG "|" X-IN "|" MY-IN-X "|" IN.
                   DISPLAY ":A:" ":GT:".
                   REPLACE OFF.
                   REPLACE ==:OP:== BY ==>==
                           ==:PAD:== BY ===Z===.
                   DISPLAY ":OP:" ":PAD:".
                   STOP RUN.
        """;
    // Also verify === and ==>== directly inside pseudo-text replacement targets.
    String directPseudo =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. PSEUDO-OPS.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               01 A PIC 9 VALUE 5.
               01 B PIC 9 VALUE 3.
               01 FLAG PIC X VALUE "N".
               01 X PIC X(3) VALUE SPACES.
               01 Y PIC X(3) VALUE SPACES.
               PROCEDURE DIVISION.
                   REPLACE ==GT-OP== BY ==>==
                           ==EQ-TAIL== BY ==A=B===.
                   IF A GT-OP B
                       MOVE "Y" TO FLAG
                   END-IF.
                   MOVE "X=" TO X.
                   REPLACE ==EQ-CHECK== BY =====.
                   IF "A" EQ-CHECK "A"
                       DISPLAY FLAG
                   END-IF.
                   STOP RUN.
        """;

    CopybookResolver resolver =
        new CopybookResolver(List.of(tempDir), Map.of(), List.of(), k -> null, List.of());

    PreprocessedSource res =
        CopybookExpander.expand("exp-edge.cbl", cobol, SourceFormat.FIXED, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.errors());
    String text = res.text();
    assertTrue(text.contains("SRC-BUF(POS:LEN)"), text);
    assertTrue(text.contains("COMPUTE SRC-NEG = -SRC-N."), text);
    assertTrue(text.contains("MOVE \"Y\" TO X-OUT."), text);
    assertTrue(text.contains("MY-IN-X"), text);
    assertTrue(text.contains("\"|\" IN."), text);

    // Ensure expanded source parses and analyzes cleanly (Wait: X-OUT replaces X-IN declaration).
    String analyzableCobol =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. EXP-PARSE.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               COPY MOD REPLACING ==:TAG:-== BY ==SRC-==.
               01 POS PIC 9 VALUE 2.
               01 LEN PIC 9 VALUE 4.
               REPLACE ==-IN== BY ==-OUT==.
               01 X-IN PIC X(3) VALUE "OK".
               01 MY-IN-X PIC X(3) VALUE "MID".
               01 IN-FLAG PIC X(3) VALUE "SOL".
               PROCEDURE DIVISION.
                   MOVE SRC-BUF(POS:LEN) TO SRC-OUT.
                   MOVE "Y" TO X-IN.
                   COMPUTE SRC-NEG = -SRC-N.
                   DISPLAY SRC-OUT "|" SRC-NEG "|" X-IN "|" MY-IN-X "|" IN-FLAG.
                   STOP RUN.
        """;
    DiagnosticBag parseDiag = new DiagnosticBag();
    PreprocessedSource analyzable =
        CopybookExpander.expand(
            "exp-parse.cbl", analyzableCobol, SourceFormat.FIXED, null, resolver, parseDiag);
    assertFalse(parseDiag.hasErrors(), () -> "Unexpected expand errors: " + parseDiag.errors());
    assertTrue(analyzable.text().contains("01 X-OUT PIC X(3)"), analyzable.text());
    assertTrue(analyzable.text().contains("01 MY-IN-X PIC X(3)"), analyzable.text());
    assertTrue(analyzable.text().contains("01 IN-FLAG PIC X(3)"), analyzable.text());
    var tokens = Lexer.tokenize(analyzable, parseDiag);
    var ast = Parser.parse(tokens, parseDiag);
    SemanticAnalyzer.analyze(ast, parseDiag);
    assertFalse(parseDiag.hasErrors(), () -> "Unexpected semantic errors: " + parseDiag.errors());

    DiagnosticBag pseudoDiag = new DiagnosticBag();
    PreprocessedSource pseudoRes =
        CopybookExpander.expand(
            "pseudo-ops.cbl", directPseudo, SourceFormat.FIXED, null, resolver, pseudoDiag);
    assertFalse(pseudoDiag.hasErrors(), () -> "Unexpected pseudo errors: " + pseudoDiag.errors());
    assertTrue(pseudoRes.text().contains("IF A > B"), pseudoRes.text());
    assertTrue(pseudoRes.text().contains("IF \"A\" = \"A\""), pseudoRes.text());
  }

  @Test
  void expandsAfterSecurityProgramIdTrimmedPseudoTextSignedNumbersAndComparisonOperators()
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("reg-inc"));
    Files.writeString(
        incDir.resolve("ITEM.cpy"),
        """
        01 :TAG:-VAL PIC S9(4) VALUE -1.
        01 :TAG:-1   PIC 9(4) VALUE 9.
        """,
        StandardCharsets.UTF_8);

    String mainSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SECURITY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY ITEM REPLACING == :TAG: == BY == WS == == -1 == BY == -2 ==.
        01 WS-CMP PIC X(10) VALUE "<== >== OK".
        PROCEDURE DIVISION.
            REPLACE == -2 == BY == -3 ==.
            IF WS-VAL = -2
                DISPLAY WS-VAL "|" WS-1 "|" WS-CMP
            END-IF.
            STOP RUN.
        """;

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("sec-prog.cbl", mainSrc, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected expand errors: " + diag.all());
    assertTrue(expanded.text().contains("01 WS-VAL PIC S9(4) VALUE -2."), expanded.text());
    assertTrue(expanded.text().contains("01 WS-1   PIC 9(4) VALUE 9."), expanded.text());
    assertTrue(expanded.text().contains("IF WS-VAL = -3"), expanded.text());
    assertTrue(expanded.text().contains("<== >== OK"), expanded.text());

    var tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected semantic errors: " + diag.all());
  }

  @Test
  void signedLiteralAndHyphenSuffixRulesPreserveBinaryPlusAndMinus(@TempDir Path tempDir)
      throws Exception {
    Path procCopy = tempDir.resolve("SIGNED-PROC.cpy");
    writeFile(
        procCopy,
        """
               MOVE -1 TO CP-A.
               COMPUTE CP-B = (-1) + CP-A.
               COMPUTE CP-C = CP-A - 1.
               COMPUTE CP-D = (CP-A)-1.
        """);

    String cobol =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. EXP-BIN-SIGNS.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               01 A      PIC S9(4) VALUE 10.
               01 B      PIC S9(4) VALUE 3.
               01 C      PIC S9(4) VALUE 9.
               01 AMT    PIC S9(4) VALUE 2.
               01 WS-1   PIC 9(2) VALUE 1.
               01 CP-A   PIC S9(4) VALUE 0.
               01 CP-B   PIC S9(4) VALUE 0.
               01 CP-C   PIC S9(4) VALUE 0.
               01 CP-D   PIC S9(4) VALUE 0.
               01 R      PIC S9(4) VALUE 0.
               REPLACE ==-AMT== BY ==-TOT==.
               01 WS-AMT PIC 9(2) VALUE 4.
               REPLACE OFF.
               REPLACE == -1 == BY == 5 ==.
               01 D-NEG  PIC S9(4) VALUE -1.
               REPLACE OFF.
               REPLACE == +5 == BY == 10 ==.
               01 D-POS  PIC S9(4) VALUE +5.
               REPLACE OFF.
               PROCEDURE DIVISION.
                   REPLACE == -1 == BY == 5 ==.
                   COMPUTE R = (-1).
                   COMPUTE R = A - 1.
                   COMPUTE R = (A)-1.
                   REPLACE OFF.
                   REPLACE == +5 == BY == 10 ==.
                   COMPUTE R = A + 5.
                   COMPUTE R = A+5.
                   REPLACE OFF.
                   REPLACE ==-AMT== BY ==-TOT==.
                   MOVE 8 TO WS-AMT.
                   COMPUTE R = A - AMT.
                   REPLACE OFF.
                   REPLACE == - 1 == BY == - 2 ==.
                   COMPUTE R = A - 1.
                   REPLACE OFF.
                   REPLACE == A+B == BY == C ==.
                   COMPUTE R = A + B.
                   REPLACE OFF.
                   COPY SIGNED-PROC REPLACING -1 BY 5.
                   DISPLAY WS-1 "|" WS-TOT "|" D-NEG "|" D-POS "|" R.
                   STOP RUN.
        """;

    CopybookResolver resolver =
        new CopybookResolver(List.of(tempDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand(
            "exp-bin-signs.cbl", cobol, SourceFormat.FIXED, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected expand errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("01 WS-TOT PIC 9(2) VALUE 4."), text);
    assertTrue(text.contains("01 D-NEG  PIC S9(4) VALUE 5."), text);
    assertTrue(text.contains("01 D-POS  PIC S9(4) VALUE 10."), text);
    assertTrue(text.contains("COMPUTE R = (5)."), text);
    assertTrue(text.contains("COMPUTE R = A - 1."), text);
    assertTrue(text.contains("COMPUTE R = (A)-1."), text);
    assertTrue(text.contains("COMPUTE R = A + 5."), text);
    assertTrue(text.contains("COMPUTE R = A+5."), text);
    assertTrue(text.contains("MOVE 8 TO WS-TOT."), text);
    assertTrue(text.contains("COMPUTE R = A - AMT."), text);
    assertTrue(text.contains("COMPUTE R = A - 2."), text);
    assertTrue(text.contains("COMPUTE R = C."), text);
    assertTrue(text.contains("MOVE 5 TO CP-A."), text);
    assertTrue(text.contains("COMPUTE CP-B = (5) + CP-A."), text);
    assertTrue(text.contains("COMPUTE CP-C = CP-A - 1."), text);
    assertTrue(text.contains("COMPUTE CP-D = (CP-A)-1."), text);

    var tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected semantic errors: " + diag.all());
  }
}
