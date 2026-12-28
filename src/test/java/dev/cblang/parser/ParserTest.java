package dev.cblang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.Alphabet;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.BinaryOp;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OmittedCondition;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.Paragraph;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.Program;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.UnaryOp;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.Usage;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.Severity;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.CopybookExpander;
import dev.cblang.frontend.CopybookResolver;
import dev.cblang.frontend.FixedFormatPreprocessor;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ParserTest {

  // Prefix 7 spaces -> content starts at col 8 (Area A).
  private static String areaA(String text) {
    return "       " + text;
  }

  // Prefix 11 spaces -> content starts at col 12 (Area B).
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

  private static Program parseProcedure(String procedureBodyLines, DiagnosticBag bag) {
    String src =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. TEST-PROG."),
            areaA("PROCEDURE DIVISION."),
            procedureBodyLines);
    return parseCobol(src, bag);
  }

  private static Program parseWorkingStorage(String wsLines, DiagnosticBag bag) {
    String src =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. WS-TEST."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            wsLines,
            areaA("PROCEDURE DIVISION."),
            areaB("STOP RUN."));
    return parseCobol(src, bag);
  }

  private static Condition parseSingleIfCondition(String conditionText) {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(areaB("IF " + conditionText), areaB("    THEN DISPLAY \"OK\" END-IF.")),
            bag);
    assertFalse(
        bag.hasErrors(),
        "Unexpected errors for condition '" + conditionText + "': " + bag.errors());
    assertFalse(
        bag.hasWarnings(),
        "Unexpected warnings for condition '" + conditionText + "': " + bag.warnings());
    assertEquals(1, p.statements().size());
    return assertInstanceOf(IfStmt.class, p.statements().get(0)).condition();
  }

  private static Expr parseSingleComputeExpr(String exprText) {
    DiagnosticBag bag = new DiagnosticBag();
    Program p = parseProcedure(areaB("COMPUTE RES = " + exprText + "."), bag);
    assertFalse(bag.hasErrors(), "Unexpected errors for expr '" + exprText + "': " + bag.errors());
    assertFalse(
        bag.hasWarnings(), "Unexpected warnings for expr '" + exprText + "': " + bag.warnings());
    assertEquals(1, p.statements().size());
    return assertInstanceOf(ComputeStmt.class, p.statements().get(0)).expression();
  }

  private static void assertId(Expr expr, String expectedName) {
    OperandExpr opExpr = assertInstanceOf(OperandExpr.class, expr);
    IdentifierRef id = assertInstanceOf(IdentifierRef.class, opExpr.operand());
    assertEquals(expectedName, id.name());
  }

  private static void assertNum(Expr expr, String expectedRaw) {
    OperandExpr opExpr = assertInstanceOf(OperandExpr.class, expr);
    NumericLiteral lit = assertInstanceOf(NumericLiteral.class, opExpr.operand());
    assertEquals(expectedRaw, lit.raw());
  }

  private static Program parseFree(String name, String src, DiagnosticBag bag) {
    PreprocessedSource prep = SourcePreprocessor.preprocess(name, src, SourceFormat.FREE, bag);
    return Parser.parse(Lexer.tokenize(prep, bag), bag);
  }

  private static boolean hasErrorContaining(DiagnosticBag bag, String fragment) {
    return bag.errors().stream().anyMatch(d -> d.message().contains(fragment));
  }

  @Test
  void parsesValidProgramStructuresAndOptionalDivisions() {
    // Minimal 2-division program with empty PROCEDURE DIVISION
    DiagnosticBag minBag = new DiagnosticBag();
    Program minimal =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. HELLO-WORLD."),
                areaA("PROCEDURE DIVISION.")),
            minBag);
    assertFalse(minBag.hasErrors(), () -> "Errors: " + minBag.errors());
    assertFalse(minBag.hasWarnings(), () -> "Warnings: " + minBag.warnings());
    assertEquals("HELLO-WORLD", minimal.programId());
    assertEquals(2, minimal.programIdSpan().startLine());
    assertEquals(20, minimal.programIdSpan().startColumn());
    assertTrue(minimal.workingStorage().isEmpty());
    assertTrue(minimal.statements().isEmpty());

    // Full 4-division program with empty ENVIRONMENT sections & empty WORKING-STORAGE
    DiagnosticBag fullBag = new DiagnosticBag();
    Program full =
        parseCobol(
            fixedLines(
                areaA("identification division."),
                areaA("program-id. Full-Prog."),
                areaA("environment division."),
                areaA("configuration section."),
                areaA("input-output section."),
                areaA("data division."),
                areaA("working-storage section."),
                areaA("procedure division."),
                areaB("STOP RUN.")),
            fullBag);
    assertFalse(fullBag.hasErrors(), () -> "Errors: " + fullBag.errors());
    assertFalse(fullBag.hasWarnings(), () -> "Warnings: " + fullBag.warnings());
    assertEquals("Full-Prog", full.programId());
    assertTrue(full.workingStorage().isEmpty());
    assertEquals(1, full.statements().size());
    assertInstanceOf(StopRunStmt.class, full.statements().get(0));

    // Empty ENVIRONMENT DIVISION and empty DATA DIVISION
    DiagnosticBag emptyOptBag = new DiagnosticBag();
    Program emptyOpt =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. OPT-EMPTY."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("DATA DIVISION."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            emptyOptBag);
    assertFalse(emptyOptBag.hasErrors());
    assertFalse(emptyOptBag.hasWarnings());
    assertEquals("OPT-EMPTY", emptyOpt.programId());
  }

  @Test
  void recoversFromProgramStructureErrorsAndMalformedInputs() {
    // Null args & null element rejection
    DiagnosticBag nullBag = new DiagnosticBag();
    assertThrows(NullPointerException.class, () -> Parser.parse(null, nullBag));
    assertThrows(NullPointerException.class, () -> Parser.parse(List.of(), null));
    assertThrows(
        NullPointerException.class, () -> Parser.parse(Arrays.asList((Token) null), nullBag));

    // Empty token list and [EOF]-only input return non-null fallback Program
    DiagnosticBag emptyListBag = new DiagnosticBag();
    Program fromEmpty = Parser.parse(List.of(), emptyListBag);
    assertNotNull(fromEmpty);
    assertEquals("", fromEmpty.programId());
    assertTrue(emptyListBag.hasErrors());

    DiagnosticBag eofOnlyBag = new DiagnosticBag();
    Program fromEof = parseCobol("", eofOnlyBag);
    assertNotNull(fromEof);
    assertEquals("", fromEof.programId());
    assertEquals(1, eofOnlyBag.errors().size());

    // Missing trailing EOF synthesized safely
    SourceSpan pt = SourceSpan.point(new SourcePosition("syn.cbl", 1, 8));
    DiagnosticBag noEofBag = new DiagnosticBag();
    Program noEof =
        Parser.parse(List.of(new Token(TokenType.IDENTIFICATION, "IDENTIFICATION", pt)), noEofBag);
    assertNotNull(noEof);
    assertTrue(noEofBag.hasErrors());

    // Missing IDENTIFICATION, PROGRAM-ID, PROCEDURE
    DiagnosticBag missingIdBag = new DiagnosticBag();
    parseCobol(fixedLines(areaA("PROCEDURE DIVISION."), areaB("STOP RUN.")), missingIdBag);
    assertTrue(hasErrorContaining(missingIdBag, "IDENTIFICATION DIVISION"));

    DiagnosticBag missingProgIdBag = new DiagnosticBag();
    Program missingProgId =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            missingProgIdBag);
    assertEquals("", missingProgId.programId());
    assertTrue(hasErrorContaining(missingProgIdBag, "PROGRAM-ID"));
    assertEquals(1, missingProgId.statements().size());

    DiagnosticBag noProcBag = new DiagnosticBag();
    Program noProc =
        parseCobol(
            fixedLines(areaA("IDENTIFICATION DIVISION."), areaA("PROGRAM-ID. NO-PROC.")),
            noProcBag);
    assertFalse(noProcBag.hasErrors(), () -> "Errors: " + noProcBag.errors());
    assertEquals("NO-PROC", noProc.programId());
    assertTrue(noProc.statements().isEmpty());

    // Out-of-order & duplicate divisions, duplicate PROGRAM-ID, invalid name, missing '.'
    DiagnosticBag orderBag = new DiagnosticBag();
    Program ordered =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. FIRST-ID."),
                areaA("PROGRAM-ID. SECOND-ID."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 WS-LATE PIC 9."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            orderBag);
    assertEquals("FIRST-ID", ordered.programId());
    assertTrue(hasErrorContaining(orderBag, "Duplicate PROGRAM-ID"));
    assertTrue(hasErrorContaining(orderBag, "DATA DIVISION is out of order"));
    assertTrue(hasErrorContaining(orderBag, "Duplicate PROCEDURE DIVISION"));

    // Missing '.' after PROGRAM-ID and invalid name
    DiagnosticBag badProgIdBag = new DiagnosticBag();
    Program badProgId =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID 123"),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            badProgIdBag);
    assertEquals("", badProgId.programId());
    assertTrue(hasErrorContaining(badProgIdBag, "Expected '.' after PROGRAM-ID"));
    assertTrue(hasErrorContaining(badProgIdBag, "Expected program name identifier"));
    assertEquals(1, badProgId.statements().size());

    // Unsupported LINKAGE/LOCAL-STORAGE sections & unexpected ENVIRONMENT content recover
    // cleanly
    DiagnosticBag secBag = new DiagnosticBag();
    Program secProg =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. SEC-REC."),
                areaA("ENVIRONMENT DIVISION."),
                areaA("CUSTOM SECTION."),
                areaA("DATA DIVISION."),
                areaA("LINKAGE SECTION."),
                areaA("01 LK-ARG PIC 9(4)."),
                areaA("LOCAL-STORAGE SECTION."),
                areaA("01 LS-VAR PIC 9(4)."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 WS-OK PIC 9(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("DISPLAY WS-OK.")),
            secBag);
    assertTrue(hasErrorContaining(secBag, "ENVIRONMENT DIVISION"));
    assertTrue(hasErrorContaining(secBag, "LINKAGE SECTION"));
    assertTrue(hasErrorContaining(secBag, "LOCAL-STORAGE SECTION"));
    assertEquals(1, secProg.workingStorage().size());
    assertEquals("WS-OK", secProg.workingStorage().get(0).name());
    assertEquals(1, secProg.statements().size());

    // Data item directly under DATA DIVISION (outside WORKING-STORAGE SECTION)
    DiagnosticBag outsideWsBag = new DiagnosticBag();
    parseCobol(
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. NO-WS."),
            areaA("DATA DIVISION."),
            areaA("01 WS-ORPHAN PIC 9."),
            areaA("PROCEDURE DIVISION.")),
        outsideWsBag);
    assertTrue(hasErrorContaining(outsideWsBag, "LINKAGE SECTION"));
  }

  @Test
  void parsesWorkingStorageDataItemsAllUsagesClausesAndLiterals() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseWorkingStorage(
            fixedLines(
                areaA("01 WS-DISP PIC X(10) USAGE IS DISPLAY VALUE IS \"HI\"."),
                areaA("1  WS-COMP PICTURE S9(4) USAGE COMP VALUE -42."),
                areaA("77 WS-C1   COMP-1 VALUE +3.5."),
                areaA("77 WS-C2   USAGE IS COMP-2 VALUE -.5."),
                areaA("01 WS-C3   VALUE .25 COMP-3 PIC IS S9(3)V9(2)."),
                areaA("01 WS-C4   USAGE COMP-4 PICTURE IS 999 VALUE ZERO."),
                areaA("01 WS-BIN  BINARY VALUE ZEROS PIC 9(5)."),
                areaA("01 WS-PKD  VALUE ZEROES PACKED-DECIMAL PIC 9(4)."),
                areaA("01 WS-SP1  PIC X(3) VALUE SPACE."),
                areaA("01 WS-SP2  PIC A(5) VALUE SPACES."),
                areaA("01 WS-DEF  PIC 9(4)."),
                // M3 vs M4 boundary: Parser preserves COMP-1 + PIC and DISPLAY without PIC with 0
                // errors
                areaA("01 WS-C1-PIC COMP-1 PIC 9(4)."),
                areaA("01 WS-NO-PIC DISPLAY."),
                // Multi-line '-' continuation for PIC and VALUE -
                "001400 01 WS-CONT-PIC PIC S9(5)",
                "001500-    V9(2) VALUE -",
                "001600-    12.34."),
            bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertEquals(14, p.workingStorage().size());

    DataItem disp = p.workingStorage().get(0);
    assertEquals(1, disp.level());
    assertEquals("WS-DISP", disp.name());
    assertEquals(Usage.DISPLAY, disp.usage());
    assertEquals(DataCategory.ALPHANUMERIC, disp.pic().category());
    assertEquals(10, disp.pic().length());
    assertEquals("HI", assertInstanceOf(StringLiteral.class, disp.initialValue()).value());

    DataItem comp = p.workingStorage().get(1);
    assertEquals(1, comp.level());
    assertEquals(Usage.COMP, comp.usage());
    assertTrue(comp.pic().signed());
    NumericLiteral neg42 = assertInstanceOf(NumericLiteral.class, comp.initialValue());
    assertEquals("-42", neg42.raw());
    assertEquals(new BigDecimal("-42"), neg42.value());

    DataItem c1 = p.workingStorage().get(2);
    assertEquals(77, c1.level());
    assertNull(c1.pic());
    assertEquals(Usage.COMP_1, c1.usage());
    assertEquals("+3.5", assertInstanceOf(NumericLiteral.class, c1.initialValue()).raw());

    DataItem c2 = p.workingStorage().get(3);
    assertEquals(Usage.COMP_2, c2.usage());
    assertEquals("-.5", assertInstanceOf(NumericLiteral.class, c2.initialValue()).raw());

    DataItem c3 = p.workingStorage().get(4);
    assertEquals(Usage.COMP_3, c3.usage());
    assertEquals(3, c3.pic().integerDigits());
    assertEquals(2, c3.pic().fractionalDigits());
    assertEquals(".25", assertInstanceOf(NumericLiteral.class, c3.initialValue()).raw());

    assertEquals(Usage.COMP_4, p.workingStorage().get(5).usage());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, p.workingStorage().get(5).initialValue()).kind());
    assertEquals(Usage.BINARY, p.workingStorage().get(6).usage());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, p.workingStorage().get(6).initialValue()).kind());
    assertEquals(Usage.PACKED_DECIMAL, p.workingStorage().get(7).usage());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, p.workingStorage().get(7).initialValue()).kind());
    assertEquals(
        FigurativeKind.SPACE,
        assertInstanceOf(FigurativeLiteral.class, p.workingStorage().get(8).initialValue()).kind());
    assertEquals(
        FigurativeKind.SPACE,
        assertInstanceOf(FigurativeLiteral.class, p.workingStorage().get(9).initialValue()).kind());

    DataItem def = p.workingStorage().get(10);
    assertEquals(Usage.DISPLAY, def.usage());
    assertNull(def.initialValue());

    // M3 preserves both pic & usage for M4 SemanticAnalyzer
    assertNotNull(p.workingStorage().get(11).pic());
    assertEquals(Usage.COMP_1, p.workingStorage().get(11).usage());
    assertNull(p.workingStorage().get(12).pic());
    assertEquals(Usage.DISPLAY, p.workingStorage().get(12).usage());

    DataItem cont = p.workingStorage().get(13);
    assertEquals("S9(5)V9(2)", cont.pic().raw());
    assertEquals("-12.34", assertInstanceOf(NumericLiteral.class, cont.initialValue()).raw());

    // Signed VALUE continued/wrapped in Area A must parse as a signed literal, not a level number
    DiagnosticBag contAreaABag = new DiagnosticBag();
    Program contAreaA =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-NEG42 PIC S9(2) VALUE -"), "000600-  42."), contAreaABag);
    assertFalse(contAreaABag.hasErrors(), () -> "Errors: " + contAreaABag.errors());
    assertEquals(1, contAreaABag.warnings().size());
    assertEquals(new SourcePosition("test.cbl", 6, 10), contAreaABag.warnings().get(0).position());
    assertEquals(
        "-42",
        assertInstanceOf(NumericLiteral.class, contAreaA.workingStorage().get(0).initialValue())
            .raw());

    DiagnosticBag contAreaA01Bag = new DiagnosticBag();
    Program contAreaA01 =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-NEG01 PIC S9(2) VALUE -"), "000600-  01."), contAreaA01Bag);
    assertFalse(contAreaA01Bag.hasErrors(), () -> "Errors: " + contAreaA01Bag.errors());
    assertEquals(1, contAreaA01Bag.warnings().size());
    assertEquals(
        "-01",
        assertInstanceOf(NumericLiteral.class, contAreaA01.workingStorage().get(0).initialValue())
            .raw());

    DiagnosticBag contAreaAPicBag = new DiagnosticBag();
    Program contAreaAPic =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-NEG-PIC VALUE -"), "000600-  01 PIC S9(2)."), contAreaAPicBag);
    assertFalse(contAreaAPicBag.hasErrors(), () -> "Errors: " + contAreaAPicBag.errors());
    assertEquals(
        "-01",
        assertInstanceOf(NumericLiteral.class, contAreaAPic.workingStorage().get(0).initialValue())
            .raw());
    assertEquals("S9(2)", contAreaAPic.workingStorage().get(0).pic().raw());

    DiagnosticBag wrapSignedBag = new DiagnosticBag();
    Program wrapSigned =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-WRAP-NEG PIC S9(2) VALUE -"), areaA("  42.")), wrapSignedBag);
    assertFalse(wrapSignedBag.hasErrors(), () -> "Errors: " + wrapSignedBag.errors());
    assertEquals(
        "-42",
        assertInstanceOf(NumericLiteral.class, wrapSigned.workingStorage().get(0).initialValue())
            .raw());

    DiagnosticBag wrapUnsignedBag = new DiagnosticBag();
    Program wrapUnsigned =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-WRAP-01 PIC 9(2) VALUE"), areaB("01.")), wrapUnsignedBag);
    assertFalse(wrapUnsignedBag.hasErrors(), () -> "Errors: " + wrapUnsignedBag.errors());
    assertFalse(wrapUnsignedBag.hasWarnings(), () -> "Warnings: " + wrapUnsignedBag.warnings());
    assertEquals(
        "01",
        assertInstanceOf(NumericLiteral.class, wrapUnsigned.workingStorage().get(0).initialValue())
            .raw());
  }

  @Test
  void rejectsInvalidWorkingStorageItemsAndRecoversCleanly() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseWorkingStorage(
            fixedLines(
                // Unsupported COBOL level 66 (RENAMES): ERROR, ZERO Area A warnings
                areaB("66 WS-REN PIC 9."),
                // Invalid level numbers (including decimal, >2 digits, huge int, 00, 99)
                areaA("01.5 WS-DEC PIC 9."),
                areaA("001 WS-THREE PIC 9."),
                areaA("99999999999999999999 WS-HUGE PIC 9."),
                areaA("00 WS-ZERO PIC 9."),
                areaA("99 WS-NINETY-NINE PIC 9."),
                // Reserved keyword as data item name
                areaA("01 MOVE PIC 9."),
                // Duplicate clauses & missing/invalid PIC
                areaA("01 WS-DUP PIC 9 PIC X USAGE COMP BINARY VALUE 1 VALUE 2."),
                areaA("01 WS-EMPTY-PIC PIC ."),
                areaA("01 WS-BAD-PIC PIC Q99."),
                // Still-deferred data clause
                areaA("01 WS-SYNC PIC X(4) SYNCHRONIZED."),
                // REDEFINES not immediately after name
                areaA("01 WS-RED PIC X(4) REDEFINES WS-DUP."),
                // Same-line extra numeric token reported as unexpected token (not bogus level)
                areaA("01 WS-EXTRA PIC 9(4) VALUE 10 20."),
                // Missing trailing '.' before next-line level and truncated VALUE -
                areaA("01 WS-MISSING-DOT PIC 9(4) VALUE -"),
                areaA("01 WS-RECOVERED PIC 9(4) VALUE 7.")),
            bag);

    // Zero Area A warnings on unsupported level 66!
    assertFalse(bag.hasWarnings(), () -> "Unexpected warnings: " + bag.warnings());
    assertTrue(hasErrorContaining(bag, "Unsupported level number '66'"));
    assertTrue(hasErrorContaining(bag, "Invalid level number '01.5'"));
    assertTrue(hasErrorContaining(bag, "Invalid level number '001'"));
    assertTrue(hasErrorContaining(bag, "Invalid level number '99999999999999999999'"));
    assertTrue(hasErrorContaining(bag, "Invalid level number '00'"));
    assertTrue(hasErrorContaining(bag, "Invalid level number '99'"));
    assertTrue(hasErrorContaining(bag, "found reserved keyword 'MOVE'"));
    assertTrue(hasErrorContaining(bag, "Duplicate PIC/PICTURE clause"));
    assertTrue(hasErrorContaining(bag, "Duplicate USAGE clause"));
    assertTrue(hasErrorContaining(bag, "Duplicate VALUE clause"));
    assertTrue(hasErrorContaining(bag, "Expected PICTURE character-string"));
    assertTrue(hasErrorContaining(bag, "unsupported symbol 'Q'"));
    assertTrue(hasErrorContaining(bag, "Unsupported data clause 'SYNCHRONIZED'"));
    assertTrue(hasErrorContaining(bag, "REDEFINES clause must immediately follow"));
    assertTrue(hasErrorContaining(bag, "Unexpected '20' in data item 'WS-EXTRA'"));
    assertTrue(hasErrorContaining(bag, "Expected numeric literal after '-' in VALUE clause"));
    assertTrue(hasErrorContaining(bag, "Expected '.' at end of data item 'WS-MISSING-DOT'"));

    // Final item recovered cleanly despite all prior errors
    DataItem last = p.workingStorage().get(p.workingStorage().size() - 1);
    assertEquals("WS-RECOVERED", last.name());
    assertEquals("7", assertInstanceOf(NumericLiteral.class, last.initialValue()).raw());
    assertEquals(1, p.statements().size());

    // Truncated unsigned VALUE / VALUE IS must not swallow next-line 01/77 data items
    DiagnosticBag truncValBag = new DiagnosticBag();
    Program truncVal =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-A PIC 9(2) VALUE"), areaA("01 WS-B PIC 9(2) VALUE 5.")),
            truncValBag);
    assertTrue(
        hasErrorContaining(truncValBag, "Expected literal or figurative constant in VALUE clause"));
    assertTrue(hasErrorContaining(truncValBag, "Expected '.' at end of data item 'WS-A'"));
    assertEquals(2, truncVal.workingStorage().size());
    assertNull(truncVal.workingStorage().get(0).initialValue());
    assertEquals("WS-B", truncVal.workingStorage().get(1).name());
    assertEquals(
        "5",
        assertInstanceOf(NumericLiteral.class, truncVal.workingStorage().get(1).initialValue())
            .raw());

    DiagnosticBag truncValIsBag = new DiagnosticBag();
    Program truncValIs =
        parseWorkingStorage(
            fixedLines(areaA("01 WS-A PIC 9(2) VALUE IS"), areaA("77 WS-B PIC 9(2) VALUE 9.")),
            truncValIsBag);
    assertTrue(
        hasErrorContaining(
            truncValIsBag, "Expected literal or figurative constant in VALUE clause"));
    assertEquals(2, truncValIs.workingStorage().size());
    assertNull(truncValIs.workingStorage().get(0).initialValue());
    assertEquals(77, truncValIs.workingStorage().get(1).level());
    assertEquals("WS-B", truncValIs.workingStorage().get(1).name());

    // Non-keyword bad data item names must not be mislabeled as "reserved keyword"
    for (String badDecl : List.of("01 123 PIC 9.", "01 \"STR\" PIC 9.", "01 + PIC 9.")) {
      DiagnosticBag badNameBag = new DiagnosticBag();
      parseWorkingStorage(areaA(badDecl), badNameBag);
      assertTrue(
          hasErrorContaining(badNameBag, "Expected data item name, found "),
          "Expected accurate name error for '" + badDecl + "', got: " + badNameBag.errors());
      assertFalse(
          hasErrorContaining(badNameBag, "reserved keyword"),
          "Should not label non-keyword as reserved keyword for '"
              + badDecl
              + "': "
              + badNameBag.errors());
    }

    // Same-line stray '01.' emits 1 clean error and 0 spurious Area A warnings, while '01 WS-B'
    // still recovers
    DiagnosticBag stray01Bag = new DiagnosticBag();
    parseWorkingStorage(areaA("01 WS-A PIC 9(2) VALUE 10 01."), stray01Bag);
    assertEquals(1, stray01Bag.errors().size(), () -> "Errors: " + stray01Bag.errors());
    assertFalse(stray01Bag.hasWarnings(), () -> "Spurious warnings: " + stray01Bag.warnings());

    DiagnosticBag sameLine01Bag = new DiagnosticBag();
    Program sameLine01 = parseWorkingStorage(areaA("01 WS-A PIC 9 01 WS-B PIC 9."), sameLine01Bag);
    assertTrue(hasErrorContaining(sameLine01Bag, "Expected '.' at end of data item 'WS-A'"));
    assertEquals(2, sameLine01.workingStorage().size());
    assertEquals("WS-B", sameLine01.workingStorage().get(1).name());
  }

  @Test
  void emitsAreaAAndAreaBWarningsWithZeroFalsePositives() {
    // Area A headers placed in Area B (col 12) + Area B clauses/statements placed in Area A (cols
    // 8-11)
    DiagnosticBag warnBag = new DiagnosticBag();
    parseCobol(
        fixedLines(
            areaB("IDENTIFICATION DIVISION."), // L1 col 12 -> Area A warn
            areaB("PROGRAM-ID. AREA-TEST."), // L2 col 12 -> Area A warn
            areaB("ENVIRONMENT DIVISION."), // L3 col 12 -> Area A warn
            areaB("CONFIGURATION SECTION."), // L4 col 12 -> Area A warn
            areaB("INPUT-OUTPUT SECTION."), // L5 col 12 -> Area A warn
            areaB("DATA DIVISION."), // L6 col 12 -> Area A warn
            areaB("WORKING-STORAGE SECTION."), // L7 col 12 -> Area A warn
            areaB("01 WS-A"), // L8 col 12 -> Area A warn
            areaA("  PIC 9(4)"), // L9 col 10 -> Area B warn
            areaA("  USAGE COMP-3"), // L10 col 10 -> Area B warn
            areaA("  VALUE 1."), // L11 col 10 -> Area B warn
            areaB("77 WS-B"), // L12 col 12 -> Area A warn
            areaA("  PICTURE X(5)"), // L13 col 10 -> Area B warn
            areaA("  DISPLAY."), // L14 col 10 -> Area B warn (bare usage)
            areaA("01 WS-C"), // L15 col 8 -> OK
            areaA("  COMP-1."), // L16 col 10 -> Area B warn (bare usage)
            areaB("PROCEDURE DIVISION."), // L17 col 12 -> Area A warn
            areaA("DISPLAY WS-A"), // L18 col 8 -> Area B warn
            areaA("  WITH NO ADVANCING."), // L19 col 10 -> Area B warn (subordinate clause)
            areaA("MOVE 1"), // L20 col 8 -> Area B warn
            areaA("  TO WS-A."), // L21 col 10 -> Area B warn
            areaA("ADD 1 TO WS-A."), // L22 col 8 -> Area B warn
            areaA("SUBTRACT 1"), // L23 col 8 -> Area B warn
            areaA("  FROM WS-A."), // L24 col 10 -> Area B warn
            areaA("MULTIPLY 2"), // L25 col 8 -> Area B warn
            areaA("  BY WS-A."), // L26 col 10 -> Area B warn
            areaA("DIVIDE 2"), // L27 col 8 -> Area B warn
            areaA("  INTO WS-A"), // L28 col 10 -> Area B warn
            areaA("  GIVING WS-A"), // L29 col 10 -> Area B warn
            areaA("  REMAINDER WS-A."), // L30 col 10 -> Area B warn
            areaA("COMPUTE WS-A = 1."), // L31 col 8 -> Area B warn
            areaA("IF WS-A = 1"), // L32 col 8 -> Area B warn (no spam on WS-A!)
            areaA("  THEN"), // L33 col 10 -> Area B warn
            areaB("DISPLAY WS-A"), // L34 col 12 -> OK
            areaA("ELSE"), // L35 col 8 -> Area B warn
            areaB("DISPLAY WS-B"), // L36 col 12 -> OK
            areaA("END-IF."), // L37 col 8 -> Area B warn
            areaA("STOP RUN.")),
        warnBag); // L38 col 8 -> Area B warn

    assertFalse(warnBag.hasErrors(), () -> "Errors: " + warnBag.errors());
    assertEquals(35, warnBag.warnings().size(), () -> "Warnings: " + warnBag.warnings());
    for (Diagnostic d : warnBag.warnings()) {
      assertEquals(Severity.WARNING, d.severity());
    }
    assertEquals(new SourcePosition("test.cbl", 1, 12), warnBag.warnings().get(0).position());
    assertEquals(new SourcePosition("test.cbl", 9, 10), warnBag.warnings().get(8).position());
    assertEquals(new SourcePosition("test.cbl", 14, 10), warnBag.warnings().get(13).position());
    assertEquals(new SourcePosition("test.cbl", 38, 8), warnBag.warnings().get(34).position());

    // Zero-false-positive regression checks:
    // col 11 Area A headers, single-line 01 WS-X PIC 9. / 01 A PIC 9. / 1 A PIC 9., PROGRAM-ID.
    // HELLO.,
    // inline IF/DISPLAY/END-IF in Area B, and '-' multi-line continuations.
    DiagnosticBag cleanBag = new DiagnosticBag();
    parseCobol(
        fixedLines(
            "000100    IDENTIFICATION DIVISION.",
            "000200    PROGRAM-ID. HELLO.",
            "000300    DATA DIVISION.",
            "000400    WORKING-STORAGE SECTION.",
            "000500 01 WS-X PIC 9.",
            "000600 01 A PIC 9 DISPLAY.",
            "000700 1 A PIC 9.",
            "000800 01 WS-LONG-",
            "000900-    NAME PIC S9(5)",
            "001000-    V9(2) USAGE COMP-3 VALUE 12.34.",
            "001100    PROCEDURE DIVISION.",
            "001200     IF A = 1 DISPLAY \"X\" END-IF.",
            "001300     STOP RUN."),
        cleanBag);
    assertFalse(cleanBag.hasErrors(), () -> "Errors: " + cleanBag.errors());
    assertFalse(cleanBag.hasWarnings(), () -> "False-positive warnings: " + cleanBag.warnings());

    // Wrapped subordinate clauses starting in Area A after a short token on the same line
    DiagnosticBag wrappedAreaABag = new DiagnosticBag();
    parseCobol(
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. WRAP-WARN."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-A PIC"),
            areaA("9 VALUE 1."), // L6: VALUE at col 10 -> Area B warn
            areaA("01 WS-B PIC"),
            areaA("9 COMP."), // L8: COMP at col 10 -> Area B warn
            areaA("PROCEDURE DIVISION."),
            areaB("MOVE"),
            areaA("1 TO WS-A."), // L11: TO at col 10 -> Area B warn
            areaB("DISPLAY"),
            areaA("1 WITH NO ADVANCING."), // L13: WITH at col 10 -> Area B warn
            areaB("STOP RUN.")),
        wrappedAreaABag);
    assertFalse(wrappedAreaABag.hasErrors(), () -> "Errors: " + wrappedAreaABag.errors());
    assertEquals(
        List.of(
            new SourcePosition("test.cbl", 6, 10),
            new SourcePosition("test.cbl", 8, 10),
            new SourcePosition("test.cbl", 11, 10),
            new SourcePosition("test.cbl", 13, 10)),
        wrappedAreaABag.warnings().stream().map(Diagnostic::position).toList());
  }

  @Test
  void suppressesAreaWarningsInFreeFormatAndPreservesThemInFixedSections() {
    String mixed =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FREE-CLEAN.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-NEG PIC S9(2) VALUE -",
            "05.",
            "01 WS-STR PIC X(10) VALUE \"HI \" & 'THERE'.",
            "PROCEDURE DIVISION.",
            "DISPLAY WS-STR WS-NEG.",
            ">>SOURCE FORMAT FIXED",
            "001200     DISPLAY \"FIXED-OK\".",
            "001300 STOP RUN.");

    DiagnosticBag bag = new DiagnosticBag();
    var pre =
        dev.cblang.frontend.SourcePreprocessor.preprocess(
            "mixed.cbl", mixed, dev.cblang.frontend.SourceFormat.FIXED, bag);
    var tokens = Lexer.tokenize(pre, bag);
    Program p = Parser.parse(tokens, bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertEquals("FREE-CLEAN", p.programId());
    assertEquals(2, p.workingStorage().size());
    assertEquals(
        new BigDecimal("-5"), ((NumericLiteral) p.workingStorage().get(0).initialValue()).value());
    assertEquals("HI THERE", ((StringLiteral) p.workingStorage().get(1).initialValue()).value());
    // Only line 13 ("STOP RUN." at col 8 in FIXED mode) should emit an Area B warning.
    assertEquals(
        List.of(new SourcePosition("mixed.cbl", 13, 8)),
        bag.warnings().stream().map(Diagnostic::position).toList());
  }

  @Test
  void parsesOperandsDisplayMoveAndStopRun() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(
                areaB("DISPLAY \"A\" \"\" +42 -12.34 -.5 0.25 SPACE SPACES"),
                areaB("    ZERO ZEROS ZEROES WS-X"),
                areaB("    WITH NO ADVANCING."),
                areaB("MOVE -99 TO A B C."),
                areaB("STOP RUN.")),
            bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertEquals(3, p.statements().size());

    DisplayStmt disp = assertInstanceOf(DisplayStmt.class, p.statements().get(0));
    assertTrue(disp.noAdvancing());
    assertEquals(12, disp.operands().size());
    assertEquals("A", assertInstanceOf(StringLiteral.class, disp.operands().get(0)).value());
    assertEquals("", assertInstanceOf(StringLiteral.class, disp.operands().get(1)).value());
    NumericLiteral plus42 = assertInstanceOf(NumericLiteral.class, disp.operands().get(2));
    assertEquals("+42", plus42.raw());
    assertEquals(27, plus42.span().startColumn());
    assertEquals(29, plus42.span().endColumn());
    assertEquals("-12.34", assertInstanceOf(NumericLiteral.class, disp.operands().get(3)).raw());
    assertEquals("-.5", assertInstanceOf(NumericLiteral.class, disp.operands().get(4)).raw());
    assertEquals("0.25", assertInstanceOf(NumericLiteral.class, disp.operands().get(5)).raw());
    assertEquals(
        FigurativeKind.SPACE,
        assertInstanceOf(FigurativeLiteral.class, disp.operands().get(6)).kind());
    assertEquals(
        FigurativeKind.SPACE,
        assertInstanceOf(FigurativeLiteral.class, disp.operands().get(7)).kind());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, disp.operands().get(8)).kind());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, disp.operands().get(9)).kind());
    assertEquals(
        FigurativeKind.ZERO,
        assertInstanceOf(FigurativeLiteral.class, disp.operands().get(10)).kind());
    assertEquals("WS-X", assertInstanceOf(IdentifierRef.class, disp.operands().get(11)).name());

    MoveStmt move = assertInstanceOf(MoveStmt.class, p.statements().get(1));
    assertEquals("-99", assertInstanceOf(NumericLiteral.class, move.source()).raw());
    assertEquals(List.of("A", "B", "C"), move.targets().stream().map(IdentifierRef::name).toList());

    assertInstanceOf(StopRunStmt.class, p.statements().get(2));

    // Invalid DISPLAY, MOVE, STOP forms
    List<String> invalidSnippets =
        List.of(
            "DISPLAY.",
            "DISPLAY WITH.",
            "DISPLAY \"X\" WITH.",
            "DISPLAY \"X\" WITH NO.",
            "DISPLAY -WS-A.",
            "MOVE 1 TO 2.",
            "MOVE 1 TO ZERO.",
            "MOVE TO A.",
            "MOVE 1 TO.",
            "STOP.",
            "STOP 0.");
    for (String snippet : invalidSnippets) {
      DiagnosticBag errBag = new DiagnosticBag();
      Program ep = parseProcedure(areaB(snippet), errBag);
      assertNotNull(ep);
      assertTrue(errBag.hasErrors(), "Expected error for: " + snippet);
    }
  }

  @Test
  void parsesArithmeticStatementsAndRejectsInvalidForms() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(
                areaB("ADD 1 2 TO A B."),
                areaB("ADD 1 2 TO 3 GIVING C D."),
                areaB("ADD A B GIVING C."),
                areaB("SUBTRACT 1 2 FROM A B."),
                areaB("SUBTRACT 1 FROM 100 GIVING C D."),
                areaB("MULTIPLY 3 BY A B."),
                areaB("MULTIPLY A BY 2 GIVING C D."),
                areaB("DIVIDE 2 INTO A B."),
                areaB("DIVIDE 2 INTO 10 GIVING Q REMAINDER R."),
                areaB("DIVIDE 10 BY 3 GIVING Q1 Q2."),
                areaB("DIVIDE 10 BY 3 GIVING Q REMAINDER R.")),
            bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertEquals(11, p.statements().size());

    AddStmt add1 = assertInstanceOf(AddStmt.class, p.statements().get(0));
    assertEquals(2, add1.addends().size());
    assertEquals(2, add1.toOperands().size());
    assertTrue(add1.givingTargets().isEmpty());

    AddStmt add2 = assertInstanceOf(AddStmt.class, p.statements().get(1));
    assertEquals(2, add2.addends().size());
    assertEquals(1, add2.toOperands().size());
    assertEquals(2, add2.givingTargets().size());

    AddStmt add3 = assertInstanceOf(AddStmt.class, p.statements().get(2));
    assertEquals(2, add3.addends().size());
    assertTrue(add3.toOperands().isEmpty());
    assertEquals(1, add3.givingTargets().size());

    SubtractStmt sub2 = assertInstanceOf(SubtractStmt.class, p.statements().get(4));
    assertEquals("100", assertInstanceOf(NumericLiteral.class, sub2.fromOperands().get(0)).raw());
    assertEquals(2, sub2.givingTargets().size());

    MultiplyStmt mul2 = assertInstanceOf(MultiplyStmt.class, p.statements().get(6));
    assertEquals("A", assertInstanceOf(IdentifierRef.class, mul2.factor()).name());
    assertEquals("2", assertInstanceOf(NumericLiteral.class, mul2.byOperands().get(0)).raw());
    assertEquals(2, mul2.givingTargets().size());

    DivideStmt div1 = assertInstanceOf(DivideStmt.class, p.statements().get(7));
    assertEquals(DivideForm.INTO, div1.form());
    assertNull(div1.remainderTarget());

    DivideStmt div2 = assertInstanceOf(DivideStmt.class, p.statements().get(8));
    assertEquals(DivideForm.INTO, div2.form());
    assertEquals("R", div2.remainderTarget().name());

    DivideStmt div3 = assertInstanceOf(DivideStmt.class, p.statements().get(9));
    assertEquals(DivideForm.BY, div3.form());
    assertEquals(2, div3.givingTargets().size());
    assertNull(div3.remainderTarget());

    DivideStmt div4 = assertInstanceOf(DivideStmt.class, p.statements().get(10));
    assertEquals(DivideForm.BY, div4.form());
    assertEquals(1, div4.givingTargets().size());
    assertEquals("R", div4.remainderTarget().name());

    // Key DIVIDE structural rules with exact diagnostics
    DiagnosticBag divByBag = new DiagnosticBag();
    parseProcedure(areaB("DIVIDE A BY B."), divByBag);
    assertTrue(hasErrorContaining(divByBag, "DIVIDE ... BY requires a GIVING clause"));

    DiagnosticBag divRemNoGivBag = new DiagnosticBag();
    parseProcedure(areaB("DIVIDE A INTO B REMAINDER R."), divRemNoGivBag);
    assertTrue(hasErrorContaining(divRemNoGivBag, "REMAINDER requires a GIVING clause"));

    DiagnosticBag divMultiGivRemBag = new DiagnosticBag();
    parseProcedure(areaB("DIVIDE A BY B GIVING Q1 Q2 REMAINDER R."), divMultiGivRemBag);
    assertTrue(hasErrorContaining(divMultiGivRemBag, "allows only a single GIVING target"));

    // Invalid arithmetic statements
    List<String> invalid =
        List.of(
            "ADD A GIVING C.",
            "ADD A TO B C GIVING D.",
            "ADD A TO 5.",
            "ADD A B GIVING 5.",
            "SUBTRACT A B.",
            "SUBTRACT A FROM B C GIVING D.",
            "SUBTRACT A FROM 5.",
            "MULTIPLY A B BY C.",
            "MULTIPLY A BY B C GIVING D.",
            "MULTIPLY A BY 5.",
            "DIVIDE A INTO 5.",
            "DIVIDE A INTO B C GIVING Q.",
            "DIVIDE A BY B GIVING Q REMAINDER 5.",
            "DIVIDE A BY B GIVING Q REMAINDER R1 R2.",
            "DIVIDE A BY B GIVING Q REMAINDER.");
    for (String stmt : invalid) {
      DiagnosticBag errBag = new DiagnosticBag();
      Program ep = parseProcedure(areaB(stmt), errBag);
      assertNotNull(ep);
      assertTrue(errBag.hasErrors(), "Expected error for: " + stmt);
    }
  }

  @Test
  void parsesComputeWithIsoCobol85Precedence() {
    // Multi-target COMPUTE and EQUAL keyword
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(areaB("COMPUTE A B = 1 + 2."), areaB("COMPUTE C EQUAL A * 3.")), bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    ComputeStmt c1 = assertInstanceOf(ComputeStmt.class, p.statements().get(0));
    assertEquals(List.of("A", "B"), c1.targets().stream().map(ArithmeticTarget::name).toList());
    ComputeStmt c2 = assertInstanceOf(ComputeStmt.class, p.statements().get(1));
    assertEquals(List.of("C"), c2.targets().stream().map(ArithmeticTarget::name).toList());

    // A + B * C == A + (B * C)
    BinaryExpr addMul = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("A + B * C"));
    assertEquals(BinaryOp.ADD, addMul.op());
    assertId(addMul.left(), "A");
    BinaryExpr mul = assertInstanceOf(BinaryExpr.class, addMul.right());
    assertEquals(BinaryOp.MUL, mul.op());
    assertId(mul.left(), "B");
    assertId(mul.right(), "C");

    // A - B - C == (A - B) - C
    BinaryExpr subLeft = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("A - B - C"));
    assertEquals(BinaryOp.SUB, subLeft.op());
    assertEquals(BinaryOp.SUB, assertInstanceOf(BinaryExpr.class, subLeft.left()).op());
    assertId(subLeft.right(), "C");

    // A / B * C == (A / B) * C
    BinaryExpr divMul = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("A / B * C"));
    assertEquals(BinaryOp.MUL, divMul.op());
    assertEquals(BinaryOp.DIV, assertInstanceOf(BinaryExpr.class, divMul.left()).op());
    assertId(divMul.right(), "C");

    // ISO COBOL-85: -2 ** 2 == (-2) ** 2 (unary binds tighter than **)
    BinaryExpr negPow = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("-2 ** 2"));
    assertEquals(BinaryOp.POW, negPow.op());
    UnaryExpr negTwo = assertInstanceOf(UnaryExpr.class, negPow.left());
    assertEquals(UnaryOp.MINUS, negTwo.op());
    assertNum(negTwo.operand(), "2");
    assertNum(negPow.right(), "2");

    // ISO COBOL-85: 2 ** 3 ** 2 == (2 ** 3) ** 2 (left-associative **)
    BinaryExpr chainPow = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("2 ** 3 ** 2"));
    assertEquals(BinaryOp.POW, chainPow.op());
    BinaryExpr innerPow = assertInstanceOf(BinaryExpr.class, chainPow.left());
    assertEquals(BinaryOp.POW, innerPow.op());
    assertNum(innerPow.left(), "2");
    assertNum(innerPow.right(), "3");
    assertNum(chainPow.right(), "2");

    // ISO COBOL-85: 2 ** -3 == 2 ** (-3) (unary allowed on RHS of **)
    BinaryExpr powNeg = assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("2 ** -3"));
    assertEquals(BinaryOp.POW, powNeg.op());
    assertNum(powNeg.left(), "2");
    UnaryExpr negThree = assertInstanceOf(UnaryExpr.class, powNeg.right());
    assertEquals(UnaryOp.MINUS, negThree.op());
    assertNum(negThree.operand(), "3");

    // -(A + B) * C and +A + -B
    BinaryExpr negGroup =
        assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("-(A + B) * C"));
    assertEquals(BinaryOp.MUL, negGroup.op());
    UnaryExpr negSum = assertInstanceOf(UnaryExpr.class, negGroup.left());
    assertEquals(UnaryOp.MINUS, negSum.op());
    assertEquals(BinaryOp.ADD, assertInstanceOf(BinaryExpr.class, negSum.operand()).op());

    BinaryExpr unaryPlusMinus =
        assertInstanceOf(BinaryExpr.class, parseSingleComputeExpr("+A + -B"));
    assertEquals(BinaryOp.ADD, unaryPlusMinus.op());
    assertEquals(UnaryOp.PLUS, assertInstanceOf(UnaryExpr.class, unaryPlusMinus.left()).op());
    assertEquals(UnaryOp.MINUS, assertInstanceOf(UnaryExpr.class, unaryPlusMinus.right()).op());

    // Invalid COMPUTE forms
    List<String> invalid =
        List.of(
            "COMPUTE = 1.",
            "COMPUTE 5 = 1.",
            "COMPUTE A 1.",
            "COMPUTE A EQUAL TO 1.",
            "COMPUTE A = .",
            "COMPUTE A = (B + 1.",
            "COMPUTE A = ().");
    for (String stmt : invalid) {
      DiagnosticBag errBag = new DiagnosticBag();
      parseProcedure(areaB(stmt), errBag);
      assertTrue(errBag.hasErrors(), "Expected error for: " + stmt);
    }
  }

  @Test
  void parsesConditionsRelationalOperatorsAndDisambiguatesParensAndNot() {
    // Symbolic & English relational operators
    ComparisonCondition eq =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("A IS EQUAL TO B"));
    assertEquals(ComparisonOp.EQ, eq.op());
    assertFalse(eq.negated());

    ComparisonCondition neq =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("A IS NOT EQUAL B"));
    assertEquals(ComparisonOp.EQ, neq.op());
    assertTrue(neq.negated());

    ComparisonCondition gt =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("A GREATER B"));
    assertEquals(ComparisonOp.GT, gt.op());
    ComparisonCondition lt =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("A LESS THAN B"));
    assertEquals(ComparisonOp.LT, lt.op());
    ComparisonCondition ge =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("A GREATER OR EQUAL B"));
    assertEquals(ComparisonOp.GE, ge.op());
    ComparisonCondition le =
        assertInstanceOf(
            ComparisonCondition.class, parseSingleIfCondition("A IS NOT LESS THAN OR EQUAL TO B"));
    assertEquals(ComparisonOp.LE, le.op());
    assertTrue(le.negated());

    // Precedence: OR < AND < NOT
    LogicalCondition prec =
        assertInstanceOf(
            LogicalCondition.class, parseSingleIfCondition("A = 1 OR NOT B = 2 AND C = 3"));
    assertEquals(LogicalOp.OR, prec.op());
    assertInstanceOf(ComparisonCondition.class, prec.left());
    LogicalCondition rhsAnd = assertInstanceOf(LogicalCondition.class, prec.right());
    assertEquals(LogicalOp.AND, rhsAnd.op());
    assertInstanceOf(NotCondition.class, rhsAnd.left());
    assertInstanceOf(ComparisonCondition.class, rhsAnd.right());

    // All 13 mandatory '(' / NOT / OR disambiguation cases
    // 1. (A + 1) = B
    ComparisonCondition c1 =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("(A + 1) = B"));
    assertEquals(BinaryOp.ADD, assertInstanceOf(BinaryExpr.class, c1.left()).op());
    assertEquals(ComparisonOp.EQ, c1.op());

    // 2. (A = B) AND (C = D)
    LogicalCondition c2 =
        assertInstanceOf(LogicalCondition.class, parseSingleIfCondition("(A = B) AND (C = D)"));
    assertEquals(LogicalOp.AND, c2.op());

    // 3. ((A + 1) * 2) > (B - 3)
    ComparisonCondition c3 =
        assertInstanceOf(
            ComparisonCondition.class, parseSingleIfCondition("((A + 1) * 2) > (B - 3)"));
    assertEquals(ComparisonOp.GT, c3.op());
    assertEquals(BinaryOp.MUL, assertInstanceOf(BinaryExpr.class, c3.left()).op());
    assertEquals(BinaryOp.SUB, assertInstanceOf(BinaryExpr.class, c3.right()).op());

    // 4. ((A = B) OR (C = D)) AND E = F
    LogicalCondition c4 =
        assertInstanceOf(
            LogicalCondition.class, parseSingleIfCondition("((A = B) OR (C = D)) AND E = F"));
    assertEquals(LogicalOp.AND, c4.op());
    assertEquals(LogicalOp.OR, assertInstanceOf(LogicalCondition.class, c4.left()).op());

    // 5. (A) = B
    ComparisonCondition c5 =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("(A) = B"));
    assertId(c5.left(), "A");
    assertId(c5.right(), "B");

    // 6. ((A) = B)
    ComparisonCondition c6 =
        assertInstanceOf(ComparisonCondition.class, parseSingleIfCondition("((A) = B)"));
    assertId(c6.left(), "A");
    assertId(c6.right(), "B");

    // 7. NOT (A = B)
    NotCondition c7 = assertInstanceOf(NotCondition.class, parseSingleIfCondition("NOT (A = B)"));
    assertFalse(assertInstanceOf(ComparisonCondition.class, c7.inner()).negated());

    // 8. NOT (A + 1) = B
    NotCondition c8 =
        assertInstanceOf(NotCondition.class, parseSingleIfCondition("NOT (A + 1) = B"));
    ComparisonCondition c8Inner = assertInstanceOf(ComparisonCondition.class, c8.inner());
    assertEquals(BinaryOp.ADD, assertInstanceOf(BinaryExpr.class, c8Inner.left()).op());

    // 9. NOT A = B
    NotCondition c9 = assertInstanceOf(NotCondition.class, parseSingleIfCondition("NOT A = B"));
    assertFalse(assertInstanceOf(ComparisonCondition.class, c9.inner()).negated());

    // 10. NOT A NOT = B
    NotCondition c10 =
        assertInstanceOf(NotCondition.class, parseSingleIfCondition("NOT A NOT = B"));
    assertTrue(assertInstanceOf(ComparisonCondition.class, c10.inner()).negated());

    // 11. ((A + 1) = B) AND NOT ((C - 1) < D)
    LogicalCondition c11 =
        assertInstanceOf(
            LogicalCondition.class, parseSingleIfCondition("((A + 1) = B) AND NOT ((C - 1) < D)"));
    assertEquals(LogicalOp.AND, c11.op());
    assertInstanceOf(ComparisonCondition.class, c11.left());
    NotCondition c11Right = assertInstanceOf(NotCondition.class, c11.right());
    assertEquals(
        ComparisonOp.LT, assertInstanceOf(ComparisonCondition.class, c11Right.inner()).op());

    // 12. A GREATER THAN B OR C = D
    LogicalCondition c12 =
        assertInstanceOf(
            LogicalCondition.class, parseSingleIfCondition("A GREATER THAN B OR C = D"));
    assertEquals(LogicalOp.OR, c12.op());
    assertEquals(ComparisonOp.GT, assertInstanceOf(ComparisonCondition.class, c12.left()).op());
    assertEquals(ComparisonOp.EQ, assertInstanceOf(ComparisonCondition.class, c12.right()).op());

    // 13. A GREATER THAN OR EQUAL TO B OR C = D
    LogicalCondition c13 =
        assertInstanceOf(
            LogicalCondition.class,
            parseSingleIfCondition("A GREATER THAN OR EQUAL TO B OR C = D"));
    assertEquals(LogicalOp.OR, c13.op());
    assertEquals(ComparisonOp.GE, assertInstanceOf(ComparisonCondition.class, c13.left()).op());
    assertEquals(ComparisonOp.EQ, assertInstanceOf(ComparisonCondition.class, c13.right()).op());

    // Linear-time 50-deep nested parentheses (would hang under naive backtracking)
    String open50 = "(".repeat(50);
    String close50 = ")".repeat(50);
    DiagnosticBag deepBag = new DiagnosticBag();
    Program deepProg =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. DEEP-PAREN."),
                areaA("PROCEDURE DIVISION."),
                areaB("IF " + open50 + "A + 1"),
                "000500-    " + close50 + " = B",
                areaB("    DISPLAY \"1\""),
                areaB("END-IF."),
                areaB("IF " + open50 + "A = B"),
                "000900-    " + close50,
                areaB("    DISPLAY \"2\""),
                areaB("END-IF.")),
            deepBag);
    assertFalse(deepBag.hasErrors(), () -> "Errors: " + deepBag.errors());
    assertEquals(2, deepProg.statements().size());

    // Invalid conditions
    List<String> invalidConds =
        List.of(
            "IF A IS B THEN DISPLAY \"X\" END-IF.",
            "IF A NOT B THEN DISPLAY \"X\" END-IF.",
            "IF A NOT IS = B THEN DISPLAY \"X\" END-IF.",
            "IF A GREATER THAN OR C = D THEN DISPLAY \"X\" END-IF.",
            "IF (A + 1) THEN DISPLAY \"X\" END-IF.",
            "IF () THEN DISPLAY \"X\" END-IF.");
    for (String snippet : invalidConds) {
      DiagnosticBag errBag = new DiagnosticBag();
      parseProcedure(areaB(snippet), errBag);
      assertTrue(errBag.hasErrors(), "Expected error for: " + snippet);
    }
  }

  @Test
  void parsesIfElseEndIfAndPeriodScopedNesting() {
    // 1. Structured IF/ELSE/END-IF, period-terminated nested IF, inner END-IF inside period-IF,
    //    dangling ELSE, nested IF...ELSE closed by enclosing ELSE, multi-statement sentences &
    // empty periods.
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(
                areaB("."),
                areaB("IF A = 1 THEN"),
                areaB("    DISPLAY \"1\""),
                areaB("ELSE"),
                areaB("    DISPLAY \"2\""),
                areaB("END-IF"),
                areaB("DISPLAY \"AFTER\"."),
                // Period closes both open IFs
                areaB("IF A = 1"),
                areaB("    IF B = 2"),
                areaB("        DISPLAY \"NESTED\"."),
                // Inner END-IF inside outer period-terminated IF
                areaB("IF A = 1"),
                areaB("    IF B = 2"),
                areaB("        DISPLAY \"IN\""),
                areaB("    END-IF"),
                areaB("    DISPLAY \"OUT\"."),
                // Dangling ELSE binds to innermost open IF
                areaB("IF A = 1"),
                areaB("    IF B = 2"),
                areaB("        DISPLAY \"T\""),
                areaB("    ELSE"),
                areaB("        DISPLAY \"E\"."),
                // Nested IF...ELSE implicitly closed by enclosing IF's ELSE
                areaB("IF A = 1"),
                areaB("    IF B = 2"),
                areaB("        DISPLAY \"1\""),
                areaB("    ELSE"),
                areaB("        DISPLAY \"2\""),
                areaB("ELSE"),
                areaB("    DISPLAY \"3\"."),
                areaB("STOP RUN.")),
            bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());
    assertEquals(7, p.statements().size());

    // Sentence 1: IfStmt + DisplayStmt
    IfStmt s0 = assertInstanceOf(IfStmt.class, p.statements().get(0));
    assertEquals(1, s0.thenBranch().size());
    assertEquals(1, s0.elseBranch().size());
    assertInstanceOf(DisplayStmt.class, p.statements().get(1));

    // Period-closed nested IF
    IfStmt s2 = assertInstanceOf(IfStmt.class, p.statements().get(2));
    assertEquals(1, s2.thenBranch().size());
    assertTrue(s2.elseBranch().isEmpty());
    IfStmt s2Inner = assertInstanceOf(IfStmt.class, s2.thenBranch().get(0));
    assertEquals(1, s2Inner.thenBranch().size());
    assertTrue(s2Inner.elseBranch().isEmpty());

    // Inner END-IF + trailing statement inside outer period-IF
    IfStmt s3 = assertInstanceOf(IfStmt.class, p.statements().get(3));
    assertEquals(2, s3.thenBranch().size());
    assertInstanceOf(IfStmt.class, s3.thenBranch().get(0));
    assertInstanceOf(DisplayStmt.class, s3.thenBranch().get(1));

    // Dangling ELSE bound to inner IF
    IfStmt s4 = assertInstanceOf(IfStmt.class, p.statements().get(4));
    assertTrue(s4.elseBranch().isEmpty());
    IfStmt s4Inner = assertInstanceOf(IfStmt.class, s4.thenBranch().get(0));
    assertEquals(1, s4Inner.elseBranch().size());

    // Inner IF...ELSE closed by outer ELSE
    IfStmt s5 = assertInstanceOf(IfStmt.class, p.statements().get(5));
    assertEquals(1, s5.thenBranch().size());
    assertEquals(1, s5.elseBranch().size());
    IfStmt s5Inner = assertInstanceOf(IfStmt.class, s5.thenBranch().get(0));
    assertEquals(1, s5Inner.thenBranch().size());
    assertEquals(1, s5Inner.elseBranch().size());

    // Inner '.' closes outer IF -> trailing END-IF errors as stray
    DiagnosticBag innerDotBag = new DiagnosticBag();
    parseProcedure(
        fixedLines(
            areaB("IF A = 1"),
            areaB("    IF B = 2"),
            areaB("        DISPLAY \"X\"."),
            areaB("END-IF.")),
        innerDotBag);
    assertTrue(hasErrorContaining(innerDotBag, "Unexpected 'END-IF'"));

    // Stray ELSE/END-IF, duplicate ELSE, empty branches, unclosed IF at EOF, missing '.' before EOF
    List<List<String>> invalidWithExpected =
        List.of(
            List.of("ELSE.", "Unexpected 'ELSE'"),
            List.of("END-IF.", "Unexpected 'END-IF'"),
            List.of("IF A = 1 STOP RUN ELSE STOP RUN ELSE STOP RUN END-IF.", "Duplicate 'ELSE'"),
            List.of("IF A = 1 END-IF.", "THEN branch"),
            List.of("IF A = 1 STOP RUN ELSE END-IF.", "ELSE branch"),
            List.of("IF A = 1 DISPLAY \"1\"", "Unterminated IF"),
            List.of("DISPLAY \"NO-DOT\"", "Expected '.' at end of sentence"));
    for (List<String> entry : invalidWithExpected) {
      DiagnosticBag errBag = new DiagnosticBag();
      parseProcedure(areaB(entry.get(0)), errBag);
      assertTrue(
          hasErrorContaining(errBag, entry.get(1)),
          "Expected '" + entry.get(1) + "' for: " + entry.get(0) + ", got: " + errBag.errors());
    }
  }

  @Test
  void reportsPhase2ProcedureConstructsAndRecoversSafely() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(
                areaA("MAIN-SEC SECTION."),
                areaA("MAIN-PARA."),
                areaB("PERFORM OTHER-PARA."),
                areaB("GO TO OTHER-PARA."),
                areaB("EVALUATE WS-X END-EVALUATE."),
                areaB("IF A = 1 NEXT SENTENCE END-IF."),
                areaB("DISPLAY \"RECOVERED\"."),
                areaB("STOP RUN.")),
            bag);

    assertTrue(hasErrorContaining(bag, "'NEXT SENTENCE' is not supported"));
    assertEquals(1, p.sections().size());
    assertEquals("MAIN-SEC", p.sections().get(0).name());
    assertEquals(1, p.sections().get(0).paragraphs().size());
    List<Statement> paraStmts = p.sections().get(0).paragraphs().get(0).statements();
    assertInstanceOf(DisplayStmt.class, paraStmts.get(paraStmts.size() - 2));
    assertInstanceOf(StopRunStmt.class, paraStmts.get(paraStmts.size() - 1));

    // Trailing GO TO after operand/target lists parses cleanly without swallowing GO as operand
    List<String> trailingGoTo =
        List.of(
            "DISPLAY A GO TO DONE.",
            "MOVE 1 TO A GO TO DONE.",
            "MOVE 1 TO GO GO TO DONE.",
            "ADD 1 TO A GO TO DONE.",
            "IF A = 1 GO TO DONE END-IF.");
    for (String sentence : trailingGoTo) {
      DiagnosticBag goBag = new DiagnosticBag();
      parseProcedure(areaB(sentence), goBag);
      assertFalse(
          goBag.hasErrors(), "Expected no errors for: " + sentence + ", got: " + goBag.errors());
    }

    // Valid Phase 1 variables named ON, SIZE, ERROR, GO, NEXT must not trigger false Phase 2 errors
    DiagnosticBag validVarBag = new DiagnosticBag();
    Program validVars =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. CONTEXT-VARS."),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 ON PIC 9(4)."),
                areaA("01 SIZE PIC 9(4)."),
                areaA("01 ERROR PIC 9(4)."),
                areaA("01 GO PIC 9(4)."),
                areaA("01 NEXT PIC 9(4)."),
                areaA("01 WS-A PIC 9(4)."),
                areaA("PROCEDURE DIVISION."),
                areaB("MOVE GO TO NEXT."),
                areaB("MOVE GO TO GO."),
                areaB("ADD GO TO ON."),
                areaB("ADD 1 GO TO ON."),
                areaB("ADD GO TO 5 GIVING ON."),
                areaB("ADD SIZE ERROR TO WS-A."),
                areaB("ADD ON SIZE ERROR TO WS-A."),
                areaB("SUBTRACT SIZE ERROR FROM WS-A."),
                areaB("SUBTRACT ON SIZE ERROR FROM WS-A."),
                areaB("MOVE 1 TO SIZE ERROR."),
                areaB("MOVE 1 TO ON SIZE ERROR."),
                areaB("DISPLAY SIZE ERROR."),
                areaB("DISPLAY ON SIZE ERROR."),
                areaB("COMPUTE SIZE ERROR = 1."),
                areaB("COMPUTE ON SIZE ERROR = ON + SIZE + ERROR + GO."),
                areaB("ADD 1 2 GIVING SIZE ERROR."),
                areaB("SUBTRACT 1 FROM 2 GIVING SIZE ERROR."),
                areaB("MULTIPLY 1 BY 2 GIVING SIZE ERROR."),
                areaB("DIVIDE 1 BY 2 GIVING SIZE ERROR."),
                areaB("DIVIDE 1 BY 2 GIVING ON REMAINDER SIZE."),
                areaB("IF GO = ON MOVE GO TO NEXT END-IF."),
                areaB("STOP RUN.")),
            validVarBag);
    assertFalse(validVarBag.hasErrors(), () -> "False Phase 2 errors: " + validVarBag.errors());
    assertFalse(validVarBag.hasWarnings(), () -> "Unexpected warnings: " + validVarBag.warnings());
    assertEquals(6, validVars.workingStorage().size());
    assertEquals(22, validVars.statements().size());

    MoveStmt mvGoNext = assertInstanceOf(MoveStmt.class, validVars.statements().get(0));
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, mvGoNext.source()).name());
    assertEquals(List.of("NEXT"), mvGoNext.targets().stream().map(IdentifierRef::name).toList());

    MoveStmt mvGoGo = assertInstanceOf(MoveStmt.class, validVars.statements().get(1));
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, mvGoGo.source()).name());
    assertEquals(List.of("GO"), mvGoGo.targets().stream().map(IdentifierRef::name).toList());

    AddStmt addGoOn = assertInstanceOf(AddStmt.class, validVars.statements().get(2));
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, addGoOn.addends().get(0)).name());
    assertEquals("ON", assertInstanceOf(IdentifierRef.class, addGoOn.toOperands().get(0)).name());

    AddStmt add1GoOn = assertInstanceOf(AddStmt.class, validVars.statements().get(3));
    assertEquals(2, add1GoOn.addends().size());
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, add1GoOn.addends().get(1)).name());

    AddStmt addGo5Giving = assertInstanceOf(AddStmt.class, validVars.statements().get(4));
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, addGo5Giving.addends().get(0)).name());
    assertEquals(
        "5", assertInstanceOf(NumericLiteral.class, addGo5Giving.toOperands().get(0)).raw());
    assertEquals(
        List.of("ON"), addGo5Giving.givingTargets().stream().map(ArithmeticTarget::name).toList());

    AddStmt addOnSizeErr = assertInstanceOf(AddStmt.class, validVars.statements().get(6));
    assertEquals(3, addOnSizeErr.addends().size());

    MoveStmt mvOnSizeErr = assertInstanceOf(MoveStmt.class, validVars.statements().get(10));
    assertEquals(
        List.of("ON", "SIZE", "ERROR"),
        mvOnSizeErr.targets().stream().map(IdentifierRef::name).toList());

    DisplayStmt dispOnSizeErr = assertInstanceOf(DisplayStmt.class, validVars.statements().get(12));
    assertEquals(3, dispOnSizeErr.operands().size());

    ComputeStmt compOnSizeErr = assertInstanceOf(ComputeStmt.class, validVars.statements().get(14));
    assertEquals(
        List.of("ON", "SIZE", "ERROR"),
        compOnSizeErr.targets().stream().map(ArithmeticTarget::name).toList());

    AddStmt addGivingSizeErr = assertInstanceOf(AddStmt.class, validVars.statements().get(15));
    assertEquals(
        List.of("SIZE", "ERROR"),
        addGivingSizeErr.givingTargets().stream().map(ArithmeticTarget::name).toList());

    DivideStmt divRemSize = assertInstanceOf(DivideStmt.class, validVars.statements().get(19));
    assertEquals(
        List.of("ON"), divRemSize.givingTargets().stream().map(ArithmeticTarget::name).toList());
    assertEquals("SIZE", divRemSize.remainderTarget().name());

    IfStmt ifGoOn = assertInstanceOf(IfStmt.class, validVars.statements().get(20));
    assertEquals(1, ifGoOn.thenBranch().size());
    MoveStmt innerMove = assertInstanceOf(MoveStmt.class, ifGoOn.thenBranch().get(0));
    assertEquals("GO", assertInstanceOf(IdentifierRef.class, innerMove.source()).name());
    assertEquals(List.of("NEXT"), innerMove.targets().stream().map(IdentifierRef::name).toList());
  }

  @Test
  void handlesAdversarialErrorRecoveryAndDeepNestingGuard() {
    // Broken statements & broken IF condition followed by valid statements
    DiagnosticBag recBag = new DiagnosticBag();
    Program rec =
        parseProcedure(
            fixedLines(
                areaB("+ * /."),
                areaB("IF A IS B"),
                areaB("    DISPLAY \"THEN\""),
                areaB("ELSE"),
                areaB("    DISPLAY \"ELSE\""),
                areaB("END-IF."),
                areaB("MOVE 1 2 3."),
                areaB("DISPLAY \"SURVIVED\"."),
                areaB("STOP RUN.")),
            recBag);
    assertNotNull(rec);
    assertTrue(recBag.hasErrors());
    assertEquals(2, rec.statements().size());
    assertInstanceOf(DisplayStmt.class, rec.statements().get(0));
    assertInstanceOf(StopRunStmt.class, rec.statements().get(1));

    // Stress nesting depth guard (> 128): 400 nested '(' in COMPUTE & IF, 400 NOT, 400 IF
    String open400 = "(".repeat(400);
    String close400 = ")".repeat(400);
    SourceSpan pt = SourceSpan.point(new SourcePosition("stress.cbl", 1, 12));

    // Build direct token stream for 400-deep COMPUTE and IF without hitting 72-col line limits
    DiagnosticBag computeDepthBag = new DiagnosticBag();
    List<Token> deepComputeTokens = buildProgramTokens(pt, buildNestedParenTokens(pt, 400, true));
    Program deepCompute = Parser.parse(deepComputeTokens, computeDepthBag);
    assertNotNull(deepCompute);
    assertTrue(hasErrorContaining(computeDepthBag, "Maximum nesting depth"));

    DiagnosticBag ifDepthBag = new DiagnosticBag();
    List<Token> deepIfTokens = buildProgramTokens(pt, buildNestedParenTokens(pt, 400, false));
    Program deepIf = Parser.parse(deepIfTokens, ifDepthBag);
    assertNotNull(deepIf);
    assertTrue(hasErrorContaining(ifDepthBag, "Maximum nesting depth"));

    // 400 nested NOTs and 300 nested IFs hit depth guard cleanly
    ArrayList<Token> deepNotProc = new ArrayList<>();
    deepNotProc.add(new Token(TokenType.IF, "IF", pt));
    for (int i = 0; i < 400; i++) {
      deepNotProc.add(new Token(TokenType.NOT, "NOT", pt));
    }
    deepNotProc.add(new Token(TokenType.IDENT, "A", pt));
    deepNotProc.add(new Token(TokenType.EQ, "=", pt));
    deepNotProc.add(new Token(TokenType.IDENT, "B", pt));
    deepNotProc.add(new Token(TokenType.STOP, "STOP", pt));
    deepNotProc.add(new Token(TokenType.RUN, "RUN", pt));
    deepNotProc.add(new Token(TokenType.PERIOD, ".", pt));
    DiagnosticBag deepNotBag = new DiagnosticBag();
    assertNotNull(Parser.parse(buildProgramTokens(pt, deepNotProc), deepNotBag));
    assertTrue(hasErrorContaining(deepNotBag, "Maximum nesting depth"));

    ArrayList<Token> deepNestedIfProc = new ArrayList<>();
    for (int i = 0; i < 300; i++) {
      deepNestedIfProc.add(new Token(TokenType.IF, "IF", pt));
      deepNestedIfProc.add(new Token(TokenType.IDENT, "A", pt));
      deepNestedIfProc.add(new Token(TokenType.EQ, "=", pt));
      deepNestedIfProc.add(new Token(TokenType.NUMBER, "1", pt));
    }
    deepNestedIfProc.add(new Token(TokenType.STOP, "STOP", pt));
    deepNestedIfProc.add(new Token(TokenType.RUN, "RUN", pt));
    deepNestedIfProc.add(new Token(TokenType.PERIOD, ".", pt));
    DiagnosticBag deepNestedIfBag = new DiagnosticBag();
    assertNotNull(Parser.parse(buildProgramTokens(pt, deepNestedIfProc), deepNestedIfBag));
    assertTrue(hasErrorContaining(deepNestedIfBag, "Maximum nesting depth"));

    // Also verify via fixed-format preprocessor using '-' continuations
    StringBuilder continuedParens = new StringBuilder();
    continuedParens.append(areaB("COMPUTE A = "));
    String chunk = open400 + "1" + close400 + ".";
    int offset = 0;
    continuedParens.append(chunk, 0, 50).append('\n');
    offset = 50;
    while (offset < chunk.length()) {
      int end = Math.min(chunk.length(), offset + 50);
      continuedParens.append("      -    ").append(chunk, offset, end).append('\n');
      offset = end;
    }
    continuedParens.append(areaB("STOP RUN."));
    DiagnosticBag contDepthBag = new DiagnosticBag();
    Program contDepth = parseProcedure(continuedParens.toString(), contDepthBag);
    assertNotNull(contDepth);
    assertTrue(hasErrorContaining(contDepthBag, "Maximum nesting depth"));
    assertTrue(contDepth.statements().stream().anyMatch(StopRunStmt.class::isInstance));

    // BUG-2: Exact 128 pass vs 129 fail across all 5 left-associative binary/logical chains (+, *,
    // **, OR, AND).
    for (TokenType opType : List.of(TokenType.PLUS, TokenType.STAR, TokenType.STAR_STAR)) {
      String lexeme =
          switch (opType) {
            case PLUS -> "+";
            case STAR -> "*";
            case STAR_STAR -> "**";
            default -> throw new AssertionError();
          };
      DiagnosticBag passBag = new DiagnosticBag();
      Program passProg =
          Parser.parse(
              buildProgramTokens(pt, buildFlatExprChainTokens(pt, opType, lexeme, 128)), passBag);
      assertFalse(
          passBag.hasErrors(), () -> "128 " + lexeme + " ops should pass: " + passBag.errors());
      assertEquals(2, passProg.statements().size());

      DiagnosticBag failBag = new DiagnosticBag();
      Program failProg =
          Parser.parse(
              buildProgramTokens(pt, buildFlatExprChainTokens(pt, opType, lexeme, 129)), failBag);
      assertTrue(
          hasErrorContaining(failBag, "Maximum nesting depth (128) exceeded"),
          () -> "129 " + lexeme + " ops should fail: " + failBag.errors());
      assertTrue(
          failProg.statements().stream().anyMatch(StopRunStmt.class::isInstance),
          () -> "Trailing STOP RUN should recover after 129 " + lexeme + " ops");
    }

    for (TokenType opType : List.of(TokenType.OR, TokenType.AND)) {
      String lexeme = opType == TokenType.OR ? "OR" : "AND";
      // Outer IF consumes 1 nesting level, so 127 logical ops == total depth 128 (pass) and 128 ==
      // 129 (fail).
      DiagnosticBag passBag = new DiagnosticBag();
      Program passProg =
          Parser.parse(
              buildProgramTokens(pt, buildFlatCondChainTokens(pt, opType, lexeme, 127)), passBag);
      assertFalse(
          passBag.hasErrors(), () -> "127 " + lexeme + " ops should pass: " + passBag.errors());
      assertEquals(2, passProg.statements().size());

      DiagnosticBag failBag = new DiagnosticBag();
      Program failProg =
          Parser.parse(
              buildProgramTokens(pt, buildFlatCondChainTokens(pt, opType, lexeme, 128)), failBag);
      assertTrue(
          hasErrorContaining(failBag, "Maximum nesting depth (128) exceeded"),
          () -> "128 " + lexeme + " ops should fail: " + failBag.errors());
      assertTrue(
          failProg.statements().stream().anyMatch(StopRunStmt.class::isInstance),
          () -> "Trailing STOP RUN should recover after 128 " + lexeme + " ops");
    }

    // Combined IF (64) + '+' chain (64 pass vs 65 fail) + trailing STOP RUN recovery.
    DiagnosticBag combinedPassBag = new DiagnosticBag();
    Parser.parse(buildProgramTokens(pt, buildCombinedIfAndPlusTokens(pt, 64, 64)), combinedPassBag);
    assertFalse(
        combinedPassBag.hasErrors(),
        () -> "Combined depth 128 should pass: " + combinedPassBag.errors());

    DiagnosticBag combinedFailBag = new DiagnosticBag();
    Program combinedFailProg =
        Parser.parse(
            buildProgramTokens(pt, buildCombinedIfAndPlusTokens(pt, 64, 65)), combinedFailBag);
    assertTrue(
        hasErrorContaining(combinedFailBag, "Maximum nesting depth (128) exceeded"),
        () -> "Combined depth 129 should fail: " + combinedFailBag.errors());
    assertTrue(combinedFailProg.statements().stream().anyMatch(StopRunStmt.class::isInstance));

    // Mixed-precedence left-spine AST height (no parens): 42 ** + 43 * + 43 + == 128 pass, 43+43+43
    // == 129 fail, 64+64+64 fail.
    DiagnosticBag mixedPassBag = new DiagnosticBag();
    Program mixedPass =
        Parser.parse(
            buildProgramTokens(pt, buildMixedPrecExprTokens(pt, 42, 43, 43)), mixedPassBag);
    assertFalse(
        mixedPassBag.hasErrors(),
        () -> "Mixed precedence height 128 should pass: " + mixedPassBag.errors());
    assertEquals(2, mixedPass.statements().size());

    for (int[] counts : new int[][] {{43, 43, 43}, {64, 64, 64}}) {
      DiagnosticBag mixedFailBag = new DiagnosticBag();
      Program mixedFail =
          Parser.parse(
              buildProgramTokens(pt, buildMixedPrecExprTokens(pt, counts[0], counts[1], counts[2])),
              mixedFailBag);
      assertTrue(
          hasErrorContaining(mixedFailBag, "Maximum nesting depth (128) exceeded"),
          () ->
              "Mixed precedence "
                  + Arrays.toString(counts)
                  + " should fail: "
                  + mixedFailBag.errors());
      assertTrue(mixedFail.statements().stream().anyMatch(StopRunStmt.class::isInstance));
    }

    // Parenthesized expression & condition left-spine compounding (10x20 and 20x20) must not bypass
    // AST height limit.
    for (int parens : new int[] {10, 20}) {
      DiagnosticBag parenExprBag = new DiagnosticBag();
      Program parenExprProg =
          Parser.parse(
              buildProgramTokens(pt, buildCompoundedParenPlusTokens(pt, parens, 20)), parenExprBag);
      assertTrue(
          hasErrorContaining(parenExprBag, "Maximum nesting depth (128) exceeded"),
          () -> parens + "x20 paren '+' should fail: " + parenExprBag.errors());
      assertTrue(parenExprProg.statements().stream().anyMatch(StopRunStmt.class::isInstance));

      DiagnosticBag parenCondBag = new DiagnosticBag();
      Program parenCondProg =
          Parser.parse(
              buildProgramTokens(pt, buildCompoundedParenOrTokens(pt, parens, 20)), parenCondBag);
      assertTrue(
          hasErrorContaining(parenCondBag, "Maximum nesting depth (128) exceeded"),
          () -> parens + "x20 paren 'OR' should fail: " + parenCondBag.errors());
      assertTrue(parenCondProg.statements().stream().anyMatch(StopRunStmt.class::isInstance));
    }

    // IF 1 ** 1 ** ... = 1: outer IF uses 1 depth, so 127 ** passes and 128 ** fails with STOP RUN
    // recovery.
    DiagnosticBag ifPowPassBag = new DiagnosticBag();
    Program ifPowPass =
        Parser.parse(buildProgramTokens(pt, buildIfPowTokens(pt, 127)), ifPowPassBag);
    assertFalse(
        ifPowPassBag.hasErrors(), () -> "IF with 127 ** should pass: " + ifPowPassBag.errors());
    assertEquals(2, ifPowPass.statements().size());

    DiagnosticBag ifPowFailBag = new DiagnosticBag();
    Program ifPowFail =
        Parser.parse(buildProgramTokens(pt, buildIfPowTokens(pt, 128)), ifPowFailBag);
    assertTrue(
        hasErrorContaining(ifPowFailBag, "Maximum nesting depth (128) exceeded"),
        () -> "IF with 128 ** should fail: " + ifPowFailBag.errors());
    assertTrue(ifPowFail.statements().stream().anyMatch(StopRunStmt.class::isInstance));
  }

  private static List<Token> buildFlatExprChainTokens(
      SourceSpan pt, TokenType opType, String lexeme, int opCount) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.COMPUTE, "COMPUTE", pt));
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "1", pt));
    for (int i = 0; i < opCount; i++) {
      list.add(new Token(opType, lexeme, pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildFlatCondChainTokens(
      SourceSpan pt, TokenType opType, String lexeme, int opCount) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.IF, "IF", pt));
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "0", pt));
    for (int i = 0; i < opCount; i++) {
      list.add(new Token(opType, lexeme, pt));
      list.add(new Token(TokenType.IDENT, "A", pt));
      list.add(new Token(TokenType.EQ, "=", pt));
      list.add(new Token(TokenType.NUMBER, "0", pt));
    }
    list.add(new Token(TokenType.DISPLAY, "DISPLAY", pt));
    list.add(new Token(TokenType.STRING, "OK", pt));
    list.add(new Token(TokenType.END_IF, "END-IF", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildCombinedIfAndPlusTokens(
      SourceSpan pt, int ifCount, int plusCount) {
    ArrayList<Token> list = new ArrayList<>();
    for (int i = 0; i < ifCount; i++) {
      list.add(new Token(TokenType.IF, "IF", pt));
      list.add(new Token(TokenType.IDENT, "A", pt));
      list.add(new Token(TokenType.EQ, "=", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    list.add(new Token(TokenType.COMPUTE, "COMPUTE", pt));
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "1", pt));
    for (int i = 0; i < plusCount; i++) {
      list.add(new Token(TokenType.PLUS, "+", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildMixedPrecExprTokens(
      SourceSpan pt, int powCount, int mulCount, int addCount) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.COMPUTE, "COMPUTE", pt));
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "1", pt));
    for (int i = 0; i < powCount; i++) {
      list.add(new Token(TokenType.STAR_STAR, "**", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    for (int i = 0; i < mulCount; i++) {
      list.add(new Token(TokenType.STAR, "*", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    for (int i = 0; i < addCount; i++) {
      list.add(new Token(TokenType.PLUS, "+", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildCompoundedParenPlusTokens(
      SourceSpan pt, int parenLevels, int opsPerLevel) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.COMPUTE, "COMPUTE", pt));
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    for (int i = 0; i < parenLevels; i++) {
      list.add(new Token(TokenType.LPAREN, "(", pt));
    }
    list.add(new Token(TokenType.NUMBER, "1", pt));
    for (int level = 0; level < parenLevels; level++) {
      for (int i = 0; i < opsPerLevel; i++) {
        list.add(new Token(TokenType.PLUS, "+", pt));
        list.add(new Token(TokenType.NUMBER, "1", pt));
      }
      list.add(new Token(TokenType.RPAREN, ")", pt));
    }
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildCompoundedParenOrTokens(
      SourceSpan pt, int parenLevels, int opsPerLevel) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.IF, "IF", pt));
    for (int i = 0; i < parenLevels; i++) {
      list.add(new Token(TokenType.LPAREN, "(", pt));
    }
    list.add(new Token(TokenType.IDENT, "A", pt));
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "0", pt));
    for (int level = 0; level < parenLevels; level++) {
      for (int i = 0; i < opsPerLevel; i++) {
        list.add(new Token(TokenType.OR, "OR", pt));
        list.add(new Token(TokenType.IDENT, "A", pt));
        list.add(new Token(TokenType.EQ, "=", pt));
        list.add(new Token(TokenType.NUMBER, "0", pt));
      }
      list.add(new Token(TokenType.RPAREN, ")", pt));
    }
    list.add(new Token(TokenType.DISPLAY, "DISPLAY", pt));
    list.add(new Token(TokenType.STRING, "OK", pt));
    list.add(new Token(TokenType.END_IF, "END-IF", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildIfPowTokens(SourceSpan pt, int powCount) {
    ArrayList<Token> list = new ArrayList<>();
    list.add(new Token(TokenType.IF, "IF", pt));
    list.add(new Token(TokenType.NUMBER, "1", pt));
    for (int i = 0; i < powCount; i++) {
      list.add(new Token(TokenType.STAR_STAR, "**", pt));
      list.add(new Token(TokenType.NUMBER, "1", pt));
    }
    list.add(new Token(TokenType.EQ, "=", pt));
    list.add(new Token(TokenType.NUMBER, "1", pt));
    list.add(new Token(TokenType.DISPLAY, "DISPLAY", pt));
    list.add(new Token(TokenType.STRING, "OK", pt));
    list.add(new Token(TokenType.END_IF, "END-IF", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    list.add(new Token(TokenType.STOP, "STOP", pt));
    list.add(new Token(TokenType.RUN, "RUN", pt));
    list.add(new Token(TokenType.PERIOD, ".", pt));
    return list;
  }

  private static List<Token> buildProgramTokens(SourceSpan pt, List<Token> procTokens) {
    SourceSpan areaASpan = SourceSpan.point(new SourcePosition("stress.cbl", 1, 8));
    ArrayList<Token> all = new ArrayList<>();
    all.add(new Token(TokenType.IDENTIFICATION, "IDENTIFICATION", areaASpan));
    all.add(new Token(TokenType.DIVISION, "DIVISION", areaASpan));
    all.add(new Token(TokenType.PERIOD, ".", areaASpan));
    all.add(new Token(TokenType.PROGRAM_ID, "PROGRAM-ID", areaASpan));
    all.add(new Token(TokenType.PERIOD, ".", areaASpan));
    all.add(new Token(TokenType.IDENT, "STRESS", areaASpan));
    all.add(new Token(TokenType.PERIOD, ".", areaASpan));
    all.add(new Token(TokenType.PROCEDURE, "PROCEDURE", areaASpan));
    all.add(new Token(TokenType.DIVISION, "DIVISION", areaASpan));
    all.add(new Token(TokenType.PERIOD, ".", areaASpan));
    all.addAll(procTokens);
    all.add(new Token(TokenType.EOF, "", pt));
    return all;
  }

  private static List<Token> buildNestedParenTokens(SourceSpan pt, int depth, boolean forCompute) {
    ArrayList<Token> list = new ArrayList<>();
    if (forCompute) {
      list.add(new Token(TokenType.COMPUTE, "COMPUTE", pt));
      list.add(new Token(TokenType.IDENT, "A", pt));
      list.add(new Token(TokenType.EQ, "=", pt));
      for (int i = 0; i < depth; i++) {
        list.add(new Token(TokenType.LPAREN, "(", pt));
      }
      list.add(new Token(TokenType.NUMBER, "1", pt));
      for (int i = 0; i < depth; i++) {
        list.add(new Token(TokenType.RPAREN, ")", pt));
      }
      list.add(new Token(TokenType.PERIOD, ".", pt));
    } else {
      list.add(new Token(TokenType.IF, "IF", pt));
      for (int i = 0; i < depth; i++) {
        list.add(new Token(TokenType.LPAREN, "(", pt));
      }
      list.add(new Token(TokenType.IDENT, "A", pt));
      list.add(new Token(TokenType.EQ, "=", pt));
      list.add(new Token(TokenType.IDENT, "B", pt));
      for (int i = 0; i < depth; i++) {
        list.add(new Token(TokenType.RPAREN, ")", pt));
      }
      list.add(new Token(TokenType.THEN, "THEN", pt));
      list.add(new Token(TokenType.DISPLAY, "DISPLAY", pt));
      list.add(new Token(TokenType.STRING, "OK", pt));
      list.add(new Token(TokenType.END_IF, "END-IF", pt));
      list.add(new Token(TokenType.PERIOD, ".", pt));
    }
    return list;
  }

  @Test
  void parsesMilestone22RoundedSizeErrorTerminatorsContinueAndAccept() {
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        parseProcedure(
            fixedLines(
                areaB("ADD 1.6 TO A ROUNDED B END-ADD."),
                areaB("ADD 1 2 GIVING C ROUNDED D END-ADD."),
                areaB("SUBTRACT 0.4 FROM A ROUNDED END-SUBTRACT."),
                areaB("MULTIPLY 2 BY A ROUNDED B END-MULTIPLY."),
                areaB("DIVIDE 3 INTO A ROUNDED END-DIVIDE."),
                areaB("DIVIDE 11 BY 3 GIVING Q ROUNDED REMAINDER R END-DIVIDE."),
                areaB("COMPUTE X ROUNDED Y = A + 1 END-COMPUTE."),
                areaB("DISPLAY \"HI\" WITH NO ADVANCING END-DISPLAY."),
                areaB("CONTINUE."),
                areaB("ACCEPT WS-IN."),
                areaB("ACCEPT WS-D1 FROM DATE."),
                areaB("ACCEPT WS-D2 FROM DATE YYYYMMDD."),
                areaB("ACCEPT WS-D3 FROM DAY."),
                areaB("ACCEPT WS-D4 FROM DAY YYYYDDD."),
                areaB("ACCEPT WS-D5 FROM DAY-OF-WEEK."),
                areaB("ACCEPT WS-T FROM TIME."),
                areaB("ADD 1 TO A"),
                areaB("    ON SIZE ERROR"),
                areaB("        IF B = 1"),
                areaB("            CONTINUE"),
                areaB("    NOT ON SIZE ERROR"),
                areaB("        DISPLAY \"OK\""),
                areaB("END-ADD."),
                areaB("IF A = 1"),
                areaB("    SUBTRACT 1 FROM B"),
                areaB("        SIZE ERROR DISPLAY \"E\""),
                areaB("        NOT SIZE ERROR DISPLAY \"N\""),
                areaB("ELSE"),
                areaB("    CONTINUE"),
                areaB("END-IF."),
                areaB("STOP RUN.")),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Warnings: " + bag.warnings());

    AddStmt addInPlace = assertInstanceOf(AddStmt.class, p.statements().get(0));
    assertTrue(addInPlace.isToRounded(0));
    assertFalse(addInPlace.isToRounded(1));

    AddStmt addGiving = assertInstanceOf(AddStmt.class, p.statements().get(1));
    assertTrue(addGiving.givingTargets().get(0).rounded());
    assertFalse(addGiving.givingTargets().get(1).rounded());

    DivideStmt divRem = assertInstanceOf(DivideStmt.class, p.statements().get(5));
    assertTrue(divRem.givingTargets().get(0).rounded());
    assertEquals("R", divRem.remainderTarget().name());

    ComputeStmt comp = assertInstanceOf(ComputeStmt.class, p.statements().get(6));
    assertTrue(comp.targets().get(0).rounded());
    assertFalse(comp.targets().get(1).rounded());

    assertInstanceOf(DisplayStmt.class, p.statements().get(7));
    assertInstanceOf(ContinueStmt.class, p.statements().get(8));

    assertEquals(
        AcceptSource.STDIN, assertInstanceOf(AcceptStmt.class, p.statements().get(9)).source());
    assertEquals(
        AcceptSource.DATE, assertInstanceOf(AcceptStmt.class, p.statements().get(10)).source());
    assertEquals(
        AcceptSource.DATE_YYYYMMDD,
        assertInstanceOf(AcceptStmt.class, p.statements().get(11)).source());
    assertEquals(
        AcceptSource.DAY, assertInstanceOf(AcceptStmt.class, p.statements().get(12)).source());
    assertEquals(
        AcceptSource.DAY_YYYYDDD,
        assertInstanceOf(AcceptStmt.class, p.statements().get(13)).source());
    assertEquals(
        AcceptSource.DAY_OF_WEEK,
        assertInstanceOf(AcceptStmt.class, p.statements().get(14)).source());
    assertEquals(
        AcceptSource.TIME, assertInstanceOf(AcceptStmt.class, p.statements().get(15)).source());

    AddStmt addSe = assertInstanceOf(AddStmt.class, p.statements().get(16));
    assertEquals(1, addSe.onSizeError().size());
    assertInstanceOf(IfStmt.class, addSe.onSizeError().get(0));
    assertEquals(1, addSe.notOnSizeError().size());

    IfStmt outerIf = assertInstanceOf(IfStmt.class, p.statements().get(17));
    SubtractStmt innerSub = assertInstanceOf(SubtractStmt.class, outerIf.thenBranch().get(0));
    assertEquals(1, innerSub.onSizeError().size());
    assertEquals(1, innerSub.notOnSizeError().size());
    assertInstanceOf(ContinueStmt.class, outerIf.elseBranch().get(0));
  }

  @Test
  void rejectsInvalidMilestone22ConstructsWithCleanRecovery() {
    List<List<String>> badCases =
        List.of(
            List.of("ADD 1 TO 2 ROUNDED.", "ROUNDED cannot be applied to a literal"),
            List.of(
                "ADD 1 TO A ROUNDED GIVING B.",
                "ROUNDED is not allowed on TO operand when GIVING is specified"),
            List.of(
                "DIVIDE 10 BY 3 GIVING Q REMAINDER R ROUNDED.",
                "ROUNDED is not allowed on REMAINDER target"),
            List.of("COMPUTE A ROUNDED ROUNDED = 1.", "Duplicate ROUNDED clause"),
            List.of(
                "ADD 1 TO A ON SIZE ERROR END-ADD.",
                "'ON SIZE ERROR' clause requires at least one statement"),
            List.of(
                "ADD 1 TO A NOT ON SIZE ERROR DISPLAY \"A\" ON SIZE ERROR DISPLAY \"B\" END-ADD.",
                "'ON SIZE ERROR' must precede 'NOT ON SIZE ERROR'"),
            List.of(
                "ADD 1 TO A NOT ON SIZE ERROR DISPLAY \"A\" NOT ON SIZE ERROR DISPLAY \"B\".",
                "Duplicate 'NOT ON SIZE ERROR'"),
            List.of("END-ADD.", "Unexpected 'END-ADD' without matching 'ADD'"),
            List.of("END-DISPLAY.", "Unexpected 'END-DISPLAY' without matching 'DISPLAY'"),
            List.of("ACCEPT 123.", "Target of ACCEPT must be an identifier"),
            List.of(
                "ACCEPT WS-X FROM BOGUS.",
                "Expected 'DATE', 'DAY', 'DAY-OF-WEEK', 'TIME', 'COMMAND-LINE'"));

    for (List<String> entry : badCases) {
      DiagnosticBag bag = new DiagnosticBag();
      parseProcedure(fixedLines(areaB(entry.get(0)), areaB("STOP RUN.")), bag);
      assertTrue(
          hasErrorContaining(bag, entry.get(1)),
          "Expected '" + entry.get(1) + "' for: " + entry.get(0) + ", got: " + bag.errors());
    }
  }

  @Test
  void parsesMilestone23DataClausesQualifiedSubscriptsLevel88SetAndInitialize() {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-PARSE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-CNT PIC 9(2) VALUE 3.",
            "01 WS-REC.",
            "   05 FILLER PIC X(2) VALUE \"AB\".",
            "   05 PIC X(2) VALUE \"CD\".",
            "   05 WS-SIGN-LS PIC S9(3) SIGN IS LEADING SEPARATE CHARACTER.",
            "   05 WS-SIGN-T PIC S9(3) SIGN TRAILING.",
            "   05 WS-CODE PIC 9(2) VALUE 1.",
            "      88 CODE-LOW VALUES ARE 1 2 3 THRU 5.",
            "      88 CODE-HI VALUE 9.",
            "   05 WS-ROW OCCURS 1 TO 5 TIMES DEPENDING ON WS-CNT INDEXED BY IX.",
            "      10 WS-CELL PIC 9(2) OCCURS 2 TIMES.",
            "01 WS-REC-RAW REDEFINES WS-REC PIC X(32).",
            "PROCEDURE DIVISION.",
            "IF CODE-LOW AND NOT CODE-HI THEN",
            "   SET CODE-HI TO TRUE",
            "   SET IX TO 1",
            "   SET IX UP BY 2",
            "   SET IX DOWN BY 1",
            "   MOVE WS-CELL OF WS-ROW(IX, 2) TO WS-CELL(1, 1) IN WS-REC",
            "   INITIALIZE WS-REC REPLACING NUMERIC DATA BY 0 ALPHANUMERIC BY \"*\"",
            "END-IF.",
            "IF (CODE-LOW OR CODE-HI) AND (WS-CNT) = 3 THEN",
            "   CONTINUE",
            "END-IF.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m23_parse.cbl", src, SourceFormat.FIXED, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Unexpected warnings: " + bag.warnings());
    assertEquals(12, p.workingStorage().size());

    DataItem filler1 = p.workingStorage().get(2);
    assertTrue(filler1.filler());
    assertNull(filler1.name());
    DataItem omitted = p.workingStorage().get(3);
    assertTrue(omitted.filler());
    assertNull(omitted.name());

    DataItem signLs = p.workingStorage().get(4);
    assertNotNull(signLs.sign());
    assertEquals(dev.cblang.ast.SignPosition.LEADING, signLs.sign().position());
    assertTrue(signLs.sign().separate());

    DataItem cond88 = p.workingStorage().get(7);
    assertEquals(88, cond88.level());
    assertEquals(3, cond88.conditionValues().size());
    assertTrue(cond88.conditionValues().get(2).isRange());

    DataItem odoRow = p.workingStorage().get(9);
    assertNotNull(odoRow.occurs());
    assertTrue(odoRow.occurs().isVariable());
    assertEquals(1, odoRow.occurs().minTimes());
    assertEquals(5, odoRow.occurs().maxTimes());
    assertEquals("WS-CNT", odoRow.occurs().dependingOn().name());
    assertEquals(List.of("IX"), odoRow.occurs().indexedBy());

    DataItem redef = p.workingStorage().get(11);
    assertEquals("WS-REC", redef.redefinesTarget());

    IfStmt firstIf = assertInstanceOf(IfStmt.class, p.statements().get(0));
    assertInstanceOf(dev.cblang.ast.LogicalCondition.class, firstIf.condition());
    assertInstanceOf(dev.cblang.ast.SetStmt.ToTrue.class, firstIf.thenBranch().get(0));
    assertInstanceOf(dev.cblang.ast.SetStmt.ToValue.class, firstIf.thenBranch().get(1));
    assertInstanceOf(dev.cblang.ast.SetStmt.UpDownBy.class, firstIf.thenBranch().get(2));
    assertInstanceOf(dev.cblang.ast.SetStmt.UpDownBy.class, firstIf.thenBranch().get(3));
    MoveStmt mv = assertInstanceOf(MoveStmt.class, firstIf.thenBranch().get(4));
    IdentifierRef mvSrc = assertInstanceOf(IdentifierRef.class, mv.source());
    assertEquals(List.of("WS-ROW"), mvSrc.qualifiers());
    assertEquals(2, mvSrc.subscripts().size());
    IdentifierRef mvDst = mv.targets().get(0);
    assertEquals(List.of("WS-REC"), mvDst.qualifiers());
    assertEquals(2, mvDst.subscripts().size());
    dev.cblang.ast.InitializeStmt init =
        assertInstanceOf(dev.cblang.ast.InitializeStmt.class, firstIf.thenBranch().get(5));
    assertEquals(2, init.replacing().size());

    // Multiple subscript lists on a single identifier reference must be rejected cleanly.
    for (String badSub : List.of("DISPLAY ITEM(3) OF GRP(2).", "DISPLAY ITEM(1)(2).")) {
      DiagnosticBag subBag = new DiagnosticBag();
      parseProcedure(fixedLines(areaB(badSub), areaB("STOP RUN.")), subBag);
      assertTrue(
          hasErrorContaining(subBag, "multiple subscript lists"),
          "Expected multiple subscript lists error for: " + badSub + ", got: " + subBag.errors());
    }
  }

  @Test
  void parsesMilestone24ParagraphsSectionsPerformEvaluateGoToAndExit() {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-PARSE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-N PIC 9(2) VALUE 3.",
            "01 WS-G.",
            "   05 WS-C PIC 9(2) VALUE 2.",
            "   05 WS-ARR PIC 9(2) OCCURS 3 TIMES.",
            "PROCEDURE DIVISION.",
            "DISPLAY \"LEAD\".",
            "100.",
            "PERFORM 5 TIMES DISPLAY \"A\" END-PERFORM.",
            "PERFORM WS-N TIMES DISPLAY \"B\" END-PERFORM.",
            "PERFORM WS-C OF WS-G TIMES DISPLAY \"C\" END-PERFORM.",
            "PERFORM WS-ARR(1) TIMES DISPLAY \"D\" END-PERFORM.",
            "PERFORM 200 2 TIMES.",
            "PERFORM 200-PARA OF SEC-1 THRU 300-PARA OF SEC-1.",
            "PERFORM WITH TEST AFTER VARYING WS-N FROM 1 BY 1 UNTIL WS-N > 2",
            "   AFTER WS-C FROM 1 BY 1 UNTIL WS-C > 2",
            "   EXIT PERFORM CYCLE",
            "   EXIT PERFORM",
            "END-PERFORM.",
            "EVALUATE WS-N ALSO TRUE",
            "   WHEN 1 THRU 2 ALSO WS-C = 2",
            "   WHEN NOT 5 ALSO ANY",
            "      IF WS-N = 1 DISPLAY \"UNCLOSED-IF\"",
            "   WHEN OTHER",
            "      CONTINUE",
            "END-EVALUATE.",
            "GO TO 200.",
            "GO TO 100 200 DEPENDING ON WS-N.",
            "EXIT PARAGRAPH.",
            "200.",
            "EXIT.",
            "SEC-1 SECTION.",
            "DISPLAY \"SEC-LEAD\".",
            "200-PARA.",
            "EXIT SECTION.",
            "300-PARA.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m24_parse.cbl", src, SourceFormat.FIXED, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertFalse(bag.hasWarnings(), () -> "Unexpected warnings in free format: " + bag.warnings());
    assertEquals(1, p.statements().size());
    assertEquals(2, p.paragraphs().size());
    assertEquals("100", p.paragraphs().get(0).name());
    assertEquals("200", p.paragraphs().get(1).name());
    assertEquals(1, p.sections().size());
    assertEquals("SEC-1", p.sections().get(0).name());
    assertEquals(1, p.sections().get(0).leadingStatements().size());
    assertEquals(2, p.sections().get(0).paragraphs().size());

    List<Statement> stmts100 = p.paragraphs().get(0).statements();
    assertEquals(11, stmts100.size());
    assertTrue(assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(0)).isInline());
    assertTrue(assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(1)).isInline());
    assertTrue(assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(2)).isInline());
    assertTrue(assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(3)).isInline());
    dev.cblang.ast.PerformStmt oolTimes =
        assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(4));
    assertFalse(oolTimes.isInline());
    assertEquals("200", oolTimes.target().name());
    assertInstanceOf(dev.cblang.ast.PerformStmt.PerformLoop.Times.class, oolTimes.loop());
    dev.cblang.ast.PerformStmt oolThru =
        assertInstanceOf(dev.cblang.ast.PerformStmt.class, stmts100.get(5));
    assertEquals("SEC-1", oolThru.target().sectionQualifier());
    assertEquals("300-PARA", oolThru.thruTarget().name());
    dev.cblang.ast.EvaluateStmt eval =
        assertInstanceOf(dev.cblang.ast.EvaluateStmt.class, stmts100.get(7));
    assertEquals(2, eval.subjects().size());
    assertEquals(1, eval.whenBranches().size());
    assertEquals(2, eval.whenBranches().get(0).tuples().size());
    assertEquals(1, eval.whenBranches().get(0).body().size());
    assertInstanceOf(IfStmt.class, eval.whenBranches().get(0).body().get(0));
    assertEquals(1, eval.whenOther().size());

    // Fixed-format Area A warning for paragraph in Area B, and stray WHEN/END-PERFORM recovery
    DiagnosticBag warnBag = new DiagnosticBag();
    parseProcedure(
        fixedLines(
            areaB("BAD-AREA-PARA."), areaB("END-PERFORM."), areaB("WHEN 1."), areaB("STOP RUN.")),
        warnBag);
    assertTrue(warnBag.hasWarnings());
    assertTrue(hasErrorContaining(warnBag, "Unexpected 'END-PERFORM' without matching 'PERFORM'"));
    assertTrue(hasErrorContaining(warnBag, "Unexpected 'WHEN' without matching 'EVALUATE'"));
  }

  @Test
  void parsesSubscriptedQualifiedInlinePerformTimesAndRejectsWhenAfterWhenOther() {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-REG-PARSE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-REC.",
            "   05 WS-N PIC 9 OCCURS 2 TIMES.",
            "PROCEDURE DIVISION.",
            "PERFORM WS-N(1) OF WS-REC TIMES",
            "   DISPLAY \"OK\"",
            "END-PERFORM.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program p =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("m24_reg.cbl", src, SourceFormat.FIXED, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    dev.cblang.ast.PerformStmt perf =
        assertInstanceOf(dev.cblang.ast.PerformStmt.class, p.statements().get(0));
    assertTrue(perf.isInline());
    dev.cblang.ast.PerformStmt.PerformLoop.Times times =
        assertInstanceOf(dev.cblang.ast.PerformStmt.PerformLoop.Times.class, perf.loop());
    IdentifierRef ref = assertInstanceOf(IdentifierRef.class, times.count());
    assertEquals("WS-N", ref.name());
    assertEquals(List.of("WS-REC"), ref.qualifiers());
    assertEquals(1, ref.subscripts().size());

    // WHEN after WHEN OTHER must report a clear parse error
    String badEval =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-WHEN-OTHER-ORDER.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-A PIC 9 VALUE 1.",
            "PROCEDURE DIVISION.",
            "EVALUATE WS-A",
            "   WHEN OTHER",
            "      DISPLAY \"OTHER\"",
            "   WHEN 1",
            "      DISPLAY \"ONE\"",
            "END-EVALUATE.",
            "STOP RUN.");
    DiagnosticBag errBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "m24_when_order.cbl", badEval, SourceFormat.FIXED, errBag),
            errBag),
        errBag);
    assertTrue(
        hasErrorContaining(errBag, "'WHEN OTHER' must be the last WHEN clause in EVALUATE"),
        () -> "Expected WHEN OTHER ordering error, got: " + errBag.errors());
  }

  @Test
  void parsesSequentialFileIoDeclarationsAndStatements() {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FILE-PARSE.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT IN-FILE ASSIGN TO \"in.txt\"",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        ACCESS MODE IS SEQUENTIAL",
            "        FILE STATUS IS WS-ST.",
            "    SELECT OUT-FILE ASSIGN TO OUTDD.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD IN-FILE LABEL RECORDS ARE STANDARD.",
            "01 IN-REC PIC X(40).",
            "FD OUT-FILE.",
            "01 OUT-REC PIC X(40).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST PIC X(2).",
            "01 WS-BUF PIC X(40).",
            "01 WS-FLAG PIC 9 VALUE 0.",
            "PROCEDURE DIVISION.",
            "    OPEN INPUT IN-FILE OUTPUT OUT-FILE.",
            "    READ IN-FILE INTO WS-BUF",
            "        AT END",
            "            IF WS-FLAG = 0",
            "                MOVE 1 TO WS-FLAG",
            "        NOT AT END",
            "            WRITE OUT-REC FROM WS-BUF AFTER ADVANCING 2 LINES END-WRITE",
            "            REWRITE OUT-REC FROM WS-BUF END-REWRITE",
            "    END-READ.",
            "    CLOSE IN-FILE OUT-FILE.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("file_parse.cbl", src, SourceFormat.FIXED, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertTrue(prog.hasFiles());
    assertEquals(2, prog.fileControls().size());
    assertEquals(FileOrganization.LINE_SEQUENTIAL, prog.fileControls().get(0).organization());
    assertEquals(FileOrganization.SEQUENTIAL, prog.fileControls().get(1).organization());
    assertEquals(2, prog.fileDescriptions().size());
    assertEquals(4, prog.statements().size());
    assertInstanceOf(OpenStmt.class, prog.statements().get(0));
    ReadStmt read = assertInstanceOf(ReadStmt.class, prog.statements().get(1));
    assertEquals(1, read.atEnd().size());
    assertInstanceOf(IfStmt.class, read.atEnd().get(0));
    assertEquals(2, read.notAtEnd().size());
    WriteStmt write = assertInstanceOf(WriteStmt.class, read.notAtEnd().get(0));
    assertNotNull(write.advancing());
    assertEquals(WriteStmt.AdvancingPosition.AFTER, write.advancing().position());
    assertInstanceOf(RewriteStmt.class, read.notAtEnd().get(1));
    assertInstanceOf(CloseStmt.class, prog.statements().get(2));

    // Reject invalid organization & stray AT END
    String badSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FILE-BAD.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT BAD-F ASSIGN TO \"x.dat\" ORGANIZATION IS BOGUS.",
            "PROCEDURE DIVISION.",
            "    AT END DISPLAY \"STRAY\".",
            "    STOP RUN.");
    DiagnosticBag badBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("file_bad.cbl", badSrc, SourceFormat.FIXED, badBag),
            badBag),
        badBag);
    assertTrue(
        hasErrorContaining(
            badBag, "Expected 'SEQUENTIAL', 'LINE SEQUENTIAL', 'RELATIVE', or 'INDEXED'"));
    assertTrue(hasErrorContaining(badBag, "Unexpected 'AT END' without matching 'READ'"));
  }

  @Test
  void parsesExtendedFileIoAndContextualVariableNames() {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. EXT-IO-PARSE.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT OPTIONAL REL-F ASSIGN TO \"rel.dat\"",
            "        ORGANIZATION IS RELATIVE",
            "        ACCESS MODE IS DYNAMIC",
            "        RELATIVE KEY IS WS-RKEY",
            "        FILE STATUS IS WS-ST.",
            "    SELECT IDX-F ASSIGN TO \"idx.dat\"",
            "        ORGANIZATION IS INDEXED",
            "        ACCESS MODE IS DYNAMIC",
            "        RECORD KEY IS IDX-ID",
            "        ALTERNATE RECORD KEY IS IDX-DEPT WITH DUPLICATES",
            "        FILE STATUS IS WS-ST.",
            "    SELECT VAR-F ASSIGN TO \"var.dat\"",
            "        ORGANIZATION IS SEQUENTIAL",
            "        FILE STATUS IS WS-ST.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD REL-F.",
            "01 REL-REC PIC X(10).",
            "FD IDX-F.",
            "01 IDX-REC.",
            "   05 IDX-ID PIC X(4).",
            "   05 IDX-DEPT PIC X(2).",
            "FD VAR-F",
            "   RECORD IS VARYING IN SIZE FROM 4 TO 20 CHARACTERS",
            "   DEPENDING ON WS-VLEN.",
            "01 VAR-REC PIC X(20).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST PIC XX.",
            "01 WS-RKEY PIC 9(4).",
            "01 WS-VLEN PIC 9(4).",
            "01 START PIC 9(4) VALUE 1.",
            "01 DELETE PIC X(4) VALUE \"OK\".",
            "01 KEY PIC X(4) VALUE \"K\".",
            "01 OPTIONAL PIC X(4) VALUE \"OPT\".",
            "PROCEDURE DIVISION.",
            "    MOVE 2 TO START.",
            "    DISPLAY START DELETE KEY OPTIONAL.",
            "    START IDX-F KEY NOT < IDX-ID",
            "        INVALID KEY DISPLAY \"BAD\"",
            "        NOT INVALID KEY DISPLAY \"OK\"",
            "    END-START.",
            "    READ IDX-F NEXT RECORD AT END DISPLAY \"EOF\" END-READ.",
            "    READ IDX-F PREVIOUS RECORD AT END DISPLAY \"BOF\" END-READ.",
            "    READ IDX-F KEY IS IDX-DEPT INVALID KEY DISPLAY \"NF\" END-READ.",
            "    WRITE IDX-REC INVALID KEY DISPLAY \"DUP\" END-WRITE.",
            "    REWRITE IDX-REC INVALID KEY DISPLAY \"RW\" END-REWRITE.",
            "    DELETE IDX-F RECORD INVALID KEY DISPLAY \"DEL\" END-DELETE.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ext_io.cbl", src, SourceFormat.FIXED, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.all());
    assertEquals(3, prog.fileControls().size());
    assertTrue(prog.fileControls().get(0).optional());
    assertEquals(FileOrganization.RELATIVE, prog.fileControls().get(0).organization());
    assertEquals(FileAccessMode.DYNAMIC, prog.fileControls().get(0).accessMode());
    assertEquals(FileOrganization.INDEXED, prog.fileControls().get(1).organization());
    assertEquals(1, prog.fileControls().get(1).alternateKeys().size());
    assertTrue(prog.fileControls().get(1).alternateKeys().get(0).withDuplicates());
    assertNotNull(prog.fileDescriptions().get(2).recordVarying());
    assertEquals(4, prog.fileDescriptions().get(2).recordVarying().minLength());
    assertEquals(20, prog.fileDescriptions().get(2).recordVarying().maxLength());
    assertInstanceOf(StartStmt.class, prog.statements().get(2));
    assertInstanceOf(ReadStmt.class, prog.statements().get(3));
    assertTrue(((ReadStmt) prog.statements().get(3)).nextRecord());
    assertTrue(((ReadStmt) prog.statements().get(4)).previousRecord());
    assertNotNull(((ReadStmt) prog.statements().get(5)).keyRef());
    assertInstanceOf(WriteStmt.class, prog.statements().get(6));
    assertInstanceOf(RewriteStmt.class, prog.statements().get(7));
    assertInstanceOf(DeleteStmt.class, prog.statements().get(8));
  }

  @Test
  void parsesIdentificationDivisionCommentParagraphsAndReportsAreaOrPeriodErrors() {
    // 1. Valid FIXED Area A metadata paragraphs with multi-line Area B prose and PROGRAM-ID.
    // SECURITY.
    DiagnosticBag fixedBag = new DiagnosticBag();
    Program fixedProg =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. SECURITY."),
                areaA("AUTHOR. Alice's $100 2026- == comment"),
                areaB("continued author ' $ 2026- ==."),
                areaA("REMARKS. Note ' $ ==."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            fixedBag);
    assertFalse(fixedBag.hasErrors(), () -> "Errors: " + fixedBag.errors());
    assertFalse(fixedBag.hasWarnings(), () -> "Warnings: " + fixedBag.warnings());
    assertEquals("SECURITY", fixedProg.programId());

    // 2. Single-line FREE format comment entry does not swallow PROCEDURE DIVISION.
    String freeSrc =
        "IDENTIFICATION DIVISION. PROGRAM-ID. SINGLE-FREE. AUTHOR. Alice ' $ 2026- ==."
            + " PROCEDURE DIVISION. DISPLAY \"OK\". STOP RUN.";
    DiagnosticBag freeBag = new DiagnosticBag();
    Program freeProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("free_id.cbl", freeSrc, SourceFormat.FREE, freeBag),
                freeBag),
            freeBag);
    assertFalse(freeBag.hasErrors(), () -> "Errors: " + freeBag.errors());
    assertFalse(freeBag.hasWarnings(), () -> "Warnings: " + freeBag.warnings());
    assertEquals("SINGLE-FREE", freeProg.programId());
    assertEquals(2, freeProg.statements().size());

    // 3. Area B AUTHOR. (no prose) emits Area A warning at col 12 and 0 errors.
    DiagnosticBag warnOnlyBag = new DiagnosticBag();
    Program warnOnly =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. AUTHOR."),
                areaB("AUTHOR."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            warnOnlyBag);
    assertFalse(warnOnlyBag.hasErrors(), () -> "Errors: " + warnOnlyBag.errors());
    assertEquals(
        List.of(new SourcePosition("test.cbl", 3, 12)),
        warnOnlyBag.warnings().stream().map(Diagnostic::position).toList());
    assertEquals("AUTHOR", warnOnly.programId());

    // 4. Area B AUTHOR. SOME PROSE. emits both Area A warning and unexpected-token error.
    DiagnosticBag areaBProseBag = new DiagnosticBag();
    parseCobol(
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. AREAB-PROSE."),
            areaB("AUTHOR. SOME PROSE."),
            areaA("PROCEDURE DIVISION."),
            areaB("STOP RUN.")),
        areaBProseBag);
    assertEquals(
        List.of(new SourcePosition("test.cbl", 3, 12)),
        areaBProseBag.warnings().stream().map(Diagnostic::position).toList());
    assertTrue(
        hasErrorContaining(areaBProseBag, "Unexpected 'SOME' in IDENTIFICATION DIVISION"),
        () -> "Errors: " + areaBProseBag.errors());

    // 5. Missing '.' after AUTHOR emits explicit period error without swallowing DATA DIVISION.
    DiagnosticBag missingDotBag = new DiagnosticBag();
    Program missingDot =
        parseCobol(
            fixedLines(
                areaA("IDENTIFICATION DIVISION."),
                areaA("PROGRAM-ID. NO-DOT-META."),
                areaA("AUTHOR"),
                areaA("DATA DIVISION."),
                areaA("WORKING-STORAGE SECTION."),
                areaA("01 WS-X PIC 9."),
                areaA("PROCEDURE DIVISION."),
                areaB("STOP RUN.")),
            missingDotBag);
    assertTrue(
        hasErrorContaining(missingDotBag, "Expected '.' after 'AUTHOR'"),
        () -> "Errors: " + missingDotBag.errors());
    assertEquals(1, missingDot.workingStorage().size());
    assertEquals(1, missingDot.statements().size());
  }

  @Test
  void guardedIdentifierRefSitesDiagnoseEofBlankLiteralAndPeriodWithoutCrashing() {
    String[] cases = {
      // SELECT RELATIVE KEY / RECORD KEY / ALTERNATE RECORD KEY / FILE STATUS
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION."
          + " FILE-CONTROL. SELECT F ASSIGN TO \"a\" RELATIVE KEY IS",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION."
          + " FILE-CONTROL. SELECT F ASSIGN TO \"a\" RECORD KEY IS \"\".",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION."
          + " FILE-CONTROL. SELECT F ASSIGN TO \"a\" ALTERNATE RECORD KEY IS .",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION."
          + " FILE-CONTROL. SELECT F ASSIGN TO \"a\" FILE STATUS IS",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION."
          + " FILE-CONTROL. SELECT F ASSIGN TO \"a\" FILE STATUS IS \"\".",
      // FD RECORD VARYING DEPENDING ON
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. DATA DIVISION. FILE SECTION."
          + " FD F RECORD IS VARYING IN SIZE FROM 1 TO 10 DEPENDING ON",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. DATA DIVISION. FILE SECTION."
          + " FD F RECORD IS VARYING IN SIZE FROM 1 TO 10 DEPENDING ON \"\".",
      // READ INTO / READ KEY IS / WRITE / REWRITE / START KEY
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. READ F INTO",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. READ F INTO \"\".",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. READ F KEY IS .",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. WRITE",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. WRITE \"\".",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. WRITE .",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. REWRITE",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. REWRITE .",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. START F KEY =",
      "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION. START F KEY = \"\"."
    };

    for (String src : cases) {
      DiagnosticBag bag = new DiagnosticBag();
      PreprocessedSource pre =
          SourcePreprocessor.preprocess("guard.cbl", src, SourceFormat.FREE, bag);
      Parser.parse(Lexer.tokenize(pre, bag), bag);
      assertTrue(bag.hasErrors(), () -> "Expected diagnostic for malformed input: " + src);
    }
  }

  @Test
  void bareDataAndEnvironmentKeywordsDoNotExitProcedureDivisionDuringRecovery() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DIV-RECOV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(10).
        PROCEDURE DIVISION.
            INITIALIZE WS-A REPLACING ALPHANUMERIC DATA BY .
            ACCEPT WS-A FROM ENVIRONMENT .
            DISPLAY "AFTER".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("recov.cbl", src, SourceFormat.FREE, bag), bag),
            bag);
    assertTrue(bag.hasErrors(), "Expected syntax errors for truncated INITIALIZE/ACCEPT");
    assertTrue(
        prog.statements().stream().anyMatch(s -> s instanceof DisplayStmt),
        () ->
            "Expected DISPLAY after recovery to remain in PROCEDURE DIVISION: "
                + prog.statements());
    assertTrue(
        prog.statements().stream().anyMatch(s -> s instanceof StopRunStmt),
        () ->
            "Expected STOP RUN after recovery to remain in PROCEDURE DIVISION: "
                + prog.statements());
  }

  @Test
  void idDivisionParityCoversFixedFreeAreaWarningUserIdAndDuplicateOutOfOrder() {
    // a. Fixed-format Area A ID DIVISION + AUTHOR comment prose + user data/paragraph named ID.
    String fixedSrc =
        fixedLines(
            areaA("ID DIVISION."),
            areaA("PROGRAM-ID. ID-PARITY."),
            areaA("AUTHOR. CBLANG ' $ 2026-."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 ID PIC X(5)."),
            areaA("PROCEDURE DIVISION."),
            areaA("ID."),
            areaB("DISPLAY ID."),
            areaB("STOP RUN."));
    DiagnosticBag fixedBag = new DiagnosticBag();
    Program fixedProg = parseCobol(fixedSrc, fixedBag);
    assertFalse(fixedBag.hasErrors(), () -> "Errors: " + fixedBag.errors());
    assertFalse(fixedBag.hasWarnings(), () -> "Warnings: " + fixedBag.warnings());
    assertEquals("ID-PARITY", fixedProg.programId());
    assertEquals(1, fixedProg.workingStorage().size());
    assertEquals("ID", fixedProg.workingStorage().get(0).name());
    assertEquals(1, fixedProg.paragraphs().size());
    assertEquals("ID", fixedProg.paragraphs().get(0).name());

    // b. Free-format lowercase id division + single-line author comment entry + procedure division.
    String freeSrc =
        "id division. program-id. free-id. author. note here. procedure division. stop run.";
    DiagnosticBag freeBag = new DiagnosticBag();
    Program freeProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("free_id.cbl", freeSrc, SourceFormat.FREE, freeBag),
                freeBag),
            freeBag);
    assertFalse(freeBag.hasErrors(), () -> "Errors: " + freeBag.errors());
    assertEquals("free-id", freeProg.programId());
    assertEquals(1, freeProg.statements().size());
    assertInstanceOf(StopRunStmt.class, freeProg.statements().get(0));

    // c. Fixed-format Area B ID DIVISION emits Area A warning.
    String areaBSrc =
        fixedLines(
            areaB("ID DIVISION."),
            areaA("PROGRAM-ID. AREA-B-ID."),
            areaA("PROCEDURE DIVISION."),
            areaB("STOP RUN."));
    DiagnosticBag areaBBag = new DiagnosticBag();
    parseCobol(areaBSrc, areaBBag);
    assertFalse(areaBBag.hasErrors(), () -> "Errors: " + areaBBag.errors());
    assertTrue(
        areaBBag.warnings().stream()
            .anyMatch(d -> d.message().contains("'ID' should start in Area A")),
        () -> "Warnings: " + areaBBag.warnings());

    // d. Duplicate and out-of-order ID DIVISION terminate preceding division via isDivisionStart().
    String dupSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DUP-ID.
        PROCEDURE DIVISION.
            STOP RUN.
        ID DIVISION.
        PROGRAM-ID. DUP-ID-2.
        """;
    DiagnosticBag dupBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("dup_id.cbl", dupSrc, SourceFormat.FREE, dupBag), dupBag),
        dupBag);
    assertTrue(
        hasErrorContaining(dupBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + dupBag.errors());

    String outOfOrderSrc =
        """
        PROCEDURE DIVISION.
            STOP RUN.
        ID DIVISION.
        PROGRAM-ID. LATE-ID.
        """;
    DiagnosticBag oooBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("ooo_id.cbl", outOfOrderSrc, SourceFormat.FREE, oooBag),
            oooBag),
        oooBag);
    assertTrue(
        hasErrorContaining(oooBag, "IDENTIFICATION DIVISION is out of order"),
        () -> "Errors: " + oooBag.errors());
  }

  @Test
  void idDivisionAndEndProgramBoundariesAreNotSwallowedByStatementsOrValueClause() {
    // 1. Unterminated STRING ON OVERFLOW DISPLAY A before ID DIVISION emits both diagnostics.
    String untermStringBeforeId =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        DATA DIVISION. WORKING-STORAGE SECTION. 01 A PIC X. 01 B PIC X.
        PROCEDURE DIVISION.
        STRING A DELIMITED BY SIZE INTO B ON OVERFLOW DISPLAY A
        ID DIVISION.
        """;
    DiagnosticBag strBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "str_id.cbl", untermStringBeforeId, SourceFormat.FREE, strBag),
            strBag),
        strBag);
    assertTrue(
        hasErrorContaining(strBag, "Unterminated STRING statement"),
        () -> "Errors: " + strBag.errors());
    assertTrue(
        hasErrorContaining(strBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + strBag.errors());
    assertFalse(
        hasErrorContaining(strBag, "Unexpected 'DIVISION'"),
        () -> "ID DIVISION should not be swallowed as DISPLAY operand: " + strBag.errors());

    // 2. Guarded WRITE and READ INTO before ID DIVISION report missing target + duplicate ID DIV.
    String writeBeforeId =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        PROCEDURE DIVISION.
        WRITE
        ID DIVISION.
        """;
    DiagnosticBag writeBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "write_id.cbl", writeBeforeId, SourceFormat.FREE, writeBag),
            writeBag),
        writeBag);
    assertTrue(
        hasErrorContaining(writeBag, "Expected record name after 'WRITE'"),
        () -> "Errors: " + writeBag.errors());
    assertTrue(
        hasErrorContaining(writeBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + writeBag.errors());
    assertFalse(
        hasErrorContaining(writeBag, "Unexpected 'DIVISION'"),
        () -> "Errors: " + writeBag.errors());

    String readIntoBeforeId =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        PROCEDURE DIVISION.
        READ F INTO
        ID DIVISION.
        """;
    DiagnosticBag readBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "read_into_id.cbl", readIntoBeforeId, SourceFormat.FREE, readBag),
            readBag),
        readBag);
    assertTrue(
        hasErrorContaining(readBag, "Expected target identifier after 'INTO'"),
        () -> "Errors: " + readBag.errors());
    assertTrue(
        hasErrorContaining(readBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + readBag.errors());
    assertFalse(
        hasErrorContaining(readBag, "Unexpected 'DIVISION'"), () -> "Errors: " + readBag.errors());

    // 3. Unperioded DISPLAY A before ID DIVISION and before END PROGRAM P does not swallow them.
    String dispBeforeId =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        PROCEDURE DIVISION.
        DISPLAY A
        ID DIVISION.
        """;
    DiagnosticBag dispIdBag = new DiagnosticBag();
    Program dispIdProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "disp_id.cbl", dispBeforeId, SourceFormat.FREE, dispIdBag),
                dispIdBag),
            dispIdBag);
    assertTrue(
        hasErrorContaining(dispIdBag, "Expected '.' at end of sentence"),
        () -> "Errors: " + dispIdBag.errors());
    assertTrue(
        hasErrorContaining(dispIdBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + dispIdBag.errors());
    DisplayStmt dispIdStmt = assertInstanceOf(DisplayStmt.class, dispIdProg.statements().get(0));
    assertEquals(1, dispIdStmt.operands().size());

    String dispBeforeEndProg =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        PROCEDURE DIVISION.
        DISPLAY A
        END PROGRAM P.
        """;
    DiagnosticBag dispEndBag = new DiagnosticBag();
    Program dispEndProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "disp_end.cbl", dispBeforeEndProg, SourceFormat.FREE, dispEndBag),
                dispEndBag),
            dispEndBag);
    assertTrue(
        hasErrorContaining(dispEndBag, "Expected '.' at end of sentence"),
        () -> "Errors: " + dispEndBag.errors());
    DisplayStmt dispEndStmt = assertInstanceOf(DisplayStmt.class, dispEndProg.statements().get(0));
    assertEquals(1, dispEndStmt.operands().size());

    // 4. Truncated VALUE clause before ID DIVISION does not swallow ID.
    String valueBeforeId =
        """
        IDENTIFICATION DIVISION. PROGRAM-ID. P.
        DATA DIVISION. WORKING-STORAGE SECTION.
        01 WS-X PIC X VALUE
        ID DIVISION.
        PROCEDURE DIVISION. STOP RUN.
        """;
    DiagnosticBag valBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("val_id.cbl", valueBeforeId, SourceFormat.FREE, valBag),
            valBag),
        valBag);
    assertTrue(
        hasErrorContaining(valBag, "Expected literal or figurative constant in VALUE clause"),
        () -> "Errors: " + valBag.errors());
    assertTrue(
        hasErrorContaining(valBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + valBag.errors());
    assertFalse(
        hasErrorContaining(valBag, "Unexpected 'DIVISION'"), () -> "Errors: " + valBag.errors());

    // 5. Positive safety: user identifiers named ID and END still parse cleanly in statements.
    String positiveUserIdents =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. POS-ID.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 ID PIC X(4).
        01 END PIC X(4).
        01 B PIC X(8).
        PROCEDURE DIVISION.
            STRING ID DELIMITED BY SIZE INTO B.
            WRITE ID.
            READ F INTO ID.
            DISPLAY ID.
            DISPLAY END.
            STOP RUN.
        END PROGRAM POS-ID.
        """;
    DiagnosticBag posBag = new DiagnosticBag();
    Program posProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "pos_id_end.cbl", positiveUserIdents, SourceFormat.FREE, posBag),
                posBag),
            posBag);
    assertFalse(posBag.hasErrors(), () -> "Errors: " + posBag.errors());
    assertEquals(6, posProg.statements().size());
    assertInstanceOf(StringStmt.class, posProg.statements().get(0));
    assertInstanceOf(WriteStmt.class, posProg.statements().get(1));
    assertInstanceOf(ReadStmt.class, posProg.statements().get(2));
    assertInstanceOf(DisplayStmt.class, posProg.statements().get(3));
    assertInstanceOf(DisplayStmt.class, posProg.statements().get(4));
    assertInstanceOf(StopRunStmt.class, posProg.statements().get(5));
  }

  @Test
  void endProgramBoundaryPreservedAcrossEnvironmentAndDataDivisions() {
    List<List<String>> cases =
        List.of(
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                DATA DIVISION. WORKING-STORAGE SECTION.
                01 WS-X PIC X VALUE
                END PROGRAM WRONG.
                """,
                "Expected literal or figurative constant in VALUE clause"),
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                ENVIRONMENT DIVISION. INPUT-OUTPUT SECTION. FILE-CONTROL.
                SELECT F ASSIGN TO "a" FILE STATUS IS
                END PROGRAM WRONG.
                """,
                "Expected data item name after 'FILE STATUS'"),
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                DATA DIVISION. FILE SECTION.
                FD F RECORD IS VARYING IN SIZE FROM 1 TO 10 DEPENDING ON
                END PROGRAM WRONG.
                """,
                "Expected data item name after 'DEPENDING ON'"),
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                DATA DIVISION. WORKING-STORAGE SECTION.
                01
                END PROGRAM WRONG.
                """,
                "Expected data item name after level number '01'"),
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                DATA DIVISION. WORKING-STORAGE SECTION.
                01 WS-X PIC X.
                END PROGRAM WRONG.
                """,
                "END PROGRAM name 'WRONG' does not match PROGRAM-ID 'P'"),
            List.of(
                """
                IDENTIFICATION DIVISION. PROGRAM-ID. P.
                ENVIRONMENT DIVISION. CONFIGURATION SECTION. REPOSITORY.
                CLASS
                END PROGRAM WRONG.
                """,
                "Expected class alias identifier after 'CLASS' in REPOSITORY"));

    for (List<String> entry : cases) {
      String src = entry.get(0);
      String expectedErr = entry.get(1);
      DiagnosticBag bag = new DiagnosticBag();
      Parser.parse(
          Lexer.tokenize(
              SourcePreprocessor.preprocess("endprog_env_data.cbl", src, SourceFormat.FREE, bag),
              bag),
          bag);
      assertTrue(
          hasErrorContaining(bag, expectedErr),
          () -> "Expected '" + expectedErr + "' for:\n" + src + "\nGot: " + bag.errors());
      assertTrue(
          hasErrorContaining(bag, "END PROGRAM name 'WRONG' does not match PROGRAM-ID 'P'"),
          () -> "Expected END PROGRAM mismatch diagnostic for:\n" + src + "\nGot: " + bag.errors());
      assertFalse(
          hasErrorContaining(bag, "Unexpected 'END'")
              || hasErrorContaining(bag, "Unexpected 'PROGRAM'")
              || hasErrorContaining(bag, "Expected level number in WORKING-STORAGE SECTION"),
          () -> "END PROGRAM should not be swallowed for:\n" + src + "\nGot: " + bag.errors());
    }
  }

  @Test
  void idDivisionAndEndProgramNotSwallowedAcrossOperandsFileIoControlFlowAndHeaders() {
    // Procedure-division sites tested against both ID DIVISION. and END PROGRAM WRONG.
    List<List<String>> procCases =
        List.of(
            List.of("WRITE R FROM", "Expected operand, found"),
            List.of("REWRITE R FROM", "Expected operand, found"),
            List.of("WRITE R BEFORE ADVANCING", "Expected operand, found"),
            List.of("READ", "Expected file name after 'READ'"),
            List.of("START", "Expected file name after 'START'"),
            List.of("DELETE", "Expected file name after 'DELETE'"),
            List.of("PERFORM", "Expected procedure name"),
            List.of("PERFORM P1 THRU", "Expected procedure name"),
            List.of("PERFORM P1 OF", "Expected section name after OF/IN"),
            List.of("PERFORM VARYING", "Expected identifier in PERFORM VARYING"),
            List.of("PERFORM VARYING I FROM", "Expected operand, found"),
            List.of("PERFORM VARYING I FROM 1 BY", "Expected operand, found"),
            List.of("GO TO P1 DEPENDING ON", "Expected identifier after 'DEPENDING ON' in GO TO"),
            List.of("DISPLAY A OF", "Expected qualifier name after OF/IN"));

    for (List<String> entry : procCases) {
      String snippet = entry.get(0);
      String expectedErr = entry.get(1);

      String beforeIdSrc =
          "IDENTIFICATION DIVISION. PROGRAM-ID. P.\nPROCEDURE DIVISION.\n"
              + snippet
              + "\nID DIVISION.\n";
      DiagnosticBag idBag = new DiagnosticBag();
      Parser.parse(
          Lexer.tokenize(
              SourcePreprocessor.preprocess("proc_id.cbl", beforeIdSrc, SourceFormat.FREE, idBag),
              idBag),
          idBag);
      assertTrue(
          hasErrorContaining(idBag, expectedErr),
          () ->
              "Expected '"
                  + expectedErr
                  + "' before ID DIVISION for: "
                  + snippet
                  + " -> "
                  + idBag.errors());
      assertTrue(
          hasErrorContaining(idBag, "Duplicate IDENTIFICATION DIVISION"),
          () ->
              "Expected Duplicate IDENTIFICATION DIVISION for: "
                  + snippet
                  + " -> "
                  + idBag.errors());
      assertFalse(
          hasErrorContaining(idBag, "Unexpected 'DIVISION'"),
          () -> "ID DIVISION was swallowed for: " + snippet + " -> " + idBag.errors());

      String beforeEndSrc =
          "IDENTIFICATION DIVISION. PROGRAM-ID. P.\nPROCEDURE DIVISION.\n"
              + snippet
              + "\nEND PROGRAM WRONG.\n";
      DiagnosticBag endBag = new DiagnosticBag();
      Parser.parse(
          Lexer.tokenize(
              SourcePreprocessor.preprocess(
                  "proc_end.cbl", beforeEndSrc, SourceFormat.FREE, endBag),
              endBag),
          endBag);
      assertTrue(
          hasErrorContaining(endBag, expectedErr),
          () ->
              "Expected '"
                  + expectedErr
                  + "' before END PROGRAM for: "
                  + snippet
                  + " -> "
                  + endBag.errors());
      assertTrue(
          hasErrorContaining(endBag, "END PROGRAM name 'WRONG' does not match PROGRAM-ID 'P'"),
          () -> "Expected END PROGRAM mismatch for: " + snippet + " -> " + endBag.errors());
      assertFalse(
          hasErrorContaining(endBag, "Unexpected 'PROGRAM'"),
          () -> "END PROGRAM was swallowed for: " + snippet + " -> " + endBag.errors());
    }

    // Header / declaration name sites before ID DIVISION. and END PROGRAM WRONG.
    List<List<String>> headerCases =
        List.of(
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID.",
                "Expected program name identifier after PROGRAM-ID."),
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID. P. ENVIRONMENT DIVISION."
                    + " CONFIGURATION SECTION. REPOSITORY. CLASS",
                "Expected class alias identifier after 'CLASS' in REPOSITORY"),
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID. P. ENVIRONMENT DIVISION."
                    + " INPUT-OUTPUT SECTION. FILE-CONTROL. SELECT",
                "Expected file name after 'SELECT'"),
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID. P. ENVIRONMENT DIVISION."
                    + " INPUT-OUTPUT SECTION. FILE-CONTROL. SELECT F ASSIGN TO",
                "Expected file path literal or identifier after 'ASSIGN'"),
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID. P. DATA DIVISION. FILE SECTION. FD",
                "Expected file name after 'FD'"),
            List.of(
                "IDENTIFICATION DIVISION. PROGRAM-ID. P. DATA DIVISION. FILE SECTION."
                    + " FD F RECORDING MODE IS",
                "Expected recording mode after 'RECORDING'"));

    for (List<String> entry : headerCases) {
      String prefix = entry.get(0);
      String expectedErr = entry.get(1);

      String beforeIdSrc = prefix + "\nID DIVISION.\nPROCEDURE DIVISION. STOP RUN.\n";
      DiagnosticBag idBag = new DiagnosticBag();
      Parser.parse(
          Lexer.tokenize(
              SourcePreprocessor.preprocess("hdr_id.cbl", beforeIdSrc, SourceFormat.FREE, idBag),
              idBag),
          idBag);
      assertTrue(
          hasErrorContaining(idBag, expectedErr),
          () ->
              "Expected '"
                  + expectedErr
                  + "' before ID DIVISION for: "
                  + prefix
                  + " -> "
                  + idBag.errors());
      assertTrue(
          hasErrorContaining(idBag, "Duplicate IDENTIFICATION DIVISION"),
          () ->
              "Expected Duplicate IDENTIFICATION DIVISION for: "
                  + prefix
                  + " -> "
                  + idBag.errors());
      assertFalse(
          hasErrorContaining(idBag, "Unexpected 'DIVISION'"),
          () -> "ID DIVISION was swallowed for: " + prefix + " -> " + idBag.errors());

      String beforeEndSrc = prefix + "\nEND PROGRAM WRONG.\n";
      DiagnosticBag endBag = new DiagnosticBag();
      Parser.parse(
          Lexer.tokenize(
              SourcePreprocessor.preprocess("hdr_end.cbl", beforeEndSrc, SourceFormat.FREE, endBag),
              endBag),
          endBag);
      assertTrue(
          hasErrorContaining(endBag, expectedErr),
          () ->
              "Expected '"
                  + expectedErr
                  + "' before END PROGRAM for: "
                  + prefix
                  + " -> "
                  + endBag.errors());
      assertFalse(
          hasErrorContaining(endBag, "Unexpected 'PROGRAM'"),
          () -> "END PROGRAM was swallowed for: " + prefix + " -> " + endBag.errors());
    }

    // END PROGRAM without program name before ID DIVISION.
    String endProgBeforeId =
        "IDENTIFICATION DIVISION. PROGRAM-ID. P. PROCEDURE DIVISION. STOP RUN.\n"
            + "END PROGRAM\nID DIVISION.\n";
    DiagnosticBag epIdBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("ep_id.cbl", endProgBeforeId, SourceFormat.FREE, epIdBag),
            epIdBag),
        epIdBag);
    assertTrue(
        hasErrorContaining(epIdBag, "Expected program name after END PROGRAM, found 'ID'"),
        () -> "Errors: " + epIdBag.errors());
    assertTrue(
        hasErrorContaining(epIdBag, "Duplicate IDENTIFICATION DIVISION"),
        () -> "Errors: " + epIdBag.errors());
  }

  @Test
  void userIdentifiersNamedIdAndEndParseCleanlyAcrossAllContexts() {
    String src =
        """
        ID DIVISION.
        PROGRAM-ID. ID.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS ID IS "java.lang.StringBuilder"
            CLASS END IS "java.lang.Integer".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT ID ASSIGN TO "a".
            SELECT END ASSIGN TO "b".
        DATA DIVISION.
        FILE SECTION.
        FD ID.
        01 R1 PIC X(4).
        FD END.
        01 R2 PIC X(4).
        WORKING-STORAGE SECTION.
        01 ID.
           05 A PIC X(4).
        01 END.
           05 B PIC X(4).
        PROCEDURE DIVISION.
            WRITE R1 FROM ID.
            WRITE R1 FROM END.
            REWRITE R1 FROM ID.
            REWRITE R1 FROM END.
            READ ID.
            READ END.
            START ID.
            START END.
            DELETE ID.
            DELETE END.
            PERFORM ID.
            PERFORM END.
            PERFORM P1 OF ID.
            PERFORM P1 OF END.
            DISPLAY A OF ID.
            DISPLAY B OF END.
            GO TO ID DEPENDING ON END.
            STOP RUN.
        ID.
            EXIT.
        END.
            EXIT.
        END PROGRAM ID.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pos_all_id_end.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertEquals("ID", prog.programId());
    assertEquals(2, prog.repositoryEntries().size());
    assertEquals(2, prog.fileControls().size());
    assertEquals(2, prog.fileDescriptions().size());
    assertEquals(2, prog.paragraphs().size());
  }

  @Test
  void overflowAndExceptionClausesEnforceTerminationOrderingEmptyBodiesAndNesting() {
    // 1. Unterminated STRING ON OVERFLOW and INVOKE ON EXCEPTION at EOF emit diagnostics.
    String untermString =
        "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION."
            + " STRING A DELIMITED BY SIZE INTO B ON OVERFLOW DISPLAY \"X\"";
    DiagnosticBag sBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("s.cbl", untermString, SourceFormat.FREE, sBag), sBag),
        sBag);
    assertTrue(
        hasErrorContaining(sBag, "Unterminated STRING statement"),
        () -> "Errors: " + sBag.errors());

    String untermInvoke =
        "IDENTIFICATION DIVISION. PROGRAM-ID. T. PROCEDURE DIVISION."
            + " INVOKE OBJ \"m\" ON EXCEPTION DISPLAY \"X\"";
    DiagnosticBag iBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("i.cbl", untermInvoke, SourceFormat.FREE, iBag), iBag),
        iBag);
    assertTrue(
        hasErrorContaining(iBag, "Unterminated INVOKE statement"),
        () -> "Errors: " + iBag.errors());

    // 2. Empty bodies and reversed ordering emit diagnostics.
    String badClauses =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T.
        PROCEDURE DIVISION.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
            END-STRING.
            STRING A DELIMITED BY SIZE INTO B
                NOT ON OVERFLOW
                    DISPLAY "N"
                ON OVERFLOW
                    DISPLAY "O"
            END-STRING.
            INVOKE OBJ "m"
                ON EXCEPTION
            END-INVOKE.
            INVOKE OBJ "m"
                NOT ON EXCEPTION
                    DISPLAY "N"
                ON EXCEPTION
                    DISPLAY "E"
            END-INVOKE.
            STOP RUN.
        """;
    DiagnosticBag bBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("bad.cbl", badClauses, SourceFormat.FREE, bBag), bBag),
        bBag);
    assertTrue(
        hasErrorContaining(bBag, "'ON OVERFLOW' clause requires at least one statement"),
        () -> "Errors: " + bBag.errors());
    assertTrue(
        hasErrorContaining(bBag, "'ON OVERFLOW' must precede 'NOT ON OVERFLOW'"),
        () -> "Errors: " + bBag.errors());
    assertTrue(
        hasErrorContaining(bBag, "'ON EXCEPTION' clause requires at least one statement"),
        () -> "Errors: " + bBag.errors());
    assertTrue(
        hasErrorContaining(bBag, "'ON EXCEPTION' must precede 'NOT ON EXCEPTION'"),
        () -> "Errors: " + bBag.errors());

    // 3. Delimited nested STRING / INVOKE yields outer NOT ON clause to outer stmt.
    String nested =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T.
        PROCEDURE DIVISION.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    STRING C DELIMITED BY SIZE INTO D
                    END-STRING
                NOT ON OVERFLOW
                    DISPLAY "OUTER-OVF"
            END-STRING.
            INVOKE OBJ "outer"
                ON EXCEPTION
                    INVOKE OBJ "inner"
                    END-INVOKE
                NOT ON EXCEPTION
                    DISPLAY "OUTER-EX"
            END-INVOKE.
            STOP RUN.
        """;
    DiagnosticBag nBag = new DiagnosticBag();
    Program nProg = parseFree("nest.cbl", nested, nBag);
    assertFalse(nBag.hasErrors(), () -> "Unexpected errors: " + nBag.errors());
    StringStmt outerString = (StringStmt) nProg.statements().get(0);
    assertEquals(1, outerString.onOverflow().size());
    assertEquals(1, outerString.notOnOverflow().size());
    StringStmt innerString = (StringStmt) outerString.onOverflow().get(0);
    assertTrue(innerString.notOnOverflow().isEmpty());

    InvokeStmt outerInvoke = (InvokeStmt) nProg.statements().get(1);
    assertEquals(1, outerInvoke.onException().size());
    assertEquals(1, outerInvoke.notOnException().size());
    InvokeStmt innerInvoke = (InvokeStmt) outerInvoke.onException().get(0);
    assertTrue(innerInvoke.notOnException().isEmpty());

    // 4. Delimited cross-verb STRING / UNSTRING nesting yields outer NOT ON OVERFLOW to outer stmt.
    String crossDelimited =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T.
        PROCEDURE DIVISION.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    UNSTRING C INTO D
                    END-UNSTRING
                NOT ON OVERFLOW
                    DISPLAY "OUTER-STR"
            END-STRING.
            UNSTRING X INTO Y
                ON OVERFLOW
                    STRING P DELIMITED BY SIZE INTO Q
                    END-STRING
                NOT ON OVERFLOW
                    DISPLAY "OUTER-UNSTR"
            END-UNSTRING.
            STOP RUN.
        """;
    DiagnosticBag crossBag = new DiagnosticBag();
    Program crossProg = parseFree("cross.cbl", crossDelimited, crossBag);
    assertFalse(crossBag.hasErrors(), () -> "Unexpected errors: " + crossBag.errors());
    StringStmt crossStr = (StringStmt) crossProg.statements().get(0);
    assertEquals(1, crossStr.onOverflow().size());
    assertEquals(1, crossStr.notOnOverflow().size());
    UnstringStmt innerUnstr = assertInstanceOf(UnstringStmt.class, crossStr.onOverflow().get(0));
    assertTrue(innerUnstr.notOnOverflow().isEmpty());
    UnstringStmt crossUnstr = (UnstringStmt) crossProg.statements().get(1);
    assertEquals(1, crossUnstr.onOverflow().size());
    assertEquals(1, crossUnstr.notOnOverflow().size());
    StringStmt innerCrossStr = assertInstanceOf(StringStmt.class, crossUnstr.onOverflow().get(0));
    assertTrue(innerCrossStr.notOnOverflow().isEmpty());

    // 5. Undelimited nested STRING / UNSTRING / INVOKE defers outer NOT ON clause to outer verb.
    String undelimited =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T.
        PROCEDURE DIVISION.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    STRING C DELIMITED BY SIZE INTO D
                NOT ON OVERFLOW
                    DISPLAY "OUTER-STR"
            END-STRING.
            UNSTRING X INTO Y
                ON OVERFLOW
                    STRING P DELIMITED BY SIZE INTO Q
                NOT ON OVERFLOW
                    DISPLAY "OUTER-CROSS"
            END-UNSTRING.
            INVOKE OBJ "outer"
                ON EXCEPTION
                    INVOKE OBJ "inner"
                NOT ON EXCEPTION
                    DISPLAY "OUTER-EX"
            END-INVOKE.
            STOP RUN.
        """;
    DiagnosticBag uBag = new DiagnosticBag();
    Program uProg = parseFree("undelim.cbl", undelimited, uBag);
    assertFalse(uBag.hasErrors(), () -> "Unexpected errors: " + uBag.errors());
    StringStmt uOuterStr = (StringStmt) uProg.statements().get(0);
    assertEquals(1, uOuterStr.onOverflow().size());
    assertEquals(1, uOuterStr.notOnOverflow().size());
    StringStmt uInnerStr = (StringStmt) uOuterStr.onOverflow().get(0);
    assertTrue(uInnerStr.notOnOverflow().isEmpty());

    UnstringStmt uOuterUnstr = (UnstringStmt) uProg.statements().get(1);
    assertEquals(1, uOuterUnstr.onOverflow().size());
    assertEquals(1, uOuterUnstr.notOnOverflow().size());
    StringStmt uInnerCross = (StringStmt) uOuterUnstr.onOverflow().get(0);
    assertTrue(uInnerCross.notOnOverflow().isEmpty());

    InvokeStmt uOuterInv = (InvokeStmt) uProg.statements().get(2);
    assertEquals(1, uOuterInv.onException().size());
    assertEquals(1, uOuterInv.notOnException().size());
    InvokeStmt uInnerInv = (InvokeStmt) uOuterInv.onException().get(0);
    assertTrue(uInnerInv.notOnException().isEmpty());

    // 6. Duplicate ON OVERFLOW / NOT ON OVERFLOW / ON EXCEPTION / NOT ON EXCEPTION clauses fail.
    for (String bad :
        List.of(
            "STRING A DELIMITED BY SIZE INTO B ON OVERFLOW DISPLAY \"1\" ON OVERFLOW DISPLAY \"2\""
                + " END-STRING.",
            "STRING A DELIMITED BY SIZE INTO B NOT ON OVERFLOW DISPLAY \"1\" NOT ON OVERFLOW"
                + " DISPLAY \"2\" END-STRING.",
            "UNSTRING X INTO Y ON OVERFLOW DISPLAY \"1\" ON OVERFLOW DISPLAY \"2\" END-UNSTRING.",
            "UNSTRING X INTO Y NOT ON OVERFLOW DISPLAY \"1\" NOT ON OVERFLOW DISPLAY \"2\""
                + " END-UNSTRING.",
            "INVOKE OBJ \"m\" ON EXCEPTION DISPLAY \"1\" ON EXCEPTION DISPLAY \"2\" END-INVOKE.",
            "INVOKE OBJ \"m\" NOT ON EXCEPTION DISPLAY \"1\" NOT ON EXCEPTION DISPLAY \"2\""
                + " END-INVOKE.")) {
      DiagnosticBag dupBag = new DiagnosticBag();
      parseFree(
          "dup.cbl",
          "IDENTIFICATION DIVISION.\nPROGRAM-ID. T.\nPROCEDURE DIVISION.\n" + bad + "\nSTOP RUN.\n",
          dupBag);
      assertTrue(dupBag.hasErrors(), () -> "Expected duplicate clause error for: " + bad);
    }

    // 7. Unclosed IF inside STRING/UNSTRING ON OVERFLOW is closed by NOT ON OVERFLOW.
    String unclosedIf =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. T.
        PROCEDURE DIVISION.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    IF A = B
                        DISPLAY "INNER-IF"
                NOT ON OVERFLOW
                    DISPLAY "STR-NOT-OVF"
            END-STRING.
            UNSTRING X INTO Y
                ON OVERFLOW
                    IF X = Y
                        DISPLAY "INNER-IF"
                NOT ON OVERFLOW
                    DISPLAY "UNSTR-NOT-OVF"
            END-UNSTRING.
            STOP RUN.
        """;
    DiagnosticBag ifBag = new DiagnosticBag();
    Program ifProg = parseFree("if_ovf.cbl", unclosedIf, ifBag);
    assertFalse(ifBag.hasErrors(), () -> "Unexpected errors: " + ifBag.errors());
    StringStmt ifStr = (StringStmt) ifProg.statements().get(0);
    assertEquals(1, ifStr.onOverflow().size());
    assertInstanceOf(IfStmt.class, ifStr.onOverflow().get(0));
    assertEquals(1, ifStr.notOnOverflow().size());
    UnstringStmt ifUnstr = (UnstringStmt) ifProg.statements().get(1);
    assertEquals(1, ifUnstr.onOverflow().size());
    assertInstanceOf(IfStmt.class, ifUnstr.onOverflow().get(0));
    assertEquals(1, ifUnstr.notOnOverflow().size());
  }

  @Test
  void p2EndProgramPlacementAndEarlyMismatchValidation() {
    String valid =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GOOD.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM GOOD.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg = parseFree("p2_ok.cbl", valid, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertEquals("GOOD", okProg.programId());

    String beforeId =
        """
        END PROGRAM WRONG.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RIGHT.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag beforeIdBag = new DiagnosticBag();
    parseFree("p2_before_id.cbl", beforeId, beforeIdBag);
    assertTrue(
        hasErrorContaining(beforeIdBag, "END PROGRAM must appear after"),
        () -> "Errors: " + beforeIdBag.errors());
    assertTrue(
        hasErrorContaining(beforeIdBag, "IDENTIFICATION DIVISION cannot appear after END PROGRAM"),
        () -> "Errors: " + beforeIdBag.errors());
    assertTrue(
        hasErrorContaining(beforeIdBag, "PROCEDURE DIVISION cannot appear after END PROGRAM"),
        () -> "Errors: " + beforeIdBag.errors());
    assertTrue(
        hasErrorContaining(
            beforeIdBag, "END PROGRAM name 'WRONG' does not match PROGRAM-ID 'RIGHT'"),
        () -> "Errors: " + beforeIdBag.errors());

    String beforeProc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P.
        END PROGRAM P.
        ENVIRONMENT DIVISION.
        DATA DIVISION.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag beforeProcBag = new DiagnosticBag();
    parseFree("p2_before_proc.cbl", beforeProc, beforeProcBag);
    assertTrue(
        hasErrorContaining(beforeProcBag, "ENVIRONMENT DIVISION cannot appear after END PROGRAM"),
        () -> "Errors: " + beforeProcBag.errors());
    assertTrue(
        hasErrorContaining(beforeProcBag, "DATA DIVISION cannot appear after END PROGRAM"),
        () -> "Errors: " + beforeProcBag.errors());
    assertTrue(
        hasErrorContaining(beforeProcBag, "PROCEDURE DIVISION cannot appear after END PROGRAM"),
        () -> "Errors: " + beforeProcBag.errors());

    String progIdAfterEnd =
        """
        IDENTIFICATION DIVISION.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM P.
        PROGRAM-ID. P.
        """;
    DiagnosticBag pidAfterBag = new DiagnosticBag();
    parseFree("p2_pid_after.cbl", progIdAfterEnd, pidAfterBag);
    assertTrue(
        hasErrorContaining(pidAfterBag, "PROGRAM-ID cannot appear after END PROGRAM"),
        () -> "Errors: " + pidAfterBag.errors());
  }

  @Test
  void p3EnclosingScopeBoundaryForEvaluatePerformAndCrossClauseRead() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P3.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
            SELECT F2 ASSIGN TO "f2.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 R1 PIC X(10).
        FD F2.
        01 R2 PIC X(10).
        PROCEDURE DIVISION.
            ADD 1 TO A
                ON SIZE ERROR
                    EVALUATE X
                        WHEN 1 DISPLAY "E1"
                NOT ON SIZE ERROR
                    PERFORM UNTIL Y = 1
                        DISPLAY "P1"
                    END-PERFORM
            END-ADD.
            READ F1
                AT END
                    READ F2
                        INVALID KEY
                            DISPLAY "IK"
                NOT AT END
                    DISPLAY "NAE"
            END-READ.
            READ F2
                INVALID KEY
                    READ F1
                        AT END
                            DISPLAY "AE"
                NOT INVALID KEY
                    DISPLAY "NIK"
            END-READ.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("p3_ok.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertEquals(4, prog.statements().size());

    AddStmt addStmt = assertInstanceOf(AddStmt.class, prog.statements().get(0));
    assertEquals(1, addStmt.onSizeError().size());
    assertInstanceOf(EvaluateStmt.class, addStmt.onSizeError().get(0));
    assertEquals(1, addStmt.notOnSizeError().size());
    assertInstanceOf(PerformStmt.class, addStmt.notOnSizeError().get(0));

    ReadStmt readAtEnd = assertInstanceOf(ReadStmt.class, prog.statements().get(1));
    assertEquals(1, readAtEnd.atEnd().size());
    assertEquals(1, readAtEnd.notAtEnd().size());
    ReadStmt innerIk = assertInstanceOf(ReadStmt.class, readAtEnd.atEnd().get(0));
    assertEquals(1, innerIk.invalidKey().size());
    assertTrue(innerIk.notAtEnd().isEmpty());

    ReadStmt readIk = assertInstanceOf(ReadStmt.class, prog.statements().get(2));
    assertEquals(1, readIk.invalidKey().size());
    assertEquals(1, readIk.notInvalidKey().size());
    ReadStmt innerAe = assertInstanceOf(ReadStmt.class, readIk.invalidKey().get(0));
    assertEquals(1, innerAe.atEnd().size());
    assertTrue(innerAe.notInvalidKey().isEmpty());

    // Undelimited inline PERFORM inside ON SIZE ERROR stops at NOT ON SIZE ERROR cleanly for ADD.
    String untermPerform =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P3PERF.
        PROCEDURE DIVISION.
            ADD 1 TO A
                ON SIZE ERROR
                    PERFORM UNTIL Y = 1
                        DISPLAY "P1"
                NOT ON SIZE ERROR
                    DISPLAY "OK"
            END-ADD.
            STOP RUN.
        """;
    DiagnosticBag perfBag = new DiagnosticBag();
    Program perfProg = parseFree("p3_perf.cbl", untermPerform, perfBag);
    assertTrue(
        hasErrorContaining(
            perfBag, "Unterminated inline PERFORM statement: expected 'END-PERFORM' before 'NOT'"),
        () -> "Errors: " + perfBag.errors());
    AddStmt perfAdd = assertInstanceOf(AddStmt.class, perfProg.statements().get(0));
    assertEquals(1, perfAdd.onSizeError().size());
    assertInstanceOf(PerformStmt.class, perfAdd.onSizeError().get(0));
    assertEquals(1, perfAdd.notOnSizeError().size());

    // Negative / nearest-verb: undelimited inner READ AT END claims NOT AT END instead of outer.
    String sameClause =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P3B.
        PROCEDURE DIVISION.
            READ F1
                AT END
                    READ F2
                        AT END
                            DISPLAY "INNER"
                NOT AT END
                    DISPLAY "NEAREST"
            END-READ.
            STOP RUN.
        """;
    DiagnosticBag sameBag = new DiagnosticBag();
    Program sameProg = parseFree("p3_same.cbl", sameClause, sameBag);
    assertFalse(sameBag.hasErrors(), () -> "Unexpected errors: " + sameBag.errors());
    ReadStmt outerRead = assertInstanceOf(ReadStmt.class, sameProg.statements().get(0));
    assertTrue(outerRead.notAtEnd().isEmpty());
    ReadStmt innerRead = assertInstanceOf(ReadStmt.class, outerRead.atEnd().get(0));
    assertEquals(1, innerRead.notAtEnd().size());
  }

  @Test
  void p4EvaluateClassSignConditionsAndAbbrevIsolation() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4.
        PROCEDURE DIVISION.
            EVALUATE TRUE
                WHEN WS-A IS NUMERIC
                    DISPLAY "NUM"
                WHEN WS-A IS POSITIVE
                    DISPLAY "POS"
                WHEN WS-A IS NEGATIVE
                    DISPLAY "NEG"
                WHEN WS-A IS ZERO
                    DISPLAY "Z"
            END-EVALUATE.
            EVALUATE WS-A = 1 ALSO WS-B
                WHEN TRUE ALSO 2
                    DISPLAY "BOTH"
            END-EVALUATE.
            EVALUATE TRUE ALSO TRUE
                WHEN WS-A = 1 ALSO WS-B
                    DISPLAY "OBJ"
            END-EVALUATE.
            IF WS-C
                DISPLAY "CONDNAME"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("p4_ok.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.errors());
    assertEquals(5, prog.statements().size());

    EvaluateStmt eval1 = assertInstanceOf(EvaluateStmt.class, prog.statements().get(0));
    assertEquals(4, eval1.whenBranches().size());
    EvaluateStmt.EvaluateObject.ConditionObj c0 =
        assertInstanceOf(
            EvaluateStmt.EvaluateObject.ConditionObj.class,
            eval1.whenBranches().get(0).tuples().get(0).get(0));
    assertInstanceOf(ClassCondition.class, c0.condition());
    EvaluateStmt.EvaluateObject.ConditionObj c1 =
        assertInstanceOf(
            EvaluateStmt.EvaluateObject.ConditionObj.class,
            eval1.whenBranches().get(1).tuples().get(0).get(0));
    assertInstanceOf(SignCondition.class, c1.condition());

    EvaluateStmt eval2 = assertInstanceOf(EvaluateStmt.class, prog.statements().get(1));
    assertInstanceOf(EvaluateStmt.EvaluateSubject.ConditionSubject.class, eval2.subjects().get(0));
    assertInstanceOf(EvaluateStmt.EvaluateSubject.ExprSubject.class, eval2.subjects().get(1));

    EvaluateStmt eval3 = assertInstanceOf(EvaluateStmt.class, prog.statements().get(2));
    assertInstanceOf(
        EvaluateStmt.EvaluateObject.ConditionObj.class,
        eval3.whenBranches().get(0).tuples().get(0).get(0));
    assertInstanceOf(
        EvaluateStmt.EvaluateObject.ExprObj.class,
        eval3.whenBranches().get(0).tuples().get(0).get(1));

    String badEval =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P4BAD.
        PROCEDURE DIVISION.
            EVALUATE TRUE
                WHEN WS-A IS
                    DISPLAY "BAD"
            END-EVALUATE.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    parseFree("p4_bad.cbl", badEval, badBag);
    assertTrue(
        hasErrorContaining(badBag, "Expected relational operator after 'IS'"),
        () -> "Errors: " + badBag.errors());
  }

  @Test
  void p5DeferredClauseKeywordsRejectMissingOperandsWhilePreservingOnAndAtVariables() {
    List<List<String>> missingCases =
        List.of(
            List.of(
                "ADD A TO ON SIZE ERROR DISPLAY \"E\" END-ADD.",
                "Expected at least one operand after TO in ADD statement"),
            List.of(
                "COMPUTE ON SIZE ERROR DISPLAY \"E\" END-COMPUTE.",
                "Expected at least one target identifier after COMPUTE"),
            List.of(
                "COMPUTE X = ON SIZE ERROR DISPLAY \"E\" END-COMPUTE.",
                "Expected expression, found 'ON'"),
            List.of(
                "COMPUTE X = A + ON SIZE ERROR DISPLAY \"E\" END-COMPUTE.",
                "Expected expression, found 'ON'"),
            List.of(
                "DIVIDE A BY B GIVING C REMAINDER ON SIZE ERROR DISPLAY \"E\" END-DIVIDE.",
                "Expected target identifier after REMAINDER"),
            List.of(
                "DIVIDE A BY B REMAINDER ON SIZE ERROR DISPLAY \"E\" END-DIVIDE.",
                "REMAINDER requires a GIVING clause"),
            List.of(
                "STRING A DELIMITED BY SIZE INTO ON OVERFLOW DISPLAY \"O\" END-STRING.",
                "Expected target identifier after INTO in STRING statement"),
            List.of(
                "STRING A DELIMITED BY SIZE INTO B WITH POINTER ON OVERFLOW"
                    + " DISPLAY \"O\" END-STRING.",
                "Expected pointer identifier after POINTER in STRING"),
            List.of(
                "UNSTRING A INTO B DELIMITER IN ON OVERFLOW DISPLAY \"O\" END-UNSTRING.",
                "Expected identifier after DELIMITER IN in UNSTRING"),
            List.of(
                "UNSTRING A INTO B COUNT IN ON OVERFLOW DISPLAY \"O\" END-UNSTRING.",
                "Expected identifier after COUNT IN in UNSTRING"),
            List.of(
                "UNSTRING A INTO B POINTER ON OVERFLOW DISPLAY \"O\" END-UNSTRING.",
                "Expected pointer identifier after POINTER in UNSTRING"),
            List.of(
                "UNSTRING A INTO B TALLYING IN ON OVERFLOW DISPLAY \"O\" END-UNSTRING.",
                "Expected identifier after TALLYING IN in UNSTRING"),
            List.of("READ AT END DISPLAY \"E\" END-READ.", "Expected file name after 'READ'"),
            List.of(
                "READ F INTO AT END DISPLAY \"E\" END-READ.",
                "Expected target identifier after 'INTO' in READ statement"),
            List.of(
                "READ F KEY IS AT END DISPLAY \"E\" END-READ.",
                "Expected key identifier after 'KEY' in READ statement"),
            List.of(
                "INVOKE OBJ \"m\" USING ON EXCEPTION DISPLAY \"X\" END-INVOKE.",
                "Expected at least one argument after USING in INVOKE statement"),
            List.of(
                "INVOKE OBJ \"m\" USING BY VALUE ON EXCEPTION DISPLAY \"X\" END-INVOKE.",
                "Expected argument operand in INVOKE USING"),
            List.of(
                "INVOKE OBJ \"m\" RETURNING ON EXCEPTION DISPLAY \"X\" END-INVOKE.",
                "Expected target identifier after RETURNING in INVOKE statement"));

    for (List<String> entry : missingCases) {
      String stmt = entry.get(0);
      String expectedErr = entry.get(1);
      String src =
          "IDENTIFICATION DIVISION. PROGRAM-ID. P5NEG.\nPROCEDURE DIVISION.\n" + stmt + "\n";
      DiagnosticBag bag = new DiagnosticBag();
      parseFree("p5_neg.cbl", src, bag);
      assertTrue(
          hasErrorContaining(bag, expectedErr),
          () -> "Expected '" + expectedErr + "' for: " + stmt + "\nGot: " + bag.errors());
    }

    // Positive: literal variables named ON and AT still parse cleanly when not starting clauses.
    String validVars =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P5POS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 ON PIC 9(4).
        01 AT PIC X(4).
        PROCEDURE DIVISION.
            COMPUTE ON = 1.
            COMPUTE X = ON + 1.
            COMPUTE X = (ON) ON SIZE ERROR DISPLAY "E" END-COMPUTE.
            ADD A TO ON ON SIZE ERROR DISPLAY "E" END-ADD.
            DIVIDE A BY B GIVING C REMAINDER ON ON SIZE ERROR DISPLAY "E" END-DIVIDE.
            STRING A DELIMITED BY SIZE INTO ON ON OVERFLOW DISPLAY "O" END-STRING.
            UNSTRING A INTO B DELIMITER IN ON ON OVERFLOW DISPLAY "O" END-UNSTRING.
            READ AT INTO AT AT END DISPLAY "E" END-READ.
            INVOKE OBJ "m" USING ON RETURNING ON ON EXCEPTION DISPLAY "X" END-INVOKE.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg = parseFree("p5_pos.cbl", validVars, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertEquals(10, okProg.statements().size());
  }

  @Test
  void p6AtEndRecoveryAndParagraphNamedEnd() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6OK.
        PROCEDURE DIVISION.
            READ F
                AT END
                    IF A = 1
                        DISPLAY "X"
                    END-IF
                NOT AT END
                    DISPLAY "Y"
            END-READ.
        END.
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg = parseFree("p6_ok.cbl", okSrc, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertEquals(1, okProg.paragraphs().size());
    Paragraph endPara = okProg.paragraphs().get(0);
    assertEquals("END", endPara.name());

    // Negative: broken condition before NOT AT END stops at NOT AT END; NOT END PROGRAM P. does not
    // swallow END from END PROGRAM P.
    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P6BAD.
        PROCEDURE DIVISION.
            READ F
                AT END
                    IF A =
                NOT AT END
                    DISPLAY "Y"
            END-READ.
            NOT END PROGRAM P6BAD.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    parseFree("p6_bad.cbl", badSrc, badBag);
    assertTrue(
        hasErrorContaining(badBag, "Expected expression, found 'NOT'"),
        () -> "Errors: " + badBag.errors());
    assertFalse(
        hasErrorContaining(badBag, "Unexpected 'PROGRAM'"),
        () -> "END PROGRAM should not be swallowed: " + badBag.errors());
  }

  @Test
  void p7SearchTerminationDiagnostics() {
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7OK.
        PROCEDURE DIVISION.
            SEARCH TBL
                WHEN K(1) = 1
                    DISPLAY "A"
            END-SEARCH.
            SEARCH TBL
                WHEN K(1) = 1
                    DISPLAY "B".
            STOP RUN.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg = parseFree("p7_ok.cbl", okSrc, okBag);
    assertFalse(okBag.hasErrors(), () -> "Unexpected errors: " + okBag.errors());
    assertInstanceOf(SearchStmt.class, okProg.statements().get(0));
    assertInstanceOf(SearchStmt.class, okProg.statements().get(1));

    String badSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. P7BAD.
        PROCEDURE DIVISION.
            SEARCH TBL
                WHEN K(1) = 1
                    DISPLAY "UNTERM"
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    parseFree("p7_bad.cbl", badSrc, badBag);
    assertTrue(
        hasErrorContaining(
            badBag,
            "Unterminated SEARCH statement: expected 'END-SEARCH' or '.' before end of file"),
        () -> "Errors: " + badBag.errors());
    assertFalse(
        hasErrorContaining(badBag, "Expected '.' at end of sentence"),
        () -> "Should not emit redundant period error: " + badBag.errors());
  }

  @Test
  void phase3ReviewParserRegressionsBlankWhenZeroOccursParensAbbrevAndUnclosedBlocks() {
    // 1. BLANK WHEN ZERO after OCCURS INDEXED BY, parenthesized abbreviated conditions,
    //    FUNCTION MAX((10) -5), quoted PROGRAM-ID, and >64-token STRING statement.
    StringBuilder manyOps = new StringBuilder();
    for (int i = 0; i < 40; i++) {
      manyOps.append("WS-S ");
    }
    String okSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. "QUOTED-PROG".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL.
           05 WS-ITEM OCCURS 3 TIMES INDEXED BY IX BLANK WHEN ZERO PIC 9(4).
        01 WS-A PIC 9 VALUE 1.
        01 WS-B PIC X VALUE "A".
        01 WS-S PIC X VALUE "X".
        01 WS-OUT PIC X(80).
        PROCEDURE DIVISION.
            IF WS-A = 1 AND (2 OR 3)
                DISPLAY FUNCTION MAX((10) -5)
            END-IF.
            IF WS-A = 1 AND (> 2 OR < 0)
                CONTINUE
            END-IF.
            STRING %s DELIMITED BY SIZE INTO WS-OUT.
            STOP RUN.
        END PROGRAM "QUOTED-PROG".
        """
            .formatted(manyOps);
    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg = parseFree("p_review_ok.cbl", okSrc, okBag);
    assertFalse(okBag.hasErrors(), () -> "Errors: " + okBag.errors());
    assertEquals("QUOTED-PROG", okProg.programId());
    assertTrue(okProg.workingStorage().get(1).blankWhenZero());
    IfStmt if1 = assertInstanceOf(IfStmt.class, okProg.statements().get(0));
    DisplayStmt disp = assertInstanceOf(DisplayStmt.class, if1.thenBranch().get(0));
    FunctionCall maxFn = assertInstanceOf(FunctionCall.class, disp.operands().get(0));
    assertEquals(2, maxFn.arguments().size());
    assertInstanceOf(StringStmt.class, okProg.statements().get(2));

    // 2. Unclosed IF stops cleanly before next paragraph header without swallowing it.
    String unclosedSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNCLOSED-P.
        PROCEDURE DIVISION.
        P1.
            IF 1 = 1
                CONTINUE
        P2.
            DISPLAY "B".
            STOP RUN.
        """;
    DiagnosticBag unclosedBag = new DiagnosticBag();
    Program unclosedProg = parseFree("p_unclosed.cbl", unclosedSrc, unclosedBag);
    assertTrue(hasErrorContaining(unclosedBag, "Unterminated IF"), () -> "" + unclosedBag.errors());
    assertEquals(2, unclosedProg.paragraphs().size());
    assertEquals("P2", unclosedProg.paragraphs().get(1).name());

    // 3. Omitted operands before INVALID KEY / ON OVERFLOW / ON EXCEPTION do not swallow clause.
    String omittedSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OMIT-OP.
        PROCEDURE DIVISION.
            WRITE INVALID KEY DISPLAY "X" END-WRITE.
            UNSTRING ON OVERFLOW DISPLAY "Y" END-UNSTRING.
            STOP RUN.
        """;
    DiagnosticBag omitBag = new DiagnosticBag();
    parseFree("p_omit.cbl", omittedSrc, omitBag);
    assertTrue(omitBag.errors().size() >= 2, () -> "Errors: " + omitBag.errors());

    // 4. Contextual OVERFLOW / EXCEPTION / END paragraphs, variables inside handlers, and ref-mod
    //    subtraction inside FUNCTION arguments.
    String ctxSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CTX-HANDLERS.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-REC PIC X(4).
        WORKING-STORAGE SECTION.
        01 A        PIC X(5) VALUE "HELLO".
        01 B        PIC X(3) VALUE SPACES.
        01 OVERFLOW PIC X    VALUE "N".
        01 WS-STR   PIC X(10) VALUE "HELLO     ".
        01 WS-LEN   PIC 9(2) VALUE 6.
        PROCEDURE DIVISION.
        MAIN-P.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    MOVE "Y" TO OVERFLOW
                    DISPLAY OVERFLOW
                    IF OVERFLOW = "Y"
                        PERFORM OVERFLOW
                    END-IF
            END-STRING.
            READ F1
                AT END
                    PERFORM END
                    GO TO EXCEPTION
            END-READ.
            DISPLAY FUNCTION TRIM(WS-STR(1:WS-LEN -1)).
            DISPLAY FUNCTION MAX(ALL "9"-5, 1).
            STOP RUN.
        OVERFLOW.
            CONTINUE.
        EXCEPTION.
            CONTINUE.
        END.
            CONTINUE.
        """;
    DiagnosticBag ctxBag = new DiagnosticBag();
    Program ctxProg = parseFree("p_ctx_handlers.cbl", ctxSrc, ctxBag);
    assertFalse(ctxBag.hasErrors(), () -> "Errors: " + ctxBag.errors());
    assertEquals(4, ctxProg.paragraphs().size());
    assertEquals("OVERFLOW", ctxProg.paragraphs().get(1).name());
    assertEquals("EXCEPTION", ctxProg.paragraphs().get(2).name());
    assertEquals("END", ctxProg.paragraphs().get(3).name());
    DisplayStmt maxDisp =
        assertInstanceOf(DisplayStmt.class, ctxProg.paragraphs().get(0).statements().get(3));
    FunctionCall maxCall = assertInstanceOf(FunctionCall.class, maxDisp.operands().get(0));
    assertEquals(2, maxCall.arguments().size(), "ALL \"9\"-5 must parse as single binary arg");

    // 5. Failed ACCEPT ... FROM ENVIRONMENT operand returns null statement (no partial AST).
    String badAccSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-ACC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-VAL PIC X(10).
        PROCEDURE DIVISION.
            ACCEPT WS-VAL FROM ENVIRONMENT +.
            STOP RUN.
        """;
    DiagnosticBag badAccBag = new DiagnosticBag();
    Program badAccProg = parseFree("p_bad_acc.cbl", badAccSrc, badAccBag);
    assertTrue(badAccBag.hasErrors());
    assertTrue(badAccProg.statements().stream().noneMatch(s -> s instanceof AcceptStmt));
  }

  @Test
  void handlesSignedListArgsHandlerIdentsWhitespaceSignsInvokeModifiersAndFileGuards() {
    // 1. Signed FUNCTION args and comma-separated signed subscripts.
    String signedArgsSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SIGNED-ARGS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC S9(4) VALUE 5.
        01 WS-TBL.
           05 WS-ROW OCCURS 3 TIMES.
              10 WS-CELL PIC 9(2) OCCURS 3 TIMES.
        PROCEDURE DIVISION.
            DISPLAY FUNCTION MAX(10 -WS-X).
            DISPLAY WS-CELL(1, +2).
            STOP RUN.
        """;
    DiagnosticBag signedBag = new DiagnosticBag();
    Program signedProg = parseFree("signed_args.cbl", signedArgsSrc, signedBag);
    assertFalse(signedBag.hasErrors(), () -> "Errors: " + signedBag.errors());
    DisplayStmt fnDisp = assertInstanceOf(DisplayStmt.class, signedProg.statements().get(0));
    FunctionCall fnCall = assertInstanceOf(FunctionCall.class, fnDisp.operands().get(0));
    assertEquals(2, fnCall.arguments().size(), "FUNCTION MAX(10 -WS-X) must have 2 args");
    DisplayStmt subDisp = assertInstanceOf(DisplayStmt.class, signedProg.statements().get(1));
    IdentifierRef cellRef = assertInstanceOf(IdentifierRef.class, subDisp.operands().get(0));
    assertEquals(2, cellRef.subscripts().size(), "WS-CELL(1, +2) must have 2 subscripts");

    // 2. Variables named OVERFLOW / EXCEPTION / END inside active handlers.
    String handlerVarSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HANDLER-VARS.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1.
        01 F1-REC PIC X(4).
        WORKING-STORAGE SECTION.
        01 A        PIC X(5) VALUE "HELLO".
        01 B        PIC X(3) VALUE SPACES.
        01 OVERFLOW PIC 9(2) VALUE 1.
        01 CNT      PIC 9(2) VALUE 0.
        01 END      PIC 9(2) VALUE 2.
        01 IDX      USAGE INDEX.
        PROCEDURE DIVISION.
        MAIN-P.
            STRING A DELIMITED BY SIZE INTO B
                ON OVERFLOW
                    ADD 1 TO OVERFLOW
                    IF 1 = OVERFLOW
                        COMPUTE CNT = OVERFLOW
                    END-IF
                    GO TO OVERFLOW
            END-STRING.
            READ F1
                AT END
                    ACCEPT END
                    SET IDX TO END
            END-READ.
            STOP RUN.
        OVERFLOW.
            CONTINUE.
        """;
    DiagnosticBag handlerBag = new DiagnosticBag();
    parseFree("handler_vars.cbl", handlerVarSrc, handlerBag);
    assertFalse(handlerBag.hasErrors(), () -> "Errors: " + handlerBag.errors());

    // 3. Reject whitespace-separated signs in operand/VALUE and invalid FD/WRITE clauses.
    for (String badSrc :
        List.of(
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-DISP-SIGN.
            PROCEDURE DIVISION.
                DISPLAY 10 - 5.
                STOP RUN.
            """,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-VAL-SIGN.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-X PIC S9(2) VALUE - 5.
            PROCEDURE DIVISION.
                STOP RUN.
            """,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-FD-REC.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F1 ASSIGN TO "f1.dat".
            DATA DIVISION.
            FILE SECTION.
            FD F1 RECORD CONTAINS TO 80 CHARACTERS.
            01 F1-REC PIC X(80).
            PROCEDURE DIVISION.
                STOP RUN.
            """,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BAD-WRITE-ADV.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F1 ASSIGN TO "f1.dat".
            DATA DIVISION.
            FILE SECTION.
            FD F1.
            01 F1-REC PIC X(10).
            PROCEDURE DIVISION.
                WRITE F1-REC AFTER ADVANCING
                    INVALID KEY DISPLAY "ERR"
                END-WRITE.
                STOP RUN.
            """)) {
      DiagnosticBag badBag = new DiagnosticBag();
      parseFree("bad_syntax.cbl", badSrc, badBag);
      assertTrue(badBag.hasErrors(), "Expected parse error for:\n" + badSrc);
    }

    // 4. Bare INVOKE USING CONTENT/REFERENCE vs variable named CONTENT.
    String invokeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INVOKE-MODES.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 OBJ     OBJECT REFERENCE J-STR.
        01 WS-ARG  PIC X(5) VALUE "HELLO".
        01 CONTENT PIC X(5) VALUE "WORLD".
        PROCEDURE DIVISION.
            INVOKE OBJ "concat" USING CONTENT WS-ARG.
            INVOKE OBJ "concat" USING CONTENT.
            STOP RUN.
        """;
    DiagnosticBag invBag = new DiagnosticBag();
    Program invProg = parseFree("invoke_modes.cbl", invokeSrc, invBag);
    assertFalse(invBag.hasErrors(), () -> "Errors: " + invBag.errors());
    InvokeStmt inv1 = assertInstanceOf(InvokeStmt.class, invProg.statements().get(0));
    assertEquals(1, inv1.arguments().size());
    assertEquals(InvokeStmt.PassingMode.BY_CONTENT, inv1.arguments().get(0).mode());
    InvokeStmt inv2 = assertInstanceOf(InvokeStmt.class, invProg.statements().get(1));
    assertEquals(1, inv2.arguments().size());
    assertEquals(InvokeStmt.PassingMode.BY_VALUE, inv2.arguments().get(0).mode());
  }

  @Test
  void distinguishesBlockUnitsFromFollowingRecordClauses() {
    for (String clause :
        List.of(
            "BLOCK CONTAINS 0 RECORD CONTAINS 80 CHARACTERS",
            "BLOCK CONTAINS 0 RECORD 80 CHARACTER",
            "BLOCK CONTAINS 0\nRECORD IS VARYING IN SIZE FROM 1 TO 80 CHARACTERS",
            "BLOCK CONTAINS 0 RECORD VARYING 1 TO 80 CHARACTERS",
            "BLOCK CONTAINS 10 RECORDS RECORD 80 CHARACTERS")) {
      DiagnosticBag bag = new DiagnosticBag();
      Program program =
          parseFree(
              "block.cbl",
              """
              IDENTIFICATION DIVISION.
              PROGRAM-ID. BLOCK-TEST.
              DATA DIVISION.
              FILE SECTION.
              FD F %s.
              01 F-REC PIC X(80).
              PROCEDURE DIVISION.
                  STOP RUN.
              """
                  .formatted(clause),
              bag);
      assertFalse(bag.hasErrors(), () -> clause + ": " + bag.errors());
      var varying = program.fileDescriptions().getFirst().recordVarying();
      if (clause.contains("VARYING")) {
        assertEquals(1, varying.minLength());
        assertEquals(80, varying.maxLength());
      } else {
        assertNull(varying);
      }
    }
  }

  @Test
  void handlesStabilizationConditionBoundariesMultiLineValuesFdOccursAndInspectAll() {
    // 1. startsNewLine decoupled from synthetic REPLACING span line numbers.
    String repSrc =
        String.join(
            "\n",
            "000100 IDENTIFICATION DIVISION.",
            "000200 PROGRAM-ID. SYN-NL-PARSER.",
            "000300 DATA DIVISION.",
            "000400 WORKING-STORAGE SECTION.",
            "000500     REPLACE ==TWO-ITEMS== BY ==01 WS-R1 PIC 9.",
            "000600 01 WS-R2 PIC 9.==.",
            "000700     TWO-ITEMS",
            "000800     REPLACE OFF.",
            "000900 PROCEDURE DIVISION.",
            "001000     STOP RUN.");
    DiagnosticBag repBag = new DiagnosticBag();
    PreprocessedSource repExp =
        CopybookExpander.expand("syn_nl.cbl", repSrc, SourceFormat.FIXED, null, null, repBag);
    Program repProg = Parser.parse(Lexer.tokenize(repExp, repBag), repBag);
    assertFalse(repBag.hasErrors(), () -> "Errors: " + repBag.errors());
    assertEquals(2, repProg.workingStorage().size());
    assertEquals("WS-R1", repProg.workingStorage().get(0).name());
    assertEquals("WS-R2", repProg.workingStorage().get(1).name());

    // 2. Multi-line VALUE, Level-88 VALUES, COMPUTATIONAL[-1..4], OCCURS KEY ARE / bare INDEX /
    //    default minTimes = 1, and singular/short FD clauses.
    String dataSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M3-DATA.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat"
                ORGANIZATION IS SEQUENTIAL.
            SELECT F2 ASSIGN TO "f2.dat"
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD F1
            BLOCK CONTAINS 10 RECORD
            RECORD 80 CHARACTER.
        01 F1-REC PIC X(80).
        FD F2
            RECORD VARYING 10 TO 80 CHARACTER.
        01 F2-REC PIC X(80).
        WORKING-STORAGE SECTION.
        01 WS-V PIC 9(2) VALUE
            10
            COMP-3.
        01 WS-FLAG PIC 9(2) VALUE 10.
           88 V-RNG VALUES 10
              THRU 20,
              30, 40.
        01 WS-C0 COMPUTATIONAL PIC S9(4).
        01 WS-C1 COMPUTATIONAL-1.
        01 WS-C2 COMPUTATIONAL-2.
        01 WS-C3 COMPUTATIONAL-3 PIC S9(3).
        01 WS-C4 COMPUTATIONAL-4 PIC S9(4).
        01 WS-CNT PIC 9(2) VALUE 2.
        01 WS-TBL-GRP.
           05 WS-ROW OCCURS 5 TIMES DEPENDING ON WS-CNT
              ASCENDING KEY ARE K1 K2
              INDEXED BY IX
              INDEX.
              10 K1 PIC X(2).
              10 K2 PIC X(2).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag dataBag = new DiagnosticBag();
    Program dataProg = parseFree("m3_data.cbl", dataSrc, dataBag);
    assertFalse(dataBag.hasErrors(), () -> "Errors: " + dataBag.errors());
    assertEquals(Usage.COMP_3, dataProg.workingStorage().get(0).usage());
    assertEquals(
        "10",
        assertInstanceOf(NumericLiteral.class, dataProg.workingStorage().get(0).initialValue())
            .raw());
    DataItem lvl88 = dataProg.workingStorage().get(2);
    assertEquals(88, lvl88.level());
    List<ConditionValue> cvs = lvl88.conditionValues();
    assertEquals(3, cvs.size());
    assertTrue(cvs.get(0).isRange());
    assertEquals(Usage.COMP, dataProg.workingStorage().get(3).usage());
    assertEquals(Usage.COMP_1, dataProg.workingStorage().get(4).usage());
    assertEquals(Usage.COMP_2, dataProg.workingStorage().get(5).usage());
    assertEquals(Usage.COMP_3, dataProg.workingStorage().get(6).usage());
    assertEquals(Usage.COMP_4, dataProg.workingStorage().get(7).usage());
    DataItem row = dataProg.workingStorage().get(10);
    assertEquals(1, row.occurs().minTimes());
    assertEquals(5, row.occurs().maxTimes());
    assertEquals(List.of("K1", "K2"), row.occurs().keys().get(0).keyNames());
    assertEquals(List.of("IX"), row.occurs().indexedBy());
    assertEquals(Usage.INDEX, row.usage());

    // 3. ExpressionConditionParser: NOT AT END/INVALID KEY/SIZE ERROR/OVERFLOW/EXCEPTION,
    //    parenthesized NOT abbrevContext, and comma-separated paren exprs in FUNCTION/subscripts.
    String exprProcSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. M3-EXPR.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-SEQ ASSIGN TO "fs.dat".
            SELECT F-REL ASSIGN TO "fr.dat"
                ORGANIZATION IS RELATIVE
                ACCESS MODE IS DYNAMIC
                RELATIVE KEY IS REL-K.
            SELECT F-IDX ASSIGN TO "fi.dat"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS IDX-K.
        DATA DIVISION.
        FILE SECTION.
        FD F-SEQ.
        01 F-SEQ-REC PIC X(4).
        FD F-REL.
        01 F-REL-REC PIC X(4).
        FD F-IDX.
        01 F-IDX-REC.
           05 IDX-K PIC X(4).
        WORKING-STORAGE SECTION.
        01 REL-K PIC 9(4) VALUE 1.
        01 WS-A  PIC 9(4) VALUE 1.
           88 COND-A VALUE 1.
        01 WS-B  PIC 9(4) VALUE 2.
        01 WS-N  PIC 9(4) VALUE 0.
        01 WS-S  PIC X(10) VALUE "ABC".
        01 OBJ   OBJECT REFERENCE J-STR.
        01 GRID-TBL.
           05 GRID-R OCCURS 3 TIMES.
              10 GRID PIC 9(2) OCCURS 3 TIMES.
        01 STRING PIC X(4) VALUE "WORD".
        01 OUT-S  PIC X(10).
        01 CONTENT PIC X(4) VALUE "CONT".
        01 TBL-S.
           05 TBL-E PIC X(2) OCCURS 3 TIMES INDEXED BY TI.
        PROCEDURE DIVISION.
        MAIN-P.
            IF (NOT WS-A = 2)
                CONTINUE
            END-IF.
            IF (NOT WS-B = 2) OR 3
                CONTINUE
            END-IF.
            DISPLAY FUNCTION MAX(WS-A, (WS-B + 1)).
            DISPLAY GRID(WS-A, (WS-B + 1)).
            PERFORM FUNCTION LENGTH(WS-S) TIMES
                ADD 1 TO WS-N
            END-PERFORM.
            PERFORM FUNCTION TRIM(WS-S)(1:2) TIMES
                CONTINUE
            END-PERFORM.
            READ F-SEQ AT END PERFORM P-SUB UNTIL COND-A NOT AT END DISPLAY "OK" END-READ.
            WRITE F-REL-REC INVALID KEY PERFORM P-SUB UNTIL COND-A NOT INVALID KEY DISPLAY "OK" END-WRITE.
            ADD 1 TO WS-N ON SIZE ERROR PERFORM P-SUB UNTIL COND-A NOT ON SIZE ERROR DISPLAY "OK" END-ADD.
            STRING "A" DELIMITED BY SIZE INTO OUT-S ON OVERFLOW PERFORM P-SUB UNTIL COND-A NOT ON OVERFLOW DISPLAY "OK" END-STRING.
            INVOKE OBJ "concat" USING CONTENT ON EXCEPTION PERFORM P-SUB UNTIL COND-A NOT ON EXCEPTION DISPLAY "OK" END-INVOKE.
            READ F-IDX INVALID KEY READ F-IDX NEXT NOT INVALID KEY DISPLAY "OUTER-NIK" END-READ.
            WRITE F-REL-REC INVALID KEY WRITE F-REL-REC AFTER ADVANCING 1 LINE NOT INVALID KEY DISPLAY "OUTER-W" END-WRITE.
            READ F-IDX AT END READ F-IDX KEY IS IDX-K NOT AT END DISPLAY "OUTER-NAE" END-READ.
            READ F-IDX KEY IS IDX-K AT END DISPLAY "BAD-AE" END-READ.
            DISPLAY STRING.
            STRING STRING DELIMITED BY SIZE INTO OUT-S.
            DISPLAY "HI" NO ADVANCING.
            INSPECT WS-S TALLYING WS-N FOR ALL ALL "A" REPLACING ALL ALL "B" BY ALL "C".
            IF WS-A = 1 OR (NOT 2)
                CONTINUE
            END-IF.
            INVOKE OBJ "concat" USING CONTENT EXCEPTION DISPLAY "OK" END-INVOKE.
            STOP RUN.
        P-SUB.
            CONTINUE.
        """;
    DiagnosticBag exprBag = new DiagnosticBag();
    Program exprProg = parseFree("m3_expr.cbl", exprProcSrc, exprBag);
    assertFalse(exprBag.hasErrors(), () -> "Errors: " + exprBag.errors());

    List<Statement> stmts = exprProg.paragraphs().get(0).statements();
    // IF (NOT WS-A = 2)
    IfStmt ifNot2 = assertInstanceOf(IfStmt.class, stmts.get(0));
    NotCondition innerNot2 = assertInstanceOf(NotCondition.class, ifNot2.condition());
    ComparisonCondition cmpA2 = assertInstanceOf(ComparisonCondition.class, innerNot2.inner());
    assertId(cmpA2.left(), "WS-A");
    assertNum(cmpA2.right(), "2");

    // IF (NOT WS-B = 2) OR 3
    IfStmt ifOr3 = assertInstanceOf(IfStmt.class, stmts.get(1));
    LogicalCondition orCond = assertInstanceOf(LogicalCondition.class, ifOr3.condition());
    assertEquals(LogicalOp.OR, orCond.op());
    ComparisonCondition abbrev3 = assertInstanceOf(ComparisonCondition.class, orCond.right());
    assertFalse(abbrev3.negated());
    assertTrue(abbrev3.abbreviatedObject());
    assertId(abbrev3.left(), "WS-B");
    assertNum(abbrev3.right(), "3");

    // FUNCTION MAX(WS-A, (WS-B + 1)) -> 2 args
    DisplayStmt fnMaxDisp = assertInstanceOf(DisplayStmt.class, stmts.get(2));
    FunctionCall fnMax = assertInstanceOf(FunctionCall.class, fnMaxDisp.operands().get(0));
    assertEquals(2, fnMax.arguments().size());

    // GRID(WS-A, (WS-B + 1)) -> 2 subscripts
    DisplayStmt gridDisp = assertInstanceOf(DisplayStmt.class, stmts.get(3));
    IdentifierRef gridRef = assertInstanceOf(IdentifierRef.class, gridDisp.operands().get(0));
    assertEquals(2, gridRef.subscripts().size());

    // PERFORM FUNCTION ... TIMES
    PerformStmt perfLen = assertInstanceOf(PerformStmt.class, stmts.get(4));
    assertInstanceOf(
        FunctionCall.class,
        assertInstanceOf(PerformStmt.PerformLoop.Times.class, perfLen.loop()).count());
    PerformStmt perfTrimRefMod = assertInstanceOf(PerformStmt.class, stmts.get(5));
    assertInstanceOf(
        FunctionCall.class,
        assertInstanceOf(PerformStmt.PerformLoop.Times.class, perfTrimRefMod.loop()).count());

    // INVOKE USING CONTENT ON EXCEPTION / EXCEPTION -> BY_VALUE identifier CONTENT
    InvokeStmt invContent = assertInstanceOf(InvokeStmt.class, stmts.get(10));
    assertEquals(1, invContent.arguments().size());
    assertEquals(InvokeStmt.PassingMode.BY_VALUE, invContent.arguments().get(0).mode());
    assertEquals(
        "CONTENT",
        assertInstanceOf(IdentifierRef.class, invContent.arguments().get(0).operand()).name());
    assertEquals(1, invContent.onException().size());

    // READ NEXT / WRITE ADVANCING / READ KEY IS outer NOT deferral + READ KEY IS AT END parse
    ReadStmt outerReadNik = assertInstanceOf(ReadStmt.class, stmts.get(11));
    assertEquals(1, outerReadNik.notInvalidKey().size());
    assertTrue(
        assertInstanceOf(ReadStmt.class, outerReadNik.invalidKey().get(0))
            .notInvalidKey()
            .isEmpty());

    WriteStmt outerWriteNik = assertInstanceOf(WriteStmt.class, stmts.get(12));
    assertEquals(1, outerWriteNik.notInvalidKey().size());
    assertTrue(
        assertInstanceOf(WriteStmt.class, outerWriteNik.invalidKey().get(0))
            .notInvalidKey()
            .isEmpty());

    ReadStmt outerReadNae = assertInstanceOf(ReadStmt.class, stmts.get(13));
    assertEquals(1, outerReadNae.notAtEnd().size());
    assertTrue(assertInstanceOf(ReadStmt.class, outerReadNae.atEnd().get(0)).notAtEnd().isEmpty());

    ReadStmt readKeyAtEnd = assertInstanceOf(ReadStmt.class, stmts.get(14));
    assertEquals(1, readKeyAtEnd.atEnd().size());

    assertInstanceOf(DisplayStmt.class, stmts.get(15));
    assertInstanceOf(StringStmt.class, stmts.get(16));
    assertTrue(assertInstanceOf(DisplayStmt.class, stmts.get(17)).noAdvancing());

    InspectStmt inspectAll = assertInstanceOf(InspectStmt.class, stmts.get(18));
    assertEquals(
        FigurativeKind.ALL,
        assertInstanceOf(
                FigurativeLiteral.class, inspectAll.tallies().get(0).rules().get(0).pattern())
            .kind());
    assertEquals(
        FigurativeKind.ALL,
        assertInstanceOf(FigurativeLiteral.class, inspectAll.replacements().get(0).pattern())
            .kind());

    IfStmt ifParenNot2 = assertInstanceOf(IfStmt.class, stmts.get(19));
    LogicalCondition orNot2 = assertInstanceOf(LogicalCondition.class, ifParenNot2.condition());
    ComparisonCondition cmpParenNot2 = assertInstanceOf(ComparisonCondition.class, orNot2.right());
    assertTrue(cmpParenNot2.negated());
    assertTrue(cmpParenNot2.abbreviatedObject());
    assertTrue(cmpParenNot2.abbreviatedExplicitNot());
    assertId(cmpParenNot2.left(), "WS-A");
    assertNum(cmpParenNot2.right(), "2");

    InvokeStmt invBareEx = assertInstanceOf(InvokeStmt.class, stmts.get(20));
    assertEquals(1, invBareEx.arguments().size());
    assertEquals(InvokeStmt.PassingMode.BY_VALUE, invBareEx.arguments().get(0).mode());
    assertEquals(
        "CONTENT",
        assertInstanceOf(IdentifierRef.class, invBareEx.arguments().get(0).operand()).name());
    assertEquals(1, invBareEx.onException().size());

    // 4. WHEN OTHER terminates SEARCH cleanly inside EVALUATE.
    String evalSearchSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EVAL-SEARCH-BOUND.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC 9 VALUE 1.
        01 WS-TBL.
           05 WS-E PIC 9 OCCURS 3 TIMES INDEXED BY IX.
        PROCEDURE DIVISION.
            EVALUATE WS-X
                WHEN 1
                    SEARCH WS-E
                        WHEN WS-E(IX) = 1 CONTINUE
                WHEN OTHER
                    DISPLAY "OTHER"
            END-EVALUATE.
            STOP RUN.
        """;
    DiagnosticBag evalSearchBag = new DiagnosticBag();
    Program evalSearchProg = parseFree("eval_search.cbl", evalSearchSrc, evalSearchBag);
    assertFalse(evalSearchBag.hasErrors(), () -> "Errors: " + evalSearchBag.errors());
    EvaluateStmt ev = assertInstanceOf(EvaluateStmt.class, evalSearchProg.statements().get(0));
    assertEquals(1, ev.whenBranches().size());
    assertInstanceOf(SearchStmt.class, ev.whenBranches().get(0).body().get(0));
    assertEquals(1, ev.whenOther().size());
  }

  @Test
  void parsesConfigurationSectionComputerAndSpecialNamesAlphabetClauses() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SPEC-NAMES-TEST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        SOURCE-COMPUTER. IBM-Z WITH DEBUGGING MODE.
        OBJECT-COMPUTER. IBM-Z
            MEMORY SIZE 64000 CHARACTERS
            PROGRAM COLLATING SEQUENCE IS MY-SEQ.
        SPECIAL-NAMES.
            ALPHABET STD1 IS STANDARD-1
            ALPHABET STD2 STANDARD-2
            ALPHABET NAT IS NATIVE
            ALPHABET EBC IS EBCDIC
            ALPHABET MY-SEQ IS "Z" THRU "A", "0" ALSO "1", 33, "xyz".
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("spec_names.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertEquals("MY-SEQ", prog.specialNames().collatingSequence());
    assertEquals(5, prog.specialNames().alphabets().size());
    assertEquals(
        dev.cblang.ast.Alphabet.Kind.STANDARD_1, prog.specialNames().alphabets().get(0).kind());
    assertEquals(
        dev.cblang.ast.Alphabet.Kind.STANDARD_2, prog.specialNames().alphabets().get(1).kind());
    assertEquals(
        dev.cblang.ast.Alphabet.Kind.NATIVE, prog.specialNames().alphabets().get(2).kind());
    assertEquals(
        dev.cblang.ast.Alphabet.Kind.EBCDIC, prog.specialNames().alphabets().get(3).kind());
    dev.cblang.ast.Alphabet custom = prog.specialNames().alphabets().get(4);
    assertEquals(dev.cblang.ast.Alphabet.Kind.CUSTOM, custom.kind());
    assertEquals(4, custom.entries().size());
    assertInstanceOf(dev.cblang.ast.AlphabetEntry.RangeItem.class, custom.entries().get(0));
    assertInstanceOf(dev.cblang.ast.AlphabetEntry.AlsoItem.class, custom.entries().get(1));
    assertInstanceOf(dev.cblang.ast.AlphabetEntry.LiteralItem.class, custom.entries().get(2));
    assertInstanceOf(dev.cblang.ast.AlphabetEntry.LiteralItem.class, custom.entries().get(3));
  }

  @Test
  void repositoryParagraphStopsBeforeSpecialNamesParagraph() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REPO-BEFORE-SN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
        SPECIAL-NAMES.
            ALPHABET EBC IS EBCDIC.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("repo_before_sn.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertEquals(1, prog.specialNames().alphabets().size());
    assertEquals(
        dev.cblang.ast.Alphabet.Kind.EBCDIC, prog.specialNames().alphabets().get(0).kind());
  }

  @Test
  void rejectsInvalidSubprogramAttributesAndCallClauses() {
    DiagnosticBag bag1 = new DiagnosticBag();
    parseFree(
        "init_rec.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-INIT IS INITIAL RECURSIVE.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        bag1);
    assertTrue(
        bag1.errors().toString().contains("INITIAL and RECURSIVE"), () -> bag1.errors().toString());

    DiagnosticBag bag2 = new DiagnosticBag();
    parseFree(
        "top_common.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-COM IS COMMON.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        bag2);
    assertTrue(bag2.errors().toString().contains("COMMON"), () -> bag2.errors().toString());

    DiagnosticBag bag3 = new DiagnosticBag();
    parseFree(
        "by_val_omitted.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-CALL.
        PROCEDURE DIVISION.
            CALL "SUB" USING BY VALUE OMITTED.
            STOP RUN.
        """,
        bag3);
    assertTrue(
        bag3.errors().toString().contains("OMITTED cannot be passed BY VALUE"),
        () -> bag3.errors().toString());

    DiagnosticBag bag4 = new DiagnosticBag();
    parseFree(
        "mixed_ex_ovf.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-MIX.
        PROCEDURE DIVISION.
            CALL "SUB"
                ON EXCEPTION DISPLAY "E"
                NOT ON OVERFLOW DISPLAY "O"
            END-CALL.
            STOP RUN.
        """,
        bag4);
    assertTrue(
        bag4.errors().toString().contains("Cannot mix ON EXCEPTION and ON OVERFLOW"),
        () -> bag4.errors().toString());

    DiagnosticBag okBag = new DiagnosticBag();
    Program okProg =
        parseFree(
            "by_val_expr.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. OK-EXPR.
            DATA DIVISION.
            WORKING-STORAGE SECTION.
            01 WS-A PIC 9(2) VALUE 3.
            01 WS-B PIC 9(2) VALUE 4.
            PROCEDURE DIVISION.
                CALL "SUB" USING BY VALUE WS-A + WS-B * 2 (WS-A + WS-B * 2).
                STOP RUN.
            """,
            okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.errors().toString());
    CallStmt call = (CallStmt) okProg.statements().getFirst();
    assertEquals(2, call.usingArgs().size());
    assertInstanceOf(BinaryExpr.class, call.usingArgs().get(0).valueExpr());
    assertInstanceOf(BinaryExpr.class, call.usingArgs().get(1).valueExpr());
  }

  @Test
  void parsesCompilationUnitNestedProgramsCommonGlobalAndBalancedEndProgram() {
    String batched =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIRST-P.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT G-F ASSIGN TO "gf.txt".
        DATA DIVISION.
        FILE SECTION.
        FD G-F IS GLOBAL.
        01 G-R PIC X(4).
        WORKING-STORAGE SECTION.
        01 G-WS PIC 9(4) IS GLOBAL.
        PROCEDURE DIVISION.
            CALL "SUB-C".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-C IS COMMON.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM sub-c.
        END PROGRAM FIRST-P.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. SECOND-P.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM SECOND-P.
        """;
    DiagnosticBag okBag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("batch.cbl", batched, SourceFormat.FREE, okBag),
                okBag),
            okBag);
    assertFalse(okBag.hasErrors(), () -> okBag.errors().toString());
    assertEquals(2, unit.programs().size());
    Program first = unit.programs().get(0);
    assertTrue(first.fileDescriptions().get(0).global());
    assertTrue(first.workingStorage().get(0).global());
    assertEquals(1, first.nestedPrograms().size());
    assertTrue(first.nestedPrograms().get(0).attributes().common());
    assertEquals("SECOND-P", unit.programs().get(1).programId());

    String missingBatchEnd =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. A.
        PROCEDURE DIVISION.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. B.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM B.
        """;
    DiagnosticBag missBatchBag = new DiagnosticBag();
    Parser.parseCompilationUnit(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "miss_batch.cbl", missingBatchEnd, SourceFormat.FREE, missBatchBag),
            missBatchBag),
        missBatchBag);
    assertTrue(
        hasErrorContaining(missBatchBag, "Missing required END PROGRAM"),
        () -> missBatchBag.errors().toString());

    String missingNestedEnd =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER.
        PROCEDURE DIVISION.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM OUTER.
        """;
    DiagnosticBag missNestedBag = new DiagnosticBag();
    Parser.parseCompilationUnit(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "miss_nested.cbl", missingNestedEnd, SourceFormat.FREE, missNestedBag),
            missNestedBag),
        missNestedBag);
    assertTrue(
        hasErrorContaining(
            missNestedBag, "Missing required END PROGRAM for nested program 'INNER'"),
        () -> missNestedBag.errors().toString());
  }

  @Test
  void referenceNamedParamBeforeReturningParsesCleanly() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REF-PARAM.
        DATA DIVISION.
        LINKAGE SECTION.
        01 REFERENCE PIC X(4).
        01 RET-VAL PIC X(4).
        PROCEDURE DIVISION USING REFERENCE RETURNING RET-VAL.
            GOBACK.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("ref_param.cbl", src, SourceFormat.FREE, bag), bag),
            bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertEquals(1, prog.usingParams().size());
    assertEquals("REFERENCE", prog.usingParams().getFirst().target().name());
    assertEquals(
        dev.cblang.ast.UsingParam.ParamMode.REFERENCE, prog.usingParams().getFirst().mode());
    assertNotNull(prog.returningItem());
    assertEquals("RET-VAL", prog.returningItem().name());
  }

  @Test
  void nestedCallDoesNotStealOuterNotOnOverflowOrException() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NESTED-CALL-HANDLERS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(4) VALUE "ABCD".
        01 WS-B PIC X(4).
        01 WS-O USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION.
            STRING WS-A DELIMITED BY SIZE INTO WS-B
                ON OVERFLOW
                    CALL "SUB" ON EXCEPTION DISPLAY "ERR"
                NOT ON OVERFLOW
                    DISPLAY "OK"
            END-STRING.
            STRING WS-A DELIMITED BY SIZE INTO WS-B
                ON OVERFLOW
                    CALL "SUB"
                NOT ON OVERFLOW
                    DISPLAY "OK2"
            END-STRING.
            STRING WS-A DELIMITED BY SIZE INTO WS-B
                ON OVERFLOW
                    CALL "SUB" ON EXCEPTION DISPLAY "E" NOT ON EXCEPTION DISPLAY "NE"
                NOT ON OVERFLOW
                    DISPLAY "OK3"
            END-STRING.
            INVOKE JSTR "valueOf" USING WS-A RETURNING WS-O
                ON EXCEPTION
                    CALL "SUB" ON OVERFLOW DISPLAY "OVF"
                NOT ON EXCEPTION
                    DISPLAY "NO-EX"
            END-INVOKE.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("nested_call_not.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertEquals(5, prog.statements().size());
    dev.cblang.ast.StringStmt s1 =
        assertInstanceOf(dev.cblang.ast.StringStmt.class, prog.statements().get(0));
    assertEquals(1, s1.onOverflow().size());
    assertEquals(1, s1.notOnOverflow().size());
    dev.cblang.ast.CallStmt c1 =
        assertInstanceOf(dev.cblang.ast.CallStmt.class, s1.onOverflow().getFirst());
    assertEquals(1, c1.onException().size());
    assertTrue(c1.notOnException().isEmpty());

    dev.cblang.ast.StringStmt s2 =
        assertInstanceOf(dev.cblang.ast.StringStmt.class, prog.statements().get(1));
    assertEquals(1, s2.onOverflow().size());
    assertEquals(1, s2.notOnOverflow().size());

    dev.cblang.ast.StringStmt s3 =
        assertInstanceOf(dev.cblang.ast.StringStmt.class, prog.statements().get(2));
    assertEquals(1, s3.onOverflow().size());
    assertEquals(1, s3.notOnOverflow().size());
    dev.cblang.ast.CallStmt c3 =
        assertInstanceOf(dev.cblang.ast.CallStmt.class, s3.onOverflow().getFirst());
    assertEquals(1, c3.onException().size());
    assertEquals(1, c3.notOnException().size());

    dev.cblang.ast.InvokeStmt inv =
        assertInstanceOf(dev.cblang.ast.InvokeStmt.class, prog.statements().get(3));
    assertEquals(1, inv.onException().size());
    assertEquals(1, inv.notOnException().size());
    dev.cblang.ast.CallStmt c4 =
        assertInstanceOf(dev.cblang.ast.CallStmt.class, inv.onException().getFirst());
    assertTrue(c4.overflowKeyword());
    assertEquals(1, c4.onException().size());
    assertTrue(c4.notOnException().isEmpty());
  }

  @Test
  void nestedProgramRecognizesBareStartAndDeleteOnInheritedGlobalFd() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PARENT-P.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT CUST-FILE ASSIGN TO "cust.idx"
                ORGANIZATION IS INDEXED
                ACCESS MODE IS DYNAMIC
                RECORD KEY IS CUST-ID.
        DATA DIVISION.
        FILE SECTION.
        FD CUST-FILE IS GLOBAL.
        01 CUST-REC.
           05 CUST-ID PIC X(4).
           05 CUST-NAME PIC X(10).
        PROCEDURE DIVISION.
            CALL "CHILD-P".
            STOP RUN.

        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-P.
        PROCEDURE DIVISION.
            DISPLAY "GO"
            START CUST-FILE.
            MOVE "0001" TO CUST-ID
            DELETE CUST-FILE.
            EXIT PROGRAM.
        END PROGRAM CHILD-P.
        END PROGRAM PARENT-P.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("global_fd_ops.cbl", src, SourceFormat.FREE, bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    Program child = unit.singleProgram().nestedPrograms().getFirst();
    assertEquals(5, child.statements().size());
    assertInstanceOf(DisplayStmt.class, child.statements().get(0));
    StartStmt startStmt = assertInstanceOf(StartStmt.class, child.statements().get(1));
    assertEquals("CUST-FILE", startStmt.fileName());
    assertInstanceOf(MoveStmt.class, child.statements().get(2));
    DeleteStmt delStmt = assertInstanceOf(DeleteStmt.class, child.statements().get(3));
    assertEquals("CUST-FILE", delStmt.fileName());
  }

  @Test
  void programIdRejectsStrayIsOrProgramWithoutAttributes() {
    String[] cases = {
      """
      IDENTIFICATION DIVISION.
      PROGRAM-ID. A-BAD IS.
      PROCEDURE DIVISION.
          STOP RUN.
      """,
      """
      IDENTIFICATION DIVISION.
      PROGRAM-ID. B-BAD IS PROGRAM.
      PROCEDURE DIVISION.
          STOP RUN.
      """,
      """
      IDENTIFICATION DIVISION.
      PROGRAM-ID. C-BAD PROGRAM.
      PROCEDURE DIVISION.
          STOP RUN.
      """
    };
    for (String src : cases) {
      DiagnosticBag bag = new DiagnosticBag();
      parseFree("bad_prog_id.cbl", src, bag);
      assertTrue(
          hasErrorContaining(bag, "Expected INITIAL, RECURSIVE, or COMMON attribute in PROGRAM-ID"),
          () -> src + " -> " + bag.errors());
    }
  }

  @Test
  void nestedEndProgramRewindAvoidsDuplicateAreaAAndPrematureOrderErrors() {
    String src =
        String.join(
            "\n",
            "       IDENTIFICATION DIVISION.",
            "       PROGRAM-ID. OUTER.",
            "       PROCEDURE DIVISION.",
            "           STOP RUN.",
            "       IDENTIFICATION DIVISION.",
            "       PROGRAM-ID. INNER.",
            "           END PROGRAM OUTER.");
    DiagnosticBag bag = new DiagnosticBag();
    Parser.parseCompilationUnit(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("rewind_end.cbl", src, SourceFormat.FIXED, bag), bag),
        bag);
    assertTrue(
        hasErrorContaining(bag, "Missing required END PROGRAM for nested program 'INNER'"),
        () -> bag.errors().toString());
    assertTrue(
        bag.errors().stream().noneMatch(d -> d.message().contains("END PROGRAM must appear after")),
        () -> "Unexpected premature END PROGRAM order error: " + bag.errors());
    long endProgramAreaAWarnings =
        bag.warnings().stream().filter(d -> d.message().contains("Area A")).count();
    assertEquals(1, endProgramAreaAWarnings, () -> bag.warnings().toString());
  }

  @Test
  void alphabetAcrossCopybookBoundaryAndCompilationUnitSpanDoNotCrash(@TempDir Path tempDir)
      throws Exception {
    Files.writeString(
        tempDir.resolve("MYALPHA.cpy"),
        "IS \"Z\" THRU \"A\" \"0\" ALSO \"9\"",
        StandardCharsets.UTF_8);
    Files.writeString(tempDir.resolve("EBCA.cpy"), "IS EBCDIC", StandardCharsets.UTF_8);
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COPY-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            HOST PROGRAM COLLATING SEQUENCE IS CUST-A.
        SPECIAL-NAMES.
            ALPHABET CUST-A COPY MYALPHA.
            ALPHABET EBC-A COPY EBCA.
            .
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    CopybookResolver resolver =
        new CopybookResolver(List.of(tempDir), Map.of(), List.of(), name -> null, List.of());
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand("copy_alpha.cbl", src, SourceFormat.FREE, tempDir, resolver, bag);
    Program prog = Parser.parse(Lexer.tokenize(expanded, bag), bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertEquals(2, prog.specialNames().alphabets().size());
    assertEquals(Alphabet.Kind.CUSTOM, prog.specialNames().alphabets().get(0).kind());
    assertEquals(Alphabet.Kind.EBCDIC, prog.specialNames().alphabets().get(1).kind());

    // CompilationUnit.computeSpan must not throw when two batched programs originate from separate
    // inclusions of the same copybook with different includedFrom origins or earlier line numbers.
    SourceSpan firstSpan =
        new SourceSpan("TPL.cpy", 5, 1, 8, 20, new SourcePosition("main.cbl", 1, 1));
    SourceSpan secondSpan =
        new SourceSpan("TPL.cpy", 1, 1, 4, 20, new SourcePosition("main.cbl", 2, 1));
    Program p1 =
        new Program(
            "P1", firstSpan, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            firstSpan);
    Program p2 =
        new Program(
            "P2",
            secondSpan,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            secondSpan);
    CompilationUnit cu = new CompilationUnit(List.of(p1, p2));
    assertEquals(firstSpan, cu.span());
  }

  @Test
  void bareOmittedConditionFdDataRecordGlobalRedefinesOrderAndUnexpectedClauseMessages() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS3-PARSE.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
            SELECT F2 ASSIGN TO "f2.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1 DATA RECORD IS R1 GLOBAL.
        01 R1 PIC X(4).
        FD F2 DATA RECORDS ARE R2 IS GLOBAL.
        01 R2 PIC X(4).
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        01 LK-B PIC X(4).
        PROCEDURE DIVISION USING LK-A LK-B.
            IF LK-A OMITTED
               DISPLAY "A"
            END-IF.
            IF (LK-A OMITTED)
               DISPLAY "P"
            END-IF.
            IF NOT LK-A OMITTED
               DISPLAY "N"
            END-IF.
            IF LK-A = "X" OR LK-B OMITTED
               DISPLAY "C"
            END-IF.
            EVALUATE TRUE
               WHEN LK-A OMITTED
                  DISPLAY "E"
            END-EVALUATE.
            GOBACK.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("pass3_parse.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertTrue(prog.fileDescriptions().get(0).global());
    assertTrue(prog.fileDescriptions().get(1).global());
    IfStmt if1 = assertInstanceOf(IfStmt.class, prog.statements().get(0));
    OmittedCondition om1 = assertInstanceOf(OmittedCondition.class, if1.condition());
    assertEquals("LK-A", om1.subject().name());
    assertFalse(om1.negated());
    IfStmt if2 = assertInstanceOf(IfStmt.class, prog.statements().get(1));
    assertInstanceOf(OmittedCondition.class, if2.condition());
    IfStmt if3 = assertInstanceOf(IfStmt.class, prog.statements().get(2));
    NotCondition notCond = assertInstanceOf(NotCondition.class, if3.condition());
    assertInstanceOf(OmittedCondition.class, notCond.inner());
    IfStmt if4 = assertInstanceOf(IfStmt.class, prog.statements().get(3));
    LogicalCondition orCond = assertInstanceOf(LogicalCondition.class, if4.condition());
    assertInstanceOf(OmittedCondition.class, orCond.right());
    EvaluateStmt ev = assertInstanceOf(EvaluateStmt.class, prog.statements().get(4));
    EvaluateStmt.EvaluateObject.ConditionObj cwi =
        assertInstanceOf(
            EvaluateStmt.EvaluateObject.ConditionObj.class,
            ev.whenBranches().get(0).tuples().get(0).get(0));
    assertInstanceOf(OmittedCondition.class, cwi.condition());

    String errSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PASS3-ERRS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(4).
        01 WS-B IS GLOBAL REDEFINES WS-A PIC X(4).
        PROCEDURE DIVISION.
            ON EXCEPTION DISPLAY "X".
            ON OVERFLOW DISPLAY "Y".
            STOP RUN.
        """;
    DiagnosticBag errBag = new DiagnosticBag();
    parseFree("pass3_errs.cbl", errSrc, errBag);
    assertTrue(
        hasErrorContaining(errBag, "REDEFINES clause must immediately follow the data item name"),
        () -> errBag.errors().toString());
    assertTrue(
        hasErrorContaining(
            errBag, "Unexpected 'ON EXCEPTION' without matching INVOKE/CALL statement"),
        () -> errBag.errors().toString());
    assertTrue(
        hasErrorContaining(
            errBag, "Unexpected 'ON OVERFLOW' without matching STRING/UNSTRING/CALL statement"),
        () -> errBag.errors().toString());
  }

  @Test
  void pass4ParserBoundaryGuardsAndEndProgramWithoutProcedureDivision() {
    // 1. Batched compilation unit where first program has no PROCEDURE DIVISION still splits at
    //    END PROGRAM cleanly.
    String batchSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DATA-ONLY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(2) VALUE "OK".
        END PROGRAM DATA-ONLY.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SECOND-PROG.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM SECOND-PROG.
        """;
    DiagnosticBag batchBag = new DiagnosticBag();
    CompilationUnit unit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "batch_noproc.cbl", batchSrc, SourceFormat.FREE, batchBag),
                batchBag),
            batchBag);
    // DATA-ONLY omits PROCEDURE DIVISION cleanly per IBM 6.4, and END PROGRAM terminates it so
    // SECOND-PROG parses as a separate program in the compilation unit.
    assertFalse(batchBag.hasErrors(), () -> batchBag.errors().toString());
    assertEquals(2, unit.programs().size());
    assertEquals("DATA-ONLY", unit.programs().get(0).programId());
    assertEquals("SECOND-PROG", unit.programs().get(1).programId());

    // 2. Missing parameter/argument before RETURNING and truncated CANCEL before END PROGRAM emit
    //    diagnostics without swallowing boundary keywords as identifiers.
    String boundaryErrSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BND-ERR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RET PIC 9(4).
        LINKAGE SECTION.
        01 LK-RET PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE RETURNING LK-RET.
            CALL "SUB" USING BY REFERENCE RETURNING WS-RET.
            CANCEL
        END PROGRAM BND-ERR.
        """;
    DiagnosticBag bndBag = new DiagnosticBag();
    Parser.parseCompilationUnit(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("bnd_err.cbl", boundaryErrSrc, SourceFormat.FREE, bndBag),
            bndBag),
        bndBag);
    assertTrue(bndBag.hasErrors(), "Expected parse errors for missing operands before boundaries");
    assertTrue(
        bndBag.errors().size() >= 3,
        () -> "Expected at least 3 boundary errors, got: " + bndBag.errors());
  }

  @Test
  void callUsingByValueSplitsAdjacentSignedArgsWhilePreservingBinarySubtraction() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALL-SIGNED.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC S9(4) VALUE 10.
        PROCEDURE DIVISION.
            CALL "SUB1" USING BY VALUE 10 -5.
            CALL "SUB2" USING BY VALUE WS-A +5.
            CALL "SUB3" USING BY VALUE -1 -2.
            CALL "SUB4" USING BY VALUE 10 - 5.
            CALL "SUB5" USING BY VALUE (10 - 5) -3.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("call_signed.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertEquals(6, prog.statements().size());

    CallStmt c1 = assertInstanceOf(CallStmt.class, prog.statements().get(0));
    assertEquals(2, c1.usingArgs().size());
    assertInstanceOf(OperandExpr.class, c1.usingArgs().get(0).valueExpr());
    UnaryExpr c1Arg2 = assertInstanceOf(UnaryExpr.class, c1.usingArgs().get(1).valueExpr());
    assertEquals(UnaryOp.MINUS, c1Arg2.op());

    CallStmt c2 = assertInstanceOf(CallStmt.class, prog.statements().get(1));
    assertEquals(2, c2.usingArgs().size());
    assertInstanceOf(OperandExpr.class, c2.usingArgs().get(0).valueExpr());
    UnaryExpr c2Arg2 = assertInstanceOf(UnaryExpr.class, c2.usingArgs().get(1).valueExpr());
    assertEquals(UnaryOp.PLUS, c2Arg2.op());

    CallStmt c3 = assertInstanceOf(CallStmt.class, prog.statements().get(2));
    assertEquals(2, c3.usingArgs().size());
    assertEquals(
        UnaryOp.MINUS, assertInstanceOf(UnaryExpr.class, c3.usingArgs().get(0).valueExpr()).op());
    assertEquals(
        UnaryOp.MINUS, assertInstanceOf(UnaryExpr.class, c3.usingArgs().get(1).valueExpr()).op());

    CallStmt c4 = assertInstanceOf(CallStmt.class, prog.statements().get(3));
    assertEquals(1, c4.usingArgs().size());
    BinaryExpr c4Arg = assertInstanceOf(BinaryExpr.class, c4.usingArgs().get(0).valueExpr());
    assertEquals(BinaryOp.SUB, c4Arg.op());

    CallStmt c5 = assertInstanceOf(CallStmt.class, prog.statements().get(4));
    assertEquals(2, c5.usingArgs().size());
    assertEquals(
        BinaryOp.SUB, assertInstanceOf(BinaryExpr.class, c5.usingArgs().get(0).valueExpr()).op());
    assertEquals(
        UnaryOp.MINUS, assertInstanceOf(UnaryExpr.class, c5.usingArgs().get(1).valueExpr()).op());
  }

  @Test
  void nestedHandlerClausesAttachDelimitedNotAndDeferUndelimitedToOuter() {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NESTED-HANDLERS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(4) VALUE "ABCD".
        01 WS-B PIC X(4).
        01 WS-O USAGE OBJECT REFERENCE JSTR.
        PROCEDURE DIVISION.
            CALL "OUTER"
                ON EXCEPTION
                    CALL "INNER"
                        NOT ON EXCEPTION DISPLAY "INNER-OK"
                    END-CALL
                NOT ON EXCEPTION
                    DISPLAY "OUTER-OK"
            END-CALL.
            CALL "OUTER2"
                ON EXCEPTION
                    CALL "INNER2"
                NOT ON EXCEPTION
                    DISPLAY "OUTER2-OK"
            END-CALL.
            CALL "OVF1"
                ON OVERFLOW
                    STRING WS-A DELIMITED BY SIZE INTO WS-B
                NOT ON OVERFLOW
                    DISPLAY "OVF1-OK"
            END-CALL.
            CALL "OVF2"
                ON OVERFLOW
                    UNSTRING WS-A DELIMITED BY "," INTO WS-B
                NOT ON OVERFLOW
                    DISPLAY "OVF2-OK"
            END-CALL.
            CALL "EX1"
                ON EXCEPTION
                    INVOKE JSTR "valueOf" USING WS-A RETURNING WS-O
                NOT ON EXCEPTION
                    DISPLAY "EX1-OK"
            END-CALL.
            CALL "OVF3"
                ON OVERFLOW
                    STRING WS-A DELIMITED BY SIZE INTO WS-B
                        NOT ON OVERFLOW DISPLAY "STR-OK"
                    END-STRING
                NOT ON OVERFLOW
                    DISPLAY "OVF3-OK"
            END-CALL.
            CALL "L1"
                ON EXCEPTION
                    CALL "L2"
                        ON EXCEPTION
                            CALL "L3"
                        NOT ON EXCEPTION DISPLAY "L2-OK"
                    END-CALL
                NOT ON EXCEPTION
                    DISPLAY "L1-OK"
            END-CALL.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    Program prog = parseFree("nested_handlers.cbl", src, bag);
    assertFalse(bag.hasErrors(), () -> bag.errors().toString());
    assertEquals(8, prog.statements().size());

    // 1. Delimited inner CALL owns its NOT ON EXCEPTION; outer owns its NOT ON EXCEPTION.
    CallStmt outer1 = assertInstanceOf(CallStmt.class, prog.statements().get(0));
    assertEquals(1, outer1.onException().size());
    assertEquals(1, outer1.notOnException().size());
    CallStmt inner1 = assertInstanceOf(CallStmt.class, outer1.onException().getFirst());
    assertTrue(inner1.onException().isEmpty());
    assertEquals(1, inner1.notOnException().size());

    // 2. Undelimited inner CALL does not steal outer CALL's NOT ON EXCEPTION.
    CallStmt outer2 = assertInstanceOf(CallStmt.class, prog.statements().get(1));
    assertEquals(1, outer2.onException().size());
    assertEquals(1, outer2.notOnException().size());
    CallStmt inner2 = assertInstanceOf(CallStmt.class, outer2.onException().getFirst());
    assertTrue(inner2.onException().isEmpty());
    assertTrue(inner2.notOnException().isEmpty());

    // 3-5. Undelimited STRING, UNSTRING, and INVOKE do not steal outer CALL's NOT ON clause.
    CallStmt ovf1 = assertInstanceOf(CallStmt.class, prog.statements().get(2));
    assertEquals(1, ovf1.notOnException().size());
    StringStmt str1 = assertInstanceOf(StringStmt.class, ovf1.onException().getFirst());
    assertTrue(str1.notOnOverflow().isEmpty());

    CallStmt ovf2 = assertInstanceOf(CallStmt.class, prog.statements().get(3));
    assertEquals(1, ovf2.notOnException().size());
    UnstringStmt unstr1 = assertInstanceOf(UnstringStmt.class, ovf2.onException().getFirst());
    assertTrue(unstr1.notOnOverflow().isEmpty());

    CallStmt ex1 = assertInstanceOf(CallStmt.class, prog.statements().get(4));
    assertEquals(1, ex1.notOnException().size());
    InvokeStmt inv1 = assertInstanceOf(InvokeStmt.class, ex1.onException().getFirst());
    assertTrue(inv1.notOnException().isEmpty());

    // 6. Delimited inner STRING owns its NOT ON OVERFLOW; outer CALL owns its NOT ON OVERFLOW.
    CallStmt ovf3 = assertInstanceOf(CallStmt.class, prog.statements().get(5));
    assertEquals(1, ovf3.notOnException().size());
    StringStmt str3 = assertInstanceOf(StringStmt.class, ovf3.onException().getFirst());
    assertEquals(1, str3.notOnOverflow().size());

    // 7. 3-level nested CALL with undelimited L3 leaves L2's and L1's NOT ON clauses intact.
    CallStmt l1 = assertInstanceOf(CallStmt.class, prog.statements().get(6));
    assertEquals(1, l1.notOnException().size());
    CallStmt l2 = assertInstanceOf(CallStmt.class, l1.onException().getFirst());
    assertEquals(1, l2.notOnException().size());
    CallStmt l3 = assertInstanceOf(CallStmt.class, l2.onException().getFirst());
    assertTrue(l3.notOnException().isEmpty());
  }

  @Test
  void objectComputerOptionalCollatingAndAlphabetRecoveryAndHighLowValues() {
    String[] validObjectComputers = {
      "HOST PROGRAM SEQUENCE IS REV-A.",
      "COLLATING SEQUENCE REV-A.",
      "SEQUENCE IS REV-A.",
      "IBM-Z MEMORY SIZE 64000 CHARACTERS SEGMENT-LIMIT IS 20 SEQUENCE REV-A."
    };
    for (String ocClause : validObjectComputers) {
      String src =
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. OC-OPT.
          ENVIRONMENT DIVISION.
          CONFIGURATION SECTION.
          OBJECT-COMPUTER.
              %s
          SPECIAL-NAMES.
              ALPHABET REV-A IS LOW-VALUE, "Z" THRU "A", HIGH-VALUES.
          PROCEDURE DIVISION.
              STOP RUN.
          """
              .formatted(ocClause);
      DiagnosticBag bag = new DiagnosticBag();
      Program prog = parseFree("oc_opt.cbl", src, bag);
      assertFalse(bag.hasErrors(), () -> ocClause + " -> " + bag.errors());
      assertEquals("REV-A", prog.specialNames().collatingSequence());
      Alphabet alpha = prog.specialNames().alphabets().getFirst();
      assertEquals(3, alpha.entries().size());
      dev.cblang.ast.AlphabetEntry.LiteralItem low =
          assertInstanceOf(dev.cblang.ast.AlphabetEntry.LiteralItem.class, alpha.entries().get(0));
      assertFalse(low.numericOrdinal());
      assertTrue(low.isLowValue());
      dev.cblang.ast.AlphabetEntry.LiteralItem high =
          assertInstanceOf(dev.cblang.ast.AlphabetEntry.LiteralItem.class, alpha.entries().get(2));
      assertFalse(high.numericOrdinal());
      assertTrue(high.isHighValue());
    }

    // Unexpected clause in OBJECT-COMPUTER emits a diagnostic.
    DiagnosticBag badOcBag = new DiagnosticBag();
    parseFree(
        "bad_oc.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-OC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER.
            HOST BOGUS-CLAUSE.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        badOcBag);
    assertTrue(
        hasErrorContaining(badOcBag, "Unexpected 'BOGUS-CLAUSE' in OBJECT-COMPUTER paragraph"),
        () -> badOcBag.errors().toString());

    // ALPHABET mixed THRU+ALSO and ALSO+THRU emit one error each with no cascading bogus entries.
    DiagnosticBag mixBag = new DiagnosticBag();
    Program mixProg =
        parseFree(
            "mix_alpha.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. MIX-ALPHA.
            ENVIRONMENT DIVISION.
            CONFIGURATION SECTION.
            SPECIAL-NAMES.
                ALPHABET A1 IS "A" THRU "C" ALSO "D", "X"
                ALPHABET A2 IS "A" ALSO "B" THRU "D", "Y".
            PROCEDURE DIVISION.
                STOP RUN.
            """,
            mixBag);
    assertEquals(2, mixBag.errors().size(), () -> mixBag.errors().toString());
    assertTrue(hasErrorContaining(mixBag, "ALSO cannot be combined with THRU"));
    assertTrue(hasErrorContaining(mixBag, "THRU cannot be combined with ALSO"));
    assertEquals(2, mixProg.specialNames().alphabets().size());
    assertEquals(1, mixProg.specialNames().alphabets().get(0).entries().size());
    assertEquals(1, mixProg.specialNames().alphabets().get(1).entries().size());

    // Missing THRU operand emits a single diagnostic without duplicate or empty-alphabet errors.
    for (String badAlpha : new String[] {"\"A\" THRU .", "\"A\" THRU BAD."}) {
      DiagnosticBag missBag = new DiagnosticBag();
      parseFree(
          "miss_thru.cbl",
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. MISS-THRU.
          ENVIRONMENT DIVISION.
          CONFIGURATION SECTION.
          SPECIAL-NAMES.
              ALPHABET A-BAD IS %s
          PROCEDURE DIVISION.
              STOP RUN.
          """
              .formatted(badAlpha),
          missBag);
      assertEquals(1, missBag.errors().size(), () -> badAlpha + " -> " + missBag.errors());
      assertTrue(hasErrorContaining(missBag, "Expected literal or ordinal after 'THRU'"));
    }
  }

  @Test
  void pass5RecoveryExternalClauseAreaBAndCallTargetGuards() {
    // 1. Optional IS before EXTERNAL in data items and FD entries emits clear unsupported errors.
    String extSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXT-TEST.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat".
            SELECT F2 ASSIGN TO "f2.dat".
        DATA DIVISION.
        FILE SECTION.
        FD F1 IS EXTERNAL.
        01 R1 PIC X(4).
        FD F2 EXTERNAL.
        01 R2 PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-A IS EXTERNAL PIC X(4).
        01 IS EXTERNAL PIC X(4).
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag extBag = new DiagnosticBag();
    parseFree("ext_test.cbl", extSrc, extBag);
    assertEquals(4, extBag.errors().size(), () -> extBag.errors().toString());
    assertEquals(
        2,
        extBag.errors().stream()
            .filter(d -> d.message().equals("Unsupported FD clause 'EXTERNAL'"))
            .count(),
        () -> extBag.errors().toString());
    assertEquals(
        2,
        extBag.errors().stream()
            .filter(d -> d.message().equals("Unsupported data clause 'EXTERNAL'"))
            .count(),
        () -> extBag.errors().toString());

    // 2. PROCEDURE DIVISION USING stops cleanly before statement start without spurious param err.
    DiagnosticBag usingStopBag = new DiagnosticBag();
    Program usingStopProg =
        parseFree(
            "using_stop.cbl",
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. USING-STOP.
            DATA DIVISION.
            LINKAGE SECTION.
            01 LK-A PIC X(4).
            PROCEDURE DIVISION USING LK-A
                DISPLAY "HI".
                GOBACK.
            """,
            usingStopBag);
    assertEquals(1, usingStopBag.errors().size(), () -> usingStopBag.errors().toString());
    assertTrue(
        hasErrorContaining(usingStopBag, "Expected '.' after PROCEDURE DIVISION header"),
        () -> usingStopBag.errors().toString());
    assertEquals(1, usingStopProg.usingParams().size());

    // 3. Fixed-format PROCEDURE DIVISION USING / RETURNING in Area A emit Area B warnings.
    String areaBProc =
        String.join(
            "\n",
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. PROCB."),
            areaA("DATA DIVISION."),
            areaA("LINKAGE SECTION."),
            areaA("01 LK-A PIC X(4)."),
            areaA("01 LK-R PIC X(4)."),
            areaA("PROCEDURE DIVISION"),
            areaA("USING LK-A"),
            areaA("RETURNING LK-R."),
            areaB("GOBACK."));
    DiagnosticBag areaBBag = new DiagnosticBag();
    Parser.parse(
        Lexer.tokenize(
            SourcePreprocessor.preprocess("procb.cbl", areaBProc, SourceFormat.FIXED, areaBBag),
            areaBBag),
        areaBBag);
    assertFalse(areaBBag.hasErrors(), () -> areaBBag.errors().toString());
    assertTrue(
        areaBBag.warnings().stream().anyMatch(d -> d.message().contains("'USING'")),
        () -> areaBBag.warnings().toString());
    assertTrue(
        areaBBag.warnings().stream().anyMatch(d -> d.message().contains("'RETURNING'")),
        () -> areaBBag.warnings().toString());

    // 4. SELECT and REPOSITORY recovery stop at LOCAL-STORAGE / LINKAGE SECTION boundaries.
    DiagnosticBag secRecBag = new DiagnosticBag();
    parseFree(
        "sec_rec.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEC-REC.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F1 ASSIGN TO "f1.dat"
        LOCAL-STORAGE SECTION.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        secRecBag);
    assertTrue(
        hasErrorContaining(secRecBag, "Expected '.' after SELECT entry"),
        () -> secRecBag.errors().toString());
    assertTrue(
        hasErrorContaining(secRecBag, "Unsupported section 'LOCAL-STORAGE SECTION'"),
        () -> secRecBag.errors().toString());

    DiagnosticBag repoRecBag = new DiagnosticBag();
    parseFree(
        "repo_rec.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REPO-REC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            BAD-TOKEN
        LINKAGE SECTION.
        PROCEDURE DIVISION.
            STOP RUN.
        """,
        repoRecBag);
    assertTrue(
        hasErrorContaining(repoRecBag, "Unexpected 'BAD-TOKEN' in REPOSITORY paragraph"),
        () -> repoRecBag.errors().toString());
    assertTrue(
        hasErrorContaining(repoRecBag, "Unsupported section 'LINKAGE SECTION'"),
        () -> repoRecBag.errors().toString());

    // 5. CALL rejects AT END / INVALID KEY / statement / ON SIZE ERROR as target names.
    DiagnosticBag callGuardBag = new DiagnosticBag();
    parseFree(
        "call_guard.cbl",
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALL-GUARD.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 9(2) VALUE 1.
        PROCEDURE DIVISION.
            ADD 1 TO WS-N
                ON SIZE ERROR
                    CALL
                ON SIZE ERROR
                    DISPLAY "DUP"
            END-ADD.
            CALL DISPLAY "X".
            STOP RUN.
        """,
        callGuardBag);
    assertTrue(
        callGuardBag.errors().stream()
                .filter(d ->
                    d.message().contains("Expected program name literal or identifier after CALL"))
                .count()
            >= 2,
        () -> callGuardBag.errors().toString());
  }

  @Test
  void ibm64ProgramIdSeparatorPeriodMultiTargetCancelAndOptionalProcedureDivision() {
    // 1. PROGRAM-ID. <name>. IS {INITIAL|COMMON|RECURSIVE} [PROGRAM].
    String progIdSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-P. IS INITIAL PROGRAM.
        PROCEDURE DIVISION.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-1. COMMON INITIAL PROGRAM.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM CHILD-1.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD-2. IS RECURSIVE.
        PROCEDURE DIVISION.
            EXIT PROGRAM.
        END PROGRAM CHILD-2.
        END PROGRAM OUTER-P.
        """;
    DiagnosticBag pidBag = new DiagnosticBag();
    CompilationUnit pidUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("pid_dot.cbl", progIdSrc, SourceFormat.FREE, pidBag),
                pidBag),
            pidBag);
    assertFalse(pidBag.hasErrors(), () -> "Errors: " + pidBag.errors());
    Program outer = pidUnit.programs().getFirst();
    assertTrue(outer.attributes().initial());
    assertEquals(2, outer.nestedPrograms().size());
    assertTrue(outer.nestedPrograms().get(0).attributes().common());
    assertTrue(outer.nestedPrograms().get(0).attributes().initial());
    assertTrue(outer.nestedPrograms().get(1).attributes().recursive());

    // 2. Multi-target CANCEL with spaces/commas/semicolons and clean boundary stops.
    String cancelSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MULTI-CANCEL.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X(8).
        01 WS-B PIC X(8).
        01 WS-FLAG PIC 9 VALUE 1.
        PROCEDURE DIVISION.
            CANCEL "SUB1" "SUB2" WS-A.
            IF WS-FLAG = 1
                CANCEL "SUB3", WS-A; WS-B
            ELSE
                CANCEL "SUB4"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag cancelBag = new DiagnosticBag();
    Program cancelProg = parseFree("multi_cancel.cbl", cancelSrc, cancelBag);
    assertFalse(cancelBag.hasErrors(), () -> "Errors: " + cancelBag.errors());
    CancelStmt firstCancel = assertInstanceOf(CancelStmt.class, cancelProg.statements().get(0));
    assertEquals(3, firstCancel.targets().size());
    IfStmt ifStmt = assertInstanceOf(IfStmt.class, cancelProg.statements().get(1));
    CancelStmt thenCancel = assertInstanceOf(CancelStmt.class, ifStmt.thenBranch().getFirst());
    assertEquals(3, thenCancel.targets().size());
    CancelStmt elseCancel = assertInstanceOf(CancelStmt.class, ifStmt.elseBranch().getFirst());
    assertEquals(1, elseCancel.targets().size());

    // 3. Optional PROCEDURE DIVISION on outer data-only container and nested child,
    //    and rejection of PROCEDURE DIVISION appearing after a nested program.
    String dataContainerSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DATA-OUTER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-G PIC X(4) IS GLOBAL.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DATA-INNER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-L PIC X(4).
        END PROGRAM DATA-INNER.
        END PROGRAM DATA-OUTER.
        """;
    DiagnosticBag dcBag = new DiagnosticBag();
    CompilationUnit dcUnit =
        Parser.parseCompilationUnit(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "data_container.cbl", dataContainerSrc, SourceFormat.FREE, dcBag),
                dcBag),
            dcBag);
    assertFalse(dcBag.hasErrors(), () -> "Errors: " + dcBag.errors());
    assertEquals(1, dcUnit.programs().size());
    assertEquals(1, dcUnit.programs().getFirst().nestedPrograms().size());

    String procAfterNestedSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-ORDER.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CHILD.
        END PROGRAM CHILD.
        PROCEDURE DIVISION.
            STOP RUN.
        END PROGRAM BAD-ORDER.
        """;
    DiagnosticBag badOrderBag = new DiagnosticBag();
    Parser.parseCompilationUnit(
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "proc_after_nested.cbl", procAfterNestedSrc, SourceFormat.FREE, badOrderBag),
            badOrderBag),
        badOrderBag);
    assertTrue(
        hasErrorContaining(badOrderBag, "PROCEDURE DIVISION cannot appear after a nested program"),
        () -> "Errors: " + badOrderBag.errors());
  }
}
