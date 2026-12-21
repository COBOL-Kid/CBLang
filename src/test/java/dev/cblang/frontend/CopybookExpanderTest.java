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

  @Test
  void contextualPseudoDelimitersHandleRelationalAdjacencyMultiEqualsAndUnterminatedErrors()
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("pseudo-inc"));
    writeFile(incDir.resolve("P.cpy"), "01 WS-A PIC 9.\n");

    String cobol =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. PSEUDO-ADJ.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               01 A PIC 9 VALUE 1.
               01 B PIC 9 VALUE 2.
               01 C PIC 9 VALUE 2.
               01 X PIC 9 VALUE 3.
               01 Y PIC 9 VALUE 3.
               PROCEDURE DIVISION.
                   REPLACE ==A== BY ==<====B== BY ==C==.
                   IF 1 A 2 AND B = C
                       DISPLAY "ADJ1"
                   END-IF.
                   REPLACE OFF.
                   REPLACE ==X== BY =======B== BY ==Y==.
                   IF 9 X B
                       DISPLAY Y
                   END-IF.
                   REPLACE OFF.
                   REPLACE ==:LT:== BY ==<==
                           ==:LE:== BY ==<===
                           ==:GT:== BY ==>==
                           ==:GE:== BY ==>===
                           ==:EQ:== BY =====.
                   IF 1 :LT: 2 AND 2 :LE: 2 AND 4 :GT: 3 AND 3 :GE: 3
                           AND 4 :EQ: 4
                       DISPLAY "REL-OK"
                   END-IF.
                   REPLACE OFF.
                   REPLACE ==P== BY ==A=====B== BY ==Q==.
                   IF P 1 AND B = 2
                       DISPLAY "MULTI-EQ"
                   END-IF.
                   REPLACE OFF.
                   REPLACE ==<=== BY ==LE-OP==.
                   IF 1 <= 2
                       DISPLAY "LE-MATCH"
                   END-IF.
                   REPLACE OFF.
                   STOP RUN.
        """;

    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("pseudo_adj.cbl", cobol, SourceFormat.FIXED, null, null, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("IF 1 < 2 AND C = C"), text);
    assertTrue(text.contains("IF 9 = Y"), text);
    assertTrue(
        text.contains(
                "IF 1 < 2 AND 2 <= 2 AND 4 > 3 AND 3 >= 3\n                           AND 4 = 4")
            || text.contains("IF 1 < 2 AND 2 <= 2 AND 4 > 3 AND 3 >= 3")
                && text.contains("AND 4 = 4"),
        text);
    assertTrue(text.contains("IF A= 1 AND Q = 2"), text);
    assertTrue(text.contains("IF 1 LE-OP 2"), text);

    // Odd-parity unmatched =====B== reports clean REPLACE error without crashing.
    DiagnosticBag oddErrBag = new DiagnosticBag();
    CopybookExpander.expand(
        "odd_err.cbl", "REPLACE ==X== BY =====B==.\n", SourceFormat.FREE, null, null, oddErrBag);
    assertTrue(oddErrBag.hasErrors());
    assertTrue(
        oddErrBag.errors().stream()
            .anyMatch(d -> d.message().contains("REPLACE statement requires '==pseudo-text=='")),
        () -> "Got: " + oddErrBag.errors());

    // Unterminated == in both REPLACE and COPY ... REPLACING reports clean pseudo-text error.
    DiagnosticBag repUntermBag = new DiagnosticBag();
    CopybookExpander.expand(
        "unterm.cbl",
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNTERM.
        PROCEDURE DIVISION.
            REPLACE ==ABC
        """,
        SourceFormat.FIXED,
        null,
        null,
        repUntermBag);
    assertTrue(
        repUntermBag.errors().stream()
            .anyMatch(d -> d.message().contains("Unterminated pseudo-text delimiter '=='")),
        () -> "Got: " + repUntermBag.errors());
    assertFalse(
        repUntermBag.errors().stream()
            .anyMatch(d -> d.message().contains("Invalid indicator character")),
        () -> "Unexpected indicator error: " + repUntermBag.errors());

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag copyUntermBag = new DiagnosticBag();
    CopybookExpander.expand(
        "copy_unterm.cbl",
        "COPY P REPLACING ==ABC\n",
        SourceFormat.FREE,
        null,
        resolver,
        copyUntermBag);
    assertTrue(
        copyUntermBag.errors().stream()
            .anyMatch(d -> d.message().contains("Unterminated pseudo-text delimiter '=='")),
        () -> "Got: " + copyUntermBag.errors());
  }

  @Test
  void unsignedNumericRulesPreserveUnarySignedLiteralsAndSpacedSignRules() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("num-inc"));
    writeFile(
        incDir.resolve("NUM.cpy"),
        """
        01 U-NEG PIC S9(3) VALUE -1.
        01 U-POS PIC S9(3) VALUE +1.
        COMPUTE R = (-1).
        ADD 10 -1 TO R.
        COMPUTE R = FUNCTION MAX(-5 -1).
        COMPUTE R = A+-1.
        COMPUTE R = 2**-1.
        COMPUTE R = A -1.
        COMPUTE R = (A)-1.
        COMPUTE R = A - 1.
        COMPUTE R = 1 - 1.
        """);

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // 1. Unsigned numeric rule: must NOT touch contiguous unary -1/+1, MUST replace binary/spaced
    // 1.
    DiagnosticBag unsignedBag = new DiagnosticBag();
    PreprocessedSource unsignedOut =
        CopybookExpander.expand(
            "u.cbl",
            "COPY NUM REPLACING ==1== BY ==-5==.\n",
            SourceFormat.FREE,
            null,
            resolver,
            unsignedBag);
    assertFalse(unsignedBag.hasErrors(), () -> "Errors: " + unsignedBag.all());
    String uText = unsignedOut.text();
    assertTrue(uText.contains("VALUE -1."), uText);
    assertTrue(uText.contains("VALUE +1."), uText);
    assertTrue(uText.contains("COMPUTE R = (-1)."), uText);
    assertTrue(uText.contains("ADD 10 -1 TO R."), uText);
    assertTrue(uText.contains("FUNCTION MAX(-5 -1)."), uText);
    assertTrue(uText.contains("COMPUTE R = A+-1."), uText);
    assertTrue(uText.contains("COMPUTE R = 2**-1."), uText);
    assertTrue(uText.contains("COMPUTE R = A -1."), uText);
    assertTrue(uText.contains("COMPUTE R = (A)--5."), uText);
    assertTrue(uText.contains("COMPUTE R = A - -5."), uText);
    assertTrue(uText.contains("COMPUTE R = -5 - -5."), uText);

    // 2. Spaced sign + number rule: must NOT match contiguous unary -1, MUST match spaced/binary.
    DiagnosticBag spacedBag = new DiagnosticBag();
    PreprocessedSource spacedOut =
        CopybookExpander.expand(
            "sp.cbl",
            """
            REPLACE == - 1 == BY == - 9 ==.
            MOVE -1 TO X.
            COMPUTE R = (-1).
            COMPUTE R = A -1.
            COMPUTE R = A - 1.
            COMPUTE R = (A)-1.
            """,
            SourceFormat.FREE,
            null,
            null,
            spacedBag);
    assertFalse(spacedBag.hasErrors(), () -> "Errors: " + spacedBag.all());
    String spText = spacedOut.text();
    assertTrue(spText.contains("MOVE -1 TO X."), spText);
    assertTrue(spText.contains("COMPUTE R = (-1)."), spText);
    assertTrue(spText.contains("COMPUTE R = A -1."), spText);
    assertTrue(spText.contains("COMPUTE R = A - 9."), spText);
    assertTrue(spText.contains("COMPUTE R = (A)- 9."), spText);

    // 3. Contiguous signed literal rule: matches unary -1, does NOT match binary (A)-1 or A - 1.
    DiagnosticBag signedBag = new DiagnosticBag();
    PreprocessedSource signedOut =
        CopybookExpander.expand(
            "sig.cbl",
            "COPY NUM REPLACING -1 BY 5.\n",
            SourceFormat.FREE,
            null,
            resolver,
            signedBag);
    assertFalse(signedBag.hasErrors(), () -> "Errors: " + signedBag.all());
    String sigText = signedOut.text();
    assertTrue(sigText.contains("VALUE 5."), sigText);
    assertTrue(sigText.contains("COMPUTE R = (5)."), sigText);
    assertTrue(sigText.contains("ADD 10 5 TO R."), sigText);
    assertTrue(sigText.contains("FUNCTION MAX(-5 5)."), sigText);
    assertTrue(sigText.contains("COMPUTE R = A+5."), sigText);
    assertTrue(sigText.contains("COMPUTE R = 2**5."), sigText);
    assertTrue(sigText.contains("COMPUTE R = A 5."), sigText);
    assertTrue(sigText.contains("COMPUTE R = (A)-1."), sigText);
    assertTrue(sigText.contains("COMPUTE R = A - 1."), sigText);

    // 4. Non-numeric identifier rule keeps unary '-' glued cleanly without inserting a space.
    DiagnosticBag identBag = new DiagnosticBag();
    PreprocessedSource identOut =
        CopybookExpander.expand(
            "id_neg.cbl",
            """
            REPLACE ==WSX== BY ==WSY==.
            COMPUTE R = -WSX.
            """,
            SourceFormat.FREE,
            null,
            null,
            identBag);
    assertFalse(identBag.hasErrors(), () -> "Errors: " + identBag.all());
    assertTrue(identOut.text().contains("COMPUTE R = -WSY."), identOut.text());
    assertFalse(identOut.text().contains("- WSY"), identOut.text());
  }

  @Test
  void preservesNestedReplaceFixedAreaProvenanceTrailingSeparatorsAndRescansSingleWord()
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("m2-inc"));
    writeFile(
        incDir.resolve("INNER_REP.cpy"),
        String.join(
            "\n",
            "000100     REPLACE ==INNER-X== BY ==OUTER-X==.",
            "000200     DISPLAY INNER-X.",
            "000300     REPLACE OFF.",
            "000400     DISPLAY INNER-X."));
    writeFile(
        incDir.resolve("CALC.cpy"),
        String.join(
            "\n",
            "000100     COMPUTE WS-RES = :TAG:-B.",
            "000200     COMPUTE WS-NEG-RES = :NEG:X."));

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // Nested REPLACE header preserved + singleWordResult re-scanned + trailing ,/; spacing + Area B
    // warning.
    String cobol =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. M2-PROVENANCE.",
            "000300 DATA DIVISION.",
            "000400 WORKING-STORAGE SECTION.",
            "000500 01 WS-A       PIC S9(4) VALUE 10.",
            "000600 01 WS-C       PIC S9(4) VALUE 30.",
            "000700 01 WSY        PIC S9(4) VALUE 5.",
            "000800 01 WS-RES     PIC S9(4) VALUE 0.",
            "000900 01 WS-NEG-RES PIC S9(4) VALUE 0.",
            "001000 01 OUTER-X    PIC X(5) VALUE \"OUTER\".",
            "001100 01 INNER-X    PIC X(5) VALUE \"INNER\".",
            "001200 01 ALT-X      PIC X(5) VALUE \"ALT  \".",
            "001300 PROCEDURE DIVISION.",
            "001400     COPY INNER_REP REPLACING ==OUTER-X== BY ==ALT-X==.",
            "001500     REPLACE ==WS-B== BY ==WS-C== ==WSX== BY ==WSY==.",
            "001600     COPY CALC REPLACING",
            "001700         ==:TAG:-== BY ==WS-A + WS-==",
            "001800         LEADING ==:NEG:== BY ==-WS==.",
            "001900     REPLACE OFF.",
            "002000     REPLACE ==TAGC== BY ==WS-RES, ==",
            "002100             ==TAGS== BY ==WS-NEG-RES; ==.",
            "002200     DISPLAY TAGC.",
            "002300     DISPLAY TAGS.",
            "002400     DISPLAY TAGC, WS-A.",
            "002500     IF (TAGC) = (TAGS) CONTINUE END-IF.",
            "002600     REPLACE OFF.",
            "002700     REPLACE ==MULTI-LINE== BY ==DISPLAY \"L1\"",
            "002800     DISPLAY \"L2\"==.",
            "002900     MULTI-LINE.",
            "003000     REPLACE OFF.",
            "003100     REPLACE ==BAD-AREA== BY ==DISPLAY \"WARN-AREA-OK\"==.",
            "003200 BAD-AREA.",
            "003300     REPLACE OFF.",
            "003400     STOP RUN.");

    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("prov.cbl", cobol, SourceFormat.FIXED, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Expand errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("DISPLAY OUTER-X."), text);
    assertTrue(text.contains("COMPUTE WS-RES = WS-A + WS-C."), text);
    assertTrue(text.contains("COMPUTE WS-NEG-RES = -WSY."), text);
    assertTrue(text.contains("DISPLAY WS-RES, ."), text);
    assertTrue(text.contains("DISPLAY WS-NEG-RES; ."), text);
    assertTrue(text.contains("DISPLAY WS-RES, , WS-A."), text);
    assertTrue(text.contains("IF (WS-RES, ) = (WS-NEG-RES; )"), text);

    int l2Idx = text.indexOf("DISPLAY \"L2\"");
    assertTrue(l2Idx >= 0, text);
    assertFalse(expanded.isFreeFormatAt(l2Idx));
    assertEquals(12, expanded.columnAt(l2Idx));

    int badDispIdx = text.indexOf("DISPLAY \"WARN-AREA-OK\"");
    assertTrue(badDispIdx >= 0, text);
    assertFalse(expanded.isFreeFormatAt(badDispIdx), "Fixed replacement must remain fixed format");
    assertEquals(new SourcePosition("prov.cbl", 32, 8), expanded.positionAt(badDispIdx));

    List<Token> tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Parse/semantic errors: " + diag.all());
    assertEquals(1, diag.warnings().size(), () -> "Warnings: " + diag.warnings());
    assertEquals(new SourcePosition("prov.cbl", 32, 8), diag.warnings().get(0).position());
  }

  @Test
  void expandsCopyAndReplaceInsideIdDivisionCommentParagraphsWithStrayPseudoAndQuotes()
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("id-inc"));
    writeFile(
        incDir.resolve("IDAUTH.cpy"), "000100     REPLACE ==AUTH-TAG== BY ==\"AUTH-OK\"==.\n");
    writeFile(
        incDir.resolve("IDCOPY.cpy"),
        String.join(
            "\n",
            "000100 REMARKS. Copied remark ' $ 2026- ==",
            "000200     continued remark ' $ 2026- ==."));
    writeFile(incDir.resolve("IDAFTER.cpy"), "000100 01 WS-FROM-ID PIC X(7) VALUE \"ID-COPY\".\n");

    String cobol =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. SECURITY.",
            "000300 AUTHOR. Alice's $100 2026- == comment",
            "000400     continued author Area B ' $ 2026- ==.",
            "000500     COPY IDAUTH.",
            "000600 INSTALLATION. Lab 'A' $50",
            "000700     2026- == still installation.",
            "000800 DATE-WRITTEN. 2026-12-12 ' $ ==.",
            "000900 DATE-COMPILED. Today ' $ 2026- ==.",
            "001000 SECURITY. Restricted's $0 2026- ==",
            "001100     COPY IDCOPY.",
            "001200     REPLACE ALSO ==ID-TAG== BY ==\"ID-OK\"==.",
            "001300 DATA DIVISION.",
            "001400 WORKING-STORAGE SECTION.",
            "001500 COPY IDAFTER.",
            "001600 PROCEDURE DIVISION.",
            "001700     DISPLAY WS-FROM-ID \"|\" ID-TAG \"|\" AUTH-TAG.",
            "001800     STOP RUN.");

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("id_sec.cbl", cobol, SourceFormat.FIXED, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Expand errors: " + diag.all());
    assertTrue(expanded.text().contains("REMARKS. Copied remark"), expanded.text());
    assertTrue(expanded.text().contains("01 WS-FROM-ID PIC X(7)"), expanded.text());
    assertTrue(expanded.text().contains("\"ID-OK\" \"|\" \"AUTH-OK\""), expanded.text());

    List<Token> tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Parse/semantic errors: " + diag.all());
    assertFalse(diag.hasWarnings(), () -> "Unexpected warnings: " + diag.warnings());
    assertEquals("SECURITY", ast.programId());
  }

  @Test
  void degluesLeftBoundaryReplacementsWithoutSpacesWhilePreservingUnaryMinusAndEmptyDeletes()
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("left-glue-inc"));
    writeFile(
        incDir.resolve("LEFT_GLUE.cpy"),
        """
        01 X.TAG WS-NEXT PIC 9 VALUE 1.
        01 WSX PIC S9 VALUE 2.
        01 WS-CPY-R PIC S9 VALUE 0.
        IF A=B AND A<=B
            DISPLAY "A"
        END-IF.
        MOVE -WSX TO WS-CPY-R.
        """);

    String replaceCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LEFT-GLUE-REP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        REPLACE ==TAG== BY ==01==.
        01 A PIC 9 VALUE 1.TAG B PIC 9 VALUE 2.
        REPLACE OFF.
        01 X PIC 9 VALUE 0.
        01 C PIC 9 VALUE 3.
        01 WSX PIC S9 VALUE 4.
        01 WSY PIC S9 VALUE 5.
        01 R PIC S9 VALUE 0.
        PROCEDURE DIVISION.
            REPLACE ===== BY ==EQUAL TO==.
            IF A=B
                DISPLAY "EQ-OK"
            END-IF.
            REPLACE OFF.
            REPLACE ==<=== BY ==LE-OP==.
            IF A<=B
                DISPLAY "LE-OK"
            END-IF.
            REPLACE OFF.
            REPLACE ==<== BY ==LT==.
            IF A<B
                DISPLAY "LT-OK"
            END-IF.
            REPLACE OFF.
            REPLACE ===== BY =="X"==.
            DISPLAY "A"=B.
            REPLACE OFF.
            REPLACE ==WSX== BY ==WSY==.
            COMPUTE R = -WSX.
            REPLACE OFF.
            STOP RUN.
        """;

    DiagnosticBag repDiag = new DiagnosticBag();
    PreprocessedSource repExpanded =
        CopybookExpander.expand(
            "rep_glue.cbl", replaceCobol, SourceFormat.FREE, null, null, repDiag);
    assertFalse(repDiag.hasErrors(), () -> "Unexpected errors: " + repDiag.all());
    String repText = repExpanded.text();
    assertTrue(repText.contains("01 A PIC 9 VALUE 1. 01 B PIC 9 VALUE 2."), repText);
    assertTrue(repText.contains("IF A EQUAL TO B"), repText);
    assertTrue(repText.contains("IF A LE-OP B"), repText);
    assertTrue(repText.contains("IF A LT B"), repText);
    assertTrue(repText.contains("DISPLAY \"A\" \"X\" B."), repText);
    assertTrue(repText.contains("COMPUTE R = -WSY."), repText);
    assertFalse(repText.contains("- WSY"), repText);

    // Verify full compile-safe program parses cleanly.
    String validCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LEFT-GLUE-VALID.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        REPLACE ==TAG== BY ==01==.
        01 A PIC 9 VALUE 1.TAG B PIC 9 VALUE 1.
        REPLACE OFF.
        01 WSY PIC S9 VALUE 5.
        01 R PIC S9 VALUE 0.
        PROCEDURE DIVISION.
            REPLACE ===== BY ==EQUAL TO==.
            IF A=B
                DISPLAY "EQ-OK"
            END-IF.
            REPLACE OFF.
            REPLACE ==WSX== BY ==WSY==.
            COMPUTE R = -WSX.
            REPLACE OFF.
            STOP RUN.
        """;
    DiagnosticBag validDiag = new DiagnosticBag();
    PreprocessedSource validExpanded =
        CopybookExpander.expand(
            "valid_glue.cbl", validCobol, SourceFormat.FREE, null, null, validDiag);
    var validTokens = Lexer.tokenize(validExpanded, validDiag);
    var validAst = Parser.parse(validTokens, validDiag);
    SemanticAnalyzer.analyze(validAst, validDiag);
    assertFalse(validDiag.hasErrors(), () -> "Unexpected compile errors: " + validDiag.all());

    // Direct COPY ... REPLACING and empty replacement checks (including MOVE 1 TO X.TAG -> X. 5).
    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());
    String copyMain =
        """
        COPY LEFT_GLUE REPLACING
            ==TAG== BY ==5==
            ===== BY ==EQUAL TO==
            ==<=== BY ==LE-OP==
            ==WSX== BY ==WSY==.
        """;
    DiagnosticBag copyDiag = new DiagnosticBag();
    PreprocessedSource copyExpanded =
        CopybookExpander.expand(
            "copy_glue.cbl", copyMain, SourceFormat.FREE, null, resolver, copyDiag);
    assertFalse(copyDiag.hasErrors(), () -> "Unexpected errors: " + copyDiag.all());
    String copyText = copyExpanded.text();
    assertTrue(copyText.contains("01 X. 5 WS-NEXT"), copyText);
    assertTrue(copyText.contains("IF A EQUAL TO B AND A LE-OP B"), copyText);
    assertTrue(copyText.contains("MOVE -WSY TO WS-CPY-R."), copyText);
    assertFalse(copyText.contains("- WSY"), copyText);

    // Check MOVE 1 TO X.TAG -> MOVE 1 TO X. 5 and DISPLAY "A"=B. -> DISPLAY "A" "X" B. in COPY
    // REPLACING, plus empty replacement ==== without extra space.
    writeFile(
        incDir.resolve("STMT_GLUE.cpy"),
        """
        MOVE 1 TO X.TAG
        DISPLAY "A"=B.
        IF A<C
            CONTINUE
        END-IF.
        """);
    DiagnosticBag stmtDiag = new DiagnosticBag();
    PreprocessedSource stmtExpanded =
        CopybookExpander.expand(
            "stmt_glue.cbl",
            """
            COPY STMT_GLUE REPLACING
                ==TAG== BY ==5==
                ===== BY =="X"==
                ==C== BY ====.
            REPLACE ==TAG== BY ==5==.
            MOVE 1 TO X.TAG
            REPLACE OFF.
            REPLACE ==<== BY ==LT== ==B== BY ==== ==C== BY ==D==.
            IF A<B
                CONTINUE
            END-IF.
            REPLACE ===== BY ==== ==C== BY ==D==.
            IF A=C
                CONTINUE
            END-IF.
            REPLACE ===== BY ====.
            DISPLAY "A"=.
            """,
            SourceFormat.FREE,
            null,
            resolver,
            stmtDiag);
    assertFalse(stmtDiag.hasErrors(), () -> "Unexpected errors: " + stmtDiag.all());
    String stmtText = stmtExpanded.text();
    assertTrue(stmtText.contains("MOVE 1 TO X. 5"), stmtText);
    assertTrue(stmtText.contains("DISPLAY \"A\" \"X\" B."), stmtText);
    assertTrue(stmtText.contains("IF A LT\n"), stmtText);
    assertTrue(stmtText.contains("IF A D\n"), stmtText);
    assertTrue(stmtText.contains("DISPLAY \"A\"."), stmtText);
  }

  @Test
  void handlesRefModColonTagsEmptyCopiesSignGuardsAndTrimmedPartialRules() throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("f1235-inc"));
    writeFile(
        incDir.resolve("REFMOD.cpy"),
        """
        01 WS-ARR-TBL.
           05 WS-ARR PIC X OCCURS 5 TIMES.
        01 WS-STR PIC X(10) VALUE "ABCDEFGHIJ".
        01 WS-A   PIC X(10) VALUE "ABCDEFGHIJ".
        01 :TAG:  PIC 9 VALUE 1.
        01 WS-:TAG: PIC 9 VALUE 4.
        01 :TAG:-START PIC 9 VALUE 2.
        01 WS-:TAG:-START PIC 9 VALUE 2.
        01 WS-:TAG:-LEN PIC 9 VALUE 3.
        01 WS-POS PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            DISPLAY WS-STR(1:WS-:TAG:).
            DISPLAY WS-STR(WS-POS:WS-:TAG:-LEN).
            DISPLAY WS-STR(:TAG:-START:WS-:TAG:-LEN).
            DISPLAY WS-A(:TAG::4).
            DISPLAY WS-A(:TAG:::TAG:).
            DISPLAY WS-A(WS-:TAG::4).
            DISPLAY WS-A(WS-:TAG::).
            DISPLAY WS-STR(WS-:TAG:-START:4).
            DISPLAY WS-STR(WS-:TAG:-START:).
            DISPLAY WS-ARR(WS-:TAG:).
            DISPLAY WS-STR(1:4).
            DISPLAY :TAG:.
            DISPLAY WS-:TAG:.
        """);
    writeFile(incDir.resolve("EMPTY.cpy"), "");
    writeFile(incDir.resolve("COMMENT_ONLY.cpy"), "*> only a comment\n");
    writeFile(incDir.resolve("DEL.cpy"), "GONE-WORD");
    writeFile(
        incDir.resolve("PARTIAL.cpy"),
        """
        01 :TAG:-FLD PIC 9 VALUE 1.
        01 REC-:TAG: PIC 9 VALUE 2.
        """);

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // F1: ref-mod colons inside parentheses do not corrupt :TAG: tokens.
    String f1Src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. F1-REFMOD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY REFMOD REPLACING ==:TAG:== BY ==TAG==.
            STOP RUN.
        """;
    DiagnosticBag f1Diag = new DiagnosticBag();
    PreprocessedSource f1Expanded =
        CopybookExpander.expand("f1.cbl", f1Src, SourceFormat.FREE, null, resolver, f1Diag);
    assertFalse(f1Diag.hasErrors(), () -> "F1 errors: " + f1Diag.all());
    String f1Text = f1Expanded.text();
    assertTrue(f1Text.contains("DISPLAY WS-STR(1:WS-TAG)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-STR(WS-POS:WS-TAG-LEN)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-STR(TAG-START:WS-TAG-LEN)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-A(TAG:4)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-A(TAG:TAG)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-A(WS-TAG:4)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-A(WS-TAG:)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-STR(WS-TAG-START:4)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-STR(WS-TAG-START:)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-ARR(WS-TAG)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-STR(1:4)."), f1Text);
    assertTrue(f1Text.contains("DISPLAY TAG."), f1Text);
    assertTrue(f1Text.contains("DISPLAY WS-TAG."), f1Text);
    assertFalse(f1Text.contains(":TAG:"), f1Text);
    var f1Tokens = Lexer.tokenize(f1Expanded, f1Diag);
    var f1Ast = Parser.parse(f1Tokens, f1Diag);
    SemanticAnalyzer.analyze(f1Ast, f1Diag);
    assertFalse(f1Diag.hasErrors(), () -> "F1 parse/semantic errors: " + f1Diag.all());

    // F2: empty, comment-only, and deleted copybooks still separate adjacent parent tokens.
    String f2Src =
        """
        DISPLAY "A"COPY EMPTY."B".
        DISPLAY "A" COPY EMPTY. "B".
        X.COPY COMMENT_ONLY.01
        IF A<COPY DEL REPLACING ==GONE-WORD== BY == ==.=B
            CONTINUE
        END-IF.
        """;
    DiagnosticBag f2Diag = new DiagnosticBag();
    PreprocessedSource f2Expanded =
        CopybookExpander.expand("f2.cbl", f2Src, SourceFormat.FREE, null, resolver, f2Diag);
    assertFalse(f2Diag.hasErrors(), () -> "F2 errors: " + f2Diag.all());
    String f2Text = f2Expanded.text();
    assertTrue(f2Text.contains("DISPLAY \"A\" \"B\"."), f2Text);
    assertTrue(f2Text.contains("DISPLAY \"A\"  \"B\"."), f2Text);
    assertFalse(f2Text.contains("\"A\"\"B\""), f2Text);
    assertFalse(f2Text.contains("\"A\"   \"B\""), f2Text);
    assertTrue(f2Text.contains("X. 01"), f2Text);
    assertFalse(f2Text.contains("X.01"), f2Text);
    assertTrue(f2Text.contains("IF A< =B"), f2Text);
    assertFalse(f2Text.contains("A<=B"), f2Text);

    // F3: EXACT sign and LEADING/TRAILING numeric rules preserve signed numbers.
    String f3Src =
        """
        REPLACE ==-== BY ==+==.
        MOVE -1 TO X.
        COMPUTE R = (-1).
        COMPUTE R = A + -1.
        COMPUTE R = A - B.
        COMPUTE R = A - 1.
        COMPUTE R = (A)-1.
        COMPUTE R = -WS-A.
        REPLACE LEADING ==100== BY ==200==.
        MOVE -100 TO L-NEG.
        MOVE +100 TO L-POS.
        MOVE 100 TO L-UNS.
        MOVE 100ABC TO L-ID.
        COMPUTE R = (A)-100.
        REPLACE TRAILING ==00== BY ==99==.
        MOVE -100 TO T-NEG.
        MOVE +100 TO T-POS.
        MOVE 100 TO T-UNS.
        MOVE WS-100 TO T-ID.
        REPLACE OFF.
        """;
    DiagnosticBag f3Diag = new DiagnosticBag();
    PreprocessedSource f3Expanded =
        CopybookExpander.expand("f3.cbl", f3Src, SourceFormat.FREE, null, null, f3Diag);
    assertFalse(f3Diag.hasErrors(), () -> "F3 errors: " + f3Diag.all());
    String f3Text = f3Expanded.text();
    assertTrue(f3Text.contains("MOVE -1 TO X."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = (-1)."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = A + -1."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = A + B."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = A + 1."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = (A)+1."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = +WS-A."), f3Text);
    assertTrue(f3Text.contains("MOVE -100 TO L-NEG."), f3Text);
    assertTrue(f3Text.contains("MOVE +100 TO L-POS."), f3Text);
    assertTrue(f3Text.contains("MOVE 200 TO L-UNS."), f3Text);
    assertTrue(f3Text.contains("MOVE 200ABC TO L-ID."), f3Text);
    assertTrue(f3Text.contains("COMPUTE R = (A)-200."), f3Text);
    assertTrue(f3Text.contains("MOVE -100 TO T-NEG."), f3Text);
    assertTrue(f3Text.contains("MOVE +100 TO T-POS."), f3Text);
    assertTrue(f3Text.contains("MOVE 199 TO T-UNS."), f3Text);
    assertTrue(f3Text.contains("MOVE WS-199 TO T-ID."), f3Text);

    // F5: LEADING/TRAILING omit separator trivia from newRawText; multi-word fails.
    String f5Src =
        """
        COPY PARTIAL REPLACING
            LEADING ==:TAG:== BY ==, WS==
            TRAILING ==:TAG:== BY ==; END==.
        REPLACE LEADING ==:TAG:== BY ==, WS==
                TRAILING ==:TAG:== BY ==; END==.
        01 :TAG:-REP PIC 9.
        01 REC-:TAG: PIC 9.
        REPLACE LEADING ==:TAG:== BY == , ==.
        01 :TAG:-TRIM PIC 9.
        REPLACE OFF.
        """;
    DiagnosticBag f5Diag = new DiagnosticBag();
    PreprocessedSource f5Expanded =
        CopybookExpander.expand("f5.cbl", f5Src, SourceFormat.FREE, null, resolver, f5Diag);
    assertFalse(f5Diag.hasErrors(), () -> "F5 errors: " + f5Diag.all());
    String f5Text = f5Expanded.text();
    assertTrue(f5Text.contains("01 WS-FLD PIC 9 VALUE 1."), f5Text);
    assertTrue(f5Text.contains("01 REC-END PIC 9 VALUE 2."), f5Text);
    assertTrue(f5Text.contains("01 WS-REP PIC 9."), f5Text);
    assertTrue(f5Text.contains("01 REC-END PIC 9."), f5Text);
    assertTrue(f5Text.contains("01 -TRIM PIC 9."), f5Text);
    assertFalse(f5Text.contains(", WS"), f5Text);
    assertFalse(f5Text.contains("; END"), f5Text);

    DiagnosticBag f5BadDiag = new DiagnosticBag();
    CopybookExpander.expand(
        "f5_bad.cbl",
        "REPLACE LEADING ==:TAG:== BY ==A B==.\nREPLACE TRAILING ==:TAG:== BY ==A, B==.\n",
        SourceFormat.FREE,
        null,
        null,
        f5BadDiag);
    assertEquals(2, f5BadDiag.errors().size(), () -> "Got: " + f5BadDiag.errors());
    assertTrue(
        f5BadDiag.errors().stream()
            .allMatch(d -> d.message().contains("single text-word inside pseudo-text")));
  }

  @Test
  void handlesRefModAfterParenAndOddColonTagsEditedPicAndBinarySignSpacing() {
    String src =
        """
        REPLACE ==:TAG:== BY ==LEN==
                ==+== BY ==-==
                ==PIC ZZ.99== BY ==PIC ZZZ.99==.
        01 WS-ED PIC ZZ.99.
        01 WS-X  PIC X(10).
        PROCEDURE DIVISION.
            DISPLAY WS-X(1:WS:TAG:).
            DISPLAY WS-X((1) :4).
            COMPUTE A = B+1.
        REPLACE OFF.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("review_exp.cbl", src, SourceFormat.FREE, null, null, diag);
    assertFalse(diag.hasErrors(), () -> "Errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("01 WS-ED PIC ZZZ.99."), text);
    assertTrue(text.contains("DISPLAY WS-X(1:WSLEN)."), text);
    assertTrue(text.contains("DISPLAY WS-X((1) :4)."), text);
    assertTrue(text.contains("COMPUTE A = B - 1."), text);
  }

  @Test
  void preservesAtomicPicMasksAndBinarySignSpacingForReplacedRhsAndLeadingDotDecimals(
      @TempDir Path tempDir) throws Exception {
    Path incDir = Files.createDirectory(tempDir.resolve("inc"));
    writeFile(
        incDir.resolve("NUM1.cpy"),
        """
        01 WS-NUM1 PIC S9(1) VALUE -1.
        01 WS-LENX PIC X(:LEN:) VALUE "OK".
        """);
    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PIC-SIGN-MATRIX.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY NUM1 REPLACING 1 BY 2 ==:LEN:== BY ==12==.
        REPLACE ==X== BY ==CUSTOMER-NAME==
                ==4== BY ==2==
                ==ZZ== BY ==WORK-CNT==
                ==X(4)== BY ==X(8)==
                ==S9 (4)== BY ==S9(6)==
                ==PIC X(5)== BY ==PIC X(8)==.
        01 X PIC X(10).
        01 ZZ PIC 9.
        01 WS-ED1 PIC Z(3).ZZ.
        01 WS-ED2 PIC .ZZ.
        01 WS-ED3 PIC ---.--.
        01 WS-ED4 PIC ***.**.
        01 WS-REPL PIC X(5).
        01 WS-MASK PICTURE IS x(4).
        01 WS-SPACED PIC S9(4).
        REPLACE OFF.
        01 B PIC S9(4)V9 VALUE 10.0.
        01 A1 PIC S9(4)V9 VALUE 0.
        01 A2 PIC S9(4)V9 VALUE 0.
        PROCEDURE DIVISION.
        REPLACE ==+== BY ==-==
                ==:N:== BY ==1==.
            COMPUTE A1 = FUNCTION MAX(B+:N: 0).
            COMPUTE A2 = FUNCTION MAX(B+.5 0).
        REPLACE OFF.
            DISPLAY A1 "|" A2.
            STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("pic_sign.cbl", src, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Expand errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("01 WS-NUM1 PIC S9(1) VALUE -1."), text);
    assertTrue(text.contains("01 WS-LENX PIC X(12) VALUE \"OK\"."), text);
    assertTrue(text.contains("01 CUSTOMER-NAME PIC X(10)."), text);
    assertTrue(text.contains("01 WORK-CNT PIC 9."), text);
    assertTrue(text.contains("01 WS-ED1 PIC Z(3).ZZ."), text);
    assertTrue(text.contains("01 WS-ED2 PIC .ZZ."), text);
    assertTrue(text.contains("01 WS-ED3 PIC ---.--."), text);
    assertTrue(text.contains("01 WS-ED4 PIC ***.**."), text);
    assertTrue(text.contains("01 WS-REPL PIC X(8)."), text);
    assertTrue(text.contains("01 WS-MASK PICTURE IS X(8)."), text);
    assertTrue(text.contains("01 WS-SPACED PIC S9(4)."), text);
    assertTrue(text.contains("FUNCTION MAX(B - 1 0)"), text);
    assertTrue(text.contains("FUNCTION MAX(B - .5 0)"), text);

    var tokens = Lexer.tokenize(expanded, diag);
    var ast = Parser.parse(tokens, diag);
    var analyzed = SemanticAnalyzer.analyze(ast, diag);
    assertFalse(diag.hasErrors(), () -> "Parse/semantic errors: " + diag.all());
    var max1 =
        org.junit.jupiter.api.Assertions.assertInstanceOf(
            dev.cblang.ast.FunctionCall.class,
            ((dev.cblang.ast.OperandExpr)
                    ((dev.cblang.ast.ComputeStmt) ast.statements().get(0)).expression())
                .operand());
    assertEquals(2, max1.arguments().size(), "Expected 2 args for MAX(B - 1, 0)");
    var max2 =
        org.junit.jupiter.api.Assertions.assertInstanceOf(
            dev.cblang.ast.FunctionCall.class,
            ((dev.cblang.ast.OperandExpr)
                    ((dev.cblang.ast.ComputeStmt) ast.statements().get(1)).expression())
                .operand());
    assertEquals(2, max2.arguments().size(), "Expected 2 args for MAX(B - .5, 0)");
    assertNotNull(analyzed);
  }

  @Test
  void replacesCompletePicMasksAndStillMatchesOrdinarySubscriptsInNestedCopies(
      @TempDir Path tempDir) throws Exception {
    writeFile(
        tempDir.resolve("FIELDS.cpy"),
        """
        01 FLD PIC X(4).
        01 UNCHANGED PIC XX(4).
        DISPLAY X ( 4 ).
        """);
    writeFile(tempDir.resolve("OUTER.cpy"), "COPY FIELDS REPLACING ==X(4)== BY ==X(8)==.\n");
    CopybookResolver resolver =
        new CopybookResolver(List.of(tempDir), Map.of(), List.of(), k -> null, List.of());
    String src =
        """
        COPY OUTER REPLACING ==X(8)== BY ==X(12)==.
        COPY FIELDS REPLACING ==X(4)== BY ==X(8)==.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("pic_copy.cbl", src, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Expand errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("01 FLD PIC X(8)."), text);
    assertTrue(text.contains("01 FLD PIC X(12)."), text);
    assertTrue(text.contains("01 UNCHANGED PIC XX(4)."), text);
    assertTrue(text.contains("DISPLAY X(8)."), text);
    assertTrue(text.contains("DISPLAY X(12)."), text);
  }

  @Test
  void replacesCompletePicMasksWithinMultiTokenOperands(@TempDir Path tempDir) throws Exception {
    writeFile(tempDir.resolve("FIELDS.cpy"), "01 COPIED PIC x(4) VALUE \"COPY\".\n");
    CopybookResolver resolver =
        new CopybookResolver(List.of(tempDir), Map.of(), List.of(), k -> null, List.of());
    String src =
        """
        COPY FIELDS REPLACING ==X(4) VALUE== BY ==X(8) VALUE==.
        REPLACE ==X(4) VALUE== BY ==X(8) VALUE==
                ==IS Z(3).ZZ VALUE== BY ==IS Z(4).ZZ VALUE==
                ==** VALUE== BY ==*** VALUE==
                ==S9 (4) VALUE== BY ==S9(6) VALUE==.
        01 LOCAL PIC x(4) value "MAIN".
        01 EDITED PICTURE IS Z(3).ZZ VALUE 0.
        01 STARRED PIC ** VALUE 0.
        01 NO-VALUE PIC X(4).
        01 WIDER PIC X(4)X VALUE "KEEP".
        01 SPACED PIC S9(4) VALUE 0.
        REPLACE OFF.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("pic_sequence.cbl", src, SourceFormat.FREE, null, resolver, diag);
    assertFalse(diag.hasErrors(), () -> "Expand errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("01 COPIED PIC X(8) VALUE \"COPY\"."), text);
    assertTrue(text.contains("01 LOCAL PIC X(8) VALUE \"MAIN\"."), text);
    assertTrue(text.contains("01 EDITED PICTURE IS Z(4).ZZ VALUE 0."), text);
    assertTrue(text.contains("01 STARRED PIC *** VALUE 0."), text);
    assertTrue(text.contains("01 NO-VALUE PIC X(4)."), text);
    assertTrue(text.contains("01 WIDER PIC X(4)X VALUE \"KEEP\"."), text);
    assertTrue(text.contains("01 SPACED PIC S9(4) VALUE 0."), text);
  }

  @Test
  void handlesCopiedPicUnderReplaceMultiLineFixedReplaceConcatStringsAndIdApostrophe(
      @TempDir Path tempDir) throws Exception {
    Path incDir = Files.createDirectory(tempDir.resolve("review-exp-inc"));
    writeFile(incDir.resolve("MYPIC.cpy"), "X(10)");
    writeFile(incDir.resolve("MY-BOOK.cpy"), "01 WS-CONCAT PIC X(8) VALUE \"FOO\" & \"BAR\".\n");
    writeFile(incDir.resolve("IDAUTH.cpy"), "REPLACE ==ID-TAG== BY ==\"OK\"==.\n");
    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // 1. Copied PIC under REPLACE, free-format concatenated COPY/REPLACING strings, and ID
    // apostrophe.
    String freeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXP-FIXES.
        AUTHOR. Alice's team COPY IDAUTH.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ID PIC X(2) VALUE ID-TAG.
        REPLACE ==X== BY ==CUSTOMER-NAME==.
        01 X PIC COPY MYPIC..
        REPLACE OFF.
        COPY "MY-" & "BOOK" REPLACING "FOOBAR" BY "REPLACED".
        PROCEDURE DIVISION.
            DISPLAY WS-CONCAT CUSTOMER-NAME WS-ID.
            STOP RUN.
        """;
    DiagnosticBag freeDiag = new DiagnosticBag();
    PreprocessedSource freeExpanded =
        CopybookExpander.expand(
            "exp_fixes.cbl", freeSrc, SourceFormat.FREE, null, resolver, freeDiag);
    assertFalse(freeDiag.hasErrors(), () -> "Errors: " + freeDiag.all());
    String freeText = freeExpanded.text();
    assertTrue(freeText.contains("01 WS-ID PIC X(2) VALUE \"OK\"."), freeText);
    assertTrue(freeText.contains("01 CUSTOMER-NAME PIC X(10)."), freeText);
    assertTrue(freeText.contains("01 WS-CONCAT PIC X(8) VALUE \"REPLACED\"."), freeText);
    var freeTokens = Lexer.tokenize(freeExpanded, freeDiag);
    var freeAst = Parser.parse(freeTokens, freeDiag);
    SemanticAnalyzer.analyze(freeAst, freeDiag);
    assertFalse(freeDiag.hasErrors(), () -> "Parse/semantic errors: " + freeDiag.all());

    // 2. Multi-line fixed-format REPLACE preserves Area A/B relative column alignment.
    String fixedSrc =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. MULTILINE-COL.",
            "000300 PROCEDURE DIVISION.",
            "000400     REPLACE ==EXPAND-ME== BY ==",
            "000500     DISPLAY \"L1\"",
            "000600     DISPLAY \"L2\"==.",
            "000700     EXPAND-ME.",
            "000800     REPLACE OFF.",
            "000900     STOP RUN.");
    DiagnosticBag fixedDiag = new DiagnosticBag();
    PreprocessedSource fixedExpanded =
        CopybookExpander.expand(
            "multiline_col.cbl", fixedSrc, SourceFormat.FIXED, null, null, fixedDiag);
    var fixedTokens = Lexer.tokenize(fixedExpanded, fixedDiag);
    var fixedAst = Parser.parse(fixedTokens, fixedDiag);
    SemanticAnalyzer.analyze(fixedAst, fixedDiag);
    assertFalse(fixedDiag.hasErrors(), () -> "Errors: " + fixedDiag.all());
    assertFalse(fixedDiag.hasWarnings(), () -> "Unexpected Area warnings: " + fixedDiag.warnings());
  }

  @Test
  void preservesNestedPicAtomicityConcatPseudoTrailingSepFreeMultiLineRefModTagAndIdCopy(
      @TempDir Path tempDir) throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("m2-stab-inc"));
    writeFile(
        incDir.resolve("INNER_PIC.cpy"),
        """
        01 :T:-ITEM PIC X(5).
        01 X PIC 9 VALUE 1.
        """);
    writeFile(
        incDir.resolve("OUTER_PIC.cpy"),
        """
        COPY INNER_PIC REPLACING ==:T:== BY ==WS==.
        """);
    writeFile(
        incDir.resolve("REFMOD_TAG.cpy"),
        """
        01 WS-STR PIC X(10) VALUE "ABCDEFGHIJ".
        01 WS-SUB-1 PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            DISPLAY WS-STR(WS:TAG:1:4).
        """);
    writeFile(
        incDir.resolve("ID_PROSE.cpy"),
        String.join(
            "\n",
            "000100     Area B prose mentioning DATA DIVISION",
            "000200     still inside comment entry."));

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // 1. Nested COPY PIC atomicity, pseudo-text "FOO" & "BAR", trailing ,/; before ==, and
    //    :TAG: inside ref-mod parens WS-STR(WS:TAG:1:4).
    String freeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M2-STAB-FREE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY OUTER_PIC REPLACING ==X== BY ==ALT-NAME==.
        01 WS-A PIC X(4) VALUE "A".
        01 WS-B PIC X(4) VALUE "B".
        01 TAGC PIC X(4) VALUE "C".
        01 TAGS PIC X(4) VALUE "D".
        COPY REFMOD_TAG REPLACING ==:TAG:== BY ==-SUB-==.
            REPLACE =="FOO" & "BAR"== BY =="CONCAT-OK"==
                    =="BAZQUX"== BY =="SPLIT-OK"==
                    ==TAGC,== BY ==WS-A==
                    ==TAGS;== BY ==WS-B==.
            DISPLAY "FOOBAR" "|" "FOO" & "BAR" "|" "BAZ" & "QUX".
            DISPLAY TAGC, TAGS ; .
            DISPLAY ALT-NAME WS-ITEM.
            REPLACE OFF.
            STOP RUN.
        """;
    DiagnosticBag freeDiag = new DiagnosticBag();
    PreprocessedSource freeExpanded =
        CopybookExpander.expand(
            "m2_stab.cbl", freeSrc, SourceFormat.FREE, null, resolver, freeDiag);
    assertFalse(freeDiag.hasErrors(), () -> "Errors: " + freeDiag.all());
    String freeText = freeExpanded.text();
    assertTrue(freeText.contains("01 WS-ITEM PIC X(5)."), freeText);
    assertTrue(freeText.contains("01 ALT-NAME PIC 9 VALUE 1."), freeText);
    assertTrue(freeText.contains("DISPLAY WS-STR(WS-SUB-1:4)."), freeText);
    assertTrue(
        freeText.contains("DISPLAY \"CONCAT-OK\" \"|\" \"CONCAT-OK\" \"|\" \"SPLIT-OK\"."),
        freeText);
    assertTrue(freeText.contains("DISPLAY WS-A, WS-B ; ."), freeText);
    var freeTokens = Lexer.tokenize(freeExpanded, freeDiag);
    var freeAst = Parser.parse(freeTokens, freeDiag);
    SemanticAnalyzer.analyze(freeAst, freeDiag);
    assertFalse(freeDiag.hasErrors(), () -> "Parse/semantic errors: " + freeDiag.all());

    // 2. Fixed-format ID DIVISION comment-entry across COPY, free-format multi-line REPLACE
    //    into fixed format without spurious Area warnings or line drift, and opening-line BY ==.
    String fixedSrc =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. M2-STAB-FIX.",
            "000300 AUTHOR. Alice prose",
            "000400     COPY ID_PROSE.",
            "000500 DATA DIVISION.",
            "000600 PROCEDURE DIVISION.",
            "      >>SOURCE FORMAT FREE",
            "REPLACE ==FREE-MULTI== BY ==",
            "DISPLAY \"FM1\"",
            "DISPLAY \"FM2\"==.",
            "      >>SOURCE FORMAT FIXED",
            "001100     FREE-MULTI.",
            "001200     REPLACE ==OPEN-LINE== BY ==DISPLAY \"OL1\"",
            "001300     DISPLAY \"OL2\"==.",
            "001400     OPEN-LINE.",
            "001500     STOP RUN.");
    DiagnosticBag fixedDiag = new DiagnosticBag();
    PreprocessedSource fixedExpanded =
        CopybookExpander.expand(
            "m2_stab_fix.cbl", fixedSrc, SourceFormat.FIXED, null, resolver, fixedDiag);
    assertFalse(fixedDiag.hasErrors(), () -> "Fixed errors: " + fixedDiag.all());
    String fixedText = fixedExpanded.text();
    int stopIdx = fixedText.indexOf("STOP RUN.");
    assertTrue(stopIdx >= 0, fixedText);
    assertEquals(16, fixedExpanded.positionAt(stopIdx).line());
    int fm2Idx = fixedText.indexOf("DISPLAY \"FM2\"");
    assertTrue(fm2Idx >= 0 && fixedExpanded.isFreeFormatAt(fm2Idx), fixedText);
    var fixedTokens = Lexer.tokenize(fixedExpanded, fixedDiag);
    var fixedAst = Parser.parse(fixedTokens, fixedDiag);
    SemanticAnalyzer.analyze(fixedAst, fixedDiag);
    assertFalse(fixedDiag.hasErrors(), () -> "Fixed parse/semantic errors: " + fixedDiag.all());
    assertFalse(fixedDiag.hasWarnings(), () -> "Unexpected Area warnings: " + fixedDiag.warnings());
  }
}
