package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.parser.Parser;
import dev.cblang.semantic.SemanticAnalyzer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LexerTest {

  private static PreprocessedSource rawSource(String text) {
    int len = text.length();
    int[] lines = new int[len];
    int[] cols = new int[len];
    int line = 1;
    int col = 1;
    for (int i = 0; i < len; i++) {
      lines[i] = line;
      cols[i] = col;
      if (text.charAt(i) == '\n') {
        line++;
        col = 1;
      } else {
        col++;
      }
    }
    return new PreprocessedSource(
        "test.cbl", text, lines, cols, new SourcePosition("test.cbl", line, col));
  }

  private static List<Token> lex(String text, DiagnosticBag bag) {
    return Lexer.tokenize(rawSource(text), bag);
  }

  private static List<TokenType> types(List<Token> tokens) {
    return tokens.stream().map(Token::type).toList();
  }

  private static String fixedLine(String seq, char ind, String content) {
    return seq + ind + content;
  }

  @Test
  void lexesAllKeywordsCaseInsensitivelyAndKeepsNonReservedIdentifiers() {
    assertEquals(145, TokenType.values().length);

    Map<String, TokenType> allKeywords =
        Map.ofEntries(
            Map.entry("IDENTIFICATION", TokenType.IDENTIFICATION),
            Map.entry("ENVIRONMENT", TokenType.ENVIRONMENT),
            Map.entry("DATA", TokenType.DATA),
            Map.entry("PROCEDURE", TokenType.PROCEDURE),
            Map.entry("DIVISION", TokenType.DIVISION),
            Map.entry("SECTION", TokenType.SECTION),
            Map.entry("PROGRAM-ID", TokenType.PROGRAM_ID),
            Map.entry("WORKING-STORAGE", TokenType.WORKING_STORAGE),
            Map.entry("CONFIGURATION", TokenType.CONFIGURATION),
            Map.entry("INPUT-OUTPUT", TokenType.INPUT_OUTPUT),
            Map.entry("PIC", TokenType.PIC),
            Map.entry("PICTURE", TokenType.PICTURE),
            Map.entry("IS", TokenType.IS),
            Map.entry("USAGE", TokenType.USAGE),
            Map.entry("DISPLAY", TokenType.DISPLAY),
            Map.entry("COMP", TokenType.COMP),
            Map.entry("COMP-1", TokenType.COMP_1),
            Map.entry("COMP-2", TokenType.COMP_2),
            Map.entry("COMP-3", TokenType.COMP_3),
            Map.entry("COMP-4", TokenType.COMP_4),
            Map.entry("BINARY", TokenType.BINARY),
            Map.entry("PACKED-DECIMAL", TokenType.PACKED_DECIMAL),
            Map.entry("VALUE", TokenType.VALUE),
            Map.entry("FILLER", TokenType.FILLER),
            Map.entry("REDEFINES", TokenType.REDEFINES),
            Map.entry("OCCURS", TokenType.OCCURS),
            Map.entry("SIGN", TokenType.SIGN),
            Map.entry("TIMES", TokenType.TIMES),
            Map.entry("SPACE", TokenType.SPACE),
            Map.entry("SPACES", TokenType.SPACES),
            Map.entry("ZERO", TokenType.ZERO),
            Map.entry("ZEROS", TokenType.ZEROS),
            Map.entry("ZEROES", TokenType.ZEROES),
            Map.entry("WITH", TokenType.WITH),
            Map.entry("NO", TokenType.NO),
            Map.entry("ADVANCING", TokenType.ADVANCING),
            Map.entry("MOVE", TokenType.MOVE),
            Map.entry("TO", TokenType.TO),
            Map.entry("ADD", TokenType.ADD),
            Map.entry("GIVING", TokenType.GIVING),
            Map.entry("SUBTRACT", TokenType.SUBTRACT),
            Map.entry("FROM", TokenType.FROM),
            Map.entry("MULTIPLY", TokenType.MULTIPLY),
            Map.entry("BY", TokenType.BY),
            Map.entry("DIVIDE", TokenType.DIVIDE),
            Map.entry("INTO", TokenType.INTO),
            Map.entry("REMAINDER", TokenType.REMAINDER),
            Map.entry("COMPUTE", TokenType.COMPUTE),
            Map.entry("ROUNDED", TokenType.ROUNDED),
            Map.entry("IF", TokenType.IF),
            Map.entry("THEN", TokenType.THEN),
            Map.entry("ELSE", TokenType.ELSE),
            Map.entry("END-IF", TokenType.END_IF),
            Map.entry("END-ADD", TokenType.END_ADD),
            Map.entry("END-SUBTRACT", TokenType.END_SUBTRACT),
            Map.entry("END-MULTIPLY", TokenType.END_MULTIPLY),
            Map.entry("END-DIVIDE", TokenType.END_DIVIDE),
            Map.entry("END-COMPUTE", TokenType.END_COMPUTE),
            Map.entry("END-DISPLAY", TokenType.END_DISPLAY),
            Map.entry("CONTINUE", TokenType.CONTINUE),
            Map.entry("ACCEPT", TokenType.ACCEPT),
            Map.entry("SET", TokenType.SET),
            Map.entry("UP", TokenType.UP),
            Map.entry("DOWN", TokenType.DOWN),
            Map.entry("TRUE", TokenType.TRUE),
            Map.entry("FALSE", TokenType.FALSE),
            Map.entry("INITIALIZE", TokenType.INITIALIZE),
            Map.entry("REPLACING", TokenType.REPLACING),
            Map.entry("OF", TokenType.OF),
            Map.entry("IN", TokenType.IN),
            Map.entry("THRU", TokenType.THRU),
            Map.entry("THROUGH", TokenType.THROUGH),
            Map.entry("PERFORM", TokenType.PERFORM),
            Map.entry("END-PERFORM", TokenType.END_PERFORM),
            Map.entry("VARYING", TokenType.VARYING),
            Map.entry("AFTER", TokenType.AFTER),
            Map.entry("UNTIL", TokenType.UNTIL),
            Map.entry("TEST", TokenType.TEST),
            Map.entry("BEFORE", TokenType.BEFORE),
            Map.entry("EVALUATE", TokenType.EVALUATE),
            Map.entry("END-EVALUATE", TokenType.END_EVALUATE),
            Map.entry("WHEN", TokenType.WHEN),
            Map.entry("OTHER", TokenType.OTHER),
            Map.entry("ALSO", TokenType.ALSO),
            Map.entry("ANY", TokenType.ANY),
            Map.entry("EXIT", TokenType.EXIT),
            Map.entry("STOP", TokenType.STOP),
            Map.entry("RUN", TokenType.RUN),
            Map.entry("OPEN", TokenType.OPEN),
            Map.entry("CLOSE", TokenType.CLOSE),
            Map.entry("READ", TokenType.READ),
            Map.entry("WRITE", TokenType.WRITE),
            Map.entry("REWRITE", TokenType.REWRITE),
            Map.entry("END-READ", TokenType.END_READ),
            Map.entry("END-WRITE", TokenType.END_WRITE),
            Map.entry("END-REWRITE", TokenType.END_REWRITE),
            Map.entry("END-START", TokenType.END_START),
            Map.entry("END-DELETE", TokenType.END_DELETE),
            Map.entry("EQUAL", TokenType.EQUAL),
            Map.entry("GREATER", TokenType.GREATER),
            Map.entry("THAN", TokenType.THAN),
            Map.entry("LESS", TokenType.LESS),
            Map.entry("OR", TokenType.OR),
            Map.entry("AND", TokenType.AND),
            Map.entry("NOT", TokenType.NOT),
            Map.entry("HIGH-VALUE", TokenType.HIGH_VALUE),
            Map.entry("HIGH-VALUES", TokenType.HIGH_VALUES),
            Map.entry("LOW-VALUE", TokenType.LOW_VALUE),
            Map.entry("LOW-VALUES", TokenType.LOW_VALUES),
            Map.entry("QUOTE", TokenType.QUOTE),
            Map.entry("QUOTES", TokenType.QUOTES),
            Map.entry("ALL", TokenType.ALL),
            Map.entry("NULL", TokenType.NULL),
            Map.entry("NULLS", TokenType.NULLS),
            Map.entry("GOBACK", TokenType.GOBACK),
            Map.entry("UNSTRING", TokenType.UNSTRING),
            Map.entry("INSPECT", TokenType.INSPECT),
            Map.entry("END-STRING", TokenType.END_STRING),
            Map.entry("END-UNSTRING", TokenType.END_UNSTRING),
            Map.entry("SEARCH", TokenType.SEARCH),
            Map.entry("END-SEARCH", TokenType.END_SEARCH),
            Map.entry("INVOKE", TokenType.INVOKE),
            Map.entry("END-INVOKE", TokenType.END_INVOKE),
            Map.entry("CALL", TokenType.CALL),
            Map.entry("END-CALL", TokenType.END_CALL),
            Map.entry("CANCEL", TokenType.CANCEL));
    assertEquals(126, allKeywords.size());

    // Verify Locale.ROOT case folding even under Turkish default locale ('i' -> 'I').
    Locale originalLocale = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      for (Map.Entry<String, TokenType> entry : allKeywords.entrySet()) {
        String lower = entry.getKey().toLowerCase(Locale.ROOT);
        DiagnosticBag bag = new DiagnosticBag();
        List<Token> tokens = lex(lower, bag);
        assertFalse(bag.hasErrors(), "Unexpected error for keyword " + lower);
        assertEquals(2, tokens.size());
        assertEquals(entry.getValue(), tokens.get(0).type());
        assertEquals(lower, tokens.get(0).lexeme());
      }
    } finally {
      Locale.setDefault(originalLocale);
    }

    // Prefix-sharing identifiers and contextual words must lex as IDENT.
    String ids =
        "IF-FLAG COMP-5 END-IF-X PROGRAM-ID-2 WS-PIC ID EQUALS ARE VALUES COMPUTATIONAL SIZE ERROR";
    DiagnosticBag idBag = new DiagnosticBag();
    List<Token> idTokens = lex(ids, idBag);
    assertFalse(idBag.hasErrors());
    assertEquals(13, idTokens.size()); // 12 IDENTs + EOF
    for (int i = 0; i < 12; i++) {
      assertEquals(
          TokenType.IDENT,
          idTokens.get(i).type(),
          "Expected IDENT for " + idTokens.get(i).lexeme());
    }
  }

  @Test
  void lexesIdentifiersNumbersAndPlusMinusSeparation() {
    DiagnosticBag bag = new DiagnosticBag();
    List<Token> tokens =
        lex(
            "WS-A-1 WS--A 1ST-VAL 100-MAIN 9A 1-A 12-34-A -42 +42 -.5 -WS-B WS-A - WS-B 2 ** -3"
                + " (A)-B",
            bag);
    assertFalse(bag.hasErrors());

    assertEquals(
        List.of(
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.MINUS,
            TokenType.NUMBER,
            TokenType.PLUS,
            TokenType.NUMBER,
            TokenType.MINUS,
            TokenType.NUMBER,
            TokenType.MINUS,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.MINUS,
            TokenType.IDENT,
            TokenType.NUMBER,
            TokenType.STAR_STAR,
            TokenType.MINUS,
            TokenType.NUMBER,
            TokenType.LPAREN,
            TokenType.IDENT,
            TokenType.RPAREN,
            TokenType.MINUS,
            TokenType.IDENT,
            TokenType.EOF),
        types(tokens));
    assertEquals("WS--A", tokens.get(1).lexeme());
    assertEquals(".5", tokens.get(12).lexeme());

    // Trailing hyphens and digit-only hyphenated runs report lex errors and recover.
    DiagnosticBag errBag = new DiagnosticBag();
    List<Token> errTokens = lex("WS- 123- 12-A- 123-456 OK-ID", errBag);
    assertEquals(4, errBag.errors().size());
    assertEquals(new SourcePosition("test.cbl", 1, 1), errBag.errors().get(0).position());
    assertEquals(new SourcePosition("test.cbl", 1, 5), errBag.errors().get(1).position());
    assertEquals(new SourcePosition("test.cbl", 1, 10), errBag.errors().get(2).position());
    assertEquals(new SourcePosition("test.cbl", 1, 16), errBag.errors().get(3).position());
    assertEquals(List.of(TokenType.IDENT, TokenType.EOF), types(errTokens));
    assertEquals("OK-ID", errTokens.get(0).lexeme());
  }

  @Test
  void distinguishesDecimalPointsFromPeriodsAndRecoversFromMalformedNumbers() {
    DiagnosticBag okBag = new DiagnosticBag();
    List<Token> okTokens = lex("01 77 12345678901234567890 3.14. 5. .5. 0.25 12.34-5", okBag);
    assertFalse(okBag.hasErrors());
    assertEquals(
        List.of(
            TokenType.NUMBER,
            TokenType.NUMBER,
            TokenType.NUMBER,
            TokenType.NUMBER,
            TokenType.PERIOD,
            TokenType.NUMBER,
            TokenType.PERIOD,
            TokenType.NUMBER,
            TokenType.PERIOD,
            TokenType.NUMBER,
            TokenType.NUMBER,
            TokenType.MINUS,
            TokenType.NUMBER,
            TokenType.EOF),
        types(okTokens));
    assertEquals("01", okTokens.get(0).lexeme());
    assertEquals("3.14", okTokens.get(3).lexeme());
    assertEquals("5", okTokens.get(5).lexeme());
    assertEquals(".5", okTokens.get(7).lexeme());

    // Malformed numeric tails consume the bad suffix while preserving the trailing sentence PERIOD.
    DiagnosticBag badBag = new DiagnosticBag();
    List<Token> badTokens =
        lex("DISPLAY 3.14.15. DISPLAY 12.34A. DISPLAY 1.5e-3. DISPLAY .5A. DISPLAY .5.6.", badBag);
    assertEquals(5, badBag.errors().size());
    assertEquals(new SourcePosition("test.cbl", 1, 9), badBag.errors().get(0).position());
    assertEquals(new SourcePosition("test.cbl", 1, 26), badBag.errors().get(1).position());
    assertEquals(new SourcePosition("test.cbl", 1, 42), badBag.errors().get(2).position());
    assertEquals(new SourcePosition("test.cbl", 1, 58), badBag.errors().get(3).position());
    assertEquals(new SourcePosition("test.cbl", 1, 71), badBag.errors().get(4).position());
    assertEquals(
        List.of(
            TokenType.DISPLAY,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.PERIOD,
            TokenType.EOF),
        types(badTokens));
  }

  @Test
  void lexesStringLiteralsWithDoubledQuoteEscapingAndUnterminatedRecovery() {
    DiagnosticBag okBag = new DiagnosticBag();
    List<Token> okTokens =
        lex("\"\" '' \"IT'S\" 'SAY \"HI\"' \"A\"\"B\" 'IT''S' \"\"\"\" ''''", okBag);
    assertFalse(okBag.hasErrors());
    assertEquals(9, okTokens.size());
    assertEquals("", okTokens.get(0).lexeme());
    assertEquals(new SourceSpan("test.cbl", 1, 1, 1, 2), okTokens.get(0).span());
    assertEquals("", okTokens.get(1).lexeme());
    assertEquals("IT'S", okTokens.get(2).lexeme());
    assertEquals("SAY \"HI\"", okTokens.get(3).lexeme());
    assertEquals("A\"B", okTokens.get(4).lexeme());
    assertEquals("IT'S", okTokens.get(5).lexeme());
    assertEquals("\"", okTokens.get(6).lexeme());
    assertEquals("'", okTokens.get(7).lexeme());

    // Unterminated at newline recovers on next line; unterminated triple-quote at EOF reports
    // opening quote.
    DiagnosticBag errBag = new DiagnosticBag();
    List<Token> errTokens = lex("DISPLAY \"OPEN\nDISPLAY 1.\n\"\"\"", errBag);
    assertEquals(2, errBag.errors().size());
    assertEquals(new SourcePosition("test.cbl", 1, 9), errBag.errors().get(0).position());
    assertEquals(new SourcePosition("test.cbl", 3, 1), errBag.errors().get(1).position());
    assertEquals(
        List.of(
            TokenType.DISPLAY,
            TokenType.DISPLAY,
            TokenType.NUMBER,
            TokenType.PERIOD,
            TokenType.EOF),
        types(errTokens));
  }

  @Test
  void lexesOperatorsSeparatorsAndReportsUnknownCharacters() {
    DiagnosticBag okBag = new DiagnosticBag();
    List<Token> okTokens = lex("+ - * / ** = > < >= <= ( ) . ADD A, B,\nC; STOP RUN,", okBag);
    assertFalse(okBag.hasErrors());
    assertEquals(
        List.of(
            TokenType.PLUS,
            TokenType.MINUS,
            TokenType.STAR,
            TokenType.SLASH,
            TokenType.STAR_STAR,
            TokenType.EQ,
            TokenType.GT,
            TokenType.LT,
            TokenType.GE,
            TokenType.LE,
            TokenType.LPAREN,
            TokenType.RPAREN,
            TokenType.PERIOD,
            TokenType.ADD,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.EOF),
        types(okTokens));

    // Invalid separators and illegal characters report exact positions and recover; special chars
    // in strings are valid.
    DiagnosticBag errBag = new DiagnosticBag();
    List<Token> errTokens = lex("MOVE 1,000 ;TO @#$!_ \"\u0000@#$\" X.", errBag);
    assertEquals(7, errBag.errors().size()); // ',' ';' '@' '#' '$' '!' '_'
    assertEquals(new SourcePosition("test.cbl", 1, 7), errBag.errors().get(0).position());
    assertEquals(new SourcePosition("test.cbl", 1, 12), errBag.errors().get(1).position());
    assertEquals(new SourcePosition("test.cbl", 1, 16), errBag.errors().get(2).position());
    assertEquals(
        List.of(
            TokenType.MOVE,
            TokenType.NUMBER,
            TokenType.NUMBER,
            TokenType.TO,
            TokenType.STRING,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.EOF),
        types(errTokens));

    // Strict ASCII lexical rules: reject non-ASCII identifiers, fullwidth digits, and
    // control/NUL bytes outside string literals without crashing.
    DiagnosticBag uniBag = new DiagnosticBag();
    lex("01 CAF\u00c9 \uFF11\uFF12\uFF13 \u0007 DISPLAY \"A\"\u0000.", uniBag);
    assertFalse(uniBag.errors().isEmpty());
    assertTrue(uniBag.errors().size() >= 6, () -> "Expected >=6 errors, got: " + uniBag.errors());
  }

  @Test
  void lexesContextSensitivePicStringsAndAllStateTransitions() {
    String input =
        String.join(
            "\n",
            "PIC X(10).",
            "PICTURE IS S9(5)V9(2).",
            "pic is s9(3)v99.",
            "PIC 999. PIC V9(2).",
            "PIC X(20) VALUE \"PIC 999\".",
            "PIC 9(3), VALUE 1. PIC 9(3); COMP-3.",
            "PIC $ZZ,ZZ9.99. PIC 9(3)..",
            "PIC ,999. PIC , 999.",
            "PIC . PIC IS . PIC IS.",
            "PIC IS IS. PIC IS(5).",
            "PIC\n   IS\n   X(10).",
            "01 WS-PIC PIC X(5).");

    DiagnosticBag bag = new DiagnosticBag();
    List<Token> tokens = lex(input, bag);
    assertFalse(bag.hasErrors());

    List<Token> picTokens = tokens.stream().filter(t -> t.type() == TokenType.PIC_STRING).toList();
    assertEquals(
        List.of(
            "X(10)",
            "S9(5)V9(2)",
            "s9(3)v99",
            "999",
            "V9(2)",
            "X(20)",
            "9(3)",
            "9(3)",
            "$ZZ,ZZ9.99",
            "9(3).",
            ",999",
            "999",
            "IS",
            "IS(5)",
            "X(10)",
            "X(5)"),
        picTokens.stream().map(Token::lexeme).toList());

    // Span of "X(10)" on line 1 covers cols 5..9, excluding trailing '.' at col 10.
    assertEquals(new SourceSpan("test.cbl", 1, 5, 1, 9), picTokens.get(0).span());
    assertEquals(TokenType.PERIOD, tokens.get(2).type());
    assertEquals(new SourceSpan("test.cbl", 1, 10, 1, 10), tokens.get(2).span());

    // Verify PIC . / PIC IS . / PIC IS. emit no empty PIC_STRING and exit cleanly to PERIOD.
    assertEquals(
        List.of(TokenType.PIC, TokenType.PERIOD, TokenType.EOF),
        types(lex("PIC .", new DiagnosticBag())));
    assertEquals(
        List.of(TokenType.PIC, TokenType.IS, TokenType.PERIOD, TokenType.EOF),
        types(lex("PIC IS.", new DiagnosticBag())));
    assertEquals(List.of(TokenType.PIC, TokenType.EOF), types(lex("PIC", new DiagnosticBag())));
    assertEquals(
        List.of(TokenType.PIC, TokenType.IS, TokenType.EOF),
        types(lex("PIC IS", new DiagnosticBag())));
  }

  @Test
  void integratesWithFixedFormatPreprocessorAcrossAreaABAndContinuations() {
    String cobol =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. HELLO-WORLD."),
            fixedLine("000300", '*', "DATA SECTION"),
            fixedLine("000400", ' ', "DATA DIVISION."),
            fixedLine("000500", ' ', "WORKING-STORAGE SECTION."),
            fixedLine("000600", ' ', "01 WS-LONG-"),
            fixedLine("000700", '-', "    NAME PIC S9(5)"),
            fixedLine("000800", '-', "    V9(2) USAGE COMP-3 VALUE 12.34."),
            fixedLine("000900", ' ', "PROCEDURE DIVISION."),
            fixedLine("001000", ' ', "    DISPLAY \"HI"),
            fixedLine("001100", 'D', "    DISPLAY \"DEBUG\"."),
            fixedLine("001200", '-', "    \"THERE\" WITH NO ADVANCING."),
            fixedLine("001300", ' ', "    STOP RUN."));

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource preprocessed = FixedFormatPreprocessor.preprocess("hello.cbl", cobol, bag);
    List<Token> tokens = Lexer.tokenize(preprocessed, bag);

    assertFalse(bag.hasErrors());
    assertFalse(bag.hasWarnings());

    // Area A (col 8) for IDENTIFICATION, 01, PROCEDURE; Area B (col 12) for DISPLAY, STOP.
    assertEquals(8, tokens.get(0).span().startColumn());
    assertEquals(TokenType.IDENTIFICATION, tokens.get(0).type());

    Token continuedIdent =
        tokens.stream()
            .filter(t -> t.type() == TokenType.IDENT && t.lexeme().equals("WS-LONG-NAME"))
            .findFirst()
            .orElseThrow();
    assertEquals(new SourceSpan("hello.cbl", 6, 11, 7, 15), continuedIdent.span());

    Token continuedPic =
        tokens.stream().filter(t -> t.type() == TokenType.PIC_STRING).findFirst().orElseThrow();
    assertEquals("S9(5)V9(2)", continuedPic.lexeme());
    assertEquals(new SourceSpan("hello.cbl", 7, 21, 8, 16), continuedPic.span());

    Token continuedString =
        tokens.stream().filter(t -> t.type() == TokenType.STRING).findFirst().orElseThrow();
    // Line 10 is len 22 -> 50 pad spaces (cols 23..72) before "THERE"
    assertEquals("HI" + " ".repeat(50) + "THERE", continuedString.lexeme());
    assertEquals(new SourceSpan("hello.cbl", 10, 20, 12, 18), continuedString.span());

    Token displayTok =
        tokens.stream().filter(t -> t.type() == TokenType.DISPLAY).findFirst().orElseThrow();
    assertEquals(12, displayTok.span().startColumn());
    assertEquals(TokenType.EOF, tokens.get(tokens.size() - 1).type());
  }

  @Test
  void enforcesTokenAndLexerContractsOnEmptySourcesAndNulls() {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource commentOnly =
        FixedFormatPreprocessor.preprocess("empty.cbl", "000100* COMMENT ONLY\n", bag);
    List<Token> tokens = Lexer.tokenize(commentOnly, bag);

    assertFalse(bag.hasErrors());
    assertEquals(1, tokens.size());
    Token eof = tokens.get(0);
    assertEquals(TokenType.EOF, eof.type());
    assertEquals("", eof.lexeme());
    assertEquals(SourceSpan.point(new SourcePosition("empty.cbl", 2, 1)), eof.span());
    assertThrows(UnsupportedOperationException.class, () -> tokens.add(eof));

    SourceSpan span = SourceSpan.point(new SourcePosition("empty.cbl", 1, 1));
    assertEquals("", new Token(TokenType.STRING, "", span).lexeme());
    assertEquals("", new Token(TokenType.EOF, "", span).lexeme());
    assertThrows(IllegalArgumentException.class, () -> new Token(TokenType.IDENT, "", span));
    assertThrows(IllegalArgumentException.class, () -> new Token(TokenType.PIC_STRING, "", span));
    assertThrows(NullPointerException.class, () -> new Token(null, "A", span));
    assertThrows(NullPointerException.class, () -> new Token(TokenType.IDENT, null, span));
    assertThrows(NullPointerException.class, () -> new Token(TokenType.IDENT, "A", null));

    assertThrows(NullPointerException.class, () -> Lexer.tokenize(null, bag));
    assertThrows(NullPointerException.class, () -> Lexer.tokenize(commentOnly, null));
  }

  @Test
  void propagatesFreeFormatAndConcatenatesFreeFormatStringLiterals() {
    String freeSrc =
        String.join(
            "\n",
            "DISPLAY \"Hello, \" & 'World'",
            "  & \"!\" *> comment",
            "  \"A\" & \"B\" & \"C\".");
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("concat.cbl", freeSrc, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);

    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    assertEquals(TokenType.DISPLAY, tokens.get(0).type());
    assertTrue(tokens.get(0).freeFormat());
    assertEquals(TokenType.STRING, tokens.get(1).type());
    assertEquals("Hello, World!", tokens.get(1).lexeme());
    assertTrue(tokens.get(1).freeFormat());
    assertEquals(1, tokens.get(1).span().startLine());
    assertEquals(2, tokens.get(1).span().endLine());
    assertEquals(TokenType.STRING, tokens.get(2).type());
    assertEquals("ABC", tokens.get(2).lexeme());

    // Error cases in free-format: non-string RHS, EOF after &, stray &.
    DiagnosticBag errBag = new DiagnosticBag();
    PreprocessedSource errPre =
        SourcePreprocessor.preprocess(
            "err.cbl", "DISPLAY \"A\" & 123 & \"B\".\nDISPLAY \"C\" &", SourceFormat.FREE, errBag);
    Lexer.tokenize(errPre, errBag);
    assertEquals(3, errBag.errors().size(), () -> "Errors: " + errBag.errors());
    assertTrue(errBag.errors().get(0).message().contains("must be followed by a string literal"));
    assertTrue(errBag.errors().get(1).message().contains("must appear between string literals"));
    assertTrue(errBag.errors().get(2).message().contains("must be followed by a string literal"));

    // Fixed-format '&' remains an unexpected character error.
    DiagnosticBag fixedBag = new DiagnosticBag();
    PreprocessedSource fixedPre =
        SourcePreprocessor.preprocess(
            "fixed.cbl", "000100     DISPLAY \"A\" & \"B\".", SourceFormat.FIXED, fixedBag);
    Lexer.tokenize(fixedPre, fixedBag);
    assertEquals(1, fixedBag.errors().size());
    assertTrue(fixedBag.errors().get(0).message().contains("Unexpected character '&'"));
  }

  @Test
  void keepsContextualFileIoWordsAsIdentifiers() {
    List<String> contextualWords =
        List.of(
            "RECORD",
            "NEXT",
            "FILE",
            "STATUS",
            "INPUT",
            "OUTPUT",
            "EXTEND",
            "I-O",
            "SELECT",
            "ASSIGN",
            "FD",
            "AT",
            "END",
            "LINE",
            "LINES",
            "PAGE",
            "ORGANIZATION",
            "SEQUENTIAL");
    for (String word : contextualWords) {
      DiagnosticBag bag = new DiagnosticBag();
      List<Token> tokens = lex(word, bag);
      assertFalse(bag.hasErrors(), "Unexpected error for contextual word " + word);
      assertEquals(2, tokens.size());
      assertEquals(TokenType.IDENT, tokens.get(0).type(), "Expected IDENT for " + word);
    }
  }

  @Test
  void lexesIdentificationAndIdDivisionCommentParagraphsInFixedAndFreeFormats() {
    // 1. Fixed Area A comment entries across all 6 headers + Area B prose (' $ 2026- ==) + blank
    // lines + PROGRAM-ID. SECURITY. + format transition mid-comment.
    String fixedCobol =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. SECURITY."),
            fixedLine("000300", ' ', "AUTHOR. Alice's $100 2026- == comment"),
            fixedLine("000400", ' ', "    continued author Area B ' $ 2026- == ; ,"),
            fixedLine("000500", ' ', "    "),
            fixedLine("000600", ' ', "INSTALLATION. Lab 'A' $50"),
            fixedLine("000700", ' ', "    2026- == still installation."),
            fixedLine("000800", ' ', "DATE-WRITTEN. 2026-12-12 ' $ ==."),
            fixedLine("000900", ' ', "DATE-COMPILED. Today ' $ 2026- ==."),
            fixedLine("001000", ' ', "SECURITY. Restricted's $0 2026- =="),
            fixedLine("001100", ' ', "REMARKS. Copied remark ' $ 2026- =="),
            fixedLine("001200", ' ', "    continued remark ' $ 2026- ==."),
            ">>SOURCE FORMAT FREE",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 AUTHOR PIC X(4) VALUE \"OK\".",
            "PROCEDURE DIVISION.",
            "    DISPLAY AUTHOR.",
            "    STOP RUN.",
            "END PROGRAM SECURITY.");
    DiagnosticBag fixedBag = new DiagnosticBag();
    PreprocessedSource fixedPre =
        SourcePreprocessor.preprocess("fixed_id.cbl", fixedCobol, SourceFormat.FIXED, fixedBag);
    List<Token> fixedTokens = Lexer.tokenize(fixedPre, fixedBag);
    assertFalse(fixedBag.hasErrors(), () -> "Errors: " + fixedBag.errors());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.DATA,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.WORKING_STORAGE,
            TokenType.SECTION,
            TokenType.PERIOD,
            TokenType.NUMBER,
            TokenType.IDENT,
            TokenType.PIC,
            TokenType.PIC_STRING,
            TokenType.VALUE,
            TokenType.STRING,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.EOF),
        types(fixedTokens));

    // 2. Fixed Area B AUTHOR. (col 12) must NOT trigger comment-entry skipping.
    String areaBAuthor =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. AUTHOR."),
            fixedLine("000300", ' ', "    AUTHOR. PROSE."),
            fixedLine("000400", ' ', "DATA DIVISION."));
    DiagnosticBag areaBBag = new DiagnosticBag();
    List<Token> areaBTokens =
        Lexer.tokenize(
            SourcePreprocessor.preprocess("areab.cbl", areaBAuthor, SourceFormat.FIXED, areaBBag),
            areaBBag);
    assertFalse(areaBBag.hasErrors(), () -> "Errors: " + areaBBag.errors());
    assertTrue(
        areaBTokens.stream()
            .anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("PROSE")));

    // 3. Single-line --free with PROGRAM-ID. SECURITY. and IS INITIAL stops before PROCEDURE
    // DIVISION.
    String singleFree =
        "ID DIVISION. PROGRAM-ID. SECURITY IS INITIAL. AUTHOR. Alice ' $ 2026- ==."
            + " PROCEDURE DIVISION. DISPLAY \"OK\". STOP RUN.";
    DiagnosticBag singleFreeBag = new DiagnosticBag();
    List<Token> singleFreeTokens =
        Lexer.tokenize(
            SourcePreprocessor.preprocess("sf.cbl", singleFree, SourceFormat.FREE, singleFreeBag),
            singleFreeBag);
    assertFalse(singleFreeBag.hasErrors(), () -> "Errors: " + singleFreeBag.errors());
    assertEquals(
        List.of(
            TokenType.IDENT,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.IS,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.DISPLAY,
            TokenType.STRING,
            TokenType.PERIOD,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.PERIOD,
            TokenType.EOF),
        types(singleFreeTokens));
    assertEquals("ID", singleFreeTokens.get(0).lexeme());

    // 4. Multi-line --free word-boundary and new-line metadata paragraph rules.
    String multiFree =
        String.join(
            "\n",
            "ID DIVISION.",
            "PROGRAM-ID. BOUND.",
            "AUTHOR. 2026-AUTHOR. MY-SECURITY. mid-line SECURITY. END OF DATA",
            "    security team in 2026.",
            "    SECURITY. Bob's $10 2026- ==",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag multiFreeBag = new DiagnosticBag();
    List<Token> multiFreeTokens =
        Lexer.tokenize(
            SourcePreprocessor.preprocess("mf.cbl", multiFree, SourceFormat.FREE, multiFreeBag),
            multiFreeBag);
    assertFalse(multiFreeBag.hasErrors(), () -> "Errors: " + multiFreeBag.errors());
    assertEquals(
        List.of(
            TokenType.IDENT,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.PERIOD,
            TokenType.EOF),
        types(multiFreeTokens));
    assertEquals("AUTHOR", multiFreeTokens.get(7).lexeme());
    assertEquals("SECURITY", multiFreeTokens.get(9).lexeme());
  }

  @Test
  void lexesCrossFormatCopyAndFormatSwitchesInIdCommentParagraphs(@TempDir Path tempDir)
      throws Exception {
    Path incDir = Files.createDirectories(tempDir.resolve("cross-inc"));
    Files.writeString(
        incDir.resolve("FIXED_REP.cpy"),
        String.join("\n", ">>SOURCE FORMAT FIXED", "000100     REPLACE ==TAG2== BY ==\"OK2\"==.")
            + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FREE_INDENT_REP.cpy"),
        """
        >>SOURCE FORMAT FREE
            REPLACE ==TAG1== BY =="OK1"==.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("CONT_COL12.cpy"), "000100     Area B prose.\n", StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FREE_DATA.cpy"),
        """
        >>SOURCE FORMAT FREE
        DATA DIVISION.
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FIXED_DATA_WS.cpy"),
        String.join("\n", "000100 DATA DIVISION.", "000200 WORKING-STORAGE SECTION.") + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FIXED_REMARKS.cpy"),
        String.join("\n", "000100 REMARKS. Copied remark", "000200     continued remark.") + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FIXED_AREA_B.cpy"),
        String.join("\n", ">>SOURCE FORMAT FIXED", "000100     Fixed Area B prose"),
        StandardCharsets.UTF_8);
    Files.writeString(
        incDir.resolve("FIXED_DATA_WITH_FMT.cpy"),
        String.join("\n", ">>SOURCE FORMAT FIXED", "000100 DATA DIVISION.") + "\n",
        StandardCharsets.UTF_8);

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of());

    // 1. FREE AUTHOR./REMARKS. with cross-format fixed COPY FIXED_REP. on both new line and same
    // line.
    String freeWithFixedCopy =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-FREE.
        AUTHOR. Free prose
            COPY FIXED_REP.
            More free prose after new-line copybook.
        REMARKS. Same-line prose COPY FIXED_REP.
            More free prose after same-line copybook.
        PROCEDURE DIVISION.
            DISPLAY TAG2.
            STOP RUN.
        """;
    DiagnosticBag mixFreeBag = new DiagnosticBag();
    PreprocessedSource mixFreePre =
        CopybookExpander.expand(
            "mix_free.cbl", freeWithFixedCopy, SourceFormat.FREE, null, resolver, mixFreeBag);
    assertFalse(mixFreeBag.hasErrors(), () -> "Errors: " + mixFreeBag.all());
    List<Token> mixFreeTokens = Lexer.tokenize(mixFreePre, mixFreeBag);
    var mixFreeAst = Parser.parse(mixFreeTokens, mixFreeBag);
    SemanticAnalyzer.analyze(mixFreeAst, mixFreeBag);
    assertFalse(mixFreeBag.hasErrors(), () -> "Errors: " + mixFreeBag.all());
    assertFalse(mixFreeBag.hasWarnings(), () -> "Warnings: " + mixFreeBag.all());
    assertTrue(mixFreePre.text().contains("DISPLAY \"OK2\"."), mixFreePre.text());

    // 2. FREE -> FIXED Area B -> FREE switch continuing prose and stopping on SECURITY.
    String freeFixedFreeContinue =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SW-CONT.
        AUTHOR. Free prose
        >>SOURCE FORMAT FIXED
        000500     Fixed Area B prose
        >>SOURCE FORMAT FREE
            More free prose after switch back to FREE.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag swContBag = new DiagnosticBag();
    PreprocessedSource swContPre =
        CopybookExpander.expand(
            "sw_cont.cbl", freeFixedFreeContinue, SourceFormat.FIXED, null, null, swContBag);
    List<Token> swContTokens = Lexer.tokenize(swContPre, swContBag);
    var swContAst = Parser.parse(swContTokens, swContBag);
    SemanticAnalyzer.analyze(swContAst, swContBag);
    assertFalse(swContBag.hasErrors(), () -> "Errors: " + swContBag.all());
    assertFalse(swContBag.hasWarnings(), () -> "Warnings: " + swContBag.all());

    String freeFixedFreeStopSec =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SW-SEC.
        AUTHOR. Free prose
        >>SOURCE FORMAT FIXED
        000500     Fixed Area B prose
        >>SOURCE FORMAT FREE
            More free prose
            SECURITY. Sec prose
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag swSecBag = new DiagnosticBag();
    PreprocessedSource swSecPre =
        CopybookExpander.expand(
            "sw_sec.cbl", freeFixedFreeStopSec, SourceFormat.FIXED, null, null, swSecBag);
    List<Token> swSecTokens = Lexer.tokenize(swSecPre, swSecBag);
    var swSecAst = Parser.parse(swSecTokens, swSecBag);
    SemanticAnalyzer.analyze(swSecAst, swSecBag);
    assertFalse(swSecBag.hasErrors(), () -> "Errors: " + swSecBag.all());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.PERIOD,
            TokenType.EOF),
        types(swSecTokens));
    assertEquals("SECURITY", swSecTokens.get(9).lexeme());

    // 3. FIXED AUTHOR. with indented free COPY FREE_INDENT_REP. + Area B prose + same-line COPY
    // CONT_COL12.
    String fixedWithFreeCopy =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. MIX-FIXED."),
            fixedLine("000300", ' ', "AUTHOR. COPY FREE_INDENT_REP."),
            fixedLine("000400", ' ', "    COPY FREE_INDENT_REP. COPY CONT_COL12."),
            fixedLine("000500", ' ', "    Fixed Area B continuation after copybook."),
            fixedLine("000600", ' ', "PROCEDURE DIVISION."),
            fixedLine("000700", ' ', "    DISPLAY TAG1."),
            fixedLine("000800", ' ', "    STOP RUN."));
    DiagnosticBag mixFixedBag = new DiagnosticBag();
    PreprocessedSource mixFixedPre =
        CopybookExpander.expand(
            "mix_fixed.cbl", fixedWithFreeCopy, SourceFormat.FIXED, null, resolver, mixFixedBag);
    List<Token> mixFixedTokens = Lexer.tokenize(mixFixedPre, mixFixedBag);
    var mixFixedAst = Parser.parse(mixFixedTokens, mixFixedBag);
    SemanticAnalyzer.analyze(mixFixedAst, mixFixedBag);
    assertFalse(mixFixedBag.hasErrors(), () -> "Errors: " + mixFixedBag.all());
    assertFalse(mixFixedBag.hasWarnings(), () -> "Warnings: " + mixFixedBag.all());
    assertTrue(mixFixedPre.text().contains("DISPLAY \"OK1\"."), mixFixedPre.text());

    // 4. FIXED AUTHOR. still stops when actual non-whitespace FREE content appears.
    String fixedToFreeStop =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. FIX-STOP."),
            fixedLine("000300", ' ', "AUTHOR. Fixed prose"),
            fixedLine("000400", ' ', "    COPY FREE_INDENT_REP."),
            ">>SOURCE FORMAT FREE",
            "    SECURITY. Free security prose",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag fixStopBag = new DiagnosticBag();
    PreprocessedSource fixStopPre =
        CopybookExpander.expand(
            "fix_stop.cbl", fixedToFreeStop, SourceFormat.FIXED, null, resolver, fixStopBag);
    List<Token> fixStopTokens = Lexer.tokenize(fixStopPre, fixStopBag);
    var fixStopAst = Parser.parse(fixStopTokens, fixStopBag);
    SemanticAnalyzer.analyze(fixStopAst, fixStopBag);
    assertFalse(fixStopBag.hasErrors(), () -> "Errors: " + fixStopBag.all());
    assertTrue(
        fixStopTokens.stream()
            .anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("SECURITY")));
    assertTrue(fixStopTokens.stream().anyMatch(t -> t.type() == TokenType.DATA));

    // Also verify FIXED AUTHOR. stops on non-whitespace FREE text on header line (COPY FREE_DATA.)
    // and rejects unexpected non-header free text after >>SOURCE FORMAT FREE.
    String fixedHeaderToFree =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. FIX-HDR."),
            fixedLine("000300", ' ', "AUTHOR. COPY FREE_DATA."),
            ">>SOURCE FORMAT FREE",
            "WORKING-STORAGE SECTION.",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag hdrBag = new DiagnosticBag();
    PreprocessedSource hdrPre =
        CopybookExpander.expand(
            "fix_hdr.cbl", fixedHeaderToFree, SourceFormat.FIXED, null, resolver, hdrBag);
    List<Token> hdrTokens = Lexer.tokenize(hdrPre, hdrBag);
    var hdrAst = Parser.parse(hdrTokens, hdrBag);
    SemanticAnalyzer.analyze(hdrAst, hdrBag);
    assertFalse(hdrBag.hasErrors(), () -> "Errors: " + hdrBag.all());
    assertTrue(hdrTokens.stream().anyMatch(t -> t.type() == TokenType.DATA));

    String fixedFreeBogus =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. FIX-BOGUS."),
            fixedLine("000300", ' ', "AUTHOR. Fixed prose"),
            ">>SOURCE FORMAT FREE",
            "    BogusFreeToken.",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag bogusBag = new DiagnosticBag();
    PreprocessedSource bogusPre =
        CopybookExpander.expand(
            "fix_bogus.cbl", fixedFreeBogus, SourceFormat.FIXED, null, null, bogusBag);
    Parser.parse(Lexer.tokenize(bogusPre, bogusBag), bogusBag);
    assertTrue(
        bogusBag.errors().stream()
            .anyMatch(d -> d.message().contains("Unexpected 'BogusFreeToken'")),
        () -> "Expected Unexpected 'BogusFreeToken' error, got: " + bogusBag.errors());

    // 5. Mid-line COPY splicing fixed Area A lines stops comment skipping across all three loops
    // while same-line fixed Area B copybooks (CONT_COL12) continue skipping cleanly.
    String fixedHeaderSameLineAreaB =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. HDR-AREA-B."),
            fixedLine("000300", ' ', "AUTHOR. COPY CONT_COL12."),
            fixedLine("000400", ' ', "PROCEDURE DIVISION."),
            fixedLine("000500", ' ', "    STOP RUN."));
    DiagnosticBag hdrAreaBBag = new DiagnosticBag();
    PreprocessedSource hdrAreaBPre =
        CopybookExpander.expand(
            "hdr_areab.cbl",
            fixedHeaderSameLineAreaB,
            SourceFormat.FIXED,
            null,
            resolver,
            hdrAreaBBag);
    List<Token> hdrAreaBTokens = Lexer.tokenize(hdrAreaBPre, hdrAreaBBag);
    SemanticAnalyzer.analyze(Parser.parse(hdrAreaBTokens, hdrAreaBBag), hdrAreaBBag);
    assertFalse(hdrAreaBBag.hasErrors(), () -> "Errors: " + hdrAreaBBag.all());
    assertFalse(hdrAreaBBag.hasWarnings(), () -> "Warnings: " + hdrAreaBBag.all());
    assertFalse(
        hdrAreaBTokens.stream()
            .anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("Area")));

    String fixedHeaderMidLineAreaA =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. HDR-AREA-A."),
            fixedLine("000300", ' ', "AUTHOR. Fixed prose COPY FIXED_DATA_WS."),
            fixedLine("000400", ' ', "PROCEDURE DIVISION."),
            fixedLine("000500", ' ', "    STOP RUN."));
    DiagnosticBag hdrAreaABag = new DiagnosticBag();
    PreprocessedSource hdrAreaAPre =
        CopybookExpander.expand(
            "hdr_areaa.cbl",
            fixedHeaderMidLineAreaA,
            SourceFormat.FIXED,
            null,
            resolver,
            hdrAreaABag);
    List<Token> hdrAreaATokens = Lexer.tokenize(hdrAreaAPre, hdrAreaABag);
    SemanticAnalyzer.analyze(Parser.parse(hdrAreaATokens, hdrAreaABag), hdrAreaABag);
    assertFalse(hdrAreaABag.hasErrors(), () -> "Errors: " + hdrAreaABag.all());
    assertFalse(hdrAreaABag.hasWarnings(), () -> "Warnings: " + hdrAreaABag.all());
    assertTrue(hdrAreaATokens.stream().anyMatch(t -> t.type() == TokenType.DATA));

    List<String> fixedContAreaACases =
        List.of(
            String.join(
                "\n",
                fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
                fixedLine("000200", ' ', "PROGRAM-ID. CONT-DATA."),
                fixedLine("000300", ' ', "AUTHOR. Fixed prose"),
                fixedLine("000400", ' ', "    COPY CONT_COL12. COPY FIXED_DATA_WS."),
                fixedLine("000500", ' ', "PROCEDURE DIVISION."),
                fixedLine("000600", ' ', "    STOP RUN.")),
            String.join(
                "\n",
                fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
                fixedLine("000200", ' ', "PROGRAM-ID. CONT-MIX-DATA."),
                fixedLine("000300", ' ', "AUTHOR. Fixed prose"),
                fixedLine(
                    "000400",
                    ' ',
                    "    COPY CONT_COL12. COPY FREE_INDENT_REP. COPY FIXED_DATA_WS."),
                fixedLine("000500", ' ', "PROCEDURE DIVISION."),
                fixedLine("000600", ' ', "    DISPLAY TAG1."),
                fixedLine("000700", ' ', "    STOP RUN.")));
    for (int idx = 0; idx < fixedContAreaACases.size(); idx++) {
      DiagnosticBag contDataBag = new DiagnosticBag();
      PreprocessedSource contDataPre =
          CopybookExpander.expand(
              "cont_data_" + idx + ".cbl",
              fixedContAreaACases.get(idx),
              SourceFormat.FIXED,
              null,
              resolver,
              contDataBag);
      List<Token> contDataTokens = Lexer.tokenize(contDataPre, contDataBag);
      SemanticAnalyzer.analyze(Parser.parse(contDataTokens, contDataBag), contDataBag);
      assertFalse(contDataBag.hasErrors(), () -> "Errors: " + contDataBag.all());
      assertFalse(contDataBag.hasWarnings(), () -> "Warnings: " + contDataBag.all());
      assertTrue(contDataTokens.stream().anyMatch(t -> t.type() == TokenType.DATA));
    }

    String fixedContRemarks =
        String.join(
            "\n",
            fixedLine("000100", ' ', "IDENTIFICATION DIVISION."),
            fixedLine("000200", ' ', "PROGRAM-ID. CONT-REM."),
            fixedLine("000300", ' ', "AUTHOR. Fixed prose"),
            fixedLine("000400", ' ', "    COPY CONT_COL12. COPY FIXED_REMARKS."),
            fixedLine("000500", ' ', "PROCEDURE DIVISION."),
            fixedLine("000600", ' ', "    STOP RUN."));
    DiagnosticBag contRemBag = new DiagnosticBag();
    PreprocessedSource contRemPre =
        CopybookExpander.expand(
            "cont_rem.cbl", fixedContRemarks, SourceFormat.FIXED, null, resolver, contRemBag);
    List<Token> contRemTokens = Lexer.tokenize(contRemPre, contRemBag);
    SemanticAnalyzer.analyze(Parser.parse(contRemTokens, contRemBag), contRemBag);
    assertFalse(contRemBag.hasErrors(), () -> "Errors: " + contRemBag.all());
    assertFalse(contRemBag.hasWarnings(), () -> "Warnings: " + contRemBag.all());
    assertTrue(
        contRemTokens.stream()
            .anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("REMARKS")));
    assertFalse(
        contRemTokens.stream()
            .anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("Copied")));

    String freeThenFixedAreaBThenFixedData =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FREE-FIX-BA.
        AUTHOR. Free prose COPY FIXED_AREA_B. COPY FIXED_DATA_WITH_FMT.
        WORKING-STORAGE SECTION.
        01 WS-X PIC 9 VALUE 1.
        PROCEDURE DIVISION.
            DISPLAY WS-X.
            STOP RUN.
        """;
    DiagnosticBag freeFixBag = new DiagnosticBag();
    PreprocessedSource freeFixPre =
        CopybookExpander.expand(
            "free_fix_ba.cbl",
            freeThenFixedAreaBThenFixedData,
            SourceFormat.FREE,
            null,
            resolver,
            freeFixBag);
    List<Token> freeFixTokens = Lexer.tokenize(freeFixPre, freeFixBag);
    SemanticAnalyzer.analyze(Parser.parse(freeFixTokens, freeFixBag), freeFixBag);
    assertFalse(freeFixBag.hasErrors(), () -> "Errors: " + freeFixBag.all());
    assertFalse(freeFixBag.hasWarnings(), () -> "Warnings: " + freeFixBag.all());
    assertTrue(freeFixTokens.stream().anyMatch(t -> t.type() == TokenType.DATA));
  }

  @Test
  void freeCommentEntryRequiresSameLineDivisionOrPeriodAndValidEndProgramHeader() {
    String proseWithoutHeaderPeriods =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. F4-PROSE.",
            "AUTHOR. Mentions PROGRAM-ID without period and DATA",
            "    DIVISION across newline, plus DATA DIVISION without period.",
            "REMARKS. Mentions END",
            "    PROGRAM F4-PROSE. and bare END PROGRAM and END PROGRAM. inline.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-X PIC 9 VALUE 1.",
            "PROCEDURE DIVISION.",
            "    DISPLAY WS-X.",
            "    STOP RUN.",
            "END PROGRAM F4-PROSE.");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess(
            "f4_prose.cbl", proseWithoutHeaderPeriods, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    var ast = Parser.parse(tokens, bag);
    SemanticAnalyzer.analyze(ast, bag);
    assertFalse(bag.hasErrors(), () -> "Unexpected errors: " + bag.all());
    assertEquals("F4-PROSE", ast.programId());
    assertEquals(1, tokens.stream().filter(t -> t.type() == TokenType.PROGRAM_ID).count());
    assertEquals(1, tokens.stream().filter(t -> t.type() == TokenType.DATA).count());
    assertTrue(
        tokens.stream().anyMatch(t -> t.type() == TokenType.IDENT && t.lexeme().equals("PROGRAM")));

    // Valid END PROGRAM <id>. terminates comment-entry skipping even right after REMARKS.
    String endProgramTerminates =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. F4-END.",
            "REMARKS. Prose before program end.",
            "END PROGRAM F4-END.");
    DiagnosticBag endBag = new DiagnosticBag();
    PreprocessedSource endPre =
        SourcePreprocessor.preprocess(
            "f4_end.cbl", endProgramTerminates, SourceFormat.FREE, endBag);
    List<Token> endTokens = Lexer.tokenize(endPre, endBag);
    assertFalse(endBag.hasErrors(), () -> "Unexpected errors: " + endBag.all());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.EOF),
        types(endTokens));
  }

  @Test
  void tracksTokenPrecededByWhitespaceAndIgnoresAttachedFreeIdCommentHeaders() {
    DiagnosticBag bag = new DiagnosticBag();
    String src =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. WS-TRACK.",
            "AUTHOR. Prefix X_PROGRAM-ID. 2026_PROGRAM-ID. $DATA DIVISION.",
            "PROCEDURE DIVISION.",
            "    DISPLAY FUNCTION MAX((10) -5).",
            "    STOP RUN.");
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("ws_track.cbl", src, SourceFormat.FREE, bag);
    List<Token> toks = Lexer.tokenize(pre, bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.all());
    Token minusTok =
        toks.stream().filter(t -> t.type() == TokenType.MINUS).findFirst().orElseThrow();
    int minusIdx = toks.indexOf(minusTok);
    Token numFive = toks.get(minusIdx + 1);
    assertTrue(minusTok.precededByWhitespace());
    assertFalse(numFive.precededByWhitespace());

    // String tokens and tokens after string literals / '&' lookahead / AUTHOR. comment entries
    // derive precededByWhitespace purely from offsets.
    DiagnosticBag strBag = new DiagnosticBag();
    String strSrc =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. STR-WS.",
            "AUTHOR. Skip comment.",
            "PROCEDURE DIVISION.",
            "    DISPLAY (\"A\") FUNCTION MAX(ALL \"9\"-5, 1).",
            "    STOP RUN.");
    PreprocessedSource strPre =
        SourcePreprocessor.preprocess("str_ws.cbl", strSrc, SourceFormat.FREE, strBag);
    List<Token> strToks = Lexer.tokenize(strPre, strBag);
    assertFalse(strBag.hasErrors(), () -> "Errors: " + strBag.all());
    Token procDiv =
        strToks.stream().filter(t -> t.type() == TokenType.PROCEDURE).findFirst().orElseThrow();
    assertTrue(procDiv.precededByWhitespace());
    Token strA =
        strToks.stream()
            .filter(t -> t.type() == TokenType.STRING && t.lexeme().equals("A"))
            .findFirst()
            .orElseThrow();
    assertFalse(strA.precededByWhitespace());
    Token strMinus =
        strToks.stream().filter(t -> t.type() == TokenType.MINUS).findFirst().orElseThrow();
    assertFalse(strMinus.precededByWhitespace());
  }

  @Test
  void recognizesIdCommentParagraphWhenProgramIdPeriodIsOmitted() {
    String src =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. MY-PROG",
            "AUTHOR. Alice's $100 program.",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("no_pid_dot.cbl", src, SourceFormat.FREE, bag);
    List<Token> toks = Lexer.tokenize(pre, bag);
    assertFalse(bag.hasErrors(), () -> "Lexer errors: " + bag.all());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.STOP,
            TokenType.RUN,
            TokenType.PERIOD,
            TokenType.EOF),
        types(toks));
  }

  @Test
  void tracksTokenPrecededByNewlineAcrossSpacesCommasConcatAndEof() {
    SourceSpan span = SourceSpan.point(new SourcePosition("t.cbl", 1, 1));
    assertFalse(new Token(TokenType.IDENT, "A", span).precededByNewline());
    assertFalse(new Token(TokenType.IDENT, "A", span, true).precededByNewline());
    assertFalse(new Token(TokenType.IDENT, "A", span, true, false).precededByNewline());
    assertFalse(new Token(TokenType.IDENT, "A", span, true, false, true).precededByNewline());
    assertTrue(new Token(TokenType.IDENT, "A", span, true, false, true, true).precededByNewline());

    String src = String.join("\n", "  DISPLAY \"A\"", "  & \"B\", C,", "  D.", "  STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = SourcePreprocessor.preprocess("nl.cbl", src, SourceFormat.FREE, bag);
    List<Token> toks = Lexer.tokenize(pre, bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.all());

    assertEquals(TokenType.DISPLAY, toks.get(0).type());
    assertTrue(toks.get(0).precededByNewline(), "First token must be precededByNewline");

    assertEquals(TokenType.STRING, toks.get(1).type());
    assertEquals("AB", toks.get(1).lexeme());
    assertFalse(toks.get(1).precededByNewline(), "String on same line as DISPLAY");

    assertEquals("C", toks.get(2).lexeme());
    assertTrue(toks.get(2).precededByComma());
    assertFalse(toks.get(2).precededByNewline(), "Same line after & continuation and comma");

    assertEquals("D", toks.get(3).lexeme());
    assertTrue(toks.get(3).precededByComma());
    assertTrue(toks.get(3).precededByNewline(), "Newline after comma");

    assertEquals(TokenType.PERIOD, toks.get(4).type());
    assertFalse(toks.get(4).precededByNewline());

    assertEquals(TokenType.STOP, toks.get(5).type());
    assertTrue(toks.get(5).precededByNewline());

    Token eofNoTrailingNl = toks.get(toks.size() - 1);
    assertEquals(TokenType.EOF, eofNoTrailingNl.type());
    assertFalse(eofNoTrailingNl.precededByNewline());

    DiagnosticBag nlBag = new DiagnosticBag();
    List<Token> trailingNlToks = lex("STOP\r\nRUN.\r\n", nlBag);
    assertFalse(nlBag.hasErrors());
    assertTrue(trailingNlToks.get(1).precededByNewline());
    assertTrue(trailingNlToks.get(trailingNlToks.size() - 1).precededByNewline());
  }

  @Test
  void freeFormatIdCommentEntryTerminatesAtProcedureDivisionUsingAndReturning() {
    String usingSrc =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB-USING.",
            "AUTHOR. Alice's $100 subprogram; PROCEDURE DIVISION uses LK-A.",
            "PROCEDURE DIVISION USING LK-A.",
            "    GOBACK.");
    DiagnosticBag usingBag = new DiagnosticBag();
    PreprocessedSource usingPre =
        SourcePreprocessor.preprocess("sub_using.cbl", usingSrc, SourceFormat.FREE, usingBag);
    List<Token> usingToks = Lexer.tokenize(usingPre, usingBag);
    assertFalse(usingBag.hasErrors(), () -> "Errors: " + usingBag.all());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.GOBACK,
            TokenType.PERIOD,
            TokenType.EOF),
        types(usingToks));
    assertEquals("USING", usingToks.get(11).lexeme());
    assertEquals("LK-A", usingToks.get(12).lexeme());

    String returningSrc =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB-RET.",
            "REMARKS. Free prose ' $ 2026- ==",
            "PROCEDURE DIVISION RETURNING LK-R.",
            "    GOBACK.");
    DiagnosticBag retBag = new DiagnosticBag();
    PreprocessedSource retPre =
        SourcePreprocessor.preprocess("sub_ret.cbl", returningSrc, SourceFormat.FREE, retBag);
    List<Token> retToks = Lexer.tokenize(retPre, retBag);
    assertFalse(retBag.hasErrors(), () -> "Errors: " + retBag.all());
    assertEquals(
        List.of(
            TokenType.IDENTIFICATION,
            TokenType.DIVISION,
            TokenType.PERIOD,
            TokenType.PROGRAM_ID,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.PROCEDURE,
            TokenType.DIVISION,
            TokenType.IDENT,
            TokenType.IDENT,
            TokenType.PERIOD,
            TokenType.GOBACK,
            TokenType.PERIOD,
            TokenType.EOF),
        types(retToks));
    assertEquals("RETURNING", retToks.get(11).lexeme());
    assertEquals("LK-R", retToks.get(12).lexeme());

    String multiLineUsingSrc =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB-ML-USING.",
            "AUTHOR. Alice.",
            "PROCEDURE DIVISION",
            "    USING LK-A.",
            "    GOBACK.");
    DiagnosticBag mlUsingBag = new DiagnosticBag();
    PreprocessedSource mlUsingPre =
        SourcePreprocessor.preprocess(
            "sub_ml_using.cbl", multiLineUsingSrc, SourceFormat.FREE, mlUsingBag);
    List<Token> mlUsingToks = Lexer.tokenize(mlUsingPre, mlUsingBag);
    assertFalse(mlUsingBag.hasErrors(), () -> "Errors: " + mlUsingBag.all());
    assertEquals(TokenType.PROCEDURE, mlUsingToks.get(9).type());
    assertEquals(TokenType.DIVISION, mlUsingToks.get(10).type());
    assertEquals("USING", mlUsingToks.get(11).lexeme());
    assertEquals("LK-A", mlUsingToks.get(12).lexeme());

    String multiLineRetSrc =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB-ML-RET.",
            "REMARKS. Notes with ' unmatched quote",
            "PROCEDURE DIVISION",
            "    *> comment between DIVISION and RETURNING",
            "",
            "    RETURNING LK-R.",
            "    GOBACK.");
    DiagnosticBag mlRetBag = new DiagnosticBag();
    PreprocessedSource mlRetPre =
        SourcePreprocessor.preprocess(
            "sub_ml_ret.cbl", multiLineRetSrc, SourceFormat.FREE, mlRetBag);
    List<Token> mlRetToks = Lexer.tokenize(mlRetPre, mlRetBag);
    assertFalse(mlRetBag.hasErrors(), () -> "Errors: " + mlRetBag.all());
    assertEquals(TokenType.PROCEDURE, mlRetToks.get(9).type());
    assertEquals(TokenType.DIVISION, mlRetToks.get(10).type());
    assertEquals("RETURNING", mlRetToks.get(11).lexeme());
    assertEquals("LK-R", mlRetToks.get(12).lexeme());
  }

  @Test
  void freeFormatIdCommentEntryTerminatesAcrossNewlinesAndInlineComments() {
    // 1. PROCEDURE DIVISION *> header\n.
    String procCommentDot =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. F8-PROC-DOT.",
            "AUTHOR. Bob.",
            "DATA is described in prose here.",
            "ENVIRONMENT variables are optional.",
            "PROCEDURE DIVISION *> header",
            ".",
            "    STOP RUN.");
    DiagnosticBag bag1 = new DiagnosticBag();
    List<Token> toks1 =
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "f8_proc_dot.cbl", procCommentDot, SourceFormat.FREE, bag1),
            bag1);
    assertFalse(bag1.hasErrors(), () -> "Errors: " + bag1.all());
    assertEquals(TokenType.PROCEDURE, toks1.get(9).type());
    assertEquals(TokenType.DIVISION, toks1.get(10).type());
    assertEquals(TokenType.PERIOD, toks1.get(11).type());
    assertEquals(TokenType.STOP, toks1.get(12).type());

    // 2. DATA\nDIVISION.
    String dataNewlineDiv =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. F8-DATA-NL.",
            "AUTHOR. Bob.",
            "DATA",
            "DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-A PIC X VALUE \"A\".",
            "PROCEDURE DIVISION.",
            "    STOP RUN.");
    DiagnosticBag bag2 = new DiagnosticBag();
    List<Token> toks2 =
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "f8_data_nl.cbl", dataNewlineDiv, SourceFormat.FREE, bag2),
            bag2);
    assertFalse(bag2.hasErrors(), () -> "Errors: " + bag2.all());
    assertEquals(TokenType.DATA, toks2.get(9).type());
    assertEquals(TokenType.DIVISION, toks2.get(10).type());
    assertEquals(TokenType.PERIOD, toks2.get(11).type());
    assertEquals(TokenType.WORKING_STORAGE, toks2.get(12).type());

    // 3. PROCEDURE\nDIVISION USING LK-A.
    String procNewlineDivUsing =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. F8-PROC-USING.",
            "AUTHOR. Bob.",
            "PROCEDURE",
            "DIVISION USING LK-A.",
            "    GOBACK.");
    DiagnosticBag bag3 = new DiagnosticBag();
    List<Token> toks3 =
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "f8_proc_using.cbl", procNewlineDivUsing, SourceFormat.FREE, bag3),
            bag3);
    assertFalse(bag3.hasErrors(), () -> "Errors: " + bag3.all());
    assertEquals(TokenType.PROCEDURE, toks3.get(9).type());
    assertEquals(TokenType.DIVISION, toks3.get(10).type());
    assertEquals("USING", toks3.get(11).lexeme());
    assertEquals("LK-A", toks3.get(12).lexeme());

    // 4. END PROGRAM\nSUB1.
    String endProgramNewline =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB1.",
            "AUTHOR. Bob.",
            "END PROGRAM",
            "SUB1.");
    DiagnosticBag bag4 = new DiagnosticBag();
    List<Token> toks4 =
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "f8_end_prog.cbl", endProgramNewline, SourceFormat.FREE, bag4),
            bag4);
    assertFalse(bag4.hasErrors(), () -> "Errors: " + bag4.all());
    assertEquals("END", toks4.get(9).lexeme());
    assertEquals("PROGRAM", toks4.get(10).lexeme());
    assertEquals("SUB1", toks4.get(11).lexeme());
    assertEquals(TokenType.PERIOD, toks4.get(12).type());

    // 5. END\nPROGRAM\nSUB2 *> end\n.
    String endSplitComment =
        String.join(
            "\n",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. SUB2.",
            "AUTHOR. Bob.",
            "END",
            "PROGRAM",
            "SUB2 *> end",
            ".");
    DiagnosticBag bag5 = new DiagnosticBag();
    List<Token> toks5 =
        Lexer.tokenize(
            SourcePreprocessor.preprocess(
                "f8_end_split.cbl", endSplitComment, SourceFormat.FREE, bag5),
            bag5);
    assertFalse(bag5.hasErrors(), () -> "Errors: " + bag5.all());
    assertEquals("END", toks5.get(9).lexeme());
    assertEquals("PROGRAM", toks5.get(10).lexeme());
    assertEquals("SUB2", toks5.get(11).lexeme());
    assertEquals(TokenType.PERIOD, toks5.get(12).type());
  }
}
