package dev.cblang.semantic;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.ast.AddStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Program;
import dev.cblang.ast.Statement;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.Usage;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.FixedFormatPreprocessor;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SemanticAnalyzerTest {

  private static final SourceSpan SPAN = new SourceSpan("test.cbl", 1, 8, 1, 20);

  private static String areaA(String text) {
    return "       " + text;
  }

  private static String areaB(String text) {
    return "           " + text;
  }

  private static String fixedLines(String... lines) {
    return String.join("\n", lines);
  }

  private static Program parseCobol(String rawSource, DiagnosticBag bag) {
    PreprocessedSource preprocessed =
        FixedFormatPreprocessor.preprocess("test.cbl", rawSource, bag);
    List<Token> tokens = Lexer.tokenize(preprocessed, bag);
    return Parser.parse(tokens, bag);
  }

  private static AnalyzedProgram analyzeCobol(String rawSource, DiagnosticBag bag) {
    Program program = parseCobol(rawSource, bag);
    return SemanticAnalyzer.analyze(program, bag);
  }

  private static AnalyzedProgram analyzeWithWs(
      String programId, String wsLines, String procLines, DiagnosticBag bag) {
    String src =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. " + programId + "."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            wsLines,
            areaA("PROCEDURE DIVISION."),
            procLines);
    return analyzeCobol(src, bag);
  }

  private static boolean hasErrorContaining(DiagnosticBag bag, String fragment) {
    String needle = fragment.toLowerCase(Locale.ROOT);
    return bag.errors().stream()
        .anyMatch(d -> d.message().toLowerCase(Locale.ROOT).contains(needle));
  }

  private static void assertResolved(
      SymbolTable symbols,
      String name,
      JavaTypeKind expectedType,
      String expectedField,
      int expectedIntDigits,
      int expectedFracDigits,
      boolean expectedSigned,
      int expectedLength,
      DataCategory expectedCategory) {
    ResolvedDataItem item =
        symbols.lookup(name).orElseThrow(() -> new AssertionError("Missing " + name));
    assertEquals(expectedType, item.javaType(), name + " javaType");
    assertEquals(expectedField, item.javaFieldName(), name + " javaFieldName");
    assertEquals(expectedIntDigits, item.integerDigits(), name + " integerDigits");
    assertEquals(expectedFracDigits, item.fractionalDigits(), name + " fractionalDigits");
    assertEquals(expectedSigned, item.signed(), name + " signed");
    assertEquals(expectedLength, item.length(), name + " length");
    assertEquals(expectedCategory, item.category(), name + " category");
    assertEquals(expectedType.isNumeric(), item.isNumeric(), name + " isNumeric");
    assertEquals(expectedType.isFloatingPoint(), item.isFloatingPoint(), name + " isFloatingPoint");
    assertEquals(expectedType == JavaTypeKind.STRING, item.isString(), name + " isString");
  }

  @Test
  void resolvesWorkingStorageMapsJavaTypesAndPreservesDeclarationOrder() {
    DiagnosticBag bag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-X1 PIC X."),
            areaA("01 WS-X20 PIC X(20)."),
            areaA("01 WS-A5 PIC A(5)."),
            areaA("01 WS-U4 PIC 9(4)."),
            areaA("01 WS-S4 PIC S9(4) USAGE COMP."),
            areaA("01 WS-U18 PIC 9(18) COMP-4."),
            areaA("77 WS-S18 PIC S9(18) BINARY."),
            areaA("01 WS-TRV PIC 9(3)V."),
            areaA("01 WS-STRV PIC S9(3)V."),
            areaA("01 WS-U19 PIC 9(19)."),
            areaA("01 WS-S19 PIC S9(19) COMP."),
            areaA("01 WS-DEC PIC 9(5)V9(2)."),
            areaA("01 WS-SDEC PIC S9(5)V9(2)."),
            areaA("01 WS-LV PIC V9(2)."),
            areaA("01 WS-SLV PIC SV9(2)."),
            areaA("01 WS-C3 PIC 9(1) COMP-3."),
            areaA("01 WS-PD PIC 9(1) PACKED-DECIMAL."),
            areaA("01 WS-C3-TRV PIC 9(3)V COMP-3."),
            areaA("01 WS-FLT USAGE COMP-1."),
            areaA("77 WS-DBL USAGE COMP-2."),
            areaA("01 A-1 PIC 9(2)."),
            areaA("01 A1 PIC 9(2)."),
            areaA("01 A--1 PIC 9(2)."),
            areaA("01 CLASS PIC 9(2)."),
            areaA("01 MAIN PIC 9(2)."),
            areaA("01 ARGS PIC 9(2)."));

    AnalyzedProgram analyzed = analyzeWithWs("HELLO-WORLD", ws, areaB("STOP RUN."), bag);
    assertFalse(bag.hasErrors(), "Unexpected errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), "Unexpected warnings: " + bag.warnings());
    assertEquals("HelloWorld", analyzed.javaClassName());

    SymbolTable symbols = analyzed.symbols();
    assertEquals(26, symbols.items().size());
    assertEquals(
        List.of(
            "WS-X1",
            "WS-X20",
            "WS-A5",
            "WS-U4",
            "WS-S4",
            "WS-U18",
            "WS-S18",
            "WS-TRV",
            "WS-STRV",
            "WS-U19",
            "WS-S19",
            "WS-DEC",
            "WS-SDEC",
            "WS-LV",
            "WS-SLV",
            "WS-C3",
            "WS-PD",
            "WS-C3-TRV",
            "WS-FLT",
            "WS-DBL",
            "A-1",
            "A1",
            "A--1",
            "CLASS",
            "MAIN",
            "ARGS"),
        symbols.items().stream().map(ResolvedDataItem::cobolName).toList());

    assertResolved(
        symbols, "ws-x1", JavaTypeKind.STRING, "wsX1", 0, 0, false, 1, DataCategory.ALPHANUMERIC);
    assertResolved(
        symbols,
        "WS-X20",
        JavaTypeKind.STRING,
        "wsX20",
        0,
        0,
        false,
        20,
        DataCategory.ALPHANUMERIC);
    assertResolved(
        symbols, "ws-a5", JavaTypeKind.STRING, "wsA5", 0, 0, false, 5, DataCategory.ALPHABETIC);
    assertResolved(
        symbols, "WS-U4", JavaTypeKind.LONG, "wsU4", 4, 0, false, 4, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-S4", JavaTypeKind.LONG, "wsS4", 4, 0, true, 4, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-U18", JavaTypeKind.LONG, "wsU18", 18, 0, false, 18, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-S18", JavaTypeKind.LONG, "wsS18", 18, 0, true, 18, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-TRV", JavaTypeKind.LONG, "wsTrv", 3, 0, false, 3, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-STRV", JavaTypeKind.LONG, "wsStrv", 3, 0, true, 3, DataCategory.NUMERIC);
    assertResolved(
        symbols,
        "WS-U19",
        JavaTypeKind.BIG_DECIMAL,
        "wsU19",
        19,
        0,
        false,
        19,
        DataCategory.NUMERIC);
    assertResolved(
        symbols,
        "WS-S19",
        JavaTypeKind.BIG_DECIMAL,
        "wsS19",
        19,
        0,
        true,
        19,
        DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-DEC", JavaTypeKind.BIG_DECIMAL, "wsDec", 5, 2, false, 7, DataCategory.NUMERIC);
    assertResolved(
        symbols,
        "WS-SDEC",
        JavaTypeKind.BIG_DECIMAL,
        "wsSdec",
        5,
        2,
        true,
        7,
        DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-LV", JavaTypeKind.BIG_DECIMAL, "wsLv", 0, 2, false, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-SLV", JavaTypeKind.BIG_DECIMAL, "wsSlv", 0, 2, true, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-C3", JavaTypeKind.BIG_DECIMAL, "wsC3", 1, 0, false, 1, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-PD", JavaTypeKind.BIG_DECIMAL, "wsPd", 1, 0, false, 1, DataCategory.NUMERIC);
    assertResolved(
        symbols,
        "WS-C3-TRV",
        JavaTypeKind.BIG_DECIMAL,
        "wsC3Trv",
        3,
        0,
        false,
        3,
        DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-FLT", JavaTypeKind.FLOAT, "wsFlt", 0, 0, true, 0, DataCategory.NUMERIC);
    assertResolved(
        symbols, "WS-DBL", JavaTypeKind.DOUBLE, "wsDbl", 0, 0, true, 0, DataCategory.NUMERIC);
    assertResolved(symbols, "A-1", JavaTypeKind.LONG, "a1", 2, 0, false, 2, DataCategory.NUMERIC);
    assertResolved(symbols, "A1", JavaTypeKind.LONG, "a1_2", 2, 0, false, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "A--1", JavaTypeKind.LONG, "a1_3", 2, 0, false, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "CLASS", JavaTypeKind.LONG, "class_", 2, 0, false, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "MAIN", JavaTypeKind.LONG, "main_", 2, 0, false, 2, DataCategory.NUMERIC);
    assertResolved(
        symbols, "ARGS", JavaTypeKind.LONG, "args_", 2, 0, false, 2, DataCategory.NUMERIC);

    assertTrue(symbols.lookup("WS-X1").orElseThrow().isAlphanumeric());
    assertFalse(symbols.lookup("WS-X1").orElseThrow().isAlphabetic());
    assertTrue(symbols.lookup("WS-A5").orElseThrow().isAlphabetic());
    assertFalse(symbols.lookup("WS-A5").orElseThrow().isAlphanumeric());

    // SymbolTable immutability, null lookup defense, value equality, and duplicate guards.
    assertEquals(Optional.empty(), symbols.lookup(null));
    assertFalse(symbols.contains(null));
    assertTrue(symbols.contains("ws-u4"));
    assertThrows(UnsupportedOperationException.class, () -> symbols.items().clear());
    assertEquals(symbols, new SymbolTable(new ArrayList<>(symbols.items())));
    assertEquals(symbols.hashCode(), new SymbolTable(symbols.items()).hashCode());
    assertNotEquals(symbols, SymbolTable.empty());

    ResolvedDataItem first = symbols.lookup("WS-U4").orElseThrow();
    DataItem sameNameOtherCase =
        new DataItem(1, "ws-u4", first.ast().pic(), Usage.DISPLAY, null, SPAN);
    ResolvedDataItem dupCobol =
        new ResolvedDataItem(sameNameOtherCase, JavaTypeKind.LONG, "other", 4, 0, false, 4);
    assertThrows(IllegalArgumentException.class, () -> new SymbolTable(List.of(first, dupCobol)));

    DataItem otherName = new DataItem(1, "WS-OTHER", first.ast().pic(), Usage.DISPLAY, null, SPAN);
    ResolvedDataItem dupJava =
        new ResolvedDataItem(otherName, JavaTypeKind.LONG, "wsU4", 4, 0, false, 4);
    assertThrows(IllegalArgumentException.class, () -> new SymbolTable(List.of(first, dupJava)));

    // ResolvedDataItem & AnalyzedProgram constructor invariants.
    DataItem floatWithPic = new DataItem(1, "F1", first.ast().pic(), Usage.COMP_1, null, SPAN);
    assertThrows(
        IllegalArgumentException.class,
        () -> new ResolvedDataItem(floatWithPic, JavaTypeKind.FLOAT, "f1", 0, 0, true, 0));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ResolvedDataItem(first.ast(), JavaTypeKind.LONG, "x", 19, 0, false, 19));
    assertThrows(
        IllegalArgumentException.class, () -> new AnalyzedProgram(analyzed.ast(), "   ", symbols));
  }

  @Test
  void validatesDataItemDeclarationsPicUsageAndValueClauses() {
    // 1. Invalid PIC/USAGE combinations & duplicate names (duplicate must not burn a1_2).
    DiagnosticBag picUsageBag = new DiagnosticBag();
    String badDecls =
        fixedLines(
            areaA("01 BAD-C1 PIC 9(4) COMP-1."),
            areaA("01 BAD-C2 PIC 9(4) COMP-2."),
            areaA("01 NO-PIC-DISP DISPLAY."),
            areaA("01 NO-PIC-COMP COMP."),
            areaA("01 NO-PIC-C3 COMP-3."),
            areaA("01 NO-PIC-C4 COMP-4."),
            areaA("01 NO-PIC-BIN BINARY."),
            areaA("01 NO-PIC-PD PACKED-DECIMAL."),
            areaA("01 NONNUM-COMP PIC X(4) COMP."),
            areaA("01 NONNUM-C3 PIC A(4) COMP-3."),
            areaA("01 NONNUM-C4 PIC X(4) COMP-4."),
            areaA("01 NONNUM-BIN PIC A(4) BINARY."),
            areaA("01 NONNUM-PD PIC X(4) PACKED-DECIMAL."),
            areaA("01 A-1 PIC 9(4)."),
            areaA("01 a-1 PIC X(4)."),
            areaA("01 A1 PIC 9(4)."));
    AnalyzedProgram res = analyzeWithWs("DECL-ERR", badDecls, areaB("STOP RUN."), picUsageBag);
    assertEquals(14, picUsageBag.errors().size(), "Errors: " + picUsageBag.errors());
    assertFalse(res.symbols().contains("BAD-C1"));
    assertFalse(res.symbols().contains("BAD-C2"));
    assertFalse(res.symbols().contains("NO-PIC-DISP"));
    assertEquals(JavaTypeKind.LONG, res.symbols().lookup("A-1").orElseThrow().javaType());
    assertEquals("a1", res.symbols().lookup("A-1").orElseThrow().javaFieldName());
    assertEquals("a1_2", res.symbols().lookup("A1").orElseThrow().javaFieldName());

    // 2. Direct-AST invalid levels and blank PROGRAM-ID recovery.
    DiagnosticBag astBag = new DiagnosticBag();
    PicClause pic9 = new PicClause("9(4)", DataCategory.NUMERIC, false, 4, 0, SPAN);
    Program blankProg =
        new Program(
            "   ",
            SPAN,
            List.of(
                new DataItem(66, "WS-L66", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(99, "WS-L99", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(0, "WS-L00", pic9, Usage.DISPLAY, null, SPAN)),
            List.of(),
            SPAN);
    AnalyzedProgram blankAnalyzed = SemanticAnalyzer.analyze(blankProg, astBag);
    assertEquals("CobolProgram", blankAnalyzed.javaClassName());
    assertEquals(4, astBag.errors().size(), "Errors: " + astBag.errors());
    assertTrue(hasErrorContaining(astBag, "PROGRAM-ID"));
    assertTrue(hasErrorContaining(astBag, "Unsupported level number 66"));

    // 3. Valid VALUE matrix (including -0/-0.00 on unsigned, overflow/fractional truncation, empty
    // string on PIC A).
    DiagnosticBag validValBag = new DiagnosticBag();
    String validValues =
        fixedLines(
            areaA("01 V-U1 PIC 9(4) VALUE 42."),
            areaA("01 V-U2 PIC 9(4) VALUE +5."),
            areaA("01 V-U3 PIC 9(4) VALUE -0."),
            areaA("01 V-U4 PIC 9(2)V9(2) VALUE -0.00."),
            areaA("01 V-U5 PIC 9(4) VALUE ZERO."),
            areaA("01 V-U6 PIC 9(2) VALUE 9999."),
            areaA("01 V-U7 PIC 9(3) VALUE 1.5."),
            areaA("01 V-S1 PIC S9(4) VALUE -42."),
            areaA("01 V-F1 COMP-1 VALUE -3.5."),
            areaA("01 V-D1 COMP-2 VALUE -0.25."),
            areaA("01 V-X1 PIC X(3) VALUE \"HELLO\"."),
            areaA("01 V-X2 PIC X(5) VALUE \"\"."),
            areaA("01 V-X3 PIC X(5) VALUE SPACES."),
            areaA("01 V-X4 PIC X(5) VALUE ZEROS."),
            areaA("01 V-A1 PIC A(5) VALUE \"Hi Ok\"."),
            areaA("01 V-A2 PIC A(3) VALUE \"HELLO\"."),
            areaA("01 V-A3 PIC A(5) VALUE \"\"."),
            areaA("01 V-A4 PIC A(5) VALUE SPACE."));
    analyzeWithWs("VAL-OK", validValues, areaB("STOP RUN."), validValBag);
    assertFalse(validValBag.hasErrors(), "Unexpected VALUE errors: " + validValBag.errors());

    // 4. Invalid VALUE matrix.
    DiagnosticBag badValBag = new DiagnosticBag();
    String invalidValues =
        fixedLines(
            areaA("01 B-N1 PIC 9(4) VALUE -1."),
            areaA("01 B-N2 PIC 9(2)V9(2) VALUE -0.01."),
            areaA("01 B-N3 PIC 9(4) VALUE \"123\"."),
            areaA("01 B-N4 PIC 9(4) VALUE SPACE."),
            areaA("01 B-F1 COMP-1 VALUE \"1.5\"."),
            areaA("01 B-X1 PIC X(5) VALUE 123."),
            areaA("01 B-A1 PIC A(5) VALUE 123."),
            areaA("01 B-A2 PIC A(5) VALUE ZERO."),
            areaA("01 B-A3 PIC A(3) VALUE \"ABC1\"."),
            areaA("01 B-A4 PIC A(5) VALUE \"A-B\"."),
            areaA("01 B-A5 PIC A(5) VALUE \"A_B\"."));
    AnalyzedProgram badValRes =
        analyzeWithWs("VAL-ERR", invalidValues, areaB("STOP RUN."), badValBag);
    assertEquals(11, badValBag.errors().size(), "Errors: " + badValBag.errors());
    // All 11 items still have valid PIC/USAGE and must remain registered in SymbolTable.
    assertEquals(11, badValRes.symbols().items().size());

    // Also test non-ASCII / control chars in PIC A VALUE via direct AST.
    DiagnosticBag nonAsciiBag = new DiagnosticBag();
    PicClause picA = new PicClause("A(5)", DataCategory.ALPHABETIC, false, 5, 0, SPAN);
    Program nonAsciiProg =
        new Program(
            "ALPHA-CHK",
            SPAN,
            List.of(
                new DataItem(
                    1,
                    "A-TAB",
                    picA,
                    Usage.DISPLAY,
                    new dev.cblang.ast.StringLiteral("A\tB", SPAN),
                    SPAN),
                new DataItem(
                    1,
                    "A-UNI",
                    picA,
                    Usage.DISPLAY,
                    new dev.cblang.ast.StringLiteral("É", SPAN),
                    SPAN)),
            List.of(),
            SPAN);
    SemanticAnalyzer.analyze(nonAsciiProg, nonAsciiBag);
    assertEquals(2, nonAsciiBag.errors().size(), "Errors: " + nonAsciiBag.errors());
  }

  @Test
  void validatesDisplayAndStopRunIncludingDeadCodeAfterStopRun() {
    DiagnosticBag bag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-N PIC 9(4)."), areaA("01 WS-X PIC X(5)."), areaA("01 WS-F COMP-1."));
    String proc =
        fixedLines(
            areaB("DISPLAY WS-N WS-X WS-F 42 \"HI\" SPACE ZERO WITH NO ADVANCING."),
            areaB("STOP RUN."),
            areaB("DISPLAY WS-UNDEF-DEAD."),
            areaB("MOVE \"BAD\" TO WS-N."));
    analyzeWithWs("DISP-STOP", ws, proc, bag);
    assertEquals(
        2, bag.errors().size(), "Dead code after STOP RUN must still be checked: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "WS-UNDEF-DEAD"));
    assertTrue(hasErrorContaining(bag, "numeric target"));
  }

  @Test
  void enforcesCompleteMoveCompatibilityMatrix() {
    String ws =
        fixedLines(
            areaA("01 N-INT PIC 9(4)."),
            areaA("01 N-SINT PIC S9(4)."),
            areaA("01 N-BIG PIC 9(20)."),
            areaA("01 N-C3 PIC 9(4) COMP-3."),
            areaA("01 N-TRV PIC 9(3)V."),
            areaA("01 N-FRAC PIC 9(3)V9(2)."),
            areaA("01 N-FLT COMP-1."),
            areaA("01 N-DBL COMP-2."),
            areaA("01 X-VAL PIC X(10)."),
            areaA("01 A-VAL PIC A(10)."));

    // Positive matrix.
    DiagnosticBag okBag = new DiagnosticBag();
    String okProc =
        fixedLines(
            areaB("MOVE N-INT TO N-SINT N-BIG N-C3 N-FRAC N-FLT N-DBL X-VAL."),
            areaB("MOVE N-SINT TO X-VAL."),
            areaB("MOVE N-BIG TO X-VAL."),
            areaB("MOVE N-C3 TO X-VAL."),
            areaB("MOVE N-TRV TO X-VAL."),
            areaB("MOVE 42 TO N-INT X-VAL."),
            areaB("MOVE -5 TO N-SINT X-VAL."),
            areaB("MOVE 12.34 TO N-FRAC N-FLT N-DBL."),
            areaB("MOVE N-FLT TO N-INT N-FRAC N-DBL."),
            areaB("MOVE ZERO TO N-INT N-FRAC N-FLT X-VAL."),
            areaB("MOVE SPACE TO X-VAL A-VAL."),
            areaB("MOVE \"Hello World\" TO X-VAL A-VAL."),
            areaB("MOVE \"\" TO X-VAL A-VAL."),
            areaB("MOVE \"123-!\" TO X-VAL."),
            areaB("MOVE X-VAL TO X-VAL A-VAL."),
            areaB("MOVE A-VAL TO X-VAL A-VAL."));
    analyzeWithWs("MOVE-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), "Unexpected MOVE errors: " + okBag.errors());

    // Negative matrix (including multi-target pinpoint span check).
    DiagnosticBag badBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("MOVE N-FRAC TO X-VAL."),
            areaB("MOVE N-FLT TO X-VAL."),
            areaB("MOVE N-DBL TO X-VAL."),
            areaB("MOVE 12.34 TO X-VAL."),
            areaB("MOVE 42.0 TO X-VAL."),
            areaB("MOVE .5 TO X-VAL."),
            areaB("MOVE -0.00 TO X-VAL."),
            areaB("MOVE N-INT TO A-VAL."),
            areaB("MOVE 42 TO A-VAL."),
            areaB("MOVE ZERO TO A-VAL."),
            areaB("MOVE SPACE TO N-INT."),
            areaB("MOVE \"HI\" TO N-INT X-VAL N-FRAC."),
            areaB("MOVE \"A1\" TO A-VAL."),
            areaB("MOVE \"A-B\" TO A-VAL."),
            areaB("MOVE X-VAL TO N-INT."),
            areaB("MOVE A-VAL TO N-DBL."));
    analyzeWithWs("MOVE-ERR", ws, badProc, badBag);
    // Line 12 of badProc has 2 bad targets (N-INT and N-FRAC) and 1 valid target (X-VAL) -> 17
    // total errors.
    assertEquals(17, badBag.errors().size(), "Errors: " + badBag.errors());

    // Verify multi-target MOVE reports distinct column positions for N-INT vs N-FRAC on the same
    // line.
    List<Diagnostic> stringToNumErrors =
        badBag.errors().stream()
            .filter(d -> d.message().contains("Cannot MOVE string literal to numeric target"))
            .toList();
    assertEquals(2, stringToNumErrors.size());
    assertEquals(
        stringToNumErrors.get(0).position().line(), stringToNumErrors.get(1).position().line());
    assertTrue(
        stringToNumErrors.get(0).position().column()
            < stringToNumErrors.get(1).position().column());
  }

  @Test
  void validatesArithmeticStatementsAllFormsAndOperandTypes() {
    String ws =
        fixedLines(
            areaA("01 N1 PIC 9(4)."),
            areaA("01 N2 PIC S9(4)V9(2)."),
            areaA("01 NF COMP-1."),
            areaA("01 ND COMP-2."),
            areaA("01 X1 PIC X(4)."),
            areaA("01 A1 PIC A(4)."));

    DiagnosticBag okBag = new DiagnosticBag();
    String okProc =
        fixedLines(
            areaB("ADD 1 ZERO N1 TO N1 N2."),
            areaB("ADD N1 N2 GIVING NF ND."),
            areaB("ADD N1 TO 5 GIVING N2."),
            areaB("SUBTRACT 1 ZERO N1 FROM N1 N2."),
            areaB("SUBTRACT N1 FROM 10 GIVING N2."),
            areaB("MULTIPLY 2 BY N1 N2."),
            areaB("MULTIPLY N1 BY ZERO GIVING NF ND."),
            areaB("DIVIDE 2 INTO N1 N2."),
            areaB("DIVIDE 0 INTO N1 GIVING N2 REMAINDER N2."),
            areaB("DIVIDE N1 BY 0 GIVING NF REMAINDER N1."));
    analyzeWithWs("ARITH-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), "Unexpected arithmetic errors: " + okBag.errors());

    DiagnosticBag badBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("ADD X1 TO N1."),
            areaB("ADD \"5\" TO N1."),
            areaB("ADD SPACE TO N1."),
            areaB("ADD 1 TO X1."),
            areaB("ADD 1 TO N1 GIVING A1."),
            areaB("SUBTRACT A1 FROM N1."),
            areaB("SUBTRACT 1 FROM X1."),
            areaB("SUBTRACT 1 FROM \"9\" GIVING X1."),
            areaB("MULTIPLY SPACE BY N1."),
            areaB("MULTIPLY 2 BY A1."),
            areaB("MULTIPLY 2 BY X1 GIVING A1."),
            areaB("DIVIDE X1 INTO N1."),
            areaB("DIVIDE 2 INTO A1."),
            areaB("DIVIDE 10 BY \"2\" GIVING X1 REMAINDER A1."));
    analyzeWithWs("ARITH-ERR", ws, badProc, badBag);
    // Lines 8 (2 errors), 11 (2 errors), 14 (3 errors), and 11 single-error lines = 18 errors.
    assertEquals(18, badBag.errors().size(), "Errors: " + badBag.errors());
  }

  @Test
  void validatesComputeStatementsAndArithmeticExpressions() {
    String ws =
        fixedLines(
            areaA("01 N1 PIC 9(4)."),
            areaA("01 N2 PIC S9(5)V9(2)."),
            areaA("01 NF COMP-1."),
            areaA("01 X1 PIC X(4)."),
            areaA("01 A1 PIC A(4)."));

    DiagnosticBag okBag = new DiagnosticBag();
    String okProc =
        fixedLines(
            areaB("COMPUTE N1 N2 = (N1 + ZERO) * -2 ** 3 / 4 - +NF."), areaB("COMPUTE NF = ZERO."));
    analyzeWithWs("COMP-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), "Unexpected COMPUTE errors: " + okBag.errors());

    DiagnosticBag badBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("COMPUTE X1 A1 = 1 + 2."),
            areaB("COMPUTE N1 = X1."),
            areaB("COMPUTE N1 = A1."),
            areaB("COMPUTE N1 = \"HI\"."),
            areaB("COMPUTE N1 = SPACE."),
            areaB("COMPUTE N1 = -X1."),
            areaB("COMPUTE N1 = +\"5\"."),
            areaB("COMPUTE N1 = -SPACE."),
            areaB("COMPUTE N1 = \"A\" + \"B\"."));
    analyzeWithWs("COMP-ERR", ws, badProc, badBag);
    // Line 1: 2 target errors; lines 2-8: 1 error each (7); line 9: 2 binary operand errors (0
    // outer error) = 11.
    assertEquals(11, badBag.errors().size(), "Errors: " + badBag.errors());
  }

  @Test
  void validatesIfStatementsAndCompleteComparisonMatrix() {
    String ws =
        fixedLines(
            areaA("01 N1 PIC 9(4)."),
            areaA("01 NF COMP-1."),
            areaA("01 X1 PIC X(4)."),
            areaA("01 A1 PIC A(4)."));

    DiagnosticBag okBag = new DiagnosticBag();
    String okProc =
        fixedLines(
            areaB("IF N1 = NF AND N1 >= ZERO AND ZERO = ZERO"),
            areaB("   AND X1 = A1 AND X1 = \"HI\" AND A1 = SPACE"),
            areaB("   AND \"HI\" = SPACE AND X1 = ZERO AND ZERO = \"000\""),
            areaB("   AND NOT (N1 + 1 < 10 OR \"A\" = \"B\")"),
            areaB("   DISPLAY N1"),
            areaB("ELSE"),
            areaB("   DISPLAY X1"),
            areaB("END-IF."));
    analyzeWithWs("IF-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), "Unexpected IF errors: " + okBag.errors());

    DiagnosticBag badBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("IF N1 = X1 OR N1 = A1 OR N1 = \"1\" OR N1 = SPACE"),
            areaB("   DISPLAY UNDEF-THEN"),
            areaB("ELSE"),
            areaB("   DISPLAY UNDEF-ELSE"),
            areaB("END-IF."),
            areaB("IF A1 = ZERO OR ZERO = A1 OR SPACE = ZERO OR ZERO = SPACE"),
            areaB("   DISPLAY N1"),
            areaB("END-IF."),
            areaB("IF +ZERO = X1"),
            areaB("   DISPLAY N1"),
            areaB("END-IF."));
    analyzeWithWs("IF-ERR", ws, badProc, badBag);
    // 4 numeric-vs-nonnumeric + 2 branch undefs + 4 (PIC A/SPACE vs ZERO) + 1 (+ZERO vs PIC X) =
    // 11.
    assertEquals(11, badBag.errors().size(), "Errors: " + badBag.errors());
  }

  @Test
  void suppressesCascadingErrorsForUndefinedAndInvalidDeclarations() {
    // 1. Undefined operands/targets suppress secondary type errors while still checking siblings.
    DiagnosticBag undefBag = new DiagnosticBag();
    String ws =
        fixedLines(areaA("01 WS-N PIC 9(4)."), areaA("01 WS-BAD-VAL PIC 9(4) VALUE \"BAD\"."));
    String proc =
        fixedLines(
            areaB("MOVE UNDEF-SRC TO WS-N UNDEF-TGT."),
            areaB("COMPUTE WS-N = (UNDEF-EXPR + 1) * 2."),
            areaB("IF UNDEF-CMP = \"HI\" DISPLAY WS-N END-IF."),
            areaB("ADD 1 TO WS-BAD-VAL."),
            areaB("MOVE \"X\" TO WS-BAD-VAL."));
    analyzeWithWs("CASCADE-1", ws, proc, undefBag);
    // 1 VALUE error + 2 MOVE undefs + 1 COMPUTE undef + 1 IF undef + 1 real MOVE mismatch on
    // WS-BAD-VAL = 6.
    assertEquals(6, undefBag.errors().size(), "Errors: " + undefBag.errors());

    // 2. Declared-but-invalid items suppress Pass 2 "Undefined variable" and type cascades,
    //    and duplicates of invalid items still emit duplicate errors.
    DiagnosticBag invalidDeclBag = new DiagnosticBag();
    String invalidWs =
        fixedLines(
            areaA("01 WS-NO-PIC DISPLAY."),
            areaA("01 ws-no-pic PIC 9(4)."),
            areaA("01 WS-C1-PIC COMP-1 PIC 9(4)."),
            areaA("01 WS-BAD-PIC PIC ZZZ9."));
    String invalidProc =
        fixedLines(
            areaB("DISPLAY WS-NO-PIC WS-C1-PIC WS-BAD-PIC."),
            areaB("MOVE \"HI\" TO WS-NO-PIC."),
            areaB("ADD 1 TO WS-C1-PIC."),
            areaB("COMPUTE WS-BAD-PIC = WS-NO-PIC + 1."),
            areaB("IF WS-C1-PIC = \"A\" DISPLAY WS-BAD-PIC END-IF."));
    analyzeWithWs("CASCADE-2", invalidWs, invalidProc, invalidDeclBag);
    assertFalse(
        hasErrorContaining(invalidDeclBag, "Undefined variable"),
        "Must not cascade undefined errors: " + invalidDeclBag.errors());
    assertTrue(hasErrorContaining(invalidDeclBag, "Duplicate data item 'ws-no-pic'"));

    // 3. Invalid level 05 alone suppresses undefined, while 05 followed by valid 01 resolves to the
    // valid 01.
    DiagnosticBag levelBag = new DiagnosticBag();
    PicClause pic9 = new PicClause("9(4)", DataCategory.NUMERIC, false, 4, 0, SPAN);
    Program levelProg =
        new Program(
            "LVL-PROG",
            SPAN,
            List.of(
                new DataItem(66, "WS-ONLY66", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(66, "WS-SHADOW", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(1, "WS-SHADOW", pic9, Usage.DISPLAY, null, SPAN)),
            List.of(
                new DisplayStmt(List.of(new IdentifierRef("WS-ONLY66", SPAN)), false, SPAN),
                new AddStmt(
                    List.of(NumericLiteral.of("1", SPAN)),
                    List.of(new IdentifierRef("WS-SHADOW", SPAN)),
                    List.of(),
                    SPAN)),
            SPAN);
    SemanticAnalyzer.analyze(levelProg, levelBag);
    assertEquals(
        2,
        levelBag.errors().size(),
        "Only the 2 unsupported-level errors expected: " + levelBag.errors());

    // 4. BUG-1: Oversized numeric (>1,000 digits) & alpha (>1,000,000 chars) PIC rejected cleanly
    //    at pic.span() with cascading suppression, while exact boundaries (1,000 & 1,000,000) pass.
    DiagnosticBag hugePicErrBag = new DiagnosticBag();
    String hugePicWs =
        fixedLines(
            areaA("01 WS-HUGE-F PIC V9(1000000000) VALUE .1."),
            areaA("01 WS-HUGE-N PIC 9(1001)."),
            areaA("01 WS-HUGE-SPLIT PIC 9(500)V9(501)."),
            areaA("01 WS-HUGE-X PIC X(1000001)."),
            areaA("01 WS-HUGE-A PIC A(1000001)."));
    String hugePicProc =
        fixedLines(
            areaB("MOVE 1 TO WS-HUGE-F WS-HUGE-N WS-HUGE-SPLIT."),
            areaB("DISPLAY WS-HUGE-X WS-HUGE-A."),
            areaB("STOP RUN."));
    AnalyzedProgram hugeErrRes =
        analyzeWithWs("HUGE-PIC-ERR", hugePicWs, hugePicProc, hugePicErrBag);
    assertEquals(
        5,
        hugePicErrBag.errors().size(),
        "Expected exactly 5 PIC-limit errors: " + hugePicErrBag.errors());
    assertFalse(
        hasErrorContaining(hugePicErrBag, "Undefined variable"),
        "Oversized PIC items must suppress cascading undefined errors: " + hugePicErrBag.errors());
    assertTrue(hugeErrRes.symbols().items().isEmpty());
    // Verify errors point at PIC clause line (lines 5..9 in programWithWs).
    assertEquals(5, hugePicErrBag.errors().get(0).position().line());
    assertTrue(hugePicErrBag.errors().get(0).message().contains("maximum supported digits (1000)"));
    assertEquals(8, hugePicErrBag.errors().get(3).position().line());
    assertTrue(
        hugePicErrBag.errors().get(3).message().contains("maximum supported length (1000000)"));

    DiagnosticBag hugePicOkBag = new DiagnosticBag();
    String boundaryWs =
        fixedLines(
            areaA("01 WS-MAX-N PIC 9(1000)."),
            areaA("01 WS-MAX-DEC PIC S9(500)V9(500)."),
            areaA("01 WS-V34 PIC V9(34)."),
            areaA("01 WS-S30V6 PIC S9(30)V9(6)."),
            areaA("01 WS-MAX-X PIC X(1000000)."),
            areaA("01 WS-MAX-A PIC A(1000000)."));
    AnalyzedProgram hugeOkRes =
        analyzeWithWs("HUGE-PIC-OK", boundaryWs, areaB("STOP RUN."), hugePicOkBag);
    assertFalse(
        hugePicOkBag.hasErrors(), "Exact boundary PICs must succeed: " + hugePicOkBag.errors());
    assertEquals(6, hugeOkRes.symbols().items().size());
  }

  @Test
  void defensivelyValidatesDirectlyConstructedMalformedAsts() {
    DiagnosticBag bag = new DiagnosticBag();
    assertThrows(NullPointerException.class, () -> SemanticAnalyzer.analyze(null, bag));

    PicClause pic9 = new PicClause("9(4)", DataCategory.NUMERIC, false, 4, 0, SPAN);
    PicClause picX = new PicClause("X(4)", DataCategory.ALPHANUMERIC, false, 4, 0, SPAN);
    Program validMinimal = new Program("TEST", SPAN, List.of(), List.of(), SPAN);
    assertThrows(NullPointerException.class, () -> SemanticAnalyzer.analyze(validMinimal, null));

    IdentifierRef nRef = new IdentifierRef("WS-N", SPAN);
    IdentifierRef q1Ref = new IdentifierRef("WS-Q1", SPAN);
    IdentifierRef q2Ref = new IdentifierRef("WS-Q2", SPAN);
    IdentifierRef remRef = new IdentifierRef("WS-REM", SPAN);
    IdentifierRef xRef = new IdentifierRef("WS-X", SPAN);
    NumericLiteral lit1 = NumericLiteral.of("1", SPAN);
    NumericLiteral lit2 = NumericLiteral.of("2", SPAN);
    // Raw "42" with BigDecimal("42.0") must be treated as integer based on raw text, not BigDecimal
    // scale.
    NumericLiteral intWithScale = new NumericLiteral("42", new BigDecimal("42.0"), SPAN);

    List<Statement> stmts =
        List.of(
            new DisplayStmt(List.of(), false, SPAN),
            new MoveStmt(lit1, List.of(), SPAN),
            new MoveStmt(intWithScale, List.of(xRef), SPAN), // valid!
            new ComputeStmt(List.of(), new OperandExpr(lit1, SPAN), SPAN),
            new AddStmt(List.of(), List.of(nRef), List.of(), SPAN),
            new AddStmt(List.of(lit1), List.of(), List.of(), SPAN),
            new AddStmt(List.of(lit1), List.of(), List.of(q1Ref), SPAN),
            new AddStmt(List.of(lit1), List.of(nRef, lit2), List.of(q1Ref), SPAN),
            new AddStmt(List.of(lit1), List.of(lit2), List.of(), SPAN),
            new SubtractStmt(List.of(), List.of(nRef), List.of(), SPAN),
            new SubtractStmt(List.of(lit1), List.of(), List.of(), SPAN),
            new SubtractStmt(List.of(lit1), List.of(nRef, lit2), List.of(q1Ref), SPAN),
            new SubtractStmt(List.of(lit1), List.of(lit2), List.of(), SPAN),
            new MultiplyStmt(lit1, List.of(), List.of(), SPAN),
            new MultiplyStmt(lit1, List.of(nRef, lit2), List.of(q1Ref), SPAN),
            new MultiplyStmt(lit1, List.of(lit2), List.of(), SPAN),
            new DivideStmt(lit1, DivideForm.INTO, List.of(), List.of(), null, SPAN),
            new DivideStmt(nRef, DivideForm.BY, List.of(lit2), List.of(), null, SPAN),
            new DivideStmt(lit1, DivideForm.INTO, List.of(lit2), List.of(), null, SPAN),
            new DivideStmt(lit1, DivideForm.INTO, List.of(nRef), List.of(), remRef, SPAN),
            new DivideStmt(lit1, DivideForm.INTO, List.of(nRef, lit2), List.of(q1Ref), null, SPAN),
            new DivideStmt(
                lit1, DivideForm.BY, List.of(lit2), List.of(q1Ref, q2Ref), remRef, SPAN));

    Program malformed =
        new Program(
            "DEFENSIVE",
            SPAN,
            List.of(
                new DataItem(1, "WS-N", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(1, "WS-Q1", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(1, "WS-Q2", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(1, "WS-REM", pic9, Usage.DISPLAY, null, SPAN),
                new DataItem(1, "WS-X", picX, Usage.DISPLAY, null, SPAN)),
            stmts,
            SPAN);

    SemanticAnalyzer.analyze(malformed, bag);
    // 22 statements minus 1 valid MoveStmt(intWithScale -> xRef) = exactly 21 structural/mutability
    // errors.
    // Specifically confirms DIVIDE A BY 2 emits ONLY "requires a GIVING clause" (not a bogus
    // literal-target error).
    assertEquals(21, bag.errors().size(), "Errors: " + bag.errors());
  }

  @Test
  void resolvesSymbolsCaseInsensitivelyUnderTurkishLocale() {
    Locale original = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));

      DiagnosticBag okBag = new DiagnosticBag();
      String ws = fixedLines(areaA("01 WS-INDEX PIC 9(4)."), areaA("01 ws-info PIC X(8)."));
      String proc =
          fixedLines(
              areaB("ADD 1 TO ws-index."),
              areaB("MOVE \"HI\" TO WS-INFO."),
              areaB("DISPLAY ws-index WS-INFO."),
              areaB("STOP RUN."));
      AnalyzedProgram analyzed = analyzeWithWs("IF-ITEM", ws, proc, okBag);
      assertFalse(okBag.hasErrors(), "Unexpected Turkish-locale errors: " + okBag.errors());
      assertEquals("IfItem", analyzed.javaClassName());
      assertEquals("wsIndex", analyzed.symbols().lookup("ws-index").orElseThrow().javaFieldName());
      assertEquals("wsInfo", analyzed.symbols().lookup("WS-INFO").orElseThrow().javaFieldName());

      DiagnosticBag dupBag = new DiagnosticBag();
      String dupWs = fixedLines(areaA("01 WS-INDEX PIC 9(4)."), areaA("01 ws-index PIC 9(4)."));
      analyzeWithWs("ID-TEST", dupWs, areaB("STOP RUN."), dupBag);
      assertEquals(1, dupBag.errors().size(), "Expected 1 duplicate error: " + dupBag.errors());
      assertTrue(hasErrorContaining(dupBag, "Duplicate data item"));
    } finally {
      Locale.setDefault(original);
    }
  }

  @Test
  void analyzesMilestone22RoundedSizeErrorContinueAndAccept() {
    DiagnosticBag okBag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-N PIC 9(8) VALUE 0."),
            areaA("01 WS-X PIC X(10)."),
            areaA("01 WS-A PIC A(10)."));
    String proc =
        fixedLines(
            areaB("CONTINUE."),
            areaB("ACCEPT WS-N."),
            areaB("ACCEPT WS-X."),
            areaB("ACCEPT WS-A."),
            areaB("ACCEPT WS-N FROM DATE YYYYMMDD."),
            areaB("ACCEPT WS-X FROM TIME."),
            areaB("ADD 1.6 TO WS-N ROUNDED"),
            areaB("    ON SIZE ERROR CONTINUE"),
            areaB("    NOT ON SIZE ERROR DISPLAY WS-N"),
            areaB("END-ADD."),
            areaB("STOP RUN."));
    analyzeWithWs("M22-OK", ws, proc, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());

    DiagnosticBag errBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("ACCEPT WS-A FROM DATE."),
            areaB("ACCEPT WS-A FROM TIME."),
            areaB("ACCEPT WS-UNDEF."),
            areaB("ADD 1 TO WS-X ROUNDED"),
            areaB("    ON SIZE ERROR DISPLAY WS-MISSING-ON"),
            areaB("    NOT ON SIZE ERROR DISPLAY WS-MISSING-NOT"),
            areaB("END-ADD."),
            areaB("STOP RUN."));
    analyzeWithWs("M22-ERR", ws, badProc, errBag);
    assertTrue(hasErrorContaining(errBag, "Cannot ACCEPT DATE into alphabetic data item 'WS-A'"));
    assertTrue(hasErrorContaining(errBag, "Cannot ACCEPT TIME into alphabetic data item 'WS-A'"));
    assertTrue(hasErrorContaining(errBag, "WS-UNDEF"));
    assertTrue(hasErrorContaining(errBag, "WS-MISSING-ON"));
    assertTrue(hasErrorContaining(errBag, "WS-MISSING-NOT"));
  }

  @Test
  void validatesMilestone23HierarchyLayoutQualificationLevel88SetAndInitialize() {
    // 1. Valid hierarchy, USAGE inheritance + DISPLAY override, all codec byte sizes, REDEFINES,
    //    multi-dim OCCURS, ODO, INDEXED BY, OF/IN qualification, level-88, SET, INITIALIZE.
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-SEM.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-PLAIN PIC 9(4) VALUE 1.",
            "01 WS-BIG-COMP PIC S9(19) COMP.",
            "01 WS-COUNT PIC 9(2) VALUE 2.",
            "01 WS-REC.",
            "   05 WS-A PIC X(3).",
            "   05 WS-Z-OV PIC S9(4).",
            "   05 WS-Z-LS PIC S9(4) SIGN LEADING SEPARATE.",
            "   05 WS-P3 PIC S9(5)V99 COMP-3.",
            "   05 WS-B2 PIC S9(4) COMP.",
            "   05 WS-B4 PIC S9(9) COMP.",
            "   05 WS-B8 PIC S9(18) COMP.",
            "   05 WS-F1 USAGE COMP-1.",
            "   05 WS-F2 USAGE COMP-2.",
            "   05 WS-COMP-GRP USAGE COMP-3.",
            "      10 WS-INHERITED PIC S9(3).",
            "      10 WS-OVERRIDDEN PIC X(2) USAGE DISPLAY.",
            "01 WS-REC-ALT REDEFINES WS-REC PIC X(50).",
            "01 WS-ODO-REC.",
            "   05 WS-TBL OCCURS 1 TO 3 TIMES DEPENDING ON WS-COUNT INDEXED BY IDX.",
            "      10 WS-CELL PIC 9(2) OCCURS 2 TIMES.",
            "01 GRP-1.",
            "   05 SHARED-F PIC 9(2) VALUE 1.",
            "      88 IS-ONE VALUE 1.",
            "01 GRP-2.",
            "   05 SHARED-F PIC 9(2) VALUE 2.",
            "PROCEDURE DIVISION.",
            "MOVE SHARED-F OF GRP-1 TO SHARED-F IN GRP-2.",
            "SET IDX TO 1.",
            "SET IDX UP BY 1.",
            "SET WS-COUNT TO IDX.",
            "IF IS-ONE OF GRP-1 THEN",
            "   SET IS-ONE OF GRP-1 TO TRUE",
            "   MOVE WS-CELL(IDX, 1) TO WS-PLAIN",
            "END-IF.",
            "INITIALIZE WS-REC REPLACING NUMERIC BY 0 ALPHANUMERIC BY SPACE.",
            "STOP RUN.");
    DiagnosticBag okBag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m23_sem.cbl", src, SourceFormat.FIXED, okBag),
                okBag),
            okBag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(prog, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());

    SymbolTable syms = analyzed.symbols();
    assertEquals(StorageKind.PLAIN, syms.lookup("WS-PLAIN").orElseThrow().storageKind());
    assertEquals(StorageKind.PLAIN, syms.lookup("WS-BIG-COMP").orElseThrow().storageKind());
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("WS-BIG-COMP").orElseThrow().javaType());

    ResolvedDataItem rec = syms.lookup("WS-REC").orElseThrow();
    assertEquals(StorageKind.BUFFER, rec.storageKind());
    assertTrue(rec.isGroup());
    // 3 + 4 + 5 + 4 + 2 + 4 + 8 + 4 + 8 + (2 + 2) = 46; REDEFINES is 50 -> buffer 50.
    assertEquals(46, rec.byteLength());
    assertEquals(50, rec.recordBuffer().byteLength());
    assertEquals(4, syms.lookup("WS-Z-OV").orElseThrow().byteLength());
    assertEquals(5, syms.lookup("WS-Z-LS").orElseThrow().byteLength());
    assertEquals(4, syms.lookup("WS-P3").orElseThrow().byteLength());
    assertEquals(2, syms.lookup("WS-B2").orElseThrow().byteLength());
    assertEquals(4, syms.lookup("WS-B4").orElseThrow().byteLength());
    assertEquals(8, syms.lookup("WS-B8").orElseThrow().byteLength());
    assertEquals(4, syms.lookup("WS-F1").orElseThrow().byteLength());
    assertEquals(8, syms.lookup("WS-F2").orElseThrow().byteLength());
    assertEquals(Usage.COMP_3, syms.lookup("WS-INHERITED").orElseThrow().effectiveUsage());
    assertEquals(Usage.DISPLAY, syms.lookup("WS-OVERRIDDEN").orElseThrow().effectiveUsage());
    assertEquals(2, syms.lookup("WS-CELL").orElseThrow().dimensions().size());

    // 2. Semantic error checks: ambiguity, >18 binary in buffer, 77 with child, invalid SET/INIT.
    String errSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-ERR.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "77 WS-SEVEN PIC 9(2).",
            "   05 WS-BAD-CHILD PIC 9(2).",
            "01 G1.",
            "   05 DUP PIC 9(2).",
            "   05 BIG-BIN PIC S9(19) COMP.",
            "01 G2.",
            "   05 DUP PIC 9(2).",
            "   05 ARR PIC 9(2) OCCURS 3 TIMES INDEXED BY IX.",
            "PROCEDURE DIVISION.",
            "DISPLAY DUP.",
            "MOVE 1 TO IX.",
            "DISPLAY ARR(1, 2).",
            "INITIALIZE G1 REPLACING NUMERIC BY 1 NUMERIC BY 2.",
            "STOP RUN.");
    DiagnosticBag errBag = new DiagnosticBag();
    Program errProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m23_err.cbl", errSrc, SourceFormat.FIXED, errBag),
                errBag),
            errBag);
    SemanticAnalyzer.analyze(errProg, errBag);
    assertTrue(hasErrorContaining(errBag, "cannot have subordinate item"));
    assertTrue(hasErrorContaining(errBag, "in record buffer cannot exceed 18 digits"));
    assertTrue(hasErrorContaining(errBag, "Ambiguous reference 'DUP'"));
    assertTrue(hasErrorContaining(errBag, "cannot be modified by MOVE; use SET instead"));
    assertTrue(hasErrorContaining(errBag, "Expected 1 subscript(s) for 'ARR', found 2"));
    assertTrue(hasErrorContaining(errBag, "Duplicate INITIALIZE REPLACING category 'NUMERIC'"));
  }

  @Test
  void analyzesMilestone24ControlFlowModesProceduresAndDiagnostics() {
    // 1. Mode 0 FLAT even with inline PERFORM + EVALUATE + EXIT PERFORM
    String flatSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-FLAT.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-X PIC 9(2) VALUE 1.",
            "   88 IS-ONE VALUE 1.",
            "PROCEDURE DIVISION.",
            "PERFORM 2 TIMES",
            "   EVALUATE TRUE",
            "      WHEN IS-ONE EXIT PERFORM",
            "   END-EVALUATE",
            "END-PERFORM.",
            "STOP RUN.");
    DiagnosticBag flatBag = new DiagnosticBag();
    AnalyzedProgram flatProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_flat.cbl", flatSrc, SourceFormat.FIXED, flatBag),
                    flatBag),
                flatBag),
            flatBag);
    assertFalse(flatBag.hasErrors(), () -> "Unexpected errors: " + flatBag.errors());
    assertEquals(ControlFlowMode.FLAT, flatProg.controlFlowMode());

    // 2. Mode 1 STRUCTURED with empty section, same-section disambiguation, and OF qualification
    String structSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-STRUCT.",
            "PROCEDURE DIVISION.",
            "MAIN-PARA.",
            "PERFORM EMPTY-SEC.",
            "PERFORM DUP-P OF SEC-B.",
            "STOP RUN.",
            "EMPTY-SEC SECTION.",
            "SEC-A SECTION.",
            "DUP-P.",
            "PERFORM DUP-P.",
            "EXIT SECTION.",
            "SEC-B SECTION.",
            "DUP-P.",
            "EXIT PARAGRAPH.");
    DiagnosticBag structBag = new DiagnosticBag();
    AnalyzedProgram structProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_struct.cbl", structSrc, SourceFormat.FIXED, structBag),
                    structBag),
                structBag),
            structBag);
    assertFalse(structBag.hasErrors(), () -> "Unexpected errors: " + structBag.errors());
    assertEquals(ControlFlowMode.STRUCTURED, structProg.controlFlowMode());
    assertTrue(structProg.procedures().hasStopRun());
    assertTrue(structProg.procedures().hasExitSection());
    assertEquals(3, structProg.procedures().sections().size());
    assertEquals(
        structProg.procedures().sections().get(0).startPc(),
        structProg.procedures().sections().get(0).endPc());

    // 3. Mode 2 DISPATCHER with GO TO
    String dispSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-DISP.",
            "PROCEDURE DIVISION.",
            "P1.",
            "GO TO P2.",
            "P2.",
            "STOP RUN.");
    DiagnosticBag dispBag = new DiagnosticBag();
    AnalyzedProgram dispProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_disp.cbl", dispSrc, SourceFormat.FIXED, dispBag),
                    dispBag),
                dispBag),
            dispBag);
    assertFalse(dispBag.hasErrors(), () -> "Unexpected errors: " + dispBag.errors());
    assertEquals(ControlFlowMode.DISPATCHER, dispProg.controlFlowMode());

    // 4. Negative diagnostics: ambiguity, reversed THRU, invalid EXITs, invalid
    // TIMES/DEPENDING/EVALUATE
    String errSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-ERR.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-DEC PIC 9(2)V99 VALUE 1.50.",
            "01 WS-STR PIC X(4) VALUE \"ABCD\".",
            "PROCEDURE DIVISION.",
            "EXIT PARAGRAPH.",
            "EXIT SECTION.",
            "EXIT PERFORM.",
            "PERFORM DUP-P.",
            "PERFORM P2 THRU P1.",
            "PERFORM WS-DEC TIMES CONTINUE END-PERFORM.",
            "GO TO P1 P2 DEPENDING ON WS-DEC.",
            "EVALUATE WS-DEC",
            "   WHEN 1 ALSO 2 CONTINUE",
            "   WHEN TRUE CONTINUE",
            "   WHEN WS-STR CONTINUE",
            "END-EVALUATE.",
            "EVALUATE TRUE",
            "   WHEN 123 CONTINUE",
            "END-EVALUATE.",
            "P1.",
            "CONTINUE.",
            "P2.",
            "STOP RUN.",
            "SEC-1 SECTION.",
            "DUP-P.",
            "CONTINUE.",
            "SEC-2 SECTION.",
            "DUP-P.",
            "CONTINUE.");
    DiagnosticBag errBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m24_err.cbl", errSrc, SourceFormat.FIXED, errBag),
                errBag),
            errBag),
        errBag);
    assertTrue(hasErrorContaining(errBag, "EXIT PARAGRAPH can only appear inside a paragraph"));
    assertTrue(hasErrorContaining(errBag, "EXIT SECTION can only appear inside a section"));
    assertTrue(hasErrorContaining(errBag, "EXIT PERFORM can only appear inside an inline PERFORM"));
    assertTrue(hasErrorContaining(errBag, "Ambiguous procedure reference 'DUP-P'"));
    assertTrue(hasErrorContaining(errBag, "PERFORM THRU target 'P1' precedes start target 'P2'"));
    assertTrue(hasErrorContaining(errBag, "PERFORM TIMES operand 'WS-DEC' must be an integer"));
    assertTrue(
        hasErrorContaining(errBag, "GO TO DEPENDING ON operand 'WS-DEC' must be an integer"));
    assertTrue(hasErrorContaining(errBag, "EVALUATE WHEN clause has 2 object(s), expected 1"));
    assertTrue(
        hasErrorContaining(errBag, "EVALUATE value subject cannot be matched against TRUE/FALSE"));
    assertTrue(hasErrorContaining(errBag, "Incompatible types in EVALUATE WHEN comparison"));
    assertTrue(hasErrorContaining(errBag, "EVALUATE boolean subject requires a condition"));
  }

  @Test
  void analyzesFileIoDeclarationsLayoutAndStatements() {
    String okSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SEM-FILE-OK.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F-LIT ASSIGN TO \"a.txt\" ORGANIZATION IS LINE SEQUENTIAL FILE STATUS IS"
                + " WS-S1.",
            "    SELECT F-DYN ASSIGN TO WS-PATH FILE STATUS IS WS-S2.",
            "    SELECT F-DD ASSIGN TO MYDD FILE STATUS IS WS-S3.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F-LIT.",
            "01 REC-SINGLE PIC X(10).",
            "   88 IS-END-MARK VALUE \"END       \".",
            "FD F-DYN.",
            "01 REC-SHORT PIC X(6).",
            "01 REC-LONG PIC X(12).",
            "FD F-DD.",
            "01 REC-DD PIC X(8).",
            "WORKING-STORAGE SECTION.",
            "01 WS-S1 PIC X(2).",
            "01 WS-S2 PIC 9(2).",
            "01 WS-S3.",
            "   05 S3-A PIC X.",
            "   05 S3-B PIC X.",
            "01 WS-PATH PIC X(30) VALUE \"b.dat\".",
            "PROCEDURE DIVISION.",
            "    OPEN INPUT F-LIT I-O F-DYN OUTPUT F-DD.",
            "    PERFORM UNTIL 1 = 2",
            "        READ F-LIT AT END EXIT PERFORM END-READ",
            "    END-PERFORM.",
            "    REWRITE REC-LONG.",
            "    WRITE REC-DD.",
            "    CLOSE F-LIT F-DYN F-DD.",
            "    STOP RUN.");
    DiagnosticBag okBag = new DiagnosticBag();
    AnalyzedProgram ok =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("sem_ok.cbl", okSrc, SourceFormat.FIXED, okBag),
                    okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertTrue(ok.hasFiles());
    assertEquals(3, ok.files().files().size());
    ResolvedFile fLit = ok.files().lookupFile("F-LIT");
    assertInstanceOf(ResolvedAssign.LiteralPath.class, fLit.assign());
    assertEquals(StorageKind.BUFFER, fLit.records().getFirst().storageKind());
    ResolvedFile fDyn = ok.files().lookupFile("F-DYN");
    assertInstanceOf(ResolvedAssign.DynamicItem.class, fDyn.assign());
    assertEquals(12, fDyn.recordLength());
    assertSame(
        fDyn.records().get(0).recordBuffer(),
        fDyn.records().get(1).recordBuffer(),
        "Multiple 01 records under one FD share a single RecordBuffer");
    ResolvedFile fDd = ok.files().lookupFile("F-DD");
    assertInstanceOf(ResolvedAssign.DdName.class, fDd.assign());

    // Error cases
    String errSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SEM-FILE-ERR.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT ONLY-SEL ASSIGN TO \"a.dat\".",
            "    SELECT F-BAD ASSIGN TO \"b.txt\" ORGANIZATION IS LINE SEQUENTIAL FILE STATUS IS"
                + " WS-BAD-ST.",
            "    SELECT F-EMPTY ASSIGN TO \"c.dat\".",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD ONLY-FD.",
            "01 ORPHAN-REC PIC X(5).",
            "FD F-BAD.",
            "77 BAD-77 PIC X(2).",
            "01 R-BAD PIC X(5) VALUE \"NOPE\".",
            "01 R-REDEF REDEFINES R-BAD PIC X(5).",
            "FD F-EMPTY.",
            "WORKING-STORAGE SECTION.",
            "01 WS-BAD-ST PIC X(3).",
            "01 WS-PLAIN PIC X(5).",
            "PROCEDURE DIVISION.",
            "    OPEN I-O F-BAD.",
            "    REWRITE R-BAD.",
            "    WRITE WS-PLAIN.",
            "    READ F-BAD AT END EXIT PERFORM END-READ.",
            "    STOP RUN.");
    DiagnosticBag errBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("sem_err.cbl", errSrc, SourceFormat.FIXED, errBag),
                errBag),
            errBag),
        errBag);
    assertTrue(hasErrorContaining(errBag, "has no matching FD"));
    assertTrue(hasErrorContaining(errBag, "has no matching SELECT"));
    assertTrue(
        hasErrorContaining(errBag, "Level 77 data item 'BAD-77' is not allowed in FILE SECTION"));
    assertTrue(hasErrorContaining(errBag, "VALUE clause is not allowed on FILE SECTION data item"));
    assertTrue(hasErrorContaining(errBag, "REDEFINES clause is not allowed on level 01 record"));
    assertTrue(hasErrorContaining(errBag, "must contain at least one level 01 record"));
    assertTrue(hasErrorContaining(errBag, "FILE STATUS item 'WS-BAD-ST' must be a 2-character"));
    assertTrue(hasErrorContaining(errBag, "OPEN I-O is not supported for LINE SEQUENTIAL"));
    assertTrue(hasErrorContaining(errBag, "REWRITE is not supported for LINE SEQUENTIAL"));
    assertTrue(hasErrorContaining(errBag, "WRITE target 'WS-PLAIN' must be a level 01 record"));
    assertTrue(hasErrorContaining(errBag, "EXIT PERFORM can only appear inside an inline PERFORM"));
  }

  @Test
  void rejectsInvalidExtendedFileIoClausesAndStatements() {
    String errSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. EXT-IO-ERR.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT SEQ-BAD ASSIGN TO \"s.dat\" ORGANIZATION IS SEQUENTIAL ACCESS MODE IS"
                + " RANDOM.",
            "    SELECT REL-BAD ASSIGN TO \"r.dat\" ORGANIZATION IS RELATIVE ACCESS MODE IS DYNAMIC"
                + " RELATIVE KEY IS WS-SIGNED.",
            "    SELECT REL-SCALED ASSIGN TO \"rs.dat\" ORGANIZATION IS RELATIVE RELATIVE KEY IS"
                + " WS-SCALED.",
            "    SELECT IDX-NOKEY ASSIGN TO \"i1.dat\" ORGANIZATION IS INDEXED.",
            "    SELECT IDX-BADKEY ASSIGN TO \"i2.dat\" ORGANIZATION IS INDEXED ACCESS MODE IS"
                + " RANDOM RECORD KEY IS WS-SIGNED.",
            "    SELECT VAR-BAD ASSIGN TO \"v.dat\" ORGANIZATION IS SEQUENTIAL.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD SEQ-BAD.",
            "01 SEQ-REC PIC X(8).",
            "FD REL-BAD.",
            "01 REL-REC PIC X(8).",
            "FD REL-SCALED.",
            "01 SCALED-REC PIC X(8).",
            "FD IDX-NOKEY.",
            "01 IDX1-REC PIC X(8).",
            "FD IDX-BADKEY.",
            "01 IDX2-REC PIC X(8).",
            "FD VAR-BAD RECORD IS VARYING IN SIZE FROM 10 TO 4 CHARACTERS DEPENDING ON SEQ-REC.",
            "01 VAR-REC PIC X(8).",
            "WORKING-STORAGE SECTION.",
            "01 WS-SIGNED PIC S9(4).",
            "01 WS-SCALED PIC 9P.",
            "PROCEDURE DIVISION.",
            "    OPEN EXTEND REL-BAD.",
            "    OPEN EXTEND IDX-BADKEY.",
            "    START SEQ-BAD INVALID KEY CONTINUE END-START.",
            "    START IDX-BADKEY KEY NOT = WS-SIGNED INVALID KEY CONTINUE END-START.",
            "    DELETE SEQ-BAD.",
            "    READ SEQ-BAD PREVIOUS RECORD AT END CONTINUE END-READ.",
            "    READ IDX-BADKEY NEXT RECORD AT END CONTINUE END-READ.",
            "    READ REL-BAD AT END CONTINUE END-READ.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ext_err.cbl", errSrc, SourceFormat.FIXED, bag), bag),
            bag),
        bag);
    assertTrue(hasErrorContaining(bag, "ACCESS MODE RANDOM is not valid for SEQUENTIAL"));
    assertTrue(
        hasErrorContaining(bag, "RELATIVE KEY item 'WS-SIGNED' must be an unsigned integer"));
    assertTrue(hasErrorContaining(bag, "RELATIVE KEY item 'WS-SCALED' cannot use 'P' scaling"));
    assertTrue(
        hasErrorContaining(bag, "RECORD KEY clause is required for ORGANIZATION IS INDEXED"));
    assertTrue(hasErrorContaining(bag, "RECORD KEY item 'WS-SIGNED' must be defined within FD"));
    assertTrue(hasErrorContaining(bag, "Invalid RECORD IS VARYING bounds"));
    assertTrue(
        hasErrorContaining(
            bag, "RECORD VARYING DEPENDING ON item 'SEQ-REC' must be defined in WORKING-STORAGE"));
    assertTrue(hasErrorContaining(bag, "OPEN EXTEND is not supported for RELATIVE"));
    assertTrue(hasErrorContaining(bag, "OPEN EXTEND is not supported for INDEXED"));
    assertTrue(hasErrorContaining(bag, "START is only valid for RELATIVE or INDEXED"));
    assertTrue(hasErrorContaining(bag, "START KEY only supports NOT LESS THAN"));
    assertTrue(hasErrorContaining(bag, "DELETE is only valid for RELATIVE or INDEXED"));
    assertTrue(hasErrorContaining(bag, "READ PREVIOUS is only valid for RELATIVE or INDEXED"));
    assertTrue(
        hasErrorContaining(
            bag, "READ NEXT is not valid for file 'IDX-BADKEY' with ACCESS MODE RANDOM"));
    assertTrue(
        hasErrorContaining(bag, "AT END on READ is not valid for random READ; use INVALID KEY"));
  }

  @Test
  void recordVaryingDependingOnRejectsPScalingButAcceptsSignedInteger() {
    DiagnosticBag scaledBag = new DiagnosticBag();
    analyzeRecordVarying("FROM 0 TO 20", 20, "9P", scaledBag);
    assertTrue(
        hasErrorContaining(
            scaledBag, "RECORD VARYING DEPENDING ON item 'REC-LEN' cannot use 'P' scaling"),
        () -> "Errors: " + scaledBag.errors());

    DiagnosticBag unscaledBag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeRecordVarying("FROM 0 TO 20", 20, "S9(2)", unscaledBag);
    assertFalse(unscaledBag.hasErrors(), () -> "Unexpected errors: " + unscaledBag.errors());
    assertEquals("REC-LEN", analyzed.files().lookupFile("F-VARY").varyingDependingOn().cobolName());
  }

  @ParameterizedTest
  @CsvSource({
    "'', '', '', 4, 4",
    "05 FILLER PIC X., '', '', 5, 5",
    "'', 05 FILLER PIC X., '', 5, 5",
    "'', '', FROM 2 TO 4, 2, 4",
    "'', '', TO 3, 3, 3"
  })
  void recordVaryingMinimumUsesAllocatedRedefinesStorage(
      String prefix, String suffix, String bounds, int minimum, int maximum, @TempDir Path tempDir)
      throws IOException {
    Path dataFile = tempDir.resolve("v.dat");
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARYING-OVERLAY.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VARY ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS F-STATUS.
        DATA DIVISION.
        FILE SECTION.
        FD F-VARY RECORD IS VARYING IN SIZE %s DEPENDING ON REC-LEN.
        01 F-REC.
           %s
           05 OVERLAY-GROUP.
              10 BASE-FLD PIC X.
              10 WIDE-FLD REDEFINES BASE-FLD PIC X(4).
           %s
        WORKING-STORAGE SECTION.
        01 REC-LEN PIC 9 VALUE %d.
        01 F-STATUS PIC XX.
        PROCEDURE DIVISION.
            OPEN OUTPUT F-VARY
            WRITE F-REC FROM "ABCDE"
            DISPLAY F-STATUS
            ADD 1 TO REC-LEN
            WRITE F-REC FROM "ABCDE"
            DISPLAY F-STATUS
            CLOSE F-VARY.
        """
            .formatted(dataFile, bounds, prefix, suffix, minimum - 1);
    DiagnosticBag bag = new DiagnosticBag();
    var preprocessed = SourcePreprocessor.preprocess("vary.cbl", source, SourceFormat.FREE, bag);
    var analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    ResolvedFile file = analyzed.files().lookupFile("F-VARY");
    assertEquals(minimum, file.minRecordLength());
    assertEquals(maximum, file.maxRecordLength());
    var generated = JavaCodeGenerator.generate(analyzed);
    var compiled = JavaSourceCompiler.compile(generated, tempDir);
    assertTrue(compiled.success(), () -> "Compilation failed: " + compiled.diagnostics());
    var run = ProgramRunner.runCapturing(tempDir, generated.className());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("44\n00\n", run.stdout().replace("\r\n", "\n"));
    assertEquals(Integer.BYTES + minimum, Files.size(dataFile));
  }

  @ParameterizedTest
  @CsvSource({"'', 12, 9", "'', 8, 8", "FROM 8 TO 13 CHARACTERS, 12, 8"})
  void recordVaryingMinimumUsesTheShortestOfFixedAndNestedOdoRecords(
      String bounds, int fixedLength, int minimum) {
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARYING-NESTED.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VARY ASSIGN TO "v.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-VARY RECORD IS VARYING IN SIZE %s.
        01 FIXED-REC PIC X(%d).
        01 NESTED-REC.
           05 PREFIX-ITEM PIC X.
           05 PREFIX-VIEW REDEFINES PREFIX-ITEM PIC 99.
           05 TAIL-GROUP.
              10 FILLER PIC XXX.
              10 TAB-ITEM OCCURS 2 TO 4 DEPENDING ON TAB-COUNT.
                 15 CELL-ITEM PIC X.
                 15 CELL-VIEW REDEFINES CELL-ITEM PIC XX.
        WORKING-STORAGE SECTION.
        01 TAB-COUNT PIC 9.
        PROCEDURE DIVISION.
            STOP RUN.
        """
            .formatted(bounds, fixedLength);
    DiagnosticBag bag = new DiagnosticBag();
    var preprocessed = SourcePreprocessor.preprocess("vary.cbl", source, SourceFormat.FREE, bag);
    var analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    ResolvedFile file = analyzed.files().lookupFile("F-VARY");
    assertEquals(minimum, file.minRecordLength());
    assertEquals(13, file.maxRecordLength());
    assertEquals(13, file.recordLength());
  }

  @ParameterizedTest
  @CsvSource({
    "''",
    "FROM 1 TO 4 CHARACTERS",
    "DEPENDING ON REC-LEN",
    "TO 4 CHARACTERS DEPENDING ON REC-LEN",
    "FROM 1 TO 4 CHARACTERS DEPENDING ON REC-LEN"
  })
  void recordVaryingWritesShortOdoRecords(String bounds, @TempDir Path tempDir) throws IOException {
    Path dataFile = tempDir.resolve("v.dat");
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARYING-WRITE.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VARY ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS F-STATUS.
        DATA DIVISION.
        FILE SECTION.
        FD F-VARY RECORD IS VARYING IN SIZE %s.
        01 F-REC.
           05 TAB-ITEM PIC X OCCURS 1 TO 4 DEPENDING ON TAB-COUNT.
        WORKING-STORAGE SECTION.
        01 TAB-COUNT PIC 9 VALUE 1.
        01 REC-LEN PIC 9 VALUE 1.
        01 F-STATUS PIC XX.
        PROCEDURE DIVISION.
            OPEN OUTPUT F-VARY
            WRITE F-REC FROM "A"
            DISPLAY F-STATUS
            MOVE 2 TO TAB-COUNT REC-LEN
            WRITE F-REC FROM "AB"
            DISPLAY F-STATUS
            CLOSE F-VARY.
        """
            .formatted(dataFile, bounds);
    DiagnosticBag bag = new DiagnosticBag();
    var preprocessed = SourcePreprocessor.preprocess("vary.cbl", source, SourceFormat.FREE, bag);
    var analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    var generated = JavaCodeGenerator.generate(analyzed);
    var compiled = JavaSourceCompiler.compile(generated, tempDir);
    assertTrue(compiled.success(), () -> "Compilation failed: " + compiled.diagnostics());
    var run = ProgramRunner.runCapturing(tempDir, generated.className());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("00\n00\n", run.stdout().replace("\r\n", "\n"));
    assertArrayEquals(
        new byte[] {0, 0, 0, 1, 'A', 0, 0, 0, 2, 'A', 'B'}, Files.readAllBytes(dataFile));
  }

  @ParameterizedTest
  @CsvSource({
    "FROM 0 TO 20, 30, 9, 20",
    "FROM 0, 20, 9 COMP, 20",
    "FROM 0, 32768, S9 COMP-5, 32768",
    "FROM 0, 65536, 9 COMP-5, 65536"
  })
  void rejectsRecordVaryingDependingOnWithoutCapacityForMaximum(
      String bounds, int recordLength, String picture, int maximum) {
    DiagnosticBag bag = new DiagnosticBag();
    analyzeRecordVarying(bounds, recordLength, picture, bag);
    assertTrue(
        hasErrorContaining(
            bag,
            "RECORD VARYING DEPENDING ON item 'REC-LEN' cannot hold maximum record length "
                + maximum),
        () -> "Errors: " + bag.errors());
  }

  @ParameterizedTest
  @CsvSource({
    "FROM 0 TO 9, 20, 9, 9",
    "FROM 0, 20, 9(1000), 20",
    "FROM 0, 32767, S9 COMP-5, 32767",
    "FROM 0, 65535, 9 COMP-5, 65535",
    "FROM 0, 65536, S9(5) COMP-5, 65536"
  })
  void acceptsRecordVaryingDependingOnWithCapacityForMaximum(
      String bounds, int recordLength, String picture, int maximum) {
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeRecordVarying(bounds, recordLength, picture, bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    ResolvedFile file = analyzed.files().lookupFile("F-VARY");
    assertEquals(maximum, file.maxRecordLength());
    assertEquals("REC-LEN", file.varyingDependingOn().cobolName());
  }

  @Test
  void invalidRecordVaryingBoundsDoNotAlsoReportCapacityError() {
    DiagnosticBag bag = new DiagnosticBag();
    analyzeRecordVarying("FROM 0 TO 21", 20, "9", bag);
    assertTrue(hasErrorContaining(bag, "Invalid RECORD IS VARYING bounds"));
    assertEquals(1, bag.errors().size(), () -> "Errors: " + bag.errors());
  }

  private static AnalyzedProgram analyzeRecordVarying(
      String bounds, int recordLength, String picture, DiagnosticBag bag) {
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARYING-LENGTH.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VARY ASSIGN TO "v.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-VARY RECORD IS VARYING IN SIZE %s CHARACTERS DEPENDING ON REC-LEN.
        01 F-REC PIC X(%d).
        WORKING-STORAGE SECTION.
        01 REC-LEN PIC %s.
        PROCEDURE DIVISION.
            STOP RUN.
        """
            .formatted(bounds, recordLength, picture);
    var preprocessed = SourcePreprocessor.preprocess("vary.cbl", source, SourceFormat.FREE, bag);
    return SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
  }

  @Test
  void rejectsAmbiguousNestedOccursAndObjectRefOccursKeys(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OCC-KEYS-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 TABLES-GRP.
           05 T-AMBIG OCCURS 3 TIMES ASCENDING KEY IS K-DUP.
              10 G1.
                 15 K-DUP PIC 9(2).
              10 G2.
                 15 K-DUP PIC 9(2).
           05 T-NEST OCCURS 3 TIMES ASCENDING KEY IS K-SUB.
              10 INNER-T OCCURS 2 TIMES.
                 15 K-SUB PIC 9(2).
           05 T-OBJ OCCURS 3 TIMES ASCENDING KEY IS K-OBJ.
              10 K-OBJ USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    var pre =
        dev.cblang.frontend.SourcePreprocessor.preprocess(
            "occ.cbl", cobol, dev.cblang.frontend.SourceFormat.FREE, bag);
    var ast = dev.cblang.parser.Parser.parse(dev.cblang.frontend.Lexer.tokenize(pre, bag), bag);
    SemanticAnalyzer.analyze(ast, bag, List.of(), "");
    assertTrue(
        hasErrorContaining(bag, "OCCURS KEY 'K-DUP' is ambiguous within table 'T-AMBIG'"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(
            bag,
            "OCCURS KEY 'K-SUB' cannot be subordinate to a nested OCCURS within table 'T-NEST'"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(
            bag,
            "USAGE OBJECT REFERENCE item 'K-OBJ' must be a level 01 or 77 item in WORKING-STORAGE"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(
            bag, "OCCURS KEY 'K-OBJ' must be the table item 'T-OBJ' or a subordinate item"),
        () -> bag.all().toString());
  }

  @Test
  void rejectsReferenceModifiedGroupsInCorrespondingStatements() {
    DiagnosticBag bag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 GRP-A."),
            areaB("05 VAL-X PIC 9(3) VALUE 1."),
            areaA("01 GRP-B."),
            areaB("05 VAL-X PIC 9(3) VALUE 2."));
    String proc =
        fixedLines(
            areaB("MOVE CORRESPONDING GRP-A(1:2) TO GRP-B."),
            areaB("ADD CORRESPONDING GRP-A TO GRP-B(1:2)."),
            areaB("SUBTRACT CORRESPONDING GRP-A(1:2) FROM GRP-B."),
            areaB("STOP RUN."));
    analyzeWithWs("CORR-REFMOD", ws, proc, bag);
    assertTrue(
        hasErrorContaining(bag, "MOVE CORRESPONDING operand cannot be reference-modified"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(bag, "ADD CORRESPONDING operand cannot be reference-modified"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(bag, "SUBTRACT CORRESPONDING operand cannot be reference-modified"),
        () -> bag.all().toString());
  }

  @Test
  void rejectsUnnamedPackageRepositoryClassWhenCompilingWithTargetPackage(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws java.io.IOException {
    java.nio.file.Path javaSrc = cpDir.resolve("DefaultPkgBox.java");
    java.nio.file.Files.writeString(
        javaSrc,
        "public class DefaultPkgBox { public static int value() { return 7; } }\n",
        java.nio.charset.StandardCharsets.UTF_8);
    javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    int rc = compiler.run(null, null, null, "-d", cpDir.toString(), javaSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNNAMED-DEP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS DPBOX IS "DefaultPkgBox".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-V PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE DPBOX "value" RETURNING WS-V.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    var pre =
        dev.cblang.frontend.SourcePreprocessor.preprocess(
            "dep.cbl", cobol, dev.cblang.frontend.SourceFormat.FREE, bag);
    var ast = dev.cblang.parser.Parser.parse(dev.cblang.frontend.Lexer.tokenize(pre, bag), bag);
    SemanticAnalyzer.analyze(ast, bag, List.of(cpDir), "com.example");
    assertTrue(
        hasErrorContaining(
            bag,
            "Cannot reference unnamed-package class 'DefaultPkgBox' when compiling into package"
                + " 'com.example'"),
        () -> bag.all().toString());
  }

  @Test
  void rejectsRefModNumericInIntegerAndNumericContextsAndWriteRecord() {
    DiagnosticBag bag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-NUM PIC 9(4) VALUE 1234."),
            areaA("01 WS-IDX USAGE INDEX."),
            areaA("01 WS-ALPHA PIC A(4) VALUE \"ABCD\"."));
    String proc =
        fixedLines(
            areaB("PERFORM WS-NUM(1:2) TIMES"),
            areaB("    CONTINUE"),
            areaB("END-PERFORM."),
            areaB("ADD 1 TO WS-NUM(1:2)."),
            areaB("GO TO P-ONE DEPENDING ON WS-NUM(1:2)."),
            areaB("SET WS-IDX UP BY WS-NUM(1:2)."),
            areaB("ACCEPT WS-ALPHA(1:2) FROM DATE."),
            areaA("P-ONE."),
            areaB("STOP RUN."));
    analyzeWithWs("REFMOD-NUM", ws, proc, bag);
    assertEquals(4, bag.errors().size(), () -> bag.all().toString());

    DiagnosticBag writeBag = new DiagnosticBag();
    String writeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITE-REFMOD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-OUT ASSIGN TO "out.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F-OUT.
        01 F-REC PIC X(8).
        PROCEDURE DIVISION.
            OPEN OUTPUT F-OUT.
            WRITE F-REC(1:4).
            CLOSE F-OUT.
            STOP RUN.
        """;
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("write.cbl", writeSrc, SourceFormat.FREE, writeBag);
    Program prog = Parser.parse(Lexer.tokenize(pre, writeBag), writeBag);
    SemanticAnalyzer.analyze(prog, writeBag);
    assertTrue(writeBag.hasErrors(), () -> writeBag.all().toString());
  }

  @Test
  void rejectsInvalidBlankWhenZeroOccursIndexKeyAndMixedLevel88Thru() {
    DiagnosticBag bag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-SIGNED-BWZ PIC S9(4) BLANK WHEN ZERO."),
            areaA("01 WS-PSCALED-BWZ PIC 99PPP BLANK WHEN ZERO."),
            areaA("01 WS-NE PIC ZZ9."),
            areaB("88 NE-BAD VALUE 1 THRU \"9\"."),
            areaA("01 WS-TBL."),
            areaB("05 TBL-ROW OCCURS 5 TIMES"),
            areaB("   ASCENDING KEY IS K-IDX"),
            areaB("   INDEXED BY T-IDX."),
            areaB("   10 K-IDX USAGE INDEX."));
    String proc = fixedLines(areaB("STOP RUN."));
    analyzeWithWs("DATA-RULES", ws, proc, bag);
    assertTrue(
        hasErrorContaining(bag, "BLANK WHEN ZERO") && hasErrorContaining(bag, "signed"),
        () -> bag.all().toString());
    assertTrue(
        hasErrorContaining(bag, "cannot mix numeric and alphanumeric"), () -> bag.all().toString());
    assertTrue(bag.errors().size() >= 4, () -> bag.all().toString());
  }

  @Test
  void validatesSearchVaryingRefModAndSearchAllTableCellComparands() {
    DiagnosticBag okBag = new DiagnosticBag();
    String ws =
        fixedLines(
            areaA("01 WS-VAR PIC 9(4) VALUE 1."),
            areaA("01 WS-TBL."),
            areaB("05 TBL-ROW OCCURS 5 TIMES"),
            areaB("   ASCENDING KEY IS K-CODE"),
            areaB("   INDEXED BY T-IDX."),
            areaB("   10 K-CODE PIC 9(4)."),
            areaB("   10 OTHER-COL PIC 9(4)."));
    String okProc =
        fixedLines(
            areaB("SEARCH ALL TBL-ROW"),
            areaB("    WHEN K-CODE(T-IDX) = K-CODE(1)"),
            areaB("        CONTINUE"),
            areaB("END-SEARCH."),
            areaB("SEARCH ALL TBL-ROW"),
            areaB("    WHEN K-CODE(T-IDX) = OTHER-COL(1)"),
            areaB("        CONTINUE"),
            areaB("END-SEARCH."),
            areaB("STOP RUN."));
    analyzeWithWs("SEARCH-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.all().toString());

    DiagnosticBag badBag = new DiagnosticBag();
    String badProc =
        fixedLines(
            areaB("SEARCH TBL-ROW(1:4) VARYING WS-VAR(1:2)"),
            areaB("    WHEN K-CODE(T-IDX) = 1"),
            areaB("        CONTINUE"),
            areaB("END-SEARCH."),
            areaB("SEARCH ALL TBL-ROW"),
            areaB("    WHEN K-CODE(T-IDX) = OTHER-COL(T-IDX)"),
            areaB("        CONTINUE"),
            areaB("END-SEARCH."),
            areaB("SEARCH ALL TBL-ROW"),
            areaB("    WHEN K-CODE(T-IDX) = K-CODE(T-IDX + 1)"),
            areaB("        CONTINUE"),
            areaB("END-SEARCH."),
            areaB("STOP RUN."));
    analyzeWithWs("SEARCH-BAD", ws, badProc, badBag);
    assertTrue(badBag.errors().size() >= 4, () -> badBag.all().toString());
  }

  @Test
  void rejectsSearchVaryingSubscriptReferencingPrimaryIndex() {
    String ws =
        """
        01 WS-TBL.
           05 TBL-ROW PIC X OCCURS 2 TIMES INDEXED BY T-IDX, T-IDX2.
        01 WS-OTHER.
           05 OTHER-ROW PIC X OCCURS 2 TIMES INDEXED BY OTHER-IDX.
        01 WS-CNT-GRP.
           05 CNT PIC 9 OCCURS 2 TIMES.
        """;
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-VAR-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        """
            + ws
            + """
            PROCEDURE DIVISION.
                SEARCH TBL-ROW VARYING CNT(1)
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING CNT(OTHER-IDX)
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING T-IDX
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING T-IDX2
                    WHEN TBL-ROW(T-IDX2) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING OTHER-IDX
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                STOP RUN.
            """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("search_var_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-VAR-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        """
            + ws
            + """
            PROCEDURE DIVISION.
                SEARCH TBL-ROW VARYING CNT(T-IDX)
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING CNT(T-IDX + 0)
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING CNT(CNT(T-IDX))
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                SEARCH TBL-ROW VARYING CNT(FUNCTION MOD(T-IDX, 2) + 1)
                    WHEN TBL-ROW(T-IDX) = "A" CONTINUE
                END-SEARCH.
                STOP RUN.
            """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "search_var_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    long matchingErrors =
        badBag.errors().stream()
            .filter(d ->
                d.message()
                    .contains(
                        "SEARCH VARYING 'CNT' cannot be subscripted by primary index 'T-IDX'"))
            .count();
    assertEquals(4, matchingErrors, () -> "Errors: " + badBag.errors());
  }

  @Test
  void classpathResolverSkipsInaccessibleOverloadParameterTypes(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws java.io.IOException {
    java.nio.file.Path pkgDir = cpDir.resolve("p");
    java.nio.file.Files.createDirectories(pkgDir);
    java.nio.file.Path secretSrc = pkgDir.resolve("SecretArg.java");
    java.nio.file.Path apiSrc = pkgDir.resolve("OverloadApi.java");
    java.nio.file.Files.writeString(
        secretSrc, "package p; class SecretArg {}\n", java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        apiSrc,
        """
        package p;
        public class OverloadApi {
          public static int pick(SecretArg hidden) { return 1; }
          public static int pick(String visible) { return 2; }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null, null, null, "-d", cpDir.toString(), secretSrc.toString(), apiSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INACCESSIBLE-OVERLOAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS OAPI IS "p.OverloadApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RES PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE OAPI "pick" USING BY VALUE NULL RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    var pre = SourcePreprocessor.preprocess("api.cbl", cobol, SourceFormat.FREE, bag);
    var ast = Parser.parse(Lexer.tokenize(pre, bag), bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(ast, bag, List.of(cpDir));
    assertFalse(bag.hasErrors(), () -> bag.all().toString());
    assertEquals(1, analyzed.resolvedInvokes().size());
    assertEquals(
        "java.lang.String",
        analyzed.resolvedInvokes().values().iterator().next().args().get(0).targetJavaTypeName());
  }

  @Test
  void validatesWriteAndRewriteFromSourcesForGroupAndElementaryRecords() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITE-FROM-OK.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-IO ASSIGN TO "io.dat"
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-IO.
        01 GRP-REC.
           05 G-A PIC X(5).
           05 G-B PIC X(5).
        01 NUM-REC PIC 9(5).
        WORKING-STORAGE SECTION.
        01 WS-IN PIC X(10) VALUE "hello".
        PROCEDURE DIVISION.
            OPEN I-O F-IO.
            WRITE GRP-REC FROM FUNCTION UPPER-CASE(WS-IN).
            WRITE GRP-REC FROM FUNCTION LENGTH("ABCDE").
            REWRITE GRP-REC FROM FUNCTION TRIM(WS-IN).
            WRITE NUM-REC FROM FUNCTION NUMVAL("123").
            CLOSE F-IO.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    PreprocessedSource okPre =
        SourcePreprocessor.preprocess("write-ok.cbl", okSrc, SourceFormat.FREE, okBag);
    Program okAst = Parser.parse(Lexer.tokenize(okPre, okBag), okBag);
    AnalyzedProgram okAnalyzed = SemanticAnalyzer.analyze(okAst, okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.all().toString());
    long wsInRefs =
        okAnalyzed.resolvedRefs().values().stream()
            .filter(r ->
                r instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                    && "WS-IN".equals(item.cobolName()))
            .count();
    assertEquals(2, wsInRefs, "Nested WS-IN refs inside WRITE/REWRITE FROM FUNCTION must resolve");

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITE-FROM-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-IO ASSIGN TO "io.dat"
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-IO.
        01 GRP-REC.
           05 G-A PIC X(8).
        01 ALPHA-REC PIC A(8).
        01 NUM-REC PIC 9(5).
        WORKING-STORAGE SECTION.
        01 WS-IN PIC X(8) VALUE "abc".
        01 WS-OBJ USAGE OBJECT REFERENCE JSTR.
        01 WS-UIX USAGE INDEX.
        01 WS-TBL.
           05 TBL-ROW PIC X(4) OCCURS 3 TIMES INDEXED BY TBL-IX.
        PROCEDURE DIVISION.
            OPEN I-O F-IO.
            WRITE GRP-REC FROM NULL.
            WRITE GRP-REC FROM WS-OBJ.
            WRITE GRP-REC FROM WS-UIX.
            WRITE GRP-REC FROM TBL-IX.
            WRITE GRP-REC FROM FUNCTION NUMVAL("1.5").
            REWRITE GRP-REC FROM NULL.
            REWRITE GRP-REC FROM WS-OBJ.
            REWRITE ALPHA-REC FROM FUNCTION LENGTH("A").
            WRITE NUM-REC FROM FUNCTION UPPER-CASE(WS-IN).
            WRITE NUM-REC FROM WS-IN(1:2).
            CLOSE F-IO.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    PreprocessedSource badPre =
        SourcePreprocessor.preprocess("write-bad.cbl", badSrc, SourceFormat.FREE, badBag);
    Program badAst = Parser.parse(Lexer.tokenize(badPre, badBag), badBag);
    SemanticAnalyzer.analyze(badAst, badBag);
    assertEquals(10, badBag.errors().size(), () -> badBag.all().toString());
  }

  @Test
  void validatesStringUnstringInspectIntrinsicFunctionsAndClassConditions() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-CLASS-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR PIC X(12) VALUE "12345".
        01 WS-OUT PIC X(20).
        01 WS-ALPHA PIC A(8) VALUE "ABCDEFGH".
        01 WS-INT PIC 9(4) VALUE 42.
        01 WS-F1 USAGE COMP-1.
        01 WS-F2 USAGE COMP-2.
        01 WS-UIX USAGE INDEX.
        01 WS-ED PIC $$$9.99.
        PROCEDURE DIVISION.
            STRING WS-INT DELIMITED BY SIZE
                   "X" DELIMITED BY SPACE
                   ZERO DELIMITED BY SIZE
                INTO WS-OUT
            END-STRING.
            UNSTRING WS-STR DELIMITED BY ALL "," OR ZERO
                INTO WS-OUT
            END-UNSTRING.
            INSPECT WS-STR TALLYING WS-INT FOR ALL ZERO
                REPLACING LEADING SPACES BY ZEROS.
            INSPECT WS-STR CONVERTING FUNCTION TRIM("AB ") TO ALL "XY"
                BEFORE INITIAL SPACE.
            COMPUTE WS-INT = FUNCTION LENGTH(WS-F1)
                + FUNCTION LENGTH(WS-F2)
                + FUNCTION LENGTH(WS-UIX)
                + FUNCTION LENGTH("HI")
                + FUNCTION LENGTH(FUNCTION TRIM(WS-STR)).
            IF WS-STR IS NUMERIC
                AND WS-INT IS NUMERIC
                AND WS-ED IS NUMERIC
                AND WS-ALPHA IS ALPHABETIC
                AND WS-STR(1:2) IS ALPHABETIC-UPPER
                AND FUNCTION TRIM(WS-STR) IS NUMERIC
                CONTINUE
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    PreprocessedSource okPre =
        SourcePreprocessor.preprocess("str-ok.cbl", okSrc, SourceFormat.FREE, okBag);
    SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(okPre, okBag), okBag), okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.all().toString());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-CLASS-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR PIC X(10) VALUE "ABC".
        01 WS-OUT PIC X(10).
        01 WS-ALPHA PIC A(8) VALUE "ABCD".
        01 WS-INT PIC 9(4) VALUE 1.
        01 WS-DEC PIC 9(4)V99 VALUE 1.25.
        01 WS-F1 USAGE COMP-1.
        01 WS-UIX USAGE INDEX.
        01 WS-OBJ USAGE OBJECT REFERENCE JSTR.
        01 WS-TBL.
           05 TBL-ROW PIC X(4) OCCURS 3 TIMES INDEXED BY TBL-IX.
        PROCEDURE DIVISION.
            STRING WS-OBJ DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING WS-UIX DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING TBL-IX DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING WS-F1 DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING WS-DEC DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING FUNCTION LENGTH("A") DELIMITED BY SIZE INTO WS-OUT END-STRING.
            STRING WS-STR DELIMITED BY WS-OBJ INTO WS-OUT END-STRING.
            STRING WS-STR DELIMITED BY FUNCTION INTEGER(1) INTO WS-OUT END-STRING.
            UNSTRING WS-STR DELIMITED BY WS-OBJ INTO WS-OUT END-UNSTRING.
            UNSTRING WS-STR DELIMITED BY TBL-IX INTO WS-OUT END-UNSTRING.
            UNSTRING WS-STR DELIMITED BY FUNCTION LENGTH("A") INTO WS-OUT END-UNSTRING.
            INSPECT WS-STR TALLYING WS-INT FOR ALL FUNCTION LENGTH("A").
            INSPECT WS-STR REPLACING ALL WS-OBJ BY "A".
            INSPECT WS-STR CONVERTING WS-F1 TO "A".
            INSPECT WS-STR TALLYING WS-INT FOR CHARACTERS BEFORE INITIAL TBL-IX.
            MOVE FUNCTION TRIM(WS-INT) TO WS-OUT.
            MOVE FUNCTION UPPER-CASE(WS-F1) TO WS-OUT.
            MOVE FUNCTION LOWER-CASE(WS-UIX) TO WS-OUT.
            MOVE FUNCTION REVERSE(123) TO WS-OUT.
            COMPUTE WS-INT = FUNCTION NUMVAL(123).
            COMPUTE WS-INT = FUNCTION NUMVAL-C(WS-STR 123).
            COMPUTE WS-INT = FUNCTION LENGTH(1 + 2).
            COMPUTE WS-INT = FUNCTION LENGTH(TBL-IX).
            COMPUTE WS-INT = FUNCTION LENGTH(123).
            COMPUTE WS-INT = FUNCTION LENGTH(FUNCTION LENGTH("A")).
            IF WS-OBJ IS NUMERIC CONTINUE END-IF.
            IF NULL IS NUMERIC CONTINUE END-IF.
            IF WS-F1 IS NUMERIC CONTINUE END-IF.
            IF WS-ALPHA IS NUMERIC CONTINUE END-IF.
            IF WS-UIX IS NUMERIC CONTINUE END-IF.
            IF TBL-IX IS ALPHABETIC CONTINUE END-IF.
            IF WS-OBJ IS ALPHABETIC CONTINUE END-IF.
            IF 123 IS NUMERIC CONTINUE END-IF.
            IF FUNCTION LENGTH("A") IS NUMERIC CONTINUE END-IF.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    PreprocessedSource badPre =
        SourcePreprocessor.preprocess("str-bad.cbl", badSrc, SourceFormat.FREE, badBag);
    SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(badPre, badBag), badBag), badBag);
    assertEquals(34, badBag.errors().size(), () -> badBag.all().toString());
  }

  @Test
  void defersInspectLengthChecksForVariableWidthOdoGroups() {
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INSPECT-DYNAMIC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 TXT PIC X(4) VALUE "ABAB".
        01 CNT PIC 9 VALUE 2.
        01 PAT.
           05 TAIL-GROUP.
              10 TAIL-ITEM PIC X OCCURS 1 TO 4 DEPENDING ON CNT.
        PROCEDURE DIVISION.
            INSPECT TXT REPLACING ALL PAT BY "XY".
            INSPECT TXT REPLACING ALL "AB" BY PAT.
            INSPECT TXT CONVERTING PAT TO "XY".
            INSPECT TXT CONVERTING "AB" TO PAT.
            MOVE 1 TO CNT.
            INSPECT TXT REPLACING CHARACTERS BY PAT.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    var preprocessed = SourcePreprocessor.preprocess("inspect.cbl", source, SourceFormat.FREE, bag);
    SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
  }

  @Test
  void rejectsInspectLengthMismatchesForFixedWidthTableOperands() {
    String source =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INSPECT-FIXED.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 TXT PIC X(4) VALUE "ABAB".
        01 CNT PIC 9 VALUE 2.
        01 PAT.
           05 PAT-ROW OCCURS 1 TO 4 DEPENDING ON CNT.
              10 ROW-TEXT PIC XX.
        01 FIXED-GROUP.
           05 FIXED-ITEM PIC XX OCCURS 2 TIMES.
        PROCEDURE DIVISION.
            INSPECT TXT REPLACING ALL PAT-ROW(1) BY "X".
            INSPECT TXT CONVERTING FIXED-GROUP TO "XY".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    var preprocessed = SourcePreprocessor.preprocess("inspect.cbl", source, SourceFormat.FREE, bag);
    SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(preprocessed, bag), bag), bag);
    assertEquals(
        List.of(
            "INSPECT REPLACING pattern and replacement must have equal length (2 vs 1)",
            "INSPECT CONVERTING FROM and TO must have equal length (4 vs 2)"),
        bag.errors().stream().map(Diagnostic::message).toList());
  }

  @Test
  void validatesInitializeReplacingAlphabeticAndSetIndexFunctions() {
    String ws =
        fixedLines(
            areaA("01 WS-GRP."),
            areaB("05 G-ALPHA PIC A(6)."),
            areaB("05 G-NUM PIC 9(4)."),
            areaA("01 WS-ED PIC $$$9.99."),
            areaA("01 WS-BWZ PIC 9(4) BLANK WHEN ZERO."),
            areaA("01 WS-UIX USAGE INDEX."),
            areaA("01 WS-TBL."),
            areaB("05 TBL-ROW PIC X(4) OCCURS 5 TIMES INDEXED BY TBL-IX."));
    String okProc =
        fixedLines(
            areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY ALL \"AB\"."),
            areaB("SET TBL-IX TO FUNCTION LENGTH(\"ABCD\")."),
            areaB("SET TBL-IX UP BY FUNCTION INTEGER(2.8)."),
            areaB("SET WS-UIX TO FUNCTION MAX(1 3)."),
            areaB("SET TBL-IX DOWN BY FUNCTION MOD(5 2)."),
            areaB("STOP RUN."));
    DiagnosticBag okBag = new DiagnosticBag();
    analyzeWithWs("INIT-SET-OK", ws, okProc, okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.all().toString());

    String badProc =
        fixedLines(
            areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY WS-ED."),
            areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY WS-BWZ."),
            areaB("INITIALIZE WS-GRP REPLACING ALPHABETIC BY ALL \"A1\"."),
            areaB("SET TBL-IX TO FUNCTION NUMVAL(\"1.5\")."),
            areaB("SET TBL-IX TO FUNCTION NUMVAL-C(\"$1.5\")."),
            areaB("SET TBL-IX UP BY FUNCTION MOD(5.5 2)."),
            areaB("SET WS-UIX TO FUNCTION MAX(1.5 2)."),
            areaB("STOP RUN."));
    DiagnosticBag badBag = new DiagnosticBag();
    analyzeWithWs("INIT-SET-BAD", ws, badProc, badBag);
    assertEquals(7, badBag.errors().size(), () -> badBag.all().toString());
  }

  @Test
  void classifiesFunctionIntegerOverloadByLongRangeArgument(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws java.io.IOException {
    java.nio.file.Path pkgDir = cpDir.resolve("p");
    java.nio.file.Files.createDirectories(pkgDir);
    java.nio.file.Path apiSrc = pkgDir.resolve("IntPick.java");
    java.nio.file.Files.writeString(
        apiSrc,
        """
        package p;
        import java.math.BigDecimal;
        public class IntPick {
          public static int pick(long v) { return 1; }
          public static int pick(BigDecimal v) { return 2; }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    int rc =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-d", cpDir.toString(), apiSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INT-RANGE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IPICK IS "p.IntPick".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BIG-POS PIC 9(25)V99 VALUE 0.
        01 WS-BIG-NEG PIC S9(20)V9 VALUE 0.
        01 WS-PSCALED PIC 9(16)PPP VALUE 0.
        01 WS-F1 USAGE COMP-1.
        01 WS-DEC PIC S9(9)V99 VALUE 1.25.
        01 WS-DEC18 PIC S9(18)V99 VALUE 1.25.
        01 WS-RES PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-BIG-POS) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-BIG-NEG) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-PSCALED) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(99999999999999999999.5)
                RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-F1) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(1.9) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(-1.2) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-DEC) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-DEC18) RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("int-range.cbl", cobol, SourceFormat.FREE, bag);
    Program ast = Parser.parse(Lexer.tokenize(pre, bag), bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(ast, bag, List.of(cpDir));
    assertFalse(bag.hasErrors(), () -> bag.all().toString());

    List<String> selectedTypes =
        ast.statements().stream()
            .filter(dev.cblang.ast.InvokeStmt.class::isInstance)
            .map(s ->
                analyzed
                    .resolvedInvokes()
                    .get((dev.cblang.ast.InvokeStmt) s)
                    .args()
                    .getFirst()
                    .targetJavaTypeName())
            .toList();
    assertEquals(
        List.of(
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "long",
            "long",
            "long",
            "long"),
        selectedTypes);
  }

  @Test
  void guardsRepositoryProgramIdShadowingAndInvokeBridgeAndVarargs(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws java.io.IOException {
    java.nio.file.Path libDir = cpDir.resolve("com/acme/lib");
    java.nio.file.Path capDir = cpDir.resolve("Acme/lib");
    java.nio.file.Path facDir = cpDir.resolve("com/other/fac");
    java.nio.file.Files.createDirectories(libDir);
    java.nio.file.Files.createDirectories(capDir);
    java.nio.file.Files.createDirectories(facDir);

    java.nio.file.Path pubItem = libDir.resolve("PubItem.java");
    java.nio.file.Path privItem = libDir.resolve("PrivItem.java");
    java.nio.file.Path baseMaker = libDir.resolve("BaseMaker.java");
    java.nio.file.Path subMaker = libDir.resolve("SubMaker.java");
    java.nio.file.Path guardApi = libDir.resolve("GuardApi.java");
    java.nio.file.Path capLeak = libDir.resolve("CapLeak.java");
    java.nio.file.Path capHelper = capDir.resolve("CapHelper.java");
    java.nio.file.Path outerFactory = facDir.resolve("OuterFactory.java");
    java.nio.file.Path defaultBox = cpDir.resolve("DefaultPkgBox.java");

    java.nio.file.Files.writeString(
        pubItem,
        "package com.acme.lib; public class PubItem { public String label() { return \"OK\"; } }\n",
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        privItem,
        "package com.acme.lib; class PrivItem extends PubItem {}\n",
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        baseMaker,
        """
        package com.acme.lib;
        public class BaseMaker {
          public PubItem make() { return new PubItem(); }
          public PubItem makeVar(String... xs) { return new PubItem(); }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        subMaker,
        """
        package com.acme.lib;
        public class SubMaker extends BaseMaker {
          @Override public PrivItem make() { return new PrivItem(); }
          @Override public PrivItem makeVar(String... xs) { return new PrivItem(); }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        guardApi,
        """
        package com.acme.lib;
        public class GuardApi {
          public interface PubIface {}
          public static class PubSub extends PrivItem implements PubIface {
            public PubSub() {}
          }
          public static class CtorSubVar {
            public CtorSubVar(PrivItem... xs) {}
            public CtorSubVar(Object... xs) {}
          }
          public static class Nested {
            public static String ping() { return "ok"; }
          }
          public static int varCall(PrivItem... xs) { return xs.length; }
          public static int pickVar(PrivItem... xs) { return 1; }
          public static int pickVar(String... xs) { return 2; }
          public static int pickObj(PrivItem... xs) { return 3; }
          public static int pickObj(Object... xs) { return 4; }
          public static int subVar(PrivItem... xs) { return 5; }
          public static int subVar(Object... xs) { return 6; }
          public static int subVarIface(PrivItem... xs) { return 7; }
          public static int subVarIface(PubIface... xs) { return 8; }
          public static int subVarFixed(PubSub a, PrivItem... xs) { return 9; }
          public static int subVarFixed(Object... xs) { return 10; }
          public static int scoreTrap(CharSequence a, PrivItem... xs) { return 11; }
          public static int scoreTrap(String a, String... xs) { return 12; }
          public static int scoreTrapPub(CharSequence a, Integer... xs) { return 13; }
          public static int scoreTrapPub(String a, String... xs) { return 14; }
          public static int rev(CharSequence a, String... xs) { return 15; }
          public static int rev(String a, Object... xs) { return 16; }
          public static int clearWinner(CharSequence a, Object... xs) { return 17; }
          public static int clearWinner(String a, String... xs) { return 18; }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        capHelper,
        "package Acme.lib; public class CapHelper { public static String ping() { return \"ok\"; }"
            + " }\n",
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        capLeak,
        """
        package com.acme.lib;
        public class CapLeak {
          public static Acme.lib.CapHelper make() { return new Acme.lib.CapHelper(); }
          public static Acme.lib.CapHelper[] makeArr() { return new Acme.lib.CapHelper[0]; }
          public static String take(Acme.lib.CapHelper h) { return h == null ? "NULL" : "OK"; }
          public static String takeVar(Acme.lib.CapHelper... hs) { return "VAR"; }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        outerFactory,
        """
        package com.other.fac;
        public class OuterFactory {
          public static com.acme.lib.GuardApi.Nested makeNested() {
            return new com.acme.lib.GuardApi.Nested();
          }
          public static String takeNested(com.acme.lib.GuardApi.Nested n) {
            return n == null ? "NULL" : "OK";
          }
        }
        """,
        java.nio.charset.StandardCharsets.UTF_8);
    java.nio.file.Files.writeString(
        defaultBox,
        "public class DefaultPkgBox { public static String ping() { return \"ok\"; } }\n",
        java.nio.charset.StandardCharsets.UTF_8);

    int rc =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(
                null,
                null,
                null,
                "-d",
                cpDir.toString(),
                pubItem.toString(),
                privItem.toString(),
                baseMaker.toString(),
                subMaker.toString(),
                guardApi.toString(),
                capHelper.toString(),
                capLeak.toString(),
                outerFactory.toString(),
                defaultBox.toString());
    assertEquals(0, rc);

    // 1. Positive: bridge return (fixed and varargs 0/2-arg) resolves to PubItem, clearWinner
    // resolves cleanly, and same simple name in different package works
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GUARD-API.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS PUBITEM IS "com.acme.lib.PubItem"
            CLASS SUBMAKER IS "com.acme.lib.SubMaker"
            CLASS GUARD IS "com.acme.lib.GuardApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-MAKER USAGE OBJECT REFERENCE SUBMAKER.
        01 WS-PUB USAGE OBJECT REFERENCE PUBITEM.
        01 WS-OUT PIC X(10).
        01 WS-RES PIC S9(9).
        PROCEDURE DIVISION.
            INVOKE SUBMAKER "NEW" RETURNING WS-MAKER.
            INVOKE WS-MAKER "make" RETURNING WS-PUB.
            INVOKE WS-MAKER "makeVar" RETURNING WS-PUB.
            INVOKE WS-MAKER "makeVar" USING "a" "b" RETURNING WS-PUB.
            INVOKE WS-PUB "label" RETURNING WS-OUT.
            INVOKE GUARD "clearWinner" USING "hi" RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okAst =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ok.cbl", okSrc, SourceFormat.FREE, okBag), okBag),
            okBag);
    AnalyzedProgram okAnalyzed =
        SemanticAnalyzer.analyze(okAst, okBag, List.of(cpDir), "com.other");
    assertFalse(okBag.hasErrors(), () -> okBag.all().toString());
    assertEquals(
        2,
        okAnalyzed.resolvedInvokes().values().stream()
            .filter(inv ->
                "makeVar".equals(inv.methodName())
                    && inv.varArgs()
                    && "com.acme.lib.PubItem".equals(inv.returnJavaTypeName()))
            .count());

    // 2. Negative: 0-arg call to inaccessible varargs component
    String varBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAR-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS GUARD IS "com.acme.lib.GuardApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RES PIC S9(9).
        PROCEDURE DIVISION.
            INVOKE GUARD "varCall" RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag varBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("var.cbl", varBad, SourceFormat.FREE, varBag),
                varBag),
            varBag),
        varBag,
        List.of(cpDir));
    assertTrue(varBag.hasErrors(), () -> varBag.all().toString());

    // 3. Negative: named-package exact FQCN collision
    String fqcnBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GUARD-API.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS GUARD IS "com.acme.lib.GuardApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-G USAGE OBJECT REFERENCE GUARD.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag fqcnBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("fqcn.cbl", fqcnBad, SourceFormat.FREE, fqcnBag),
                fqcnBag),
            fqcnBag),
        fqcnBag,
        List.of(cpDir),
        "com.acme.lib");
    assertEquals(1, fqcnBag.errors().size(), () -> fqcnBag.all().toString());

    // 4. Negative: nested enclosing-class FQCN collision
    String nestedBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GUARD-API.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS NEST IS "com.acme.lib.GuardApi.Nested".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag nestedBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("nest.cbl", nestedBad, SourceFormat.FREE, nestedBag),
                nestedBag),
            nestedBag),
        nestedBag,
        List.of(cpDir),
        "com.acme.lib");
    assertEquals(1, nestedBag.errors().size(), () -> nestedBag.all().toString());

    // 5. Negative: unnamed-package exact FQCN collision
    String unnamedBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DEFAULT-PKG-BOX.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS BOX IS "DefaultPkgBox".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag unnamedBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "unnamed.cbl", unnamedBad, SourceFormat.FREE, unnamedBag),
                unnamedBag),
            unnamedBag),
        unnamedBag,
        List.of(cpDir));
    assertEquals(1, unnamedBag.errors().size(), () -> unnamedBag.all().toString());

    // 6. Negative: capitalized package-prefix shadowing in both unnamed and named target packages
    String capBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ACME.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS CAP IS "Acme.lib.CapHelper".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    for (String targetPkg : List.of("", "com.other")) {
      DiagnosticBag capBag = new DiagnosticBag();
      SemanticAnalyzer.analyze(
          Parser.parse(
              Lexer.tokenize(
                  SourcePreprocessor.preprocess("cap.cbl", capBad, SourceFormat.FREE, capBag),
                  capBag),
              capBag),
          capBag,
          List.of(cpDir),
          targetPkg);
      assertEquals(1, capBag.errors().size(), () -> targetPkg + ": " + capBag.all());
    }

    // 7. Negative: competing varargs overloads (0-arg, 1+ arg inaccessible supertype, and Phase 2
    // JLS §15.12.2.5 specificity traps) fail semantic analysis
    String varCompBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAR-COMP-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS GUARD IS "com.acme.lib.GuardApi"
            CLASS PUBSUB IS "com.acme.lib.GuardApi.PubSub"
            CLASS CTORSUB IS "com.acme.lib.GuardApi.CtorSubVar".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SUB USAGE OBJECT REFERENCE PUBSUB.
        01 WS-CTOR USAGE OBJECT REFERENCE CTORSUB.
        01 WS-RES PIC S9(9).
        PROCEDURE DIVISION.
            INVOKE PUBSUB "NEW" RETURNING WS-SUB.
            INVOKE GUARD "pickVar" RETURNING WS-RES.
            INVOKE GUARD "pickObj" RETURNING WS-RES.
            INVOKE GUARD "subVar" USING WS-SUB RETURNING WS-RES.
            INVOKE GUARD "subVarIface" USING WS-SUB RETURNING WS-RES.
            INVOKE GUARD "subVarFixed" USING WS-SUB WS-SUB RETURNING WS-RES.
            INVOKE CTORSUB "NEW" USING WS-SUB RETURNING WS-CTOR.
            INVOKE GUARD "scoreTrap" USING "hi" RETURNING WS-RES.
            INVOKE GUARD "scoreTrapPub" USING "hi" RETURNING WS-RES.
            INVOKE GUARD "rev" USING "hi" RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag varCompBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "var-comp.cbl", varCompBad, SourceFormat.FREE, varCompBag),
                varCompBag),
            varCompBag),
        varCompBag,
        List.of(cpDir));
    assertEquals(9, varCompBag.errors().size(), () -> varCompBag.all().toString());
    assertTrue(
        hasErrorContaining(varCompBag, "Ambiguous INVOKE"), () -> varCompBag.all().toString());
    assertTrue(
        hasErrorContaining(varCompBag, "not publicly accessible"),
        () -> varCompBag.all().toString());

    // 8. Negative: indirect capitalized package-prefix shadowing via INVOKE RETURNING & USING NULL
    String indirectCapBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ACME.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS LEAK IS "com.acme.lib.CapLeak".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE.
        01 WS-RES PIC X(10).
        PROCEDURE DIVISION.
            INVOKE LEAK "make" RETURNING WS-OBJ.
            INVOKE LEAK "makeArr" RETURNING WS-OBJ.
            INVOKE LEAK "take" USING NULL RETURNING WS-RES.
            INVOKE LEAK "takeVar" USING NULL RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag indirectCapBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "indirect-cap.cbl", indirectCapBad, SourceFormat.FREE, indirectCapBag),
                indirectCapBag),
            indirectCapBag),
        indirectCapBag,
        List.of(cpDir),
        "com.other");
    assertEquals(4, indirectCapBag.errors().size(), () -> indirectCapBag.all().toString());
    assertTrue(
        hasErrorContaining(indirectCapBag, "package prefix 'Acme' is shadowed"),
        () -> indirectCapBag.all().toString());

    // 9. Negative: indirect enclosing-class FQCN collision via INVOKE RETURNING & USING NULL
    String indirectNestedBad =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GUARD-API.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FAC IS "com.other.fac.OuterFactory".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE.
        01 WS-RES PIC X(10).
        PROCEDURE DIVISION.
            INVOKE FAC "makeNested" RETURNING WS-OBJ.
            INVOKE FAC "takeNested" USING NULL RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag indirectNestedBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "indirect-nested.cbl", indirectNestedBad, SourceFormat.FREE, indirectNestedBag),
                indirectNestedBag),
            indirectNestedBag),
        indirectNestedBag,
        List.of(cpDir),
        "com.acme.lib");
    assertEquals(2, indirectNestedBag.errors().size(), () -> indirectNestedBag.all().toString());
    assertTrue(
        hasErrorContaining(
            indirectNestedBag, "collides with generated program class 'com.acme.lib.GuardApi'"),
        () -> indirectNestedBag.all().toString());

    // 10. Positive: calling CapLeak.make() WITHOUT RETURNING emits no shadowed type name
    String indirectNoRetOk =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ACME.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS LEAK IS "com.acme.lib.CapLeak".
        PROCEDURE DIVISION.
            INVOKE LEAK "make".
            STOP RUN.
        """;
    DiagnosticBag indirectNoRetBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "indirect-noret.cbl", indirectNoRetOk, SourceFormat.FREE, indirectNoRetBag),
                indirectNoRetBag),
            indirectNoRetBag),
        indirectNoRetBag,
        List.of(cpDir),
        "com.other");
    assertFalse(indirectNoRetBag.hasErrors(), () -> indirectNoRetBag.all().toString());
  }

  @Test
  void validatesFigurativeToFigurativeComparisonMatrix() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-CMP-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 X1 PIC X(4) VALUE "0000".
        01 A1 PIC A(4) VALUE "AAAA".
        PROCEDURE DIVISION.
            IF ZEROS = ALL "00" AND ZEROS = ALL "01" AND ALL "00" = ZEROS
                CONTINUE
            END-IF.
            IF ZEROS = QUOTES AND QUOTES = ZEROS
                AND ZEROS < HIGH-VALUES AND HIGH-VALUES > ZEROS
                AND LOW-VALUES < ZEROS AND ZEROS > LOW-VALUES
                CONTINUE
            END-IF.
            IF SPACES = ALL "  " AND ALL "AB" = ALL "ABAB"
                AND X1 = ALL "00" AND A1 = ALL "A"
                CONTINUE
            END-IF.
            EVALUATE ZEROS
                WHEN ALL "00"
                    CONTINUE
                WHEN ALL "0" THRU ALL "9"
                    CONTINUE
                WHEN ZERO THRU ALL "9"
                    CONTINUE
                WHEN "0" THRU ALL "9"
                    CONTINUE
            END-EVALUATE.
            EVALUATE ALL "00"
                WHEN ZEROS
                    CONTINUE
                WHEN LOW-VALUES THRU HIGH-VALUES
                    CONTINUE
                WHEN ZEROS THRU "99"
                    CONTINUE
            END-EVALUATE.
            EVALUATE SPACES
                WHEN ALL " " THRU ALL "Z"
                    CONTINUE
            END-EVALUATE.
            EVALUATE X1
                WHEN ZEROS THRU ALL "9"
                    CONTINUE
            END-EVALUATE.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("fig-cmp-ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-CMP-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 N1 PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
            IF SPACE = ZERO CONTINUE END-IF.
            IF ZERO = SPACE CONTINUE END-IF.
            IF N1 = ALL "00" CONTINUE END-IF.
            IF N1 = QUOTES CONTINUE END-IF.
            IF N1 = HIGH-VALUES CONTINUE END-IF.
            IF N1 = LOW-VALUES CONTINUE END-IF.
            IF +ZERO = ALL "00" CONTINUE END-IF.
            IF NULL = ZERO CONTINUE END-IF.
            IF NULL = ALL "00" CONTINUE END-IF.
            IF NULL = SPACE CONTINUE END-IF.
            EVALUATE ZEROS
                WHEN SPACES CONTINUE
            END-EVALUATE.
            EVALUATE SPACES
                WHEN ZEROS CONTINUE
            END-EVALUATE.
            EVALUATE NULL
                WHEN ZEROS CONTINUE
            END-EVALUATE.
            EVALUATE ZEROS
                WHEN NULL CONTINUE
            END-EVALUATE.
            EVALUATE ZEROS
                WHEN ALL "0" THRU NULL CONTINUE
            END-EVALUATE.
            EVALUATE ZEROS
                WHEN 0 THRU ALL "9" CONTINUE
            END-EVALUATE.
            EVALUATE N1
                WHEN ALL "0" CONTINUE
            END-EVALUATE.
            DISPLAY FUNCTION MAX(ZERO, ALL "0").
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("fig-cmp-bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertEquals(18, badBag.errors().size(), () -> "Errors: " + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "cannot compare SPACE with ZERO"));
    assertTrue(hasErrorContaining(badBag, "cannot compare ZERO with SPACE"));
    assertEquals(
        5,
        badBag.errors().stream()
            .filter(
                d -> d.message().contains("cannot compare numeric with alphanumeric figurative"))
            .count(),
        () -> "Errors: " + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "cannot compare NULL with ZERO"));
    assertTrue(hasErrorContaining(badBag, "cannot compare NULL with alphanumeric figurative"));
    assertTrue(hasErrorContaining(badBag, "cannot compare NULL with SPACE"));
    assertEquals(
        3,
        badBag.errors().stream()
            .filter(d -> d.message().contains("Incompatible types in EVALUATE WHEN comparison"))
            .count(),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(
            badBag, "OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject"));
    assertTrue(
        hasErrorContaining(badBag, "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN"));
    assertTrue(
        hasErrorContaining(
            badBag, "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN THRU"));
    assertTrue(hasErrorContaining(badBag, "Incompatible types in EVALUATE WHEN THRU range"));
    assertTrue(
        hasErrorContaining(
            badBag, "FUNCTION MAX arguments must be either all numeric or all alphanumeric"));
  }

  @Test
  void enforcesObjectRefComparisonRulesPerJls15213ForS3() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S3-CMP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS STR IS "java.lang.String"
            CLASS INTG IS "java.lang.Integer"
            CLASS JLIST IS "java.util.List"
            CLASS JSET IS "java.util.Set".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE.
        01 WS-STR USAGE OBJECT REFERENCE STR.
        01 WS-INT USAGE OBJECT REFERENCE INTG.
        01 WS-LIST USAGE OBJECT REFERENCE JLIST.
        01 WS-SET USAGE OBJECT REFERENCE JSET.
        PROCEDURE DIVISION.
            IF WS-OBJ = WS-STR CONTINUE END-IF.
            IF WS-STR NOT = WS-OBJ CONTINUE END-IF.
            IF WS-LIST = WS-SET CONTINUE END-IF.
            IF WS-LIST = WS-OBJ CONTINUE END-IF.
            IF WS-STR = NULL CONTINUE END-IF.
            IF WS-STR = WS-INT CONTINUE END-IF.
            IF WS-STR NOT = WS-INT CONTINUE END-IF.
            IF WS-LIST = WS-STR CONTINUE END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("s3.cbl", cobol, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertEquals(3, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "Incompatible object reference types in comparison"));
  }

  @Test
  void rejectsInvalidLevel88AndDuplicateOccursKeysForSc1AndS10() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SC1-S10.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OK-X PIC X(1) VALUE "A".
           88 COND-OK-X VALUE "A".
        01 WS-OK-9 PIC 9(1) VALUE 1.
           88 COND-OK-9 VALUE 1.
        01 WS-OBJ USAGE OBJECT REFERENCE.
           88 COND-OBJ VALUE NULL.
        01 WS-IDX USAGE INDEX.
           88 COND-IDX VALUE 1.
        01 WS-GRP-IDX USAGE INDEX.
           05 WS-SUB-IDX.
              88 COND-SUB-IDX VALUE 1.
        01 WS-JUST-88 PIC X(2).
           88 COND-JUST JUSTIFIED RIGHT VALUE "AB".
        01 WS-BWZ-88 PIC 9(2).
           88 COND-BWZ BLANK WHEN ZERO VALUE 0.
        01 WS-TBL-SAME.
           05 WS-ROW-1 OCCURS 5 TIMES
              ASCENDING KEY K1 K1
              INDEXED BY I1.
              10 K1 PIC 9(2).
        01 WS-TBL-CROSS.
           05 WS-ROW-2 OCCURS 5 TIMES
              ASCENDING KEY K2
              DESCENDING KEY K2
              INDEXED BY I2.
              10 K2 PIC 9(2).
        01 WS-TBL-OK.
           05 WS-ROW-3 OCCURS 5 TIMES
              ASCENDING KEY K3A
              DESCENDING KEY K3B
              INDEXED BY I3.
              10 K3A PIC 9(2).
              10 K3B PIC 9(2).
        PROCEDURE DIVISION.
            IF COND-OK-X AND COND-OK-9
                CONTINUE
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("sc1-s10.cbl", cobol, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertEquals(7, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "COND-OBJ"));
    assertTrue(hasErrorContaining(bag, "COND-IDX"));
    assertTrue(hasErrorContaining(bag, "COND-SUB-IDX"));
    assertTrue(hasErrorContaining(bag, "JUSTIFIED"));
    assertTrue(hasErrorContaining(bag, "BLANK WHEN ZERO"));
    assertEquals(
        2, bag.errors().stream().filter(d -> d.message().contains("Duplicate OCCURS KEY")).count());
  }

  @Test
  void rejectsUsageIndexTargetInWriteRewriteFromForS5AndInvalidFileStatusForS7() {
    String badCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S5-S7.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat"
                ORGANIZATION IS SEQUENTIAL
                FILE STATUS IS WS-BAD-ST.
            SELECT F2 ASSIGN TO "f2.dat"
                ORGANIZATION IS SEQUENTIAL
                FILE STATUS IS WS-OK-ST9.
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-IDX USAGE INDEX.
        FD F2.
        01 F2-REC PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-BAD-ST PIC 9P.
        01 WS-OK-ST9 PIC 99.
        01 WS-SRC PIC 9(4) VALUE 1.
        PROCEDURE DIVISION.
            WRITE F1-IDX FROM WS-SRC.
            REWRITE F1-IDX FROM WS-SRC.
            WRITE F2-REC FROM "ABCD".
            REWRITE F2-REC FROM "EFGH".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("s5-s7.cbl", badCobol, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertEquals(3, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "FILE STATUS item 'WS-BAD-ST'"));
    assertEquals(
        2, bag.errors().stream().filter(d -> d.message().contains("cannot be target of")).count());
  }

  @Test
  void toleratesMissingOptionalDependencyInUnusedRepositoryClassForS8(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws Exception {
    java.nio.file.Path pkgDir = cpDir.resolve("p");
    java.nio.file.Files.createDirectories(pkgDir);
    java.nio.file.Path depSrc = pkgDir.resolve("OptDep.java");
    java.nio.file.Path apiSrc = pkgDir.resolve("BrokenApi.java");
    java.nio.file.Files.writeString(depSrc, "package p; public class OptDep {}\n");
    java.nio.file.Files.writeString(
        apiSrc,
        """
        package p;
        public class BrokenApi {
          public BrokenApi(OptDep dep) {}
          public static void ping(OptDep dep) {}
        }
        """);
    int rc =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-d", cpDir.toString(), depSrc.toString(), apiSrc.toString());
    assertEquals(0, rc);
    java.nio.file.Files.delete(pkgDir.resolve("OptDep.class"));

    String okCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S8-OK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS BROKEN IS "p.BrokenApi".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("s8-ok.cbl", okCobol, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag,
        List.of(cpDir));
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());

    String badCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S8-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS BROKEN IS "p.BrokenApi".
        PROCEDURE DIVISION.
            INVOKE BROKEN "ping".
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("s8-bad.cbl", badCobol, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag,
        List.of(cpDir));
    assertEquals(1, badBag.errors().size(), () -> "Errors: " + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "missing dependency"));
  }

  @Test
  void rejectsNonIntegerNumericFunctionsInIntegerContextsForS9() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. S9-TEST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-REC PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(5) VALUE "3.5".
        01 WS-TBL.
           05 WS-ITEM OCCURS 5 TIMES INDEXED BY IDX PIC X.
        PROCEDURE DIVISION.
            PERFORM PARA-1 VARYING IDX FROM FUNCTION INTEGER(3.5) BY FUNCTION LENGTH(WS-X)
                UNTIL IDX > 5.
            WRITE F1-REC AFTER ADVANCING FUNCTION INTEGER(3.5) LINES.
            PERFORM PARA-1 VARYING IDX FROM FUNCTION NUMVAL(WS-X) BY FUNCTION NUMVAL("1.5")
                UNTIL IDX > 5.
            WRITE F1-REC AFTER ADVANCING FUNCTION NUMVAL("2.5") LINES.
            STOP RUN.
        PARA-1.
            CONTINUE.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("s9.cbl", cobol, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertEquals(3, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "must return an integer"));
  }

  @Test
  void matchesCodegenLongRangeExclusionForNegatedEightByteComp5InInvokeForG5(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path cpDir) throws Exception {
    java.nio.file.Path pkgDir = cpDir.resolve("p");
    java.nio.file.Files.createDirectories(pkgDir);
    java.nio.file.Path apiSrc = pkgDir.resolve("IntPick.java");
    java.nio.file.Files.writeString(
        apiSrc,
        """
        package p;
        import java.math.BigDecimal;
        public class IntPick {
          public static int pick(long v) { return 1; }
          public static int pick(BigDecimal v) { return 2; }
        }
        """);
    int rc =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(null, null, null, "-d", cpDir.toString(), apiSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. G5-PARITY.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IPICK IS "p.IntPick".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-MIN PIC S9(18) COMP-5 VALUE 0.
        01 WS-S18 PIC S9(18) COMP VALUE 0.
        01 WS-RES PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(-WS-MIN) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION MAX(-WS-MIN, 0) RETURNING WS-RES.
            INVOKE IPICK "pick"
                USING BY VALUE FUNCTION INTEGER(-(FUNCTION MAX(WS-MIN, 0))) RETURNING WS-RES.
            INVOKE IPICK "pick"
                USING BY VALUE FUNCTION INTEGER(-(FUNCTION INTEGER(WS-MIN))) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(WS-MIN) RETURNING WS-RES.
            INVOKE IPICK "pick" USING BY VALUE FUNCTION INTEGER(-WS-S18) RETURNING WS-RES.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program ast =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("g5.cbl", cobol, SourceFormat.FREE, bag), bag),
            bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(ast, bag, List.of(cpDir));
    assertFalse(bag.hasErrors(), () -> bag.all().toString());
    List<String> selectedTypes =
        ast.statements().stream()
            .filter(dev.cblang.ast.InvokeStmt.class::isInstance)
            .map(s ->
                analyzed
                    .resolvedInvokes()
                    .get((dev.cblang.ast.InvokeStmt) s)
                    .args()
                    .getFirst()
                    .targetJavaTypeName())
            .toList();
    assertEquals(
        List.of(
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "java.math.BigDecimal",
            "long",
            "long"),
        selectedTypes);
  }

  @Test
  void validatesElementaryNumericReadIntoCompatibilityForG3() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. G3-SEM.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-DEC ASSIGN TO "fdec.dat" ORGANIZATION IS SEQUENTIAL.
            SELECT F-FLT ASSIGN TO "fflt.dat" ORGANIZATION IS SEQUENTIAL.
            SELECT F-INT ASSIGN TO "fint.dat" ORGANIZATION IS SEQUENTIAL.
            SELECT F-COMP ASSIGN TO "fcomp.dat" ORGANIZATION IS SEQUENTIAL.
            SELECT F-C3 ASSIGN TO "fc3.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-DEC.
        01 REC-DEC PIC 9V99.
        FD F-FLT.
        01 REC-FLT USAGE COMP-1.
        FD F-INT.
        01 REC-INT PIC S9(4).
        FD F-COMP.
        01 REC-COMP PIC S9(4) COMP.
        FD F-C3.
        01 REC-C3 PIC S9(4) COMP-3.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(4).
        01 WS-A PIC A(4).
        01 WS-GRP.
           05 WS-G1 PIC X(4).
        PROCEDURE DIVISION.
            READ F-INT INTO WS-X.
            READ F-COMP INTO WS-X.
            READ F-C3 INTO WS-X.
            READ F-DEC INTO WS-GRP.
            READ F-DEC INTO WS-X.
            READ F-FLT INTO WS-X.
            READ F-DEC INTO WS-GRP(1:4).
            READ F-INT INTO WS-A.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("g3.cbl", cobol, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertEquals(4, bag.errors().size(), () -> "Errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "Cannot MOVE non-integer numeric"));
    assertTrue(hasErrorContaining(bag, "Cannot MOVE numeric data item"));
  }

  @Test
  void phase3ReviewSemanticRegressionsComp5PGroupValueL88IndexedKeysAndStatements() {
    String badCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEM-REV-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-C5P PIC 99PPP COMP-5.
        01 WS-GVAL VALUE "1234".
           05 WS-GC PIC S9(4) COMP.
        01 WS-GJUST VALUE "ABCD".
           05 WS-GJ PIC X(4) JUSTIFIED RIGHT.
        01 WS-L88 PIC 9(2).
           88 WS-L88 VALUE 1.
           88 INV-NUM VALUE 10 THRU 5.
        01 WS-STR PIC X(4).
           88 INV-STR VALUE "Z" THRU "A".
        01 WS-ED PIC ZZZ9.
        01 WS-IX USAGE INDEX.
        01 WS-A PIC A(4).
        01 WS-F1 USAGE COMP-1.
        01 WS-P PIC 99PPP.
        01 WS-IN PIC X(10).
        01 WS-GRP.
           05 WS-G1 PIC 9.
        PROCEDURE DIVISION.
            INSPECT WS-ED REPLACING ALL "" BY "".
            INITIALIZE WS-IX.
            UNSTRING WS-IN DELIMITED BY "," INTO WS-F1 DELIMITER IN WS-A.
            UNSTRING WS-IN INTO WS-P.
            ADD CORRESPONDING WS-IN TO WS-GRP.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "sem_rev_bad.cbl", badCobol, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertTrue(hasErrorContaining(badBag, "cannot use 'P' scaling"), () -> "" + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "non-DISPLAY or JUSTIFIED"), () -> "" + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "cannot have the same name as its parent"),
        () -> "" + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "low value must not exceed high value"),
        () -> "" + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "INSPECT target"), () -> "" + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "pattern must not be empty"), () -> "" + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "cannot be used in INITIALIZE"), () -> "" + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "cannot be floating-point or P-scaled"),
        () -> "" + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "UNSTRING DELIMITER IN"), () -> "" + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "ADD CORRESPONDING source 'WS-IN' must be a group"),
        () -> "" + badBag.errors());

    // Distinct qualified INDEXED keys sharing leaf name ID + MOVE fractional numeric to GROUP.
    String okCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEM-REV-OK.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS ID OF CUST
                ALTERNATE RECORD KEY IS ID OF VEND WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-REC.
           05 CUST.
              10 ID PIC X(4).
           05 VEND.
              10 ID PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-DEC PIC 99V99 VALUE 12.34.
        01 WS-GRP.
           05 WS-X PIC X(4).
        PROCEDURE DIVISION.
            MOVE WS-DEC TO WS-GRP.
            READ F1 KEY IS ID OF VEND INVALID KEY CONTINUE END-READ.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    AnalyzedProgram okProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "sem_rev_ok.cbl", okCobol, SourceFormat.FREE, okBag),
                    okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
    ResolvedFile f1 = okProg.files().lookupFile("F1");
    assertNotNull(f1);
    assertNotEquals(f1.primaryKey().canonicalName(), f1.alternateKeys().getFirst().canonicalName());
  }

  @Test
  void validatesLevel88JustifiedAndAllThruInspectEmptyEvaluateThruSealedAndInvalidCascade(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
    // 1. JUSTIFIED RIGHT and multi-char ALL Level-88 THRU ranges + EVALUATE SPACE THRU ZERO.
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L88-EVAL-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-JR PIC X(4) JUSTIFIED RIGHT.
           88 JR-VALID VALUE "B" THRU "AA".
        01 WS-CH PIC X(1) VALUE "(".
           88 ALL-VALID VALUE ALL "AZ" THRU "A".
           88 ALL-EQ    VALUE ALL "AB" THRU ALL "AA".
        01 WS-CH2 PIC X(2) VALUE "AA".
           88 ALL-MIX-OK   VALUE "A" THRU ALL "A".
           88 ALL-TRUNC-OK VALUE ALL "ABZ" THRU "AB".
        PROCEDURE DIVISION.
            EVALUATE WS-CH
                WHEN SPACE THRU ZERO
                    CONTINUE
            END-EVALUATE.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("l88_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());

    // 2. Inverted JUSTIFIED RIGHT THRU range ("  AA" > "   B") and dynamic-pattern INSPECT empty
    // "".
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L88-INSP-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-JR  PIC X(4) JUSTIFIED RIGHT.
           88 JR-INV VALUE "AA" THRU "B".
        01 WS-CH  PIC X(1).
           88 ALL-INV VALUE "B" THRU ALL "AZ".
        01 WS-CH2 PIC X(2).
           88 ALL-INV2 VALUE ALL "A" THRU "A".
        01 WS-STR PIC X(6) VALUE "ABCDEF".
        01 WS-PAT PIC X(2) VALUE "AB".
        01 WS-CNT PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
            INSPECT WS-STR REPLACING ALL WS-PAT(1:1) BY "".
            INSPECT WS-STR CONVERTING WS-PAT(1:2) TO "".
            INSPECT WS-STR TALLYING WS-CNT FOR ALL "" BEFORE INITIAL "".
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("l88_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertTrue(
        hasErrorContaining(badBag, "low value must not exceed high value on 'WS-JR'"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "low value must not exceed high value on 'WS-CH'"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "low value must not exceed high value on 'WS-CH2'"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT REPLACING replacement must not be empty"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT CONVERTING FROM and TO must not be empty"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT TALLYING pattern must not be empty"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT BEFORE/AFTER INITIAL delimiter must not be empty"),
        () -> "Errors: " + badBag.errors());

    // 3. Invalid FD 01 REDEFINES children and invalid-table INDEXED BY do not cascade Undefined.
    String cascadeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CASCADE-SUPP.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 REC-1 PIC X(10).
        01 REC-2 REDEFINES REC-1.
           05 SUB-FIELD PIC X(10).
        WORKING-STORAGE SECTION.
        01 BAD-TBL OCCURS 5 TIMES INDEXED BY BAD-IDX PIC X.
        PROCEDURE DIVISION.
            SET BAD-IDX TO 1.
            DISPLAY SUB-FIELD.
            STOP RUN.
        """;
    DiagnosticBag cascBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("casc.cbl", cascadeSrc, SourceFormat.FREE, cascBag),
                cascBag),
            cascBag),
        cascBag);
    assertTrue(cascBag.hasErrors());
    assertFalse(
        hasErrorContaining(cascBag, "Undefined"),
        () -> "Unexpected cascading Undefined error: " + cascBag.errors());

    // 4. Sealed interface OBJECT REFERENCE comparability per JLS §15.21.3.
    java.nio.file.Path cpDir = java.nio.file.Files.createDirectories(tempDir.resolve("sealed-cp"));
    String sealedSrc =
        """
        package com.acme.sealedt;
        public final class SealedTypes {
          public sealed interface Closed permits OnlyA {}
          public static final class OnlyA implements Closed {}
          public sealed interface Open permits NonFinalB {}
          public static non-sealed class NonFinalB implements Open {}
          public interface Unrelated {}
        }
        """;
    dev.cblang.compiler.CompileResult cr =
        dev.cblang.compiler.JavaSourceCompiler.compile(
            new dev.cblang.codegen.GeneratedJava("com.acme.sealedt", "SealedTypes", sealedSrc),
            cpDir);
    assertTrue(cr.success(), () -> "Sealed helper compile failed: " + cr.diagnostics());
    String sealedCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEALED-CMP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS CLOSED IS "com.acme.sealedt.SealedTypes.Closed"
            CLASS OPEN-I IS "com.acme.sealedt.SealedTypes.Open"
            CLASS UNREL  IS "com.acme.sealedt.SealedTypes.Unrelated".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 O-CLOSED USAGE OBJECT REFERENCE CLOSED.
        01 O-OPEN   USAGE OBJECT REFERENCE OPEN-I.
        01 O-UNREL  USAGE OBJECT REFERENCE UNREL.
        PROCEDURE DIVISION.
            IF O-OPEN = O-UNREL CONTINUE END-IF.
            IF O-CLOSED = O-UNREL CONTINUE END-IF.
            STOP RUN.
        """;
    DiagnosticBag sealedBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "sealed_cmp.cbl", sealedCobol, SourceFormat.FREE, sealedBag),
                sealedBag),
            sealedBag),
        sealedBag,
        List.of(cpDir),
        "");
    assertEquals(
        1,
        sealedBag.errors().size(),
        () -> "Expected only Closed=Unrel error: " + sealedBag.errors());
  }

  @Test
  void validatesGenericSubtypesShadowingIndexedMinKeyUsageIndexIsolationEditedValueAndOccursKey(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
    java.nio.file.Path cpDir =
        java.nio.file.Files.createDirectories(tempDir.resolve("sem-fixes-cp"));
    String boxSrc =
        """
        package com.acme.g2;
        public class Box<T> {
          private T v;
          public void set(T v) { this.v = v; }
          public T get() { return v; }
        }
        """;
    String strBoxSrc = "package com.acme.g2;\npublic class StrBox extends Box<String> {}\n";
    String shadowPkgSrc = "package com.app;\npublic class foo {}\n";
    String fooBarSrc = "package foo;\npublic class Bar { public static int one() { return 1; } }\n";
    String bufPkgSrc =
        "package _buf_grp;\npublic class Helper { public static int one() { return 1; } }\n";
    String filePkgSrc =
        "package _cblFile0;\npublic class Helper { public static int one() { return 1; } }\n";
    String ctxPkgSrc =
        "package _cblCtx;\npublic class Helper { public static int one() { return 1; } }\n";
    dev.cblang.compiler.CompileResult cr =
        dev.cblang.compiler.JavaSourceCompiler.compile(
            List.of(
                new dev.cblang.codegen.GeneratedJava("com.acme.g2", "Box", boxSrc),
                new dev.cblang.codegen.GeneratedJava("com.acme.g2", "StrBox", strBoxSrc),
                new dev.cblang.codegen.GeneratedJava("com.app", "foo", shadowPkgSrc),
                new dev.cblang.codegen.GeneratedJava("foo", "Bar", fooBarSrc),
                new dev.cblang.codegen.GeneratedJava("_buf_grp", "Helper", bufPkgSrc),
                new dev.cblang.codegen.GeneratedJava("_cblFile0", "Helper", filePkgSrc),
                new dev.cblang.codegen.GeneratedJava("_cblCtx", "Helper", ctxPkgSrc)),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());

    // 1. StrBox extends Box<String>: set(numeric) rejected, get() -> PIC X valid, -> PIC 9 invalid.
    String strBoxCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STRBOX-SEM.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS STR-BOX IS "com.acme.g2.StrBox".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SB  OBJECT REFERENCE STR-BOX.
        01 S   PIC X(8).
        01 N   PIC 9(4) VALUE 42.
        PROCEDURE DIVISION.
            INVOKE STR-BOX "NEW" RETURNING SB.
            INVOKE SB "set" USING "HELLO".
            INVOKE SB "get" RETURNING S.
            INVOKE SB "set" USING N.
            INVOKE SB "get" RETURNING N.
            STOP RUN.
        """;
    DiagnosticBag sbBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("sb.cbl", strBoxCobol, SourceFormat.FREE, sbBag),
                sbBag),
            sbBag),
        sbBag,
        List.of(cpDir),
        "");
    assertEquals(2, sbBag.errors().size(), () -> "Errors: " + sbBag.errors());

    // 2. Shadowing: same-package -cp class com.app.foo shadows foo.Bar; _cblCtx.Helper rejected;
    //    _buf_grp and _cblFile0 are avoided when allocating buffer/file field names.
    String shadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHD-TEST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FBAR IS "foo.Bar"
            CLASS CTX-H IS "_cblCtx.Helper".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag shdBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("shd.cbl", shadowCobol, SourceFormat.FREE, shdBag),
                shdBag),
            shdBag),
        shdBag,
        List.of(cpDir),
        "com.app");
    assertTrue(
        hasErrorContaining(shdBag, "same-package class 'com.app.foo'"), () -> "" + shdBag.errors());
    assertTrue(hasErrorContaining(shdBag, "generated field '_cblCtx'"), () -> "" + shdBag.errors());

    String avoidCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. AVOID-BUF-FILE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS BUF-H IS "_buf_grp.Helper"
            CLASS FILE-H IS "_cblFile0.Helper".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-REC PIC X(4).
        WORKING-STORAGE SECTION.
        01 GRP.
           05 G1 PIC X(4).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag avoidBag = new DiagnosticBag();
    AnalyzedProgram avoidProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "avoid.cbl", avoidCobol, SourceFormat.FREE, avoidBag),
                    avoidBag),
                avoidBag),
            avoidBag,
            List.of(cpDir),
            "");
    assertFalse(avoidBag.hasErrors(), () -> "Errors: " + avoidBag.errors());
    assertTrue(
        avoidProg.symbols().recordBuffers().stream()
            .noneMatch(b -> b.javaFieldName().equals("_buf_grp")));
    assertNotEquals("_cblFile0", avoidProg.files().lookupFile("F1").javaFieldName());

    // 3. Multi-01 INDEXED key exceeding shortest 01 record, USAGE INDEX isolation, unsigned
    //    NUMERIC_EDITED negative VALUE / level-88, and direct vs nested OCCURS KEY resolution.
    String rulesCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEM-FIXES.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-IDX ASSIGN TO "f.idx"
                ORGANIZATION IS INDEXED
                RECORD KEY IS LONG-KEY
                ALTERNATE RECORD KEY IS ALT-KEY WITH DUPLICATES.
            SELECT F-UIX ASSIGN TO "u.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F-IDX.
        01 SHORT-REC PIC X(4).
        01 LONG-REC.
           05 FILLER   PIC X(4).
           05 LONG-KEY PIC X(4).
           05 ALT-KEY  PIC X(4).
        FD F-UIX.
        01 UIX-REC USAGE INDEX.
        WORKING-STORAGE SECTION.
        01 WS-UIX USAGE INDEX.
        01 WS-N   PIC 9(4) VALUE 0.
        01 WS-X   PIC X(8) VALUE "ABCDEFGH".
        01 WS-ED-U PIC ZZ9.99 VALUE -1.
           88 BAD-88 VALUE -5.
        01 WS-ED-S PIC +ZZ9.99 VALUE -1.
           88 OK-88 VALUE -5.
        01 WS-TBL.
           05 ROW-E OCCURS 5 TIMES ASCENDING KEY IS K INDEXED BY RI.
              10 K PIC X(2).
              10 SUB-E OCCURS 3 TIMES.
                 15 K PIC X(2).
        PROCEDURE DIVISION.
            COMPUTE WS-N = WS-UIX + 1.
            DISPLAY ROW-E(WS-UIX).
            DISPLAY WS-X(WS-UIX:2).
            EVALUATE WS-UIX
                WHEN 1 CONTINUE
            END-EVALUATE.
            DISPLAY FUNCTION MAX(WS-UIX 1).
            READ F-UIX INTO WS-X.
            DISPLAY WS-UIX.
            DISPLAY FUNCTION LENGTH(WS-UIX).
            IF WS-UIX = 0 CONTINUE END-IF.
            STOP RUN.
        """;
    DiagnosticBag rulesBag = new DiagnosticBag();
    AnalyzedProgram rulesProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "sem_fixes.cbl", rulesCobol, SourceFormat.FREE, rulesBag),
                    rulesBag),
                rulesBag),
            rulesBag);
    assertTrue(
        hasErrorContaining(rulesBag, "extends beyond shortest 01 record length (4)"),
        () -> "Errors: " + rulesBag.errors());
    assertTrue(
        hasErrorContaining(rulesBag, "Unsigned numeric-edited data item 'WS-ED-U'"),
        () -> "Errors: " + rulesBag.errors());
    assertTrue(
        hasErrorContaining(rulesBag, "USAGE INDEX item cannot be used as an EVALUATE subject"),
        () -> "Errors: " + rulesBag.errors());
    assertTrue(
        hasErrorContaining(rulesBag, "USAGE INDEX cannot be passed as an argument to FUNCTION MAX"),
        () -> "Errors: " + rulesBag.errors());
    assertTrue(
        hasErrorContaining(rulesBag, "Cannot READ INTO from USAGE INDEX record 'UIX-REC'"),
        () -> "Errors: " + rulesBag.errors());
    assertFalse(
        hasErrorContaining(rulesBag, "OCCURS KEY 'K' is ambiguous"),
        () -> "Direct OCCURS KEY K should not be ambiguous: " + rulesBag.errors());
    assertFalse(
        hasErrorContaining(rulesBag, "WS-ED-S"),
        () -> "Signed NUMERIC_EDITED should allow negative VALUE/88: " + rulesBag.errors());
    assertEquals(10, rulesBag.errors().size(), () -> "Errors: " + rulesBag.errors());
    assertNotNull(rulesProg);
  }

  @Test
  void enforcesLevel77RedefinesSimpleVsComplexOdoIndexedKeysVaryingBoundsAndShadowing(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
    // 1. A level-01 item cannot redefine a level-77 item.
    String lvl77RedefSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L77-REDEF.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        77 WS-A PIC X(4).
        01 WS-C REDEFINES WS-A PIC X(4).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag l77Bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("l77.cbl", lvl77RedefSrc, SourceFormat.FREE, l77Bag),
                l77Bag),
            l77Bag),
        l77Bag);
    assertTrue(
        hasErrorContaining(
            l77Bag, "REDEFINES target 'WS-A' must immediately precede 'WS-C' at level 01"),
        () -> "Errors: " + l77Bag.errors());

    // 2. Simple ODO (trailing & nested trailing ODO) succeeds cleanly.
    String simpleOdoSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SIMPLE-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT1 PIC 9(2) VALUE 2.
        01 CNT2 PIC 9(2) VALUE 3.
        01 OUTER-REC.
           05 HDR PIC X(4).
           05 INNER-GRP.
              10 SUB-HDR PIC X(2).
              10 SUB-ARR PIC X(3) OCCURS 1 TO 4 DEPENDING ON CNT1.
        01 TOP-ODO.
           05 TOP-HDR PIC X(2).
           05 TOP-ARR PIC X(2) OCCURS 1 TO 5 DEPENDING ON CNT2.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag simpleOdoBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "simple_odo.cbl", simpleOdoSrc, SourceFormat.FREE, simpleOdoBag),
                simpleOdoBag),
            simpleOdoBag),
        simpleOdoBag);
    assertFalse(simpleOdoBag.hasErrors(), () -> "Errors: " + simpleOdoBag.errors());

    // 3. Phase 4 bounded Complex ODO: all 4 forms accepted; invalid placements rejected.
    String complexOdoOkSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPLEX-ODO-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT  PIC 9(2) VALUE 2.
        01 CNT2 PIC 9(2) VALUE 1.
        01 G1.
           05 ARR1 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 TAIL1 PIC X(2).
        01 G2.
           05 SUB2.
              10 ARR2 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 AFTER-SUB2 PIC X(2).
        01 G3.
           05 ARR3 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 FIXED-AFTER PIC X(2) OCCURS 2.
           05 ODO-AFTER PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT2.
           05 TAIL3 PIC X(4).
           05 TAIL3-ALT REDEFINES TAIL3 PIC 9(4).
        01 G4.
           05 FIXED-ROWS OCCURS 3.
              10 CELLS PIC X OCCURS 1 TO 5 DEPENDING ON CNT.
        01 G5.
           05 VARIABLE-ROWS OCCURS 1 TO 3 DEPENDING ON CNT.
              10 CELL-GROUP.
                 15 CELLS PIC X OCCURS 1 TO 5 DEPENDING ON CNT2.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag complexOdoOkBag = new DiagnosticBag();
    AnalyzedProgram complexOdoAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "complex_odo_ok.cbl", complexOdoOkSrc, SourceFormat.FREE, complexOdoOkBag),
                    complexOdoOkBag),
                complexOdoOkBag),
            complexOdoOkBag);
    assertFalse(complexOdoOkBag.hasErrors(), () -> "Errors: " + complexOdoOkBag.errors());
    java.util.function.Function<String, ResolvedDataItem> find =
        name ->
            ((ResolvedRef.DataItemRef)
                    ((SymbolTable.ResolutionResult.Found)
                            complexOdoAnalyzed.symbols().resolve(name, List.of()))
                        .ref())
                .item();
    assertTrue(find.apply("TAIL1").isVariablyLocated());
    assertTrue(find.apply("AFTER-SUB2").isVariablyLocated());
    assertTrue(find.apply("FIXED-AFTER").isVariablyLocated());
    assertTrue(find.apply("ODO-AFTER").isVariablyLocated());
    assertTrue(find.apply("TAIL3").isVariablyLocated());
    assertTrue(find.apply("TAIL3-ALT").isVariablyLocated());
    assertTrue(find.apply("FIXED-ROWS").hasVariableElementLength());
    assertTrue(find.apply("VARIABLE-ROWS").hasVariableElementLength());
    assertFalse(find.apply("CNT").isVariablyLocated());
    assertFalse(find.apply("TAIL1").offsetExpr().isConstant());
    assertTrue(find.apply("CNT").offsetExpr().isConstant());
    assertFalse(find.apply("G3").totalLengthExpr().isConstant());
    assertFalse(find.apply("G4").totalLengthExpr().isConstant());
    assertFalse(find.apply("G5").totalLengthExpr().isConstant());

    // Invalid Complex ODO placements: REDEFINES on ODO, REDEFINES larger than variably located
    // target, variably located ODO object (direct & nested), variable-element ODO object, and
    // variably located INDEXED RECORD KEY.
    String complexOdoBadSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPLEX-ODO-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VAR-KEY ASSIGN TO "vk.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS K-AFTER.
        DATA DIVISION.
        FILE SECTION.
        FD F-VAR-KEY.
        01 VK-REC.
           05 VK-CNT PIC 9 VALUE 1.
           05 VK-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON VK-CNT.
           05 K-AFTER PIC X(4).
        WORKING-STORAGE SECTION.
        01 CNT PIC 9(2) VALUE 2.
        01 B1.
           05 ARR1 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 ALT1 REDEFINES ARR1 PIC X(6).
        01 B2.
           05 ARR2 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT-AFTER.
           05 CNT-AFTER PIC 9(2) VALUE 1.
        01 B3.
           05 ARR3 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 SUB3.
              10 NEST-CNT PIC 9(2) VALUE 1.
              10 NEST-ARR PIC X(2) OCCURS 1 TO 3 DEPENDING ON NEST-CNT.
        01 B4.
           05 ARR4 PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT.
           05 TRL4 PIC X(2).
           05 TRL4-BIG REDEFINES TRL4 PIC X(4).
        01 B5.
           05 OUTER5 OCCURS 2.
              10 O-CNT PIC 9(2) VALUE 1.
              10 INNER5 PIC X(2) OCCURS 1 TO 3 DEPENDING ON O-CNT.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag complexOdoBadBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "complex_odo_bad.cbl", complexOdoBadSrc, SourceFormat.FREE, complexOdoBadBag),
                complexOdoBadBag),
            complexOdoBadBag),
        complexOdoBadBag);
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "Cannot REDEFINES data item 'ARR1'"),
        () -> "Errors: " + complexOdoBadBag.errors());
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "CNT-AFTER")
            && hasErrorContaining(complexOdoBadBag, "variably located"),
        () -> "Errors: " + complexOdoBadBag.errors());
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "NEST-CNT")
            && hasErrorContaining(complexOdoBadBag, "variably located"),
        () -> "Errors: " + complexOdoBadBag.errors());
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "TRL4-BIG")
            && hasErrorContaining(complexOdoBadBag, "cannot exceed length of variably located"),
        () -> "Errors: " + complexOdoBadBag.errors());
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "O-CNT")
            && hasErrorContaining(complexOdoBadBag, "OCCURS"),
        () -> "Errors: " + complexOdoBadBag.errors());
    assertTrue(
        hasErrorContaining(complexOdoBadBag, "K-AFTER")
            && hasErrorContaining(complexOdoBadBag, "variably located"),
        () -> "Errors: " + complexOdoBadBag.errors());

    // 4. INDEXED key categories, duplicate (byteOffset, byteLength) slices, and RECORD VARYING.
    String okKeysSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-KEYS-OK.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-OK ASSIGN TO "ok.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS K-GRP
                ALTERNATE RECORD KEY IS K-ALPHA WITH DUPLICATES
                ALTERNATE RECORD KEY IS K-NUM WITH DUPLICATES.
        DATA DIVISION.
        FILE SECTION.
        FD F-OK.
        01 OK-REC.
           05 K-GRP.
              10 K-G1 PIC X(2).
              10 K-G2 PIC A(2).
           05 K-ALPHA PIC A(4).
           05 K-NUM   PIC 9(4).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag okKeysBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "idx_ok.cbl", okKeysSrc, SourceFormat.FREE, okKeysBag),
                okKeysBag),
            okKeysBag),
        okKeysBag);
    assertFalse(okKeysBag.hasErrors(), () -> "Errors: " + okKeysBag.errors());

    String badKeysAndVaryingSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-KEYS-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-SIGN ASSIGN TO "s.idx" ORGANIZATION IS INDEXED RECORD KEY IS KS.
            SELECT F-DEC  ASSIGN TO "d.idx" ORGANIZATION IS INDEXED RECORD KEY IS KD.
            SELECT F-COMP ASSIGN TO "c.idx" ORGANIZATION IS INDEXED RECORD KEY IS KC.
            SELECT F-C3   ASSIGN TO "p.idx" ORGANIZATION IS INDEXED RECORD KEY IS KP.
            SELECT F-FLT  ASSIGN TO "f.idx" ORGANIZATION IS INDEXED RECORD KEY IS KF.
            SELECT F-EDIT ASSIGN TO "e.idx" ORGANIZATION IS INDEXED
                RECORD KEY IS KE
                ALTERNATE RECORD KEY IS KAE WITH DUPLICATES.
            SELECT F-C5   ASSIGN TO "b.idx" ORGANIZATION IS INDEXED
                RECORD KEY IS KC5
                ALTERNATE RECORD KEY IS KF2 WITH DUPLICATES.
            SELECT F-DUP  ASSIGN TO "dup.idx"
                ORGANIZATION IS INDEXED
                RECORD KEY IS PK-1
                ALTERNATE RECORD KEY IS ALT-REDEF
                ALTERNATE RECORD KEY IS ALT-REC2.
            SELECT F-VAR  ASSIGN TO "var.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-SIGN.
        01 R-SIGN.
           05 KS PIC S9(4).
        FD F-DEC.
        01 R-DEC.
           05 KD PIC 9(3)V9(2).
        FD F-COMP.
        01 R-COMP.
           05 KC PIC 9(4) COMP.
        FD F-C3.
        01 R-C3.
           05 KP PIC 9(4) COMP-3.
        FD F-FLT.
        01 R-FLT.
           05 KF COMP-1.
        FD F-EDIT.
        01 R-EDIT.
           05 KE  PIC ZZ9.99.
           05 KAE PIC XX/XX.
        FD F-C5.
        01 R-C5.
           05 KC5 PIC S9(9) COMP-5.
           05 KF2 COMP-2.
        FD F-DUP.
        01 R-DUP-1.
           05 PK-1 PIC X(4).
           05 ALT-REDEF REDEFINES PK-1 PIC 9(4).
           05 REST-1 PIC X(4).
        01 R-DUP-2.
           05 ALT-REC2 PIC X(4).
           05 REST-2 PIC X(4).
        FD F-VAR RECORD IS VARYING IN SIZE FROM 6 TO 10 CHARACTERS.
        01 VAR-SHORT PIC X(4).
        01 VAR-OK    PIC X(8).
        01 VAR-LONG  PIC X(12).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badKvBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "bad_kv.cbl", badKeysAndVaryingSrc, SourceFormat.FREE, badKvBag),
                badKvBag),
            badKvBag),
        badKvBag);
    assertEquals(
        4,
        badKvBag.errors().size(),
        () -> "Expected only 2 duplicate-slice and 2 RECORD VARYING errors: " + badKvBag.errors());
    assertEquals(
        0,
        badKvBag.errors().stream()
            .filter(d -> d.message().contains("unsupported key format"))
            .count(),
        () -> "Extended keys should be accepted: " + badKvBag.errors());
    assertEquals(
        2,
        badKvBag.errors().stream().filter(d -> d.message().contains("Duplicate key slice")).count(),
        () -> "Errors: " + badKvBag.errors());
    assertTrue(
        hasErrorContaining(badKvBag, "Level 01 record 'VAR-SHORT' length (4) falls outside"),
        () -> "Errors: " + badKvBag.errors());
    assertTrue(
        hasErrorContaining(badKvBag, "Level 01 record 'VAR-LONG' length (12) falls outside"),
        () -> "Errors: " + badKvBag.errors());

    // Prefix START validation & READ KEY IS exact-match enforcement.
    String startPrefixBadSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. START-PFX-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IDX-F ASSIGN TO "pf.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS PK.
        DATA DIVISION.
        FILE SECTION.
        FD IDX-F.
        01 IDX-REC.
           05 PK.
              10 PK-HEAD PIC X(2).
              10 PK-MID  PIC X(2).
              10 PK-TAIL PIC X(2).
           05 PAYLOAD PIC X(4).
        PROCEDURE DIVISION.
            READ IDX-F KEY IS PK-HEAD END-READ.
            READ IDX-F KEY IS PK(1:2) END-READ.
            START IDX-F KEY >= PK-MID END-START.
            START IDX-F KEY >= PK(2:2) END-START.
            START IDX-F KEY >= PK(1:0) END-START.
            START IDX-F KEY >= PK(1:7) END-START.
            START IDX-F KEY >= PK-HEAD(1:3) END-START.
            START IDX-F KEY >= PK(1:9223372036854775808) END-START.
            START IDX-F KEY >= PK(1:100000000000000000000) END-START.
            START IDX-F KEY >= PK(1:99999999999999999999.0) END-START.
            START IDX-F KEY >= PK(100000000000000000000:2) END-START.
            STOP RUN.
        """;
    DiagnosticBag pfxBadBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "pfx_bad.cbl", startPrefixBadSrc, SourceFormat.FREE, pfxBadBag),
                pfxBadBag),
            pfxBadBag),
        pfxBadBag);
    assertTrue(
        hasErrorContaining(pfxBadBag, "READ KEY IS item 'PK-HEAD' is not a RECORD KEY"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(
            pfxBadBag, "READ KEY IS item 'PK' cannot be subscripted or reference-modified"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(
            pfxBadBag, "not a RECORD KEY, ALTERNATE RECORD KEY, or leading key prefix"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "must start at position 1, got 2"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 6, got 0"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 6, got 7"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 2, got 3"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 6, got 9223372036854775808"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 6, got 100000000000000000000"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "between 1 and 6, got 99999999999999999999"),
        () -> "Errors: " + pfxBadBag.errors());
    assertTrue(
        hasErrorContaining(pfxBadBag, "must start at position 1, got 100000000000000000000"),
        () -> "Errors: " + pfxBadBag.errors());

    // 5. Generated-field shadowing guards for _STOP, _EXIT_SEC, _cblExceptionObject, and _tmp0
    //    (while _tmpABC is allowed).
    java.nio.file.Path cpDir = java.nio.file.Files.createDirectories(tempDir.resolve("gen-shd"));
    dev.cblang.compiler.CompileResult cr =
        dev.cblang.compiler.JavaSourceCompiler.compile(
            List.of(
                new dev.cblang.codegen.GeneratedJava(
                    "_STOP", "H", "package _STOP;\npublic class H {}\n"),
                new dev.cblang.codegen.GeneratedJava(
                    "_EXIT_SEC", "H", "package _EXIT_SEC;\npublic class H {}\n"),
                new dev.cblang.codegen.GeneratedJava(
                    "_cblExceptionObject",
                    "H",
                    "package _cblExceptionObject;\npublic class H {}\n"),
                new dev.cblang.codegen.GeneratedJava(
                    "_tmp0", "H", "package _tmp0;\npublic class H {}\n"),
                new dev.cblang.codegen.GeneratedJava(
                    "_tmpABC", "H", "package _tmpABC;\npublic class H {}\n")),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    String genShadowSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GEN-SHD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS C-STOP IS "_STOP.H"
            CLASS C-EXIT IS "_EXIT_SEC.H"
            CLASS C-EX   IS "_cblExceptionObject.H"
            CLASS C-TMP0 IS "_tmp0.H"
            CLASS C-OK   IS "_tmpABC.H".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag genShdBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "gen_shd.cbl", genShadowSrc, SourceFormat.FREE, genShdBag),
                genShdBag),
            genShdBag),
        genShdBag,
        List.of(cpDir),
        "");
    assertTrue(hasErrorContaining(genShdBag, "generated field '_STOP'"));
    assertTrue(hasErrorContaining(genShdBag, "generated field '_EXIT_SEC'"));
    assertTrue(hasErrorContaining(genShdBag, "generated field '_cblExceptionObject'"));
    assertTrue(hasErrorContaining(genShdBag, "generated field '_tmp0'"));
    assertFalse(hasErrorContaining(genShdBag, "_tmpABC"));
    assertEquals(4, genShdBag.errors().size(), () -> "Errors: " + genShdBag.errors());

    // 6. Reject INDEXED RECORD KEY on a GROUP containing a subordinate OCCURS DEPENDING ON.
    String odoKeySrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-KEY.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-IDX ASSIGN TO "f.idx"
                ORGANIZATION IS INDEXED
                RECORD KEY IS F-KEY-GRP.
        DATA DIVISION.
        FILE SECTION.
        FD F-IDX.
        01 F-REC.
           05 F-VAL PIC X(4).
           05 F-KEY-GRP.
              10 F-KHDR PIC X(2).
              10 F-KEL PIC X(2) OCCURS 1 TO 3 DEPENDING ON WS-N.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9 VALUE 1.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag odoKeyBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "odo_key.cbl", odoKeySrc, SourceFormat.FREE, odoKeyBag),
                odoKeyBag),
            odoKeyBag),
        odoKeyBag);
    assertTrue(
        hasErrorContaining(odoKeyBag, "cannot contain an OCCURS DEPENDING ON item"),
        () -> "Expected ODO RECORD KEY rejection, got: " + odoKeyBag.all());
  }

  @Test
  void validatesLevel88LiteralCapacityAndPrecision() {
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L88-CAP-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X      PIC X.
           88 BAD-X  VALUE "AB".
        01 WS-X2     PIC X(2).
           88 BAD-RNG VALUE "A" THRU "ABC".
        01 WS-A      PIC A(2).
           88 BAD-A  VALUE "ABC".
        01 WS-AE     PIC XX/XX.
           88 BAD-AE VALUE "AB/CDX".
        01 WS-GRP.
           88 BAD-G  VALUE "ABC".
           05 G-1    PIC X.
           05 G-2    PIC X.
        01 WS-99     PIC 99.
           88 BAD-99 VALUE 100.
        01 WS-S99    PIC S99.
           88 BAD-S99 VALUE -100.
        01 WS-DEC    PIC S99V99.
           88 BAD-FRAC VALUE 1.234.
        01 WS-TP     PIC 9(3)PP.
           88 BAD-TP-PREC VALUE 150.
           88 BAD-TP-CAP  VALUE 100000.
        01 WS-LP     PIC VPP99.
           88 BAD-LP-CAP  VALUE 0.01.
           88 BAD-LP-PREC VALUE 0.00995.
        01 WS-C5-S2  PIC S9(4) COMP-5.
           88 BAD-C5-HI VALUE 40000.
           88 BAD-C5-LO VALUE -32769.
        01 WS-C5-U2  PIC 9(4) COMP-5.
           88 BAD-C5-U2 VALUE 65536.
        01 WS-C5-F   PIC S99V99 COMP-5.
           88 BAD-C5-F-HI   VALUE 327.68.
           88 BAD-C5-F-PREC VALUE 1.234.
        01 WS-C5-S4  PIC S9(9) COMP-5.
           88 BAD-C5-S4 VALUE 2147483648.
        01 WS-C5-U4  PIC 9(9) COMP-5.
           88 BAD-C5-U4 VALUE 4294967296.
        01 WS-C5-U8  PIC 9(18) COMP-5.
           88 BAD-C5-U8 VALUE 9223372036854775808.
        01 WS-C5-S8  PIC S9(18) COMP-5.
           88 BAD-C5-S8 VALUE -9223372036854775809.
        01 WS-COMP   PIC S9(4) COMP.
           88 BAD-COMP VALUE 10000.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("l88_cap_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertEquals(22, badBag.errors().size(), () -> "Errors: " + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "'BAD-X' value exceeds length 1 of 'WS-X'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-RNG' value exceeds length 2 of 'WS-X2'"));
    assertFalse(hasErrorContaining(badBag, "low value must not exceed high value"));
    assertTrue(hasErrorContaining(badBag, "'BAD-A' value exceeds length 2 of 'WS-A'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-AE' value exceeds length 5 of 'WS-AE'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-G' value exceeds length 2 of 'WS-GRP'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-99' value 100 exceeds capacity of 'WS-99'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-S99' value -100 exceeds capacity of 'WS-S99'"));
    assertTrue(
        hasErrorContaining(
            badBag, "'BAD-FRAC' value 1.234 cannot be represented without truncation in 'WS-DEC'"));
    assertTrue(
        hasErrorContaining(
            badBag, "'BAD-TP-PREC' value 150 cannot be represented without truncation in 'WS-TP'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-TP-CAP' value 100000 exceeds capacity of 'WS-TP'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-LP-CAP' value 0.01 exceeds capacity of 'WS-LP'"));
    assertTrue(
        hasErrorContaining(
            badBag,
            "'BAD-LP-PREC' value 0.00995 cannot be represented without truncation in 'WS-LP'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-HI' value 40000 exceeds capacity of 'WS-C5-S2'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-LO' value -32769 exceeds capacity of 'WS-C5-S2'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-U2' value 65536 exceeds capacity of 'WS-C5-U2'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-F-HI' value 327.68 exceeds capacity of 'WS-C5-F'"));
    assertTrue(
        hasErrorContaining(
            badBag, "'BAD-C5-F-PREC' value 1.234 exceeds fractional precision of 'WS-C5-F'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-S4' value 2147483648 exceeds capacity of 'WS-C5-S4'"));
    assertTrue(
        hasErrorContaining(badBag, "'BAD-C5-U4' value 4294967296 exceeds capacity of 'WS-C5-U4'"));
    assertTrue(
        hasErrorContaining(
            badBag, "'BAD-C5-U8' value 9223372036854775808 exceeds capacity of 'WS-C5-U8'"));
    assertTrue(
        hasErrorContaining(
            badBag, "'BAD-C5-S8' value -9223372036854775809 exceeds capacity of 'WS-C5-S8'"));
    assertTrue(hasErrorContaining(badBag, "'BAD-COMP' value 10000 exceeds capacity of 'WS-COMP'"));

    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. L88-CAP-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-ORD-X  PIC X VALUE "AB".
        01 WS-ORD-99 PIC 99 VALUE 100.
           88 OK-TZ  VALUE 99.00.
        01 WS-DEC    PIC S99V99.
           88 OK-DEC VALUE -99.99 1.2300 99.99.
        01 WS-TP     PIC 9(3)PP.
           88 OK-TP  VALUE 0 100 99900.00.
        01 WS-LP     PIC VPP99.
           88 OK-LP  VALUE 0 0.0001 0.00990.
        01 WS-C5-S2  PIC S9(4) COMP-5.
           88 OK-C5-S2 VALUE -32768 THRU 32767.
        01 WS-C5-U2  PIC 9(4) COMP-5.
           88 OK-C5-U2 VALUE 65535.
        01 WS-C5-F   PIC S99V99 COMP-5.
           88 OK-C5-F  VALUE -327.68 THRU 327.6700.
        01 WS-C5-S4  PIC S9(9) COMP-5.
           88 OK-C5-S4 VALUE -2147483648 THRU 2147483647.
        01 WS-C5-U4  PIC 9(9) COMP-5.
           88 OK-C5-U4 VALUE 4294967295.
        01 WS-C5-S8  PIC S9(18) COMP-5.
           88 OK-C5-S8 VALUE -9223372036854775808 THRU 9223372036854775807.
        01 WS-C5-U8  PIC 9(18) COMP-5.
           88 OK-C5-U8 VALUE 9223372036854775807.
        01 WS-JR     PIC X(2) JUSTIFIED RIGHT.
           88 OK-JR  VALUE "ABCDE".
        01 WS-NE     PIC Z9.
           88 OK-NE  VALUE 100.
        01 WS-STAR   PIC **.**CR.
           88 OK-ST  VALUE ZERO.
        01 WS-F1     USAGE COMP-1.
           88 OK-F1  VALUE 0.1.
        01 WS-X1     PIC X.
           88 OK-ALL VALUE ALL "AB".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("l88_cap_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
  }

  @Test
  void validatesStringPointerCapacityAndRejectsPScaledStringCounters() {
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-PTR-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TXT9   PIC X(9) VALUE "123456789".
        01 WS-TXT20  PIC X(20) VALUE SPACES.
        01 WS-GRP9.
           05 G-A    PIC X(4).
           05 G-B    PIC X(5).
        01 WS-DST    PIC X(9).
        01 WS-PTR1   PIC 9 VALUE 1.
        01 WS-START  PIC 99 VALUE 1.
        01 WS-LEN    PIC 99 VALUE 4.
        01 WS-P1     PIC 9P VALUE 0.
        01 WS-P2     PIC P9 VALUE 0.
        PROCEDURE DIVISION.
            UNSTRING WS-TXT9 INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            STRING WS-TXT9 DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-PTR1 END-STRING.
            STRING WS-TXT9 DELIMITED BY SIZE INTO WS-GRP9 WITH POINTER WS-PTR1 END-STRING.
            UNSTRING WS-TXT20(12:) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(WS-START:WS-LEN) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            STRING WS-TXT9 DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-P1 END-STRING.
            UNSTRING WS-TXT9 DELIMITED BY "," INTO WS-DST
                COUNT IN WS-P1 WITH POINTER WS-P1 TALLYING IN WS-P1 END-UNSTRING.
            INSPECT WS-TXT9 TALLYING WS-P1 FOR CHARACTERS.
            INSPECT WS-TXT9 TALLYING WS-P2 FOR CHARACTERS.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("str_ptr_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertTrue(
        hasErrorContaining(badBag, "UNSTRING POINTER 'WS-PTR1' cannot hold source length + 1 (10)"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "STRING POINTER 'WS-PTR1' cannot hold receiver length + 1 (10)"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "UNSTRING POINTER 'WS-PTR1' cannot hold source length + 1 (21)"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "STRING POINTER 'WS-P1' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "UNSTRING COUNT IN 'WS-P1' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "UNSTRING POINTER 'WS-P1' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "UNSTRING TALLYING 'WS-P1' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT TALLYING counter 'WS-P1' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "INSPECT TALLYING counter 'WS-P2' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());

    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-PTR-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TXT9   PIC X(9) VALUE "123456789".
        01 WS-TXT20  PIC X(20) VALUE SPACES.
        01 WS-DST    PIC X(9).
        01 WS-PTR1   PIC 9 VALUE 1.
        01 WS-PTR2   PIC 99 VALUE 1.
        01 WS-PTRC5  PIC 9 COMP-5 VALUE 1.
        01 WS-START  PIC 99 VALUE 1.
        01 WS-CT     PIC 99 VALUE 0.
        01 WS-FRAC   PIC 9(5)V99 VALUE 0.
        01 WS-FLT    USAGE COMP-2 VALUE 0.
        PROCEDURE DIVISION.
            UNSTRING WS-TXT9 INTO WS-DST COUNT IN WS-CT WITH POINTER WS-PTR2 END-UNSTRING.
            STRING WS-TXT9 DELIMITED BY SIZE INTO WS-DST WITH POINTER WS-PTRC5 END-STRING.
            UNSTRING WS-TXT20(1:8) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(13:) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(WS-START:8) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            STRING "AB" DELIMITED BY SIZE INTO WS-TXT20(1:8) WITH POINTER WS-PTR1 END-STRING.
            STRING "ABCD" DELIMITED BY SIZE INTO WS-TXT20(1:2 ** 2) WITH POINTER WS-PTR1 END-STRING.
            UNSTRING WS-TXT20(1:2 ** 3) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(0 ** 0:2 ** 2) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(2 ** 3 + 5:) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            STRING "A" DELIMITED BY SIZE INTO WS-TXT20(1:(-1) ** 2) WITH POINTER WS-PTR1 END-STRING.
            INSPECT WS-TXT9 TALLYING WS-FRAC FOR ALL "1" WS-FLT FOR ALL "2".
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("str_ptr_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());

    String badPowSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-PTR-POW-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TXT20  PIC X(20) VALUE SPACES.
        01 WS-DST    PIC X(9).
        01 WS-PTR1   PIC 9 VALUE 1.
        01 WS-LEN    PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            STRING "A" DELIMITED BY SIZE INTO WS-TXT20(1:3 ** 2) WITH POINTER WS-PTR1 END-STRING.
            UNSTRING WS-TXT20(1:2 ** 100) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(1:2 ** (-1)) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(1:0 ** (-1)) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            UNSTRING WS-TXT20(1:2 ** WS-LEN) INTO WS-DST WITH POINTER WS-PTR1 END-UNSTRING.
            STOP RUN.
        """;
    DiagnosticBag badPowBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "str_ptr_pow_bad.cbl", badPowSrc, SourceFormat.FREE, badPowBag),
                badPowBag),
            badPowBag),
        badPowBag);
    assertEquals(
        1,
        badPowBag.errors().stream()
            .filter(d ->
                d.message()
                    .contains("STRING POINTER 'WS-PTR1' cannot hold receiver length + 1 (10)"))
            .count(),
        () -> "Errors: " + badPowBag.errors());
    assertEquals(
        4,
        badPowBag.errors().stream()
            .filter(d ->
                d.message()
                    .contains("UNSTRING POINTER 'WS-PTR1' cannot hold source length + 1 (21)"))
            .count(),
        () -> "Errors: " + badPowBag.errors());
  }

  @Test
  void resolvesQualifiedRawTransferPromotionWithoutPromotingUnrelatedWideComp() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. QUAL-PROMO-OK.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-RAW ASSIGN TO "fraw.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-RAW.
        01 F-REC.
           05 F-TXT PIC X(3).
        WORKING-STORAGE SECTION.
        01 NUM PIC 9(20) COMP VALUE 12345678901234567890.
        01 GRP.
           02 FILLER PIC X(3) VALUE "ABC".
        01 OUTER-G.
           02 NUM PIC 999.
        01 SRC1.
           02 SHARED-GRP.
              03 INSIDE-TXT PIC X.
        01 SRC2.
           02 SHARED-GRP PIC 9 VALUE 1.
        01 RAW-MOVE-DST PIC 999.
        01 RAW-READ-DST PIC 999.
        PROCEDURE DIVISION.
            MOVE GRP TO NUM OF OUTER-G.
            MOVE SHARED-GRP OF SRC2 TO NUM.
            READ F-RAW INTO NUM OF OUTER-G.
            MOVE GRP TO RAW-MOVE-DST.
            READ F-RAW INTO RAW-READ-DST.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    AnalyzedProgram okProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "qual_promo_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                    okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
    ResolvedDataItem wideComp = okProg.symbols().lookup("NUM").orElseThrow();
    assertEquals(StorageKind.PLAIN, wideComp.storageKind());
    assertEquals(JavaTypeKind.BIG_DECIMAL, wideComp.javaType());
    assertEquals(
        StorageKind.BUFFER, okProg.symbols().lookup("RAW-MOVE-DST").orElseThrow().storageKind());
    assertEquals(
        StorageKind.BUFFER, okProg.symbols().lookup("RAW-READ-DST").orElseThrow().storageKind());

    String ambigSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. QUAL-PROMO-AMBIG.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-RAW ASSIGN TO "fraw.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-RAW.
        01 F-REC.
           05 F-TXT PIC X(2).
        WORKING-STORAGE SECTION.
        01 NUM PIC 9(20) COMP VALUE 1.
        01 SRC1.
           02 SHARED-GRP.
              03 INSIDE-TXT PIC X.
           02 DUP PIC 99.
        01 SRC2.
           02 SHARED-GRP PIC 9 VALUE 1.
           02 DUP PIC 99.
        PROCEDURE DIVISION.
            MOVE SHARED-GRP TO NUM.
            READ F-RAW INTO DUP.
            STOP RUN.
        """;
    DiagnosticBag ambigBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "qual_promo_ambig.cbl", ambigSrc, SourceFormat.FREE, ambigBag),
                ambigBag),
            ambigBag),
        ambigBag);
    assertTrue(
        hasErrorContaining(ambigBag, "Ambiguous reference 'SHARED-GRP'"),
        () -> "Errors: " + ambigBag.errors());
    assertTrue(
        hasErrorContaining(ambigBag, "Ambiguous reference 'DUP'"),
        () -> "Errors: " + ambigBag.errors());
    assertFalse(
        hasErrorContaining(ambigBag, "in record buffer cannot exceed 18 digits"),
        () -> "Unexpected wide COMP buffer error: " + ambigBag.errors());
  }

  @Test
  void rejectsPScaledStringSendersAndDelimitersWhilePreservingValidOperands() {
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-P-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 P-TRAIL PIC 99P VALUE 120.
        01 P-SIGN PIC S99P VALUE -120.
        01 P-COMP PIC 99P COMP VALUE 120.
        01 P-LEAD PIC P99 VALUE .012.
        01 DST PIC X(10).
        PROCEDURE DIVISION.
            STRING P-TRAIL DELIMITED BY SIZE INTO DST END-STRING.
            STRING "ABC120DEF" DELIMITED BY P-TRAIL INTO DST END-STRING.
            STRING P-SIGN DELIMITED BY P-COMP INTO DST END-STRING.
            STRING P-LEAD DELIMITED BY SIZE INTO DST END-STRING.
            STRING "ABC" DELIMITED BY P-LEAD INTO DST END-STRING.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("str_p_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertEquals(6, badBag.errors().size(), () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "STRING operand 'P-TRAIL' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "STRING operand 'P-SIGN' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "STRING operand 'P-COMP' cannot use 'P' scaling"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(
            badBag,
            "STRING operand 'P-LEAD' must be alphanumeric, alphabetic, group, or integer numeric"),
        () -> "Errors: " + badBag.errors());

    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-P-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 S-TRAIL PIC S999 VALUE -123.
        01 S-LEAD PIC S999 SIGN LEADING VALUE -123.
        01 S-SEP PIC S999 SIGN LEADING SEPARATE VALUE -123.
        01 U-NUM PIC 999 VALUE 42.
        01 N-ED PIC ZZZ9 VALUE 42.
        01 C-INT PIC 999 COMP VALUE 42.
        01 P-TRAIL PIC 99P VALUE 120.
        01 DST PIC X(20).
        PROCEDURE DIVISION.
            STRING S-TRAIL S-LEAD S-SEP U-NUM N-ED C-INT P-TRAIL(1:2)
                DELIMITED BY S-TRAIL INTO DST END-STRING.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("str_p_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
  }

  @Test
  void promotesBufferedBinaryTrailingPItemsToBigDecimalWhenScaledNativeRangeExceedsLong() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BUF-BIN-P-TYPES.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP-8.
           02 RAW-8 PIC 9(18) COMP VALUE 0.
        01 OVR-8-U REDEFINES GRP-8 PIC 9(17)P BINARY.
        01 OVR-8-S REDEFINES GRP-8 PIC S9(17)P COMP.
        01 GRP-4.
           02 RAW-4 PIC 9(9) COMP VALUE 0.
        01 OVR-4-BIG REDEFINES GRP-4 PIC 9(5)P(13) BINARY.
        01 OVR-4-S10 REDEFINES GRP-4 PIC S9(5)P(10) COMP-4.
        01 OVR-4-FIT REDEFINES GRP-4 PIC 9(5)P(9) BINARY.
        01 GRP-2.
           02 RAW-2 PIC 9(4) COMP VALUE 0.
        01 OVR-2-BIG REDEFINES GRP-2 PIC 9P(16) BINARY.
        01 OVR-2-FIT REDEFINES GRP-2 PIC 9(4)P(14) BINARY.
        01 PLAIN-8-P PIC 9(17)P BINARY VALUE 0.
        01 PLAIN-2-P PIC 9P(16) BINARY VALUE 0.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram prog =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "buf_bin_p_types.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    SymbolTable syms = prog.symbols();
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("OVR-8-U").orElseThrow().javaType());
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("OVR-8-S").orElseThrow().javaType());
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("OVR-4-BIG").orElseThrow().javaType());
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("OVR-4-S10").orElseThrow().javaType());
    assertEquals(JavaTypeKind.LONG, syms.lookup("OVR-4-FIT").orElseThrow().javaType());
    assertEquals(JavaTypeKind.BIG_DECIMAL, syms.lookup("OVR-2-BIG").orElseThrow().javaType());
    assertEquals(JavaTypeKind.LONG, syms.lookup("OVR-2-FIT").orElseThrow().javaType());
    assertEquals(JavaTypeKind.LONG, syms.lookup("PLAIN-8-P").orElseThrow().javaType());
    assertEquals(JavaTypeKind.LONG, syms.lookup("PLAIN-2-P").orElseThrow().javaType());
  }

  @Test
  void initializeReplacingGroupSenderRules() {
    String validCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-GRP-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC.
           05 PARTX PIC X(5) VALUE "12345".
        01 DEST.
           05 D-A PIC A(5).
           05 D-X PIC X(5).
           05 D-AE PIC XX/XX.
           05 D-N PIC 9(5).
           05 D-NE PIC ZZZZ9.
        PROCEDURE DIVISION.
            INITIALIZE DEST REPLACING
                ALPHABETIC BY SRC
                ALPHANUMERIC BY SRC
                ALPHANUMERIC-EDITED BY SRC
                NUMERIC BY SRC
                NUMERIC-EDITED BY SRC.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "init_grp_ok.cbl", validCobol, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());

    String invalidCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-GRP-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC.
           05 PARTX PIC X(5) VALUE "12345".
        01 ELEM-X PIC X(5) VALUE "12345".
        01 ELEM-AE PIC XX/XX VALUE "12/34".
        01 DEST.
           05 D-N PIC 9(5).
           05 D-NE PIC ZZZZ9.
        PROCEDURE DIVISION.
            INITIALIZE DEST REPLACING NUMERIC BY SRC(1:3).
            INITIALIZE DEST REPLACING NUMERIC-EDITED BY SRC(1:3).
            INITIALIZE DEST REPLACING NUMERIC BY ELEM-X.
            INITIALIZE DEST REPLACING NUMERIC-EDITED BY ELEM-AE.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "init_grp_bad.cbl", invalidCobol, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertEquals(4, badBag.errors().size(), () -> "Errors: " + badBag.errors());
    assertTrue(hasErrorContaining(badBag, "cannot use reference-modified item 'SRC'"));
    assertTrue(hasErrorContaining(badBag, "requires a numeric operand, found 'ELEM-X'"));
    assertTrue(hasErrorContaining(badBag, "requires a numeric operand, found 'ELEM-AE'"));

    String promoCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-GRP-PROMO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC.
           05 ORIG PIC 9(18) COMP VALUE 999999999999999999.
        01 NUM-PROMO PIC 9(17)P BINARY VALUE 0.
        01 NUM-PLAIN PIC 9(17)P BINARY VALUE 0.
        01 NUM-LIT PIC 9(17)P BINARY VALUE 0.
        01 NUM-ALPHA PIC 9(17)P BINARY VALUE 0.
        01 DUP PIC 9(17)P BINARY VALUE 0.
        01 OTHER-GRP.
           05 DUP PIC 9(17)P BINARY VALUE 0.
        PROCEDURE DIVISION.
            INITIALIZE NUM-PROMO REPLACING NUMERIC BY SRC.
            INITIALIZE NUM-PLAIN.
            INITIALIZE NUM-LIT REPLACING NUMERIC BY 1.
            INITIALIZE NUM-ALPHA REPLACING ALPHANUMERIC BY SRC.
            INITIALIZE DUP OF OTHER-GRP REPLACING NUMERIC BY SRC.
            STOP RUN.
        """;
    DiagnosticBag promoBag = new DiagnosticBag();
    AnalyzedProgram promoProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "init_grp_promo.cbl", promoCobol, SourceFormat.FREE, promoBag),
                    promoBag),
                promoBag),
            promoBag);
    assertFalse(promoBag.hasErrors(), () -> "Unexpected errors: " + promoBag.errors());
    SymbolTable syms = promoProg.symbols();
    ResolvedDataItem numPromo = syms.lookup("NUM-PROMO").orElseThrow();
    assertTrue(numPromo.isBufferBacked());
    assertEquals(JavaTypeKind.BIG_DECIMAL, numPromo.javaType());
    for (String plainName : List.of("NUM-PLAIN", "NUM-LIT", "NUM-ALPHA")) {
      ResolvedDataItem item = syms.lookup(plainName).orElseThrow();
      assertFalse(item.isBufferBacked(), plainName + " should stay plain");
      assertEquals(JavaTypeKind.LONG, item.javaType(), plainName + " should stay LONG");
    }
    ResolvedDataItem standaloneDup =
        syms.rootItems().stream()
            .filter(i -> i.cobolName().equals("DUP"))
            .findFirst()
            .orElseThrow();
    assertFalse(standaloneDup.isBufferBacked(), "unrelated same-name standalone DUP");
    assertEquals(JavaTypeKind.LONG, standaloneDup.javaType());
  }

  @Test
  void validatesSpecialNamesAlphabetAndProgramCollatingSequence() {
    String validSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COL-VALID.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS REV-ALPHA.
        SPECIAL-NAMES.
            ALPHABET REV-ALPHA IS "Z" THRU "A" "0" ALSO "1" 33.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag validBag = new DiagnosticBag();
    AnalyzedProgram validProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "col_valid.cbl", validSrc, SourceFormat.FREE, validBag),
                    validBag),
                validBag),
            validBag);
    assertFalse(validBag.hasErrors(), () -> "Errors: " + validBag.errors());
    assertNotNull(validProg.resolvedCollatingAlphabet());
    assertEquals("REV-ALPHA", validProg.resolvedCollatingAlphabet().name());

    String invalidSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COL-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS MISSING-ALPHA.
        SPECIAL-NAMES.
            ALPHABET DUP-A IS STANDARD-1
            ALPHABET DUP-A IS EBCDIC
            ALPHABET BAD-CUSTOM IS "A" ALSO "AB" "A" 0 257 "X" THRU 100.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("col_bad.cbl", invalidSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertTrue(badBag.hasErrors());
    String errs = badBag.errors().toString();
    assertTrue(errs.contains("MISSING-ALPHA"), errs);
    assertTrue(errs.contains("Duplicate ALPHABET"), errs);
    assertTrue(errs.contains("single character"), errs);
    assertTrue(errs.contains("between 1 and 256"), errs);
    assertTrue(errs.contains("both be literals or both be ordinals"), errs);

    // Interior THRU duplicates invalid in all encodings -> compile-time ERROR.
    for (String badSeq : new String[] {"\"Z\" THRU \"A\", \"X\"", "\"A\" THRU \"C\", \"B\""}) {
      String dupSrc =
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. COL-DUP.
          ENVIRONMENT DIVISION.
          CONFIGURATION SECTION.
          SPECIAL-NAMES.
              ALPHABET BAD-SEQ IS %s.
          PROCEDURE DIVISION.
              STOP RUN.
          """
              .formatted(badSeq);
      DiagnosticBag dupBag = new DiagnosticBag();
      SemanticAnalyzer.analyze(
          Parser.parse(
              Lexer.tokenize(
                  SourcePreprocessor.preprocess("col_dup.cbl", dupSrc, SourceFormat.FREE, dupBag),
                  dupBag),
              dupBag),
          dupBag);
      assertTrue(dupBag.hasErrors(), () -> "Expected error for " + badSeq);
      assertTrue(
          dupBag.errors().toString().contains("Invalid ALPHABET 'BAD-SEQ'"),
          () -> dupBag.errors().toString());
    }

    // Ordinal/char collision invalid only under ASCII -> compile-time WARNING naming ascii.
    String warnSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COL-WARN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SPECIAL-NAMES.
            ALPHABET ORD-COLLIDE IS 66, "A".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag warnBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("col_warn.cbl", warnSrc, SourceFormat.FREE, warnBag),
                warnBag),
            warnBag),
        warnBag);
    assertFalse(warnBag.hasErrors(), () -> "Unexpected errors: " + warnBag.errors());
    assertTrue(warnBag.hasWarnings(), () -> "Expected warning for 66, \"A\"");
    assertTrue(
        warnBag.warnings().toString().contains("ascii"), () -> warnBag.warnings().toString());
  }

  @Test
  void validatesLinkageValueWarningUsingReturningAndOmitted() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LK-WARN.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-FLAG PIC X VALUE "Y".
           88 IS-YES VALUE "Y".
        01 LK-RET  PIC 9(4).
        PROCEDURE DIVISION USING LK-FLAG RETURNING LK-RET.
            IF LK-FLAG IS NOT OMITTED AND IS-YES
                MOVE 1 TO LK-RET
            END-IF.
            EXIT PROGRAM.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("lk_warn.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
    assertTrue(okBag.hasWarnings(), () -> "Expected warning for VALUE on LINKAGE item");
    assertTrue(okBag.warnings().toString().contains("LK-FLAG"), () -> okBag.warnings().toString());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LK-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X.
        LINKAGE SECTION.
        01 LK-A PIC 9(4).
        01 LK-B REDEFINES LK-A PIC X(4).
        01 LK-GRP.
           05 LK-SUB PIC X.
        PROCEDURE DIVISION USING WS-X LK-B LK-SUB LK-A RETURNING LK-A.
            IF WS-X IS OMITTED
                DISPLAY "NO"
            END-IF.
            EXIT PROGRAM.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("lk_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    String errs = badBag.errors().toString();
    assertTrue(errs.contains("LINKAGE SECTION"), () -> errs);
    assertTrue(errs.contains("REDEFINES"), () -> errs);
    assertTrue(errs.contains("level 01 or 77"), () -> errs);
    assertTrue(errs.contains("must not also appear in USING"), () -> errs);
    assertTrue(errs.contains("IS OMITTED requires a level 01 or 77 LINKAGE SECTION"), () -> errs);

    String badCallSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALL-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-IX USAGE INDEX.
        01 WS-STR PIC X(8) VALUE "ABCDEFGH".
        LINKAGE SECTION.
        01 LK-FLAG PIC X.
           88 IS-YES VALUE "Y".
        01 LK-TAB.
           05 LK-EL PIC X OCCURS 3 TIMES.
        PROCEDURE DIVISION USING LK-FLAG LK-TAB.
            IF IS-YES IS OMITTED
                DISPLAY "BAD"
            END-IF.
            IF LK-FLAG(1:1) IS OMITTED
                DISPLAY "BAD"
            END-IF.
            IF LK-TAB(1) IS OMITTED
                DISPLAY "BAD"
            END-IF.
            CALL "SUB" USING BY CONTENT OMITTED.
            CALL "SUB" USING BY REFERENCE WS-IX.
            CALL "SUB" RETURNING WS-IX.
            CALL "SUB" RETURNING WS-STR(1:4).
            EXIT PROGRAM.
        """;
    DiagnosticBag callBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "call_bad.cbl", badCallSrc, SourceFormat.FREE, callBag),
                callBag),
            callBag),
        callBag);
    String callErrs = callBag.errors().toString();
    assertTrue(
        callErrs.contains(
            "IS OMITTED requires a level 01 or 77 LINKAGE SECTION parameter, not 'IS-YES'"),
        () -> callErrs);
    assertTrue(
        callErrs.contains(
            "Reference modification is not allowed in IS OMITTED condition for 'LK-FLAG'"),
        () -> callErrs);
    assertTrue(
        callErrs.contains("Subscripts are not allowed in IS OMITTED condition for 'LK-TAB'"),
        () -> callErrs);
    assertFalse(callErrs.contains("OMITTED cannot be passed BY CONTENT"), () -> callErrs);
    assertTrue(
        callErrs.contains("USAGE INDEX item 'WS-IX' cannot be passed BY REFERENCE"),
        () -> callErrs);
    assertTrue(
        callErrs.contains("USAGE INDEX item 'WS-IX' cannot be used as CALL RETURNING target"),
        () -> callErrs);
    assertTrue(
        callErrs.contains(
            "Reference-modified item 'WS-STR' cannot be used as CALL RETURNING target"),
        () -> callErrs);
  }

  @Test
  void validatesNestedVisibilityStaticCallSignaturesAndGlobalPlacements() {
    String visibilitySrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TOP-VIS.
        PROCEDURE DIVISION.
            CALL "GRAND-ONLY".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SIB-A.
        PROCEDURE DIVISION.
            CALL "SIB-B".
            CALL "TOP-VIS".
            CANCEL "TOP-VIS".
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. GRAND-ONLY.
        PROCEDURE DIVISION.
            CALL "SIB-A".
            EXIT PROGRAM.
        END PROGRAM GRAND-ONLY.
        END PROGRAM SIB-A.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SIB-B.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM SIB-B.
        END PROGRAM TOP-VIS.
        """;
    DiagnosticBag visBag = new DiagnosticBag();
    CompilationUnit visUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("vis.cbl", visibilitySrc, SourceFormat.FREE, visBag),
                visBag),
            visBag);
    SemanticAnalyzer.analyzeCompilationUnit(visUnit, visBag, List.of(), "", null, 0);
    String visErrs = visBag.errors().toString();
    String visWarns = visBag.warnings().toString();
    assertTrue(visWarns.contains("Nested program 'GRAND-ONLY' is not visible"), () -> visWarns);
    assertTrue(visWarns.contains("Nested program 'SIB-B' is not visible"), () -> visWarns);
    assertFalse(visErrs.contains("Nested program 'GRAND-ONLY' is not visible"), () -> visErrs);
    assertFalse(visErrs.contains("Nested program 'SIB-B' is not visible"), () -> visErrs);
    assertTrue(visErrs.contains("cannot CALL enclosing program 'TOP-VIS'"), () -> visErrs);
    assertTrue(visErrs.contains("cannot CANCEL enclosing program 'TOP-VIS'"), () -> visErrs);
    assertTrue(visErrs.contains("cannot CALL enclosing program 'SIB-A'"), () -> visErrs);

    String badGlobalSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-GLOB.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT GF ASSIGN TO "gf.dat".
        DATA DIVISION.
        FILE SECTION.
        FD GF.
        01 G-FD-REC PIC X(4) IS GLOBAL.
        WORKING-STORAGE SECTION.
        01 WS-GRP.
           05 WS-SUB PIC X(4) IS GLOBAL.
        77 WS-77 PIC X(4) IS GLOBAL.
        01 WS-BASE PIC X(4).
        01 WS-RED REDEFINES WS-BASE PIC X(4) IS GLOBAL.
        LOCAL-STORAGE SECTION.
        01 LS-G PIC X(4) IS GLOBAL.
        LINKAGE SECTION.
        01 LK-G PIC X(4) IS GLOBAL.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag globBag = new DiagnosticBag();
    CompilationUnit globUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "bad_glob.cbl", badGlobalSrc, SourceFormat.FREE, globBag),
                globBag),
            globBag);
    SemanticAnalyzer.analyzeCompilationUnit(globUnit, globBag, List.of(), "", null, 0);
    String globErrs = globBag.errors().toString();
    assertTrue(globErrs.contains("IS GLOBAL is not allowed on FILE SECTION"), () -> globErrs);
    assertTrue(globErrs.contains("not level 05"), () -> globErrs);
    assertTrue(globErrs.contains("not level 77"), () -> globErrs);
    assertTrue(globErrs.contains("REDEFINES entry"), () -> globErrs);
    assertTrue(globErrs.contains("LOCAL_STORAGE"), () -> globErrs);
    assertTrue(globErrs.contains("LINKAGE"), () -> globErrs);

    String badCallSigSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-B.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(4) VALUE "ABCD".
        PROCEDURE DIVISION.
            CALL "CALLEE-B" USING WS-X WS-X.
            CALL "CALLEE-B" USING BY VALUE OMITTED.
            CALL "CALLEE-B" USING BY VALUE WS-X RETURNING WS-X.
            STOP RUN.
        END PROGRAM CALLER-B.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLEE-B.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        PROCEDURE DIVISION USING LK-A.
            EXIT PROGRAM.
        END PROGRAM CALLEE-B.
        """;
    DiagnosticBag sigBag = new DiagnosticBag();
    CompilationUnit sigUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "bad_sig.cbl", badCallSigSrc, SourceFormat.FREE, sigBag),
                sigBag),
            sigBag);
    SemanticAnalyzer.analyzeCompilationUnit(sigUnit, sigBag, List.of(), "", null, 0);
    String sigErrs = sigBag.errors().toString();
    assertTrue(sigErrs.contains("passed 2 argument(s)"), () -> sigErrs);
    assertTrue(sigErrs.contains("BY VALUE to BY REFERENCE"), () -> sigErrs);
    assertTrue(sigErrs.contains("does not declare PROCEDURE DIVISION RETURNING"), () -> sigErrs);

    // NamingUtil collision guards for nested classes, view classes, and view methods.
    assertEquals(
        "PayReqView2",
        NamingUtil.resolveUniqueViewClassName("PAY-REQ", java.util.Set.of("PayReqView")));
    assertEquals(
        "Child2", NamingUtil.resolveUniqueNestedClassName("CHILD", java.util.Set.of("Child")));
    assertEquals(
        "getBytes2",
        NamingUtil.resolveUniqueViewMethodName("get", "BYTES", java.util.Set.of("getBytes")));
  }

  @Test
  void phase4ReviewSemanticRegressions() {
    // 1. IS OMITTED rejects non-USING LINKAGE items and BY VALUE parameters (incl. OBJECT REF).
    String badOmitted =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-OMIT.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-UNUSED PIC X(4).
        01 LK-VAL PIC 9(4).
        01 LK-OBJ-VAL USAGE OBJECT REFERENCE.
        PROCEDURE DIVISION USING BY VALUE LK-VAL LK-OBJ-VAL.
            IF LK-UNUSED IS OMITTED
                CONTINUE
            END-IF.
            IF LK-VAL IS OMITTED
                CONTINUE
            END-IF.
            IF LK-OBJ-VAL IS OMITTED
                CONTINUE
            END-IF.
            GOBACK.
        """;
    DiagnosticBag omitBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "bad_omit.cbl", badOmitted, SourceFormat.FREE, omitBag),
                omitBag),
            omitBag),
        omitBag);
    String omitErrs = omitBag.errors().toString();
    assertTrue(omitErrs.contains("not declared in PROCEDURE DIVISION USING"), () -> omitErrs);
    assertTrue(omitErrs.contains("BY VALUE parameter 'LK-VAL'"), () -> omitErrs);
    assertTrue(omitErrs.contains("BY VALUE parameter 'LK-OBJ-VAL'"), () -> omitErrs);

    // 2. CALL ... USING BY REFERENCE RETURN-CODE yields a clean semantic error.
    String badRcCall =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-RC.
        PROCEDURE DIVISION.
            CALL "SUB" USING BY REFERENCE RETURN-CODE.
            STOP RUN.
        """;
    DiagnosticBag rcBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("bad_rc.cbl", badRcCall, SourceFormat.FREE, rcBag),
                rcBag),
            rcBag),
        rcBag);
    assertTrue(
        rcBag.errors().toString().contains("RETURN-CODE cannot be passed BY REFERENCE"),
        () -> rcBag.errors().toString());

    // 3. CUSTOM alphabet inverted level-88 range involving HIGH-VALUE THRU LOW-VALUE is rejected.
    String badCustomRange =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-CUSTOM-RANGE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS REV.
        SPECIAL-NAMES.
            ALPHABET REV IS "Z" THRU "A".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CH PIC X VALUE "A".
           88 INV-RANGE VALUE HIGH-VALUE THRU LOW-VALUE.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag rangeBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "bad_custom_range.cbl", badCustomRange, SourceFormat.FREE, rangeBag),
                rangeBag),
            rangeBag),
        rangeBag);
    assertTrue(rangeBag.hasErrors(), "Expected inverted HIGH-VALUE THRU LOW-VALUE error");

    // 4. OffsetExpr.of(tableItem).isConstant() is false when elements contain an inner ODO.
    String nestedOdo =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NESTED-ODO-OFF.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 CNT PIC 9 VALUE 2.
           05 OUTER-TBL OCCURS 3 TIMES.
              10 INNER-TBL PIC X OCCURS 1 TO 4 TIMES DEPENDING ON CNT.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag odoBag = new DiagnosticBag();
    AnalyzedProgram odoProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "nested_odo_off.cbl", nestedOdo, SourceFormat.FREE, odoBag),
                    odoBag),
                odoBag),
            odoBag);
    assertFalse(odoBag.hasErrors(), () -> odoBag.errors().toString());
    ResolvedDataItem outerTbl =
        odoProg.symbols().items().stream()
            .filter(i -> i.cobolName().equals("OUTER-TBL"))
            .findFirst()
            .orElseThrow();
    assertFalse(outerTbl.offsetExpr().isConstant());

    // 5. Nested program READ global-fd INTO local-item promotes local-item to BUFFER.
    String globalReadInto =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-GFD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT G-FILE ASSIGN TO "g.dat".
        DATA DIVISION.
        FILE SECTION.
        FD G-FILE IS GLOBAL
           RECORD IS VARYING IN SIZE FROM 2 TO 8 CHARACTERS.
        01 G-REC PIC X(8).
        PROCEDURE DIVISION.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER-GFD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 LOCAL-DEST PIC S9(9) COMP.
        PROCEDURE DIVISION.
            READ G-FILE INTO LOCAL-DEST
                AT END CONTINUE
            END-READ.
            EXIT PROGRAM.
        END PROGRAM INNER-GFD.
        END PROGRAM OUTER-GFD.
        """;
    DiagnosticBag gfdBag = new DiagnosticBag();
    CompilationUnit gfdUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "global_fd.cbl", globalReadInto, SourceFormat.FREE, gfdBag),
                gfdBag),
            gfdBag);
    List<AnalyzedProgram> gfdProgs =
        SemanticAnalyzer.analyzeCompilationUnit(gfdUnit, gfdBag, List.of(), "", null, 0);
    assertFalse(gfdBag.hasErrors(), () -> gfdBag.errors().toString());
    AnalyzedProgram innerProg = gfdProgs.getFirst().nestedPrograms().getFirst();
    ResolvedDataItem localDest =
        innerProg.symbols().items().stream()
            .filter(i -> i.cobolName().equals("LOCAL-DEST"))
            .findFirst()
            .orElseThrow();
    assertTrue(localDest.isBufferBacked(), "Expected LOCAL-DEST to be promoted to BUFFER");
  }

  @Test
  void emptyAlphabetThruLiteralWithLevel88DoesNotCrash() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-ALPHA-THRU.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. JVM PROGRAM COLLATING SEQUENCE IS BAD-ALPHA.
        SPECIAL-NAMES.
            ALPHABET BAD-ALPHA IS "" THRU "Z".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CH PIC X.
           88 IS-OK VALUE "A" THRU "Z".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("bad_alpha.cbl", src, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertTrue(bag.hasErrors());
    assertTrue(
        bag.errors().stream().noneMatch(d -> d.message().contains("does not match any ALPHABET")),
        () -> bag.errors().toString());
  }

  @Test
  void staticCallRejectsByReferenceToByValueButAllowsByContentToByValue() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-MODE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC 9(4) VALUE 5.
        PROCEDURE DIVISION.
            CALL "CALLEE-VAL" USING BY REFERENCE WS-X.
            CALL "CALLEE-VAL" USING BY CONTENT WS-X.
            STOP RUN.
        END PROGRAM CALLER-MODE.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLEE-VAL.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-X PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-X.
            GOBACK.
        END PROGRAM CALLEE-VAL.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("call_mode.cbl", src, SourceFormat.FREE, bag), bag),
            bag);
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertTrue(
        hasErrorContaining(bag, "passed BY REFERENCE to BY VALUE parameter 'LK-X'"),
        () -> bag.errors().toString());
    assertTrue(
        bag.errors().stream().noneMatch(d -> d.message().contains("BY CONTENT")),
        () -> bag.errors().toString());
  }

  @Test
  void nonVisibleNestedCallDoesNotFallThroughToTopLevelSignatureCheck() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TOP-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(4).
        PROCEDURE DIVISION.
            CALL "GRAND" USING WS-A.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MID.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GRAND.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        PROCEDURE DIVISION USING LK-A.
            EXIT PROGRAM.
        END PROGRAM GRAND.
        END PROGRAM MID.
        END PROGRAM TOP-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GRAND.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 PIC X(4).
        01 LK-2 PIC X(4).
        PROCEDURE DIVISION USING LK-1 LK-2.
            GOBACK.
        END PROGRAM GRAND.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("nested_shadow.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertTrue(bag.warnings().toString().contains("not visible"), () -> bag.warnings().toString());
    assertTrue(
        hasErrorContaining(bag, "declares 2 USING parameter"),
        () -> "Expected external top-level signature check: " + bag.errors());
  }

  @Test
  void odoDependingOnRejectsPScaledNumericObjects() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-PSCALED.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 99P VALUE 10.
        01 WS-GRP.
           05 WS-TBL PIC X(2) OCCURS 0 TO 10 DEPENDING ON WS-CNT.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("odo_pscaled.cbl", src, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertTrue(
        hasErrorContaining(bag, "must be an unscaled integer numeric data item"),
        () -> bag.errors().toString());
  }

  @Test
  void procedureDivisionUsingAndReturningRejectConditionAndIndexNames() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-USING-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-FLAG PIC X.
           88 LK-YES VALUE "Y".
        01 LK-TAB.
           05 LK-ARR PIC X(2) OCCURS 2 TIMES INDEXED BY LK-IDX.
        PROCEDURE DIVISION USING LK-YES LK-IDX RETURNING LK-YES.
            EXIT PROGRAM.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("bad_using_ret.cbl", src, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertEquals(3, bag.errors().size(), () -> bag.errors().toString());
    assertTrue(
        bag.errors().stream()
            .allMatch(d -> d.message().contains("must be a data item, not a condition or index")),
        () -> bag.errors().toString());
    assertTrue(analyzed.resolvedUsingParams().isEmpty());
    assertEquals(null, analyzed.resolvedReturningItem());
  }

  @Test
  void searchOnGlobalTableResolvesTableIndexDespiteChildShadowing() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-PARENT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-REC IS GLOBAL.
           05 G-TBL OCCURS 3 TIMES INDEXED BY G-IDX.
              10 G-VAL PIC X(4).
        PROCEDURE DIVISION.
            CALL "CHILD-VAR-SHADOW".
            CALL "CHILD-IDX-SHADOW".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-VAR-SHADOW.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-IDX PIC 9(4) VALUE 1.
        01 WS-I PIC 9(4) VALUE 1.
        PROCEDURE DIVISION.
            SEARCH G-TBL VARYING WS-I
                AT END DISPLAY "NONE"
                WHEN G-VAL(WS-I) = "AA" DISPLAY "HIT"
            END-SEARCH.
            EXIT PROGRAM.
        END PROGRAM CHILD-VAR-SHADOW.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-IDX-SHADOW.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 L-REC.
           05 L-TBL OCCURS 2 TIMES INDEXED BY G-IDX.
              10 L-VAL PIC X(4).
        PROCEDURE DIVISION.
            SEARCH G-TBL
                AT END DISPLAY "NONE"
                WHEN G-VAL(1) = "AA" DISPLAY "HIT"
            END-SEARCH.
            EXIT PROGRAM.
        END PROGRAM CHILD-IDX-SHADOW.
        END PROGRAM SEARCH-PARENT.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("search_shadow.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    AnalyzedProgram parent = analyzed.getFirst();
    ResolvedDataItem gTbl = parent.symbols().lookup("G-TBL").orElseThrow();

    AnalyzedProgram childVar = parent.nestedPrograms().get(0);
    dev.cblang.ast.SearchStmt s1 =
        assertInstanceOf(dev.cblang.ast.SearchStmt.class, childVar.ast().statements().getFirst());
    AnalyzedProgram.ResolvedSearch rs1 = childVar.resolvedSearch(s1);
    assertNotNull(rs1);
    assertSame(gTbl, rs1.primaryIndex().tableItem());
    assertEquals(1, childVar.symbols().ownerHops(rs1.primaryIndex()));

    AnalyzedProgram childIdx = parent.nestedPrograms().get(1);
    dev.cblang.ast.SearchStmt s2 =
        assertInstanceOf(dev.cblang.ast.SearchStmt.class, childIdx.ast().statements().getFirst());
    AnalyzedProgram.ResolvedSearch rs2 = childIdx.resolvedSearch(s2);
    assertNotNull(rs2);
    assertSame(gTbl, rs2.primaryIndex().tableItem());
    assertEquals(1, childIdx.symbols().ownerHops(rs2.primaryIndex()));
  }

  @Test
  void nestedProgramClassNamesAvoidAllEnclosingAncestorCollisions() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "FOO-BAR".
        PROCEDURE DIVISION.
            CALL "MID".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. MID.
        PROCEDURE DIVISION.
            CALL "FOO_BAR".
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. "FOO_BAR".
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM "FOO_BAR".
        END PROGRAM MID.
        END PROGRAM "FOO-BAR".
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("nested_clash.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    AnalyzedProgram top = analyzed.getFirst();
    AnalyzedProgram mid = top.nestedPrograms().getFirst();
    AnalyzedProgram grand = mid.nestedPrograms().getFirst();
    assertEquals("FooBar", top.javaClassName());
    assertNotEquals(top.javaClassName(), grand.javaClassName());
    assertEquals("FooBar2", grand.javaClassName());
  }

  @Test
  void globalAncestorGroupPromotionSkipsNonGlobalIntermediateShadow() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GP-PROG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-REC IS GLOBAL.
           05 G-A PIC X(4) VALUE "ABCD".
        PROCEDURE DIVISION.
            CALL "PAR-PROG".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. PAR-PROG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-REC PIC X(4) VALUE "1234".
        PROCEDURE DIVISION.
            CALL "CHD-PROG".
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHD-PROG.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NUM PIC 9(4).
        PROCEDURE DIVISION.
            MOVE G-REC TO WS-NUM.
            EXIT PROGRAM.
        END PROGRAM CHD-PROG.
        END PROGRAM PAR-PROG.
        END PROGRAM GP-PROG.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("global_promo.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    AnalyzedProgram child =
        analyzed.getFirst().nestedPrograms().getFirst().nestedPrograms().getFirst();
    ResolvedDataItem wsNum = child.symbols().lookup("WS-NUM").orElseThrow();
    assertEquals(StorageKind.BUFFER, wsNum.storageKind());
  }

  @Test
  void staticCallSignatureRejectsReturningObjectRefMismatch() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-NUM PIC 9(4).
        01 WS-OBJ USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION.
            CALL "SUB-NUM" RETURNING WS-OBJ.
            CALL "SUB-OBJ" RETURNING WS-NUM.
            STOP RUN.
        END PROGRAM CALLER-RET.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-NUM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-NUM PIC 9(4).
        PROCEDURE DIVISION RETURNING LK-NUM.
            GOBACK.
        END PROGRAM SUB-NUM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-OBJ.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OBJ USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION RETURNING LK-OBJ.
            GOBACK.
        END PROGRAM SUB-OBJ.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ret_obj_mismatch.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertTrue(
        hasErrorContaining(bag, "cannot be an OBJECT REFERENCE for non-object RETURNING item"),
        () -> bag.errors().toString());
    assertTrue(
        hasErrorContaining(bag, "must be an OBJECT REFERENCE to receive RETURNING item"),
        () -> bag.errors().toString());
  }

  @Test
  void fileClausesRejectInheritedGlobalFdItemsAndReturnCode() {
    String inheritedFdSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FD-PARENT.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT G-FILE ASSIGN TO "g.dat".
        DATA DIVISION.
        FILE SECTION.
        FD G-FILE IS GLOBAL.
        01 G-REC.
           05 G-STAT PIC XX.
           05 G-KEY PIC 9(4).
           05 G-LEN PIC 9(4).
           05 G-PATH PIC X(10).
        PROCEDURE DIVISION.
            CALL "FD-CHILD".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. FD-CHILD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT C-ASSIGN ASSIGN TO G-PATH.
            SELECT C-SEQ ASSIGN TO "c.dat"
                FILE STATUS IS G-STAT.
            SELECT C-REL ASSIGN TO "r.dat"
                ORGANIZATION IS RELATIVE
                ACCESS MODE IS DYNAMIC
                RELATIVE KEY IS G-KEY.
        DATA DIVISION.
        FILE SECTION.
        FD C-ASSIGN.
        01 C-AREC PIC X(10).
        FD C-SEQ
            RECORD IS VARYING FROM 1 TO 10 DEPENDING ON G-LEN.
        01 C-REC PIC X(10).
        FD C-REL.
        01 C-RREC PIC X(10).
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM FD-CHILD.
        END PROGRAM FD-PARENT.
        """;
    DiagnosticBag bag1 = new DiagnosticBag();
    CompilationUnit u1 =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "global_fd_clause.cbl", inheritedFdSrc, SourceFormat.FREE, bag1),
                bag1),
            bag1);
    SemanticAnalyzer.analyzeCompilationUnit(u1, bag1, List.of(), "", null, 0);
    assertTrue(
        hasErrorContaining(bag1, "ASSIGN TO data item 'G-PATH' must be defined in WORKING-STORAGE"),
        () -> bag1.errors().toString());
    assertTrue(
        hasErrorContaining(bag1, "FILE STATUS item 'G-STAT' must be defined in WORKING-STORAGE"),
        () -> bag1.errors().toString());
    assertTrue(
        hasErrorContaining(bag1, "RELATIVE KEY item 'G-KEY' must be defined in WORKING-STORAGE"),
        () -> bag1.errors().toString());
    assertTrue(
        hasErrorContaining(
            bag1, "RECORD VARYING DEPENDING ON item 'G-LEN' must be defined in WORKING-STORAGE"),
        () -> bag1.errors().toString());

    String retCodeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RC-DEP.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT S-FILE ASSIGN TO "s.dat".
        DATA DIVISION.
        FILE SECTION.
        FD S-FILE
            RECORD IS VARYING FROM 1 TO 10 DEPENDING ON RETURN-CODE.
        01 S-REC PIC X(10).
        WORKING-STORAGE SECTION.
        01 WS-GRP.
           05 WS-TBL PIC X(2) OCCURS 0 TO 5 DEPENDING ON RETURN-CODE.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag2 = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("rc_dep.cbl", retCodeSrc, SourceFormat.FREE, bag2),
                bag2),
            bag2),
        bag2);
    assertTrue(
        hasErrorContaining(
            bag2, "RECORD VARYING DEPENDING ON item cannot be special register RETURN-CODE"),
        () -> bag2.errors().toString());
    assertTrue(
        hasErrorContaining(
            bag2, "OCCURS DEPENDING ON object cannot be special register RETURN-CODE"),
        () -> bag2.errors().toString());
  }

  @Test
  void indexedKeysPrefixStartAndOccursKeysRejectOdoAndUsageIndexGroups() {
    String indexedSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-KEY-CHECK.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-IDX ASSIGN TO "f.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS FULL-KEY
                ALTERNATE RECORD KEY IS BAD-ALT-GRP.
        DATA DIVISION.
        FILE SECTION.
        FD F-IDX.
        01 REC-A.
           05 FULL-KEY PIC X(10).
           05 BAD-ALT-GRP.
              10 ALT-IDX USAGE INDEX.
              10 ALT-TXT PIC X(4).
        01 REC-B.
           05 ODO-PFX.
              10 PFX-CNT PIC 9.
              10 PFX-ARR OCCURS 0 TO 3 DEPENDING ON PFX-CNT PIC X(2).
           05 PFX-PAD PIC X(11).
        01 REC-C.
           05 IDX-PFX.
              10 IDX-SUB USAGE INDEX.
           05 IDX-PAD PIC X(14).
        PROCEDURE DIVISION.
            START F-IDX KEY >= ODO-PFX.
            START F-IDX KEY >= IDX-PFX.
            STOP RUN.
        """;
    DiagnosticBag bag1 = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "idx_key_check.cbl", indexedSrc, SourceFormat.FREE, bag1),
                bag1),
            bag1),
        bag1);
    assertTrue(
        hasErrorContaining(
            bag1, "ALTERNATE RECORD KEY group item 'BAD-ALT-GRP' cannot contain a USAGE INDEX"),
        () -> bag1.errors().toString());
    assertTrue(
        hasErrorContaining(
            bag1, "START KEY item 'ODO-PFX' is not a RECORD KEY, ALTERNATE RECORD KEY, or leading"),
        () -> bag1.errors().toString());
    assertTrue(
        hasErrorContaining(
            bag1, "START KEY item 'IDX-PFX' is not a RECORD KEY, ALTERNATE RECORD KEY, or leading"),
        () -> bag1.errors().toString());

    String occursKeySrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OCCURS-KEY-ODO.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9 VALUE 2.
        01 WS-REC.
           05 WS-TBL OCCURS 3 TIMES
              ASCENDING KEY IS K-GRP
              INDEXED BY K-I.
              10 K-GRP.
                 15 K-SUB OCCURS 0 TO 5 DEPENDING ON WS-CNT PIC X(2).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag2 = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "occurs_key_odo.cbl", occursKeySrc, SourceFormat.FREE, bag2),
                bag2),
            bag2),
        bag2);
    assertTrue(
        hasErrorContaining(bag2, "OCCURS KEY 'K-GRP' cannot contain a subordinate OCCURS clause"),
        () -> bag2.errors().toString());
  }

  @Test
  void nestedProgramsInheritConfigurationSectionAndAllowLocalOverrides() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CFG-OUTER.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            HOST PROGRAM COLLATING SEQUENCE IS REV-ALPHA.
        SPECIAL-NAMES.
            ALPHABET REV-ALPHA IS "Z" THRU "A".
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-O USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION.
            CALL "CFG-CHILD".
            CALL "CFG-OVERRIDE".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CFG-CHILD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 C-CH PIC X VALUE "M".
           88 IN-REV VALUE "Z" THRU "A".
        01 C-STR USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION.
            INVOKE J-STR "valueOf" USING 42 RETURNING C-STR.
            EXIT PROGRAM.
        END PROGRAM CFG-CHILD.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CFG-OVERRIDE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            HOST PROGRAM COLLATING SEQUENCE IS STD-ALPHA.
        SPECIAL-NAMES.
            ALPHABET STD-ALPHA IS STANDARD-1.
        REPOSITORY.
            CLASS J-STR IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 O-CH PIC X VALUE "M".
           88 IN-STD VALUE "A" THRU "Z".
        01 O-SB USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION.
            INVOKE J-STR "NEW" RETURNING O-SB.
            EXIT PROGRAM.
        END PROGRAM CFG-OVERRIDE.
        END PROGRAM CFG-OUTER.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("cfg_inherit.cbl", src, SourceFormat.FREE, bag), bag),
            bag);
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    AnalyzedProgram outer = analyzed.getFirst();
    AnalyzedProgram child = outer.nestedPrograms().get(0);
    AnalyzedProgram overrideChild = outer.nestedPrograms().get(1);
    assertNotNull(child.resolvedCollatingAlphabet());
    assertEquals("REV-ALPHA", child.resolvedCollatingAlphabet().name());
    assertTrue(child.resolvedClasses().containsKey("J-STR"));
    assertEquals("java.lang.String", child.resolvedClasses().get("J-STR").binaryName());
    assertNotNull(overrideChild.resolvedCollatingAlphabet());
    assertEquals("STD-ALPHA", overrideChild.resolvedCollatingAlphabet().name());
    assertEquals(
        "java.lang.StringBuilder", overrideChild.resolvedClasses().get("J-STR").binaryName());
  }

  @Test
  void nestedInteropShadowingAndCaseInsensitiveTypeDeduplication(@TempDir Path tempDir)
      throws Exception {
    Path helperDir = Files.createDirectories(tempDir.resolve("helper-cp"));
    dev.cblang.compiler.CompileResult compiled =
        JavaSourceCompiler.compile(
            List.of(
                new dev.cblang.codegen.GeneratedJava(
                    "",
                    "Helper",
                    """
                    public class Helper {
                      public static int val() { return 7; }
                    }
                    """)),
            helperDir,
            List.of());
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    // Unnamed-package Helper is shadowed by sibling/enclosing nested class Helper.
    String shadowSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-SH.
        PROCEDURE DIVISION.
            CALL "USER-CHILD".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM HELPER.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. USER-CHILD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS H-CLS IS "Helper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9.
        PROCEDURE DIVISION.
            INVOKE H-CLS "val" RETURNING WS-N.
            EXIT PROGRAM.
        END PROGRAM USER-CHILD.
        END PROGRAM OUTER-SH.
        """;
    DiagnosticBag shadowBag = new DiagnosticBag();
    CompilationUnit shadowUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "nested_shadow.cbl", shadowSrc, SourceFormat.FREE, shadowBag),
                shadowBag),
            shadowBag);
    SemanticAnalyzer.analyzeCompilationUnit(shadowUnit, shadowBag, List.of(helperDir), "", null, 0);
    assertTrue(
        hasErrorContaining(
            shadowBag, "unnamed-package type 'Helper' is shadowed by generated program class"),
        () -> shadowBag.errors().toString());

    // Case-insensitive .class deduplication for nested programs and RecordView classes.
    String caseSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CASE-OUTER.
        PROCEDURE DIVISION.
            CALL "FOO-BAR".
            CALL "FOOBAR".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. FOO-BAR.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM FOO-BAR.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. FOOBAR.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM FOOBAR.
        END PROGRAM CASE-OUTER.
        """;
    DiagnosticBag caseBag = new DiagnosticBag();
    CompilationUnit caseUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "case_nested.cbl", caseSrc, SourceFormat.FREE, caseBag),
                caseBag),
            caseBag);
    List<AnalyzedProgram> analyzedCase =
        SemanticAnalyzer.analyzeCompilationUnit(caseUnit, caseBag, List.of(), "", null, 0);
    assertFalse(caseBag.hasErrors(), () -> caseBag.errors().toString());
    List<AnalyzedProgram> kids = analyzedCase.getFirst().nestedPrograms();
    assertEquals("FooBar", kids.get(0).javaClassName());
    assertEquals("Foobar2", kids.get(1).javaClassName());
    assertEquals(
        "PayreqView2",
        NamingUtil.resolveUniqueViewClassName("PAYREQ", java.util.Set.of("PayReqView")));
  }

  @Test
  void level88GlobalUsageIndexOccursKeyAndSingleOmittedSubscriptDiagnostic() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS3-SEM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-FLAG PIC X VALUE "Y".
           88 IS-YES IS GLOBAL VALUE "Y".
        01 WS-REC.
           05 WS-TBL OCCURS 3 TIMES
              ASCENDING KEY IS K-GRP
              INDEXED BY K-I.
              10 K-GRP.
                 15 K-IDX USAGE INDEX.
                 15 K-TXT PIC X(2).
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        PROCEDURE DIVISION USING LK-A.
            IF LK-A(1) IS OMITTED
               DISPLAY "X"
            END-IF.
            GOBACK.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass3_sem.cbl", src, SourceFormat.FREE, bag), bag),
            bag),
        bag);
    assertTrue(
        hasErrorContaining(bag, "Level 88 condition name 'IS-YES' must not have a GLOBAL clause"),
        () -> bag.errors().toString());
    assertTrue(
        hasErrorContaining(bag, "OCCURS KEY group item 'K-GRP' cannot contain a USAGE INDEX item"),
        () -> bag.errors().toString());
    long omittedErrs = bag.errors().stream().filter(d -> d.message().contains("LK-A")).count();
    assertEquals(1, omittedErrs, () -> "Expected single diagnostic for LK-A(1): " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "Subscripts are not allowed in IS OMITTED condition for 'LK-A'"),
        () -> bag.errors().toString());
  }

  @Test
  void pass4SemanticOdoScopeAlphabetIndexedAndCallByContentChecks() {
    // 1. ODO scope (outer DATA DIVISION), GLOBAL subject -> non-GLOBAL object, FD 01 sibling
    //    overlap, mixed numeric/alpha ALSO, fractional START ref-mod, and RECORD VARYING < key.
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-P.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SPECIAL-NAMES.
            ALPHABET MIX-ALPHA IS 65 ALSO "B".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IDXF ASSIGN TO IDXF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS IK-KEY.
            SELECT VARF ASSIGN TO VARF
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS VK-KEY.
        DATA DIVISION.
        FILE SECTION.
        FD IDXF.
        01 REC-A.
           05 IK-KEY PIC X(4).
           05 OV-TBL PIC X(2) OCCURS 1 TO 4 DEPENDING ON OV-CNT.
        01 REC-B.
           05 FILLER PIC X(4).
           05 OV-CNT PIC 9.
        FD VARF RECORD IS VARYING FROM 2 TO 20 CHARACTERS.
        01 VREC.
           05 VK-KEY PIC X(6).
           05 VDATA  PIC X(14).
        WORKING-STORAGE SECTION.
        01 OUTER-CNT PIC 9 IS GLOBAL VALUE 2.
        01 LOCAL-CNT PIC 9 VALUE 2.
        01 G-REC IS GLOBAL.
           05 G-TBL PIC X(2) OCCURS 1 TO 4 DEPENDING ON LOCAL-CNT.
        01 WS-PACK PIC S9(4) COMP-3 VALUE 10.
        PROCEDURE DIVISION.
            START IDXF KEY = IK-KEY(1:2.5) END-START.
            CALL "VAL-TARGET" USING BY CONTENT WS-PACK.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER-P.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 IN-REC.
           05 IN-TBL PIC X(2) OCCURS 1 TO 3 DEPENDING ON OUTER-CNT.
        PROCEDURE DIVISION.
            GOBACK.
        END PROGRAM INNER-P.
        END PROGRAM OUTER-P.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. VAL-TARGET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC S9(4) COMP.
        PROCEDURE DIVISION USING BY VALUE LK-N.
            GOBACK.
        END PROGRAM VAL-TARGET.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass4_sem.cbl", badSrc, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected parse errors: " + bag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertTrue(hasErrorContaining(bag, "ALSO"), () -> "Expected mixed ALSO error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "overlap"),
        () -> "Expected FD 01 sibling ODO overlap error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "GLOBAL"),
        () -> "Expected GLOBAL subject / non-GLOBAL ODO object error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "same DATA DIVISION"),
        () -> "Expected same DATA DIVISION ODO error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "integer"),
        () -> "Expected fractional START ref-mod error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "BY VALUE"),
        () -> "Expected BY CONTENT mismatched numeric USAGE into BY VALUE error: " + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "RECORD IS VARYING"),
        () -> "Expected RECORD IS VARYING min < key end error: " + bag.errors());

    // 2. Valid RECORD IS VARYING on INDEXED when min >= key end, plus partial-encoding ALPHABET
    //    with level-88 THRU range (must not throw).
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS4-OK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS PARTIAL-A.
        SPECIAL-NAMES.
            ALPHABET PARTIAL-A IS 65 THRU 90.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT VAROK ASSIGN TO VAROK
                ORGANIZATION IS INDEXED
                ACCESS MODE IS SEQUENTIAL
                RECORD KEY IS OK-KEY.
        DATA DIVISION.
        FILE SECTION.
        FD VAROK RECORD IS VARYING FROM 8 TO 20 CHARACTERS.
        01 OKREC.
           05 OK-KEY PIC X(6).
           05 OK-DATA PIC X(14).
        WORKING-STORAGE SECTION.
        01 WS-CH PIC X VALUE "A".
           88 IS-AZ VALUE "A" THRU "Z".
        PROCEDURE DIVISION.
            OPEN EXTEND VAROK.
            CLOSE VAROK.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass4_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag),
        okBag);
    assertFalse(okBag.hasErrors(), () -> "Expected zero errors, got: " + okBag.errors());
  }

  @Test
  void pass5OdoEnvelopeAndIndexedMinLengthChecks() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS5-ODO.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO F1.
            SELECT F2 ASSIGN TO F2.
            SELECT F3 ASSIGN TO F3.
            SELECT F4 ASSIGN TO F4.
            SELECT IDXO ASSIGN TO IDXO
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS K-LONG.
            SELECT IDXO-OK ASSIGN TO IDXO-OK
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS K-SHORT.
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 R1-A.
           05 K1 PIC X(2).
           05 ARR1 PIC X(4) OCCURS 1 TO 5 DEPENDING ON CNT1.
        01 R1-B.
           05 FILLER PIC X(8).
           05 CNT1 PIC 9(2).
        FD F2.
        01 R2-A.
           05 A2-1 PIC X(4) OCCURS 0 TO 5 DEPENDING ON C2-1.
           05 A2-2 PIC X(4) OCCURS 1 TO 3 DEPENDING ON C2-2.
        01 R2-B.
           05 FILLER PIC X(4).
           05 C2-2 PIC 9(2).
        FD F3.
        01 R3-A.
           05 HDR3 PIC X(2).
           05 OUTER3 OCCURS 3.
              10 P3 PIC X(2).
              10 INNER3 PIC X(2) OCCURS 1 TO 3 DEPENDING ON C3.
        01 R3-B.
           05 FILLER PIC X(12).
           05 C3 PIC 9(2).
        FD F4.
        01 R4-A.
           05 HDR4 PIC X(2).
           05 OUTER4 OCCURS 2.
              10 INNER4 PIC X(2) OCCURS 1 TO 3 DEPENDING ON C4.
        01 R4-B.
           05 C4 PIC 9(2).
        FD IDXO.
        01 REC-ODO.
           05 R-HDR PIC X(4).
           05 R-ARR PIC X(2) OCCURS 1 TO 5 DEPENDING ON WS-N.
        01 REC-FIXED.
           05 K-LONG PIC X(10).
           05 F-PAD PIC X(4).
        FD IDXO-OK.
        01 REC-ODO-OK.
           05 OK-HDR PIC X(4).
           05 OK-ARR PIC X(2) OCCURS 1 TO 5 DEPENDING ON WS-N.
        01 REC-FIXED-OK.
           05 K-SHORT PIC X(6).
           05 OK-PAD PIC X(8).
        WORKING-STORAGE SECTION.
        01 C2-1 PIC 9 VALUE 2.
        01 WS-N PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass5_odo.cbl", src, SourceFormat.FREE, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected parse errors: " + bag.errors());
    SemanticAnalyzer.analyze(prog, bag);
    assertTrue(
        bag.errors().stream()
            .anyMatch(d -> d.message().contains("CNT1") && d.message().contains("overlap")),
        () -> "Expected occurrence 2..maxTimes overlap error for CNT1: " + bag.errors());
    assertTrue(
        bag.errors().stream()
            .anyMatch(d -> d.message().contains("C2-2") && d.message().contains("overlap")),
        () -> "Expected variably located lower offset overlap error for C2-2: " + bag.errors());
    assertTrue(
        bag.errors().stream()
            .anyMatch(d -> d.message().contains("C3") && d.message().contains("overlap")),
        () -> "Expected outer OCCURS repetition overlap error for C3: " + bag.errors());
    assertTrue(
        bag.errors().stream().noneMatch(d -> d.message().contains("C4")),
        () -> "Expected no overlap error for non-overlapping C4: " + bag.errors());
    assertTrue(
        bag.errors().stream()
            .anyMatch(d ->
                d.message().contains("K-LONG")
                    && d.message().contains("extends beyond shortest 01 record length (6)")),
        () -> "Expected min01LenForKeys ODO error for K-LONG: " + bag.errors());
    assertTrue(
        bag.errors().stream().noneMatch(d -> d.message().contains("K-SHORT")),
        () -> "Expected no key length error for K-SHORT: " + bag.errors());
  }

  @Test
  void pass5CallByContentToByValueChecks() {
    String callees =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-BIN.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-B PIC S9(4) COMP.
        PROCEDURE DIVISION USING BY VALUE LK-B.
            GOBACK.
        END PROGRAM CAL-BIN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-PD.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-P PIC S9(5)V99 COMP-3.
        PROCEDURE DIVISION USING BY VALUE LK-P.
            GOBACK.
        END PROGRAM CAL-PD.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-ST.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-ST PIC S9(4) SIGN TRAILING.
        PROCEDURE DIVISION USING BY VALUE LK-ST.
            GOBACK.
        END PROGRAM CAL-ST.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-TS.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-TS PIC S9(4) SIGN TRAILING SEPARATE.
        PROCEDURE DIVISION USING BY VALUE LK-TS.
            GOBACK.
        END PROGRAM CAL-TS.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-NUM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-N.
            GOBACK.
        END PROGRAM CAL-NUM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CAL-B4.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-B4 PIC S9(9) COMP.
        PROCEDURE DIVISION USING BY VALUE LK-B4.
            GOBACK.
        END PROGRAM CAL-B4.
        """;

    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BINARY PIC S9(4) BINARY VALUE 1.
        01 WS-COMP4 PIC S9(4) COMP-4 VALUE 2.
        01 WS-PACKED PIC S9(5)V99 PACKED-DECIMAL VALUE 3.50.
        01 WS-DEF-SIGN PIC S9(4) VALUE -4.
        PROCEDURE DIVISION.
            CALL "CAL-BIN" USING BY CONTENT WS-BINARY.
            CALL "CAL-BIN" USING BY CONTENT WS-COMP4.
            CALL "CAL-PD" USING BY CONTENT WS-PACKED.
            CALL "CAL-ST" USING BY CONTENT WS-DEF-SIGN.
            STOP RUN.
        END PROGRAM CALLER-OK.
        """
            + callees;
    DiagnosticBag okBag = new DiagnosticBag();
    CompilationUnit okUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("call_syn_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected parse errors: " + okBag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(okUnit, okBag, List.of(), "", null, 0);
    assertFalse(okBag.hasErrors(), () -> "Expected USAGE synonyms to pass: " + okBag.errors());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-BAD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LEAD PIC S9(4) SIGN LEADING VALUE -1.
        01 WS-LEAD-SEP PIC S9(4) SIGN LEADING SEPARATE VALUE -2.
        01 WS-ALPHA PIC X(4) VALUE "1234".
        01 WS-NUM PIC 9(4) VALUE 1234.
        01 WS-IDX USAGE INDEX.
        PROCEDURE DIVISION.
            CALL "CAL-ST" USING BY CONTENT WS-LEAD.
            CALL "CAL-TS" USING BY CONTENT WS-LEAD-SEP.
            CALL "CAL-NUM" USING BY CONTENT WS-ALPHA.
            CALL "CAL-NUM" USING BY CONTENT "1234".
            CALL "CAL-NUM" USING BY CONTENT WS-NUM(1:4).
            CALL "CAL-B4" USING BY CONTENT WS-IDX.
            CALL "CAL-NUM" USING BY CONTENT SPACES.
            STOP RUN.
        END PROGRAM CALLER-BAD.
        """
            + callees;
    DiagnosticBag badBag = new DiagnosticBag();
    CompilationUnit badUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "call_syn_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag);
    assertFalse(badBag.hasErrors(), () -> "Unexpected parse errors: " + badBag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(badUnit, badBag, List.of(), "", null, 0);
    assertEquals(
        7,
        badBag.errors().size(),
        () -> "Expected 7 BY CONTENT->BY VALUE errors: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(d -> d.message().contains("CAL-ST") && d.message().contains("BY VALUE")),
        () -> badBag.errors().toString());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(d -> d.message().contains("CAL-TS") && d.message().contains("BY VALUE")),
        () -> badBag.errors().toString());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(d -> d.message().contains("WS-ALPHA") && d.message().contains("non-numeric")),
        () -> badBag.errors().toString());
    assertTrue(
        badBag.errors().stream().anyMatch(d -> d.message().contains("non-numeric literal")),
        () -> badBag.errors().toString());
    assertTrue(
        badBag.errors().stream().anyMatch(d -> d.message().contains("reference-modified")),
        () -> badBag.errors().toString());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(d -> d.message().contains("WS-IDX") && d.message().contains("non-numeric")),
        () -> badBag.errors().toString());
  }

  @Test
  void pass5CancelWarningConformanceAndAlphabetOrdinals() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TOP-C.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SPECIAL-NAMES.
            ALPHABET FULL-ORD IS 1 THRU 256.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 CNT PIC 9 VALUE 2.
        01 WS-REC.
           05 ODO-SUBJ PIC X(2) OCCURS 1 TO 3 DEPENDING ON CNT VALUE "AB".
           05 ODO-GRP OCCURS 1 TO 3 DEPENDING ON CNT.
              10 ODO-CHILD PIC X(2) VALUE "CD".
           05 VAR-TBL OCCURS 2.
              10 VAR-HDR PIC X(2) VALUE "EF".
              10 VAR-IN PIC X OCCURS 1 TO 3 DEPENDING ON CNT.
        PROCEDURE DIVISION.
            CANCEL "LEAF-C".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. MID-C.
        PROCEDURE DIVISION.
            CALL "LEAF-C".
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. LEAF-C.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM LEAF-C.
        END PROGRAM MID-C.
        END PROGRAM TOP-C.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    CompilationUnit okUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass5_warn.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected parse errors: " + okBag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(okUnit, okBag, List.of(), "", null, 0);
    assertFalse(okBag.hasErrors(), () -> "Expected warnings only, got errors: " + okBag.errors());
    AnalyzedProgram outer = analyzed.getFirst();
    CancelStmt cancelStmt = assertInstanceOf(CancelStmt.class, outer.ast().statements().getFirst());
    assertNull(outer.resolvedNestedCancel(cancelStmt));
    assertTrue(
        okBag.warnings().stream()
            .anyMatch(d ->
                d.message().contains("Nested program 'LEAF-C' is not visible")
                    && d.message().contains("resolving as external CANCEL")),
        () -> "Expected external CANCEL warning: " + okBag.warnings());
    for (String itemName : List.of("ODO-SUBJ", "ODO-CHILD", "VAR-HDR")) {
      assertTrue(
          okBag.warnings().stream()
              .anyMatch(
                  d -> d.message().contains(itemName) && d.message().contains("CBLang extension")),
          () -> "Expected ODO VALUE warning for " + itemName + ": " + okBag.warnings());
    }

    // Verify ResolvedDataItem equals/hashCode include Phase 4 fields without parent/child cycles.
    ResolvedDataItem wsRec = outer.symbols().lookup("WS-REC").orElseThrow();
    ResolvedDataItem odoSubj = outer.symbols().lookup("ODO-SUBJ").orElseThrow();
    assertEquals(wsRec, wsRec);
    assertEquals(odoSubj, odoSubj);
    assertNotEquals(0, wsRec.hashCode() | 1);
    assertNotEquals(0, odoSubj.hashCode() | 1);

    PicClause picX = new PicClause("X(4)", DataCategory.ALPHANUMERIC, false, 4, 0, SPAN);
    DataItem eqAst = new DataItem(1, "WS-EQ", picX, Usage.DISPLAY, null, SPAN);
    ResolvedDataItem item1 =
        new ResolvedDataItem(eqAst, JavaTypeKind.STRING, "wsEq", 0, 0, false, 4);
    ResolvedDataItem item2 =
        new ResolvedDataItem(eqAst, JavaTypeKind.STRING, "wsEq", 0, 0, false, 4);
    assertEquals(item1, item2);
    assertEquals(item1.hashCode(), item2.hashCode());
    item2.setGlobal(true);
    assertNotEquals(item1, item2);
    item1.setGlobal(true);
    assertEquals(item1, item2);
    item2.setSection(DataSection.LINKAGE);
    assertNotEquals(item1, item2);
    item1.setSection(DataSection.LINKAGE);
    assertEquals(item1, item2);
    item2.setLayoutMetadata(
        LengthExpr.constant(0), LengthExpr.constant(4), LengthExpr.constant(4), true);
    assertNotEquals(item1, item2);
    item1.setLayoutMetadata(
        LengthExpr.constant(0), LengthExpr.constant(4), LengthExpr.constant(4), true);
    assertEquals(item1, item2);
    assertEquals(item1.hashCode(), item2.hashCode());

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS5-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SPECIAL-NAMES.
            ALPHABET BAD-ORD IS 0 ALSO 257.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 FILLER IS GLOBAL PIC X(4).
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        77 LK-IDX USAGE INDEX.
        PROCEDURE DIVISION USING LK-A(1) RETURNING LK-IDX.
            GOBACK.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    Program badProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass5_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag);
    assertFalse(badBag.hasErrors(), () -> "Unexpected parse errors: " + badBag.errors());
    SemanticAnalyzer.analyze(badProg, badBag);
    assertTrue(
        hasErrorContaining(badBag, "Ordinal 0 in ALPHABET 'BAD-ORD' must be between 1 and 256"),
        () -> badBag.errors().toString());
    assertTrue(
        hasErrorContaining(badBag, "Ordinal 257 in ALPHABET 'BAD-ORD' must be between 1 and 256"),
        () -> badBag.errors().toString());
    assertTrue(
        hasErrorContaining(badBag, "IS GLOBAL cannot be specified on FILLER"),
        () -> badBag.errors().toString());
    assertTrue(
        hasErrorContaining(badBag, "must be a 01/77 LINKAGE SECTION data-name"),
        () -> badBag.errors().toString());
    assertTrue(
        hasErrorContaining(
            badBag, "PROCEDURE DIVISION RETURNING item 'LK-IDX' cannot have USAGE INDEX"),
        () -> badBag.errors().toString());
  }

  @Test
  void pass5InheritedGlobalObjectRefShadowing(@TempDir Path tempDir) throws Exception {
    Path helperDir = Files.createDirectories(tempDir.resolve("helper-cp"));
    dev.cblang.compiler.CompileResult compiled =
        JavaSourceCompiler.compile(
            List.of(
                new dev.cblang.codegen.GeneratedJava(
                    "",
                    "Helper",
                    """
                    public class Helper {
                      public static int val() { return 7; }
                    }
                    """)),
            helperDir,
            List.of());
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-GO.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS H-CLS IS "Helper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-OBJ USAGE OBJECT REFERENCE H-CLS IS GLOBAL.
        PROCEDURE DIVISION.
            CALL "MID-GO".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. MID-GO.
        PROCEDURE DIVISION.
            SET G-OBJ TO NULL.
            EXIT PROGRAM.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM HELPER.
        END PROGRAM MID-GO.
        END PROGRAM OUTER-GO.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("global_obj_shadow.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected parse errors: " + bag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(helperDir), "", null, 0);
    assertTrue(
        bag.errors().stream()
            .anyMatch(d ->
                d.message().contains("Inherited GLOBAL USAGE OBJECT REFERENCE 'G-OBJ'")
                    && d.message().contains("shadowed")),
        () -> "Expected inherited GLOBAL OBJECT REFERENCE shadowing error: " + bag.errors());
  }

  @Test
  void alphabetLowHighValueAllowsAlphanumericThruAlsoAndRejectsOrdinalMixing() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALPHA-LH-OK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS A-LOW-Z.
        SPECIAL-NAMES.
            ALPHABET A-LOW-Z IS LOW-VALUE THRU "Z"
            ALPHABET A-A-HIGH IS "A" THRU HIGH-VALUE
            ALPHABET A-LOW-HIGH IS LOW-VALUE THRU HIGH-VALUE
            ALPHABET A-ALSO-L IS LOW-VALUE ALSO SPACE
            ALPHABET A-ALSO-H IS "Z" ALSO HIGH-VALUES.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    AnalyzedProgram okProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "alpha_lh_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                    okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertNotNull(okProg.resolvedCollatingAlphabet());
    // Verify AlphabetValidator.buildCollation handles all 3 encodings cleanly.
    for (dev.cblang.runtime.data.CblEncoding enc :
        new dev.cblang.runtime.data.CblEncoding[] {
          dev.cblang.runtime.data.CblEncoding.ASCII,
          dev.cblang.runtime.data.CblEncoding.IBM_037,
          dev.cblang.runtime.data.CblEncoding.IBM_1047
        }) {
      for (dev.cblang.ast.Alphabet alpha : okProg.ast().specialNames().alphabets()) {
        assertNotNull(AlphabetValidator.buildCollation(alpha, enc));
      }
    }

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALPHA-LH-BAD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SPECIAL-NAMES.
            ALPHABET MIX-THRU IS LOW-VALUE THRU 10
            ALPHABET MIX-ALSO IS HIGH-VALUE ALSO 200
            ALPHABET DUP-LOW IS LOW-VALUE, LOW-VALUES.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "alpha_lh_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag),
        badBag);
    assertTrue(
        hasErrorContaining(badBag, "THRU endpoints in ALPHABET 'MIX-THRU' must both be literals"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "ALSO entries in ALPHABET 'MIX-ALSO' cannot mix"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "Duplicate LOW-VALUE in ALPHABET 'DUP-LOW'"),
        () -> "Errors: " + badBag.errors());
  }

  @Test
  void callSignatureValidatorChecksFunctionCallsAndUsageIndexForByContentToByValue() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALLER-BV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-STR PIC X(4) VALUE "1234".
        01 WS-DISP PIC 9(4) VALUE 1234.
        01 WS-BIN PIC S9(9) COMP VALUE 5.
        01 WS-IDX USAGE INDEX.
        01 WS-TBL-GRP.
           05 WS-ROW PIC X(2) OCCURS 3 TIMES INDEXED BY T-IDX.
        PROCEDURE DIVISION.
            SET T-IDX TO 1.
            SET WS-IDX TO T-IDX.
            CALL "NUM-SUB" USING BY CONTENT FUNCTION TRIM(WS-STR).
            CALL "NUM-SUB" USING BY CONTENT FUNCTION UPPER-CASE(WS-STR).
            CALL "NUM-SUB" USING BY CONTENT FUNCTION MAX("A", "B").
            CALL "NUM-SUB" USING BY CONTENT FUNCTION CURRENT-DATE(1:4).
            CALL "NUM-SUB" USING BY CONTENT FUNCTION LENGTH(WS-STR).
            CALL "NUM-SUB" USING BY CONTENT FUNCTION MAX(1, 2).
            CALL "IDX-SUB" USING BY CONTENT "ABCD".
            CALL "IDX-SUB" USING BY CONTENT WS-DISP.
            CALL "IDX-SUB" USING BY CONTENT WS-BIN.
            CALL "IDX-SUB" USING BY CONTENT FUNCTION TRIM(WS-STR).
            CALL "IDX-SUB" USING BY CONTENT WS-IDX.
            CALL "IDX-SUB" USING BY CONTENT T-IDX.
            CALL "IDX-SUB" USING BY CONTENT 2.
            CALL "IDX-SUB" USING BY CONTENT FUNCTION LENGTH(WS-STR).
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NUM-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC S9(9) COMP.
        PROCEDURE DIVISION USING BY VALUE LK-N.
            EXIT PROGRAM.
        END PROGRAM NUM-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IDX USAGE INDEX.
        PROCEDURE DIVISION USING BY VALUE LK-IDX.
            EXIT PROGRAM.
        END PROGRAM IDX-SUB.
        END PROGRAM CALLER-BV.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("call_bv_fn_idx.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Parse errors: " + bag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(unit, bag, List.of(), "", null, 0);
    assertEquals(8, bag.errors().size(), () -> "Expected exactly 8 errors: " + bag.errors());
    assertTrue(hasErrorContaining(bag, "non-numeric FUNCTION 'TRIM'"), () -> "" + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "non-numeric FUNCTION 'UPPER-CASE'"), () -> "" + bag.errors());
    assertTrue(hasErrorContaining(bag, "non-numeric FUNCTION 'MAX'"), () -> "" + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "non-numeric FUNCTION 'CURRENT-DATE'"), () -> "" + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "incompatible with USAGE INDEX BY VALUE parameter 'LK-IDX'"),
        () -> "" + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "passed BY CONTENT ('WS-DISP') is incompatible with USAGE INDEX"),
        () -> "" + bag.errors());
    assertTrue(
        hasErrorContaining(bag, "passed BY CONTENT ('WS-BIN') is incompatible with USAGE INDEX"),
        () -> "" + bag.errors());
  }

  @Test
  void recordVaryingOdoMinBoundAndRelativeOpenExtendSemantics() {
    String badOdoMinSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARY-ODO-MIN.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-VAR ASSIGN TO "v.dat" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F-VAR RECORD IS VARYING IN SIZE FROM 10 TO 50.
        01 VAR-REC.
           05 VR-K PIC X(4).
           05 VR-N PIC 99.
           05 VR-D OCCURS 0 TO 22 DEPENDING ON VR-N PIC X(2).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag odoBag = new DiagnosticBag();
    AnalyzedProgram odoProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "vary_odo_min.cbl", badOdoMinSrc, SourceFormat.FREE, odoBag),
                    odoBag),
                odoBag),
            odoBag);
    assertTrue(
        hasErrorContaining(
            odoBag,
            "Level 01 record 'VAR-REC' minimum length (6) falls outside RECORD IS VARYING bounds"
                + " [10, 50]"),
        () -> "Errors: " + odoBag.errors());

    // Verify ResolvedDataItem consolidated min-length helpers (declared minTimes vs 0-clamp).
    String minLenSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-LEN-HELPERS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CNT PIC 9(2) VALUE 2.
        01 WS-GRP.
           05 WS-HDR PIC X(4).
           05 WS-ITEM OCCURS 2 TO 5 DEPENDING ON WS-CNT PIC X(3).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag minBag = new DiagnosticBag();
    AnalyzedProgram minProg =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "min_len.cbl", minLenSrc, SourceFormat.FREE, minBag),
                    minBag),
                minBag),
            minBag);
    assertFalse(minBag.hasErrors(), () -> "Errors: " + minBag.errors());
    SymbolTable.ResolutionResult.Found grpFound =
        assertInstanceOf(
            SymbolTable.ResolutionResult.Found.class,
            minProg.symbols().resolve("WS-GRP", List.of()));
    ResolvedDataItem grp = ((ResolvedRef.DataItemRef) grpFound.ref()).item();
    assertEquals(19, grp.byteLength());
    assertEquals(10, grp.minElementByteLength());
    assertEquals(4, grp.minPossibleElementByteLength());
    assertNotNull(odoProg);

    // OPEN EXTEND on RELATIVE: accepted for SEQUENTIAL, rejected for RANDOM and DYNAMIC.
    String relExtendSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REL-EXTEND.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT REL-SEQ ASSIGN TO "r1.dat"
                ORGANIZATION IS RELATIVE ACCESS MODE IS SEQUENTIAL.
            SELECT REL-RND ASSIGN TO "r2.dat"
                ORGANIZATION IS RELATIVE ACCESS MODE IS RANDOM RELATIVE KEY IS WS-K.
            SELECT REL-DYN ASSIGN TO "r3.dat"
                ORGANIZATION IS RELATIVE ACCESS MODE IS DYNAMIC RELATIVE KEY IS WS-K.
        DATA DIVISION.
        FILE SECTION.
        FD REL-SEQ.
        01 RS-REC PIC X(8).
        FD REL-RND.
        01 RR-REC PIC X(8).
        FD REL-DYN.
        01 RD-REC PIC X(8).
        WORKING-STORAGE SECTION.
        01 WS-K PIC 9(4) VALUE 1.
        PROCEDURE DIVISION.
            OPEN EXTEND REL-SEQ.
            OPEN EXTEND REL-RND.
            OPEN EXTEND REL-DYN.
            CLOSE REL-SEQ REL-RND REL-DYN.
            STOP RUN.
        """;
    DiagnosticBag relBag = new DiagnosticBag();
    SemanticAnalyzer.analyze(
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "rel_extend.cbl", relExtendSrc, SourceFormat.FREE, relBag),
                relBag),
            relBag),
        relBag);
    assertEquals(2, relBag.errors().size(), () -> "Errors: " + relBag.errors());
    assertTrue(
        hasErrorContaining(
            relBag,
            "OPEN EXTEND is not supported for RELATIVE file 'REL-RND' with ACCESS MODE RANDOM"),
        () -> "Errors: " + relBag.errors());
    assertTrue(
        hasErrorContaining(
            relBag,
            "OPEN EXTEND is not supported for RELATIVE file 'REL-DYN' with ACCESS MODE DYNAMIC"),
        () -> "Errors: " + relBag.errors());
  }

  @Test
  void ibm64MultiTargetCancelDisplayNumericTargetOptionalProcDivAndScopedNestedProgramIds() {
    // 1. Multi-target CANCEL, USAGE DISPLAY numeric dynamic CALL/CANCEL, optional PROCEDURE
    //    DIVISION on nested program, and non-overlapping duplicate nested PROGRAM-IDs with
    //    distinct USING signatures across separate parent subtrees.
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-64. IS INITIAL PROGRAM.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-DISP-TARGET PIC 9(4) VALUE 1001.
        01 WS-A PIC 9(4) VALUE 1.
        01 WS-B PIC 9(4) VALUE 2.
        PROCEDURE DIVISION.
            CALL WS-DISP-TARGET.
            CALL "SUB-A".
            CALL "SUB-B".
            CALL "DATA-ONLY-CHILD".
            CANCEL "SUB-A", "SUB-B"; WS-DISP-TARGET.
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-A.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 A-X PIC 9(4) VALUE 1.
        PROCEDURE DIVISION.
            CALL "HELPER" USING A-X.
            EXIT PROGRAM.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-ONE PIC 9(4).
        PROCEDURE DIVISION USING LK-ONE.
            EXIT PROGRAM.
        END PROGRAM HELPER.
        END PROGRAM SUB-A.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-B.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 B-X PIC 9(4) VALUE 1.
        01 B-Y PIC 9(4) VALUE 2.
        PROCEDURE DIVISION.
            CALL "HELPER" USING B-X B-Y.
            EXIT PROGRAM.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HELPER.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-1 PIC 9(4).
        01 LK-2 PIC 9(4).
        PROCEDURE DIVISION USING LK-1 LK-2.
            EXIT PROGRAM.
        END PROGRAM HELPER.
        END PROGRAM SUB-B.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. DATA-ONLY-CHILD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-D PIC X(4) VALUE "DATA".
        END PROGRAM DATA-ONLY-CHILD.
        END PROGRAM OUTER-64.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    CompilationUnit okUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ibm64_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Parse errors: " + okBag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzeCompilationUnit(okUnit, okBag, List.of(), "", null, 0);
    assertFalse(okBag.hasErrors(), () -> "Semantic errors: " + okBag.errors());
    AnalyzedProgram outer = analyzed.getFirst();
    CancelStmt cancel =
        outer.ast().statements().stream()
            .filter(CancelStmt.class::isInstance)
            .map(CancelStmt.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(3, cancel.targets().size());
    assertEquals("SUB-A", outer.resolvedNestedCancel(cancel.targets().get(0)).targetProgramId());
    assertEquals("SUB-B", outer.resolvedNestedCancel(cancel.targets().get(1)).targetProgramId());
    assertNull(outer.resolvedNestedCancel(cancel.targets().get(2)));

    // 2. Reject COMP dynamic CALL/CANCEL target, invalid nested PROGRAM-ID collisions (sibling,
    //    enclosing ancestor, visible COMMON), and wrong arity against B's own HELPER.
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-64.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-COMP PIC S9(4) COMP VALUE 1.
        PROCEDURE DIVISION.
            CALL WS-COMP.
            CANCEL "A" WS-COMP.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. A.
        PROCEDURE DIVISION.
            CALL "BAD-64".
            EXIT PROGRAM.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-64.
        END PROGRAM BAD-64.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHARED.
        END PROGRAM SHARED.
        END PROGRAM A.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. A.
        END PROGRAM A.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHARED IS COMMON.
        END PROGRAM SHARED.
        END PROGRAM BAD-64.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    CompilationUnit badUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ibm64_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag);
    assertFalse(badBag.hasErrors(), () -> "Parse errors: " + badBag.errors());
    SemanticAnalyzer.analyzeCompilationUnit(badUnit, badBag, List.of(), "", null, 0);
    assertTrue(
        hasErrorContaining(badBag, "CALL target identifier 'WS-COMP' must be alphanumeric"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(badBag, "CANCEL target identifier 'WS-COMP' must be alphanumeric"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(
            badBag, "Duplicate nested PROGRAM-ID 'BAD-64' conflicts with enclosing program"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(
            badBag, "Duplicate nested PROGRAM-ID 'A' conflicts with sibling program"),
        () -> "Errors: " + badBag.errors());
    assertTrue(
        hasErrorContaining(
            badBag, "Duplicate nested PROGRAM-ID 'SHARED' conflicts with COMMON program"),
        () -> "Errors: " + badBag.errors());
  }

  @Test
  void pass7OdoOverlapVariablyLocatedFileClausesOccursKeyAndRefModChecks() {
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS7-BAD.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-ODO ASSIGN TO "fodo.dat".
            SELECT F-ASN-VAR ASSIGN TO WS-VAR-ASN.
            SELECT F-ASN-VLEN ASSIGN TO WS-VLEN-ASN.
            SELECT F-FS-VAR ASSIGN TO "ffsv.dat"
                FILE STATUS IS WS-VAR-FS.
            SELECT F-FS-VLEN ASSIGN TO "ffsl.dat"
                FILE STATUS IS WS-VLEN-FS.
            SELECT F-REL-VAR ASSIGN TO "frel.dat"
                ORGANIZATION IS RELATIVE
                ACCESS MODE IS DYNAMIC
                RELATIVE KEY IS WS-VAR-RK.
            SELECT F-RV-VAR ASSIGN TO "frv.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F-ODO.
        01 REC-A.
           05 CNT-1 PIC 9.
           05 TBL-1 PIC X(4) OCCURS 2 TO 5 DEPENDING ON CNT-1.
           05 TBL-2 PIC X(4) OCCURS 1 TO 3 DEPENDING ON CNT-2.
        01 REC-B.
           05 FILLER PIC X(1).
           05 CNT-2 PIC 9.
        FD F-ASN-VAR.
        01 R-ASN-VAR PIC X(4).
        FD F-ASN-VLEN.
        01 R-ASN-VLEN PIC X(4).
        FD F-FS-VAR.
        01 R-FS-VAR PIC X(4).
        FD F-FS-VLEN.
        01 R-FS-VLEN PIC X(4).
        FD F-REL-VAR.
        01 R-REL-VAR PIC X(4).
        FD F-RV-VAR RECORD IS VARYING FROM 2 TO 10 DEPENDING ON WS-VAR-RV.
        01 R-RV-VAR PIC X(10).
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9 VALUE 2.
        01 WS-VAR-REC.
           05 WS-PAD PIC X OCCURS 1 TO 3 DEPENDING ON WS-N.
           05 WS-VAR-ASN PIC X(8).
           05 WS-VAR-FS PIC X(2).
           05 WS-VAR-RK PIC 9(4).
           05 WS-VAR-RV PIC 9(4).
        01 WS-VLEN-ASN.
           05 WS-ASN-CH PIC X OCCURS 1 TO 8 DEPENDING ON WS-N.
        01 WS-VLEN-FS.
           05 WS-FS-CH PIC X OCCURS 1 TO 2 DEPENDING ON WS-N.
        01 WS-KEY-BAD-REC.
           05 BAD-ROW OCCURS 3 TIMES ASCENDING KEY IS ROW-VAR-KEY.
              10 ROW-DYN PIC X OCCURS 1 TO 3 DEPENDING ON WS-N.
              10 ROW-VAR-KEY PIC X(2).
        01 WS-REFMOD-CNT PIC 9(2) VALUE 2.
        01 WS-SUB-ARR-REC.
           05 WS-SUB-CNT PIC 9 OCCURS 2 TIMES.
        01 WS-REFMOD-ODO-REC.
           05 RM-TBL PIC X OCCURS 1 TO 5 DEPENDING ON WS-REFMOD-CNT(1:1).
        01 WS-SUB-ODO-REC.
           05 SUB-TBL PIC X OCCURS 1 TO 5 DEPENDING ON WS-SUB-CNT(1).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    Program badProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass7_bad.cbl", badSrc, SourceFormat.FREE, badBag),
                badBag),
            badBag);
    assertFalse(badBag.hasErrors(), () -> "Unexpected parse errors: " + badBag.errors());
    SemanticAnalyzer.analyze(badProg, badBag);

    assertTrue(
        badBag.errors().stream()
            .anyMatch(d -> d.message().contains("CNT-2") && d.message().contains("overlap")),
        () -> "Expected F-07 runtime ODO overlap error for CNT-2: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("ASSIGN TO data item 'WS-VAR-ASN'")
                        && d.message().contains("variably located")),
        () -> "Expected F-09 ASSIGN TO variably located error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("ASSIGN TO data item 'WS-VLEN-ASN'")
                        && d.message().contains("variable length")),
        () -> "Expected F-09 ASSIGN TO variable length error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("FILE STATUS item 'WS-VAR-FS'")
                        && d.message().contains("variably located")),
        () -> "Expected F-09 FILE STATUS variably located error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("FILE STATUS item 'WS-VLEN-FS'")
                        && d.message().contains("variable length")),
        () -> "Expected F-09 FILE STATUS variable length error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("RELATIVE KEY item 'WS-VAR-RK'")
                        && d.message().contains("variably located")),
        () -> "Expected F-09 RELATIVE KEY variably located error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("RECORD VARYING DEPENDING ON item 'WS-VAR-RV'")
                        && d.message().contains("variably located")),
        () ->
            "Expected F-09 RECORD VARYING DEPENDING ON variably located error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("OCCURS KEY 'ROW-VAR-KEY'")
                        && d.message().contains("variably located")),
        () -> "Expected F-10 variably located OCCURS KEY error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("OCCURS DEPENDING ON object 'WS-REFMOD-CNT'")
                        && d.message().contains("cannot be subscripted or reference-modified")),
        () -> "Expected F-19 ref-mod ODO object error: " + badBag.errors());
    assertTrue(
        badBag.errors().stream()
            .anyMatch(
                d ->
                    d.message().contains("OCCURS DEPENDING ON object 'WS-SUB-CNT'")
                        && d.message().contains("cannot be subscripted or reference-modified")),
        () -> "Expected F-19 subscripted ODO object error: " + badBag.errors());

    // F-10 positive case: OCCURS KEY inside a variably located outer table remains valid when the
    // key has a fixed offset relative to its own table element.
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS7-OK.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9 VALUE 2.
        01 WS-OK-REC.
           05 WS-PREFIX PIC X OCCURS 1 TO 3 DEPENDING ON WS-N.
           05 OK-ROW OCCURS 3 TIMES ASCENDING KEY IS OK-KEY INDEXED BY OK-IX.
              10 OK-KEY PIC X(2).
              10 OK-DYN PIC X OCCURS 1 TO 3 DEPENDING ON WS-N.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pass7_ok.cbl", okSrc, SourceFormat.FREE, okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected parse errors: " + okBag.errors());
    SemanticAnalyzer.analyze(okProg, okBag);
    assertFalse(okBag.hasErrors(), () -> "Expected zero errors, got: " + okBag.errors());
  }
}
