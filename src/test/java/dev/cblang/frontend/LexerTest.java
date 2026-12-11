package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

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
    assertEquals(142, TokenType.values().length);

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
            Map.entry("END-INVOKE", TokenType.END_INVOKE));
    assertEquals(123, allKeywords.size());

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
            "WS-A-1 WS--A 1ST-VAL 100-MAIN 9A 1-A 12-34-A -42 +42 -.5 -WS-B WS-A - WS-B 2 ** -3 (A)-B",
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
}
