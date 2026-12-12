package dev.cblang.frontend;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class Lexer {
  private static final Map<String, TokenType> KEYWORDS =
      Map.ofEntries(
          // Structure (10)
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
          // Data / Usage / Value (18)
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
          // Figurative (14)
          Map.entry("SPACE", TokenType.SPACE),
          Map.entry("SPACES", TokenType.SPACES),
          Map.entry("ZERO", TokenType.ZERO),
          Map.entry("ZEROS", TokenType.ZEROS),
          Map.entry("ZEROES", TokenType.ZEROES),
          Map.entry("HIGH-VALUE", TokenType.HIGH_VALUE),
          Map.entry("HIGH-VALUES", TokenType.HIGH_VALUES),
          Map.entry("LOW-VALUE", TokenType.LOW_VALUE),
          Map.entry("LOW-VALUES", TokenType.LOW_VALUES),
          Map.entry("QUOTE", TokenType.QUOTE),
          Map.entry("QUOTES", TokenType.QUOTES),
          Map.entry("ALL", TokenType.ALL),
          Map.entry("NULL", TokenType.NULL),
          Map.entry("NULLS", TokenType.NULLS),
          // Statements / Clauses (73)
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
          Map.entry("GOBACK", TokenType.GOBACK),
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
          Map.entry("UNSTRING", TokenType.UNSTRING),
          Map.entry("INSPECT", TokenType.INSPECT),
          Map.entry("END-STRING", TokenType.END_STRING),
          Map.entry("END-UNSTRING", TokenType.END_UNSTRING),
          Map.entry("SEARCH", TokenType.SEARCH),
          Map.entry("END-SEARCH", TokenType.END_SEARCH),
          Map.entry("INVOKE", TokenType.INVOKE),
          Map.entry("END-INVOKE", TokenType.END_INVOKE),
          // Relational / Logical (7)
          Map.entry("EQUAL", TokenType.EQUAL),
          Map.entry("GREATER", TokenType.GREATER),
          Map.entry("THAN", TokenType.THAN),
          Map.entry("LESS", TokenType.LESS),
          Map.entry("OR", TokenType.OR),
          Map.entry("AND", TokenType.AND),
          Map.entry("NOT", TokenType.NOT));

  private enum PicState {
    NONE,
    AFTER_PIC,
    AFTER_PIC_IS
  }

  private final PreprocessedSource source;
  private final DiagnosticBag diagnostics;
  private final int length;
  private final List<Token> tokens = new ArrayList<>();
  private int pos;
  private PicState picState = PicState.NONE;
  private boolean pendingComma = false;
  private boolean inIdentificationDivision = false;

  private Lexer(PreprocessedSource source, DiagnosticBag diagnostics) {
    this.source = source;
    this.diagnostics = diagnostics;
    this.length = source.length();
  }

  public static List<Token> tokenize(PreprocessedSource source, DiagnosticBag diagnostics) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(diagnostics, "diagnostics");
    return new Lexer(source, diagnostics).scanAll();
  }

  private List<Token> scanAll() {
    while (!eof()) {
      if (picState != PicState.NONE) {
        scanPicMode();
        continue;
      }
      skipWhitespace();
      if (eof()) {
        break;
      }
      char ch = peek();
      if (ch == ',' || ch == ';') {
        scanSeparator();
      } else if (isAsciiLetter(ch)) {
        scanWord();
      } else if (isAsciiDigit(ch)) {
        scanNumberOrDigitWord();
      } else if (ch == '.') {
        scanDotOrDecimal();
      } else if (ch == '"' || ch == '\'') {
        scanString();
      } else {
        scanOperatorOrError();
      }
    }
    tokens.add(new Token(TokenType.EOF, "", SourceSpan.point(source.eofPosition())));
    return List.copyOf(tokens);
  }

  private void scanSeparator() {
    char ch = peek();
    if (isValidSeparatorAt(pos)) {
      pendingComma = true;
      pos++;
      return;
    }
    diagnostics.error(
        source.positionAt(pos), "Separator '" + ch + "' must be followed by whitespace");
    pos++;
  }

  private void scanWord() {
    int start = pos;
    while (!eof() && isWordChar(peek())) {
      pos++;
    }
    String raw = source.substring(start, pos);
    if (raw.charAt(raw.length() - 1) == '-') {
      diagnostics.error(
          source.positionAt(start),
          "Invalid identifier '" + raw + "': COBOL words cannot end with '-'");
      return;
    }
    String upper = raw.toUpperCase(Locale.ROOT);
    TokenType type = KEYWORDS.getOrDefault(upper, TokenType.IDENT);
    if (type == TokenType.IDENTIFICATION) {
      inIdentificationDivision = true;
    } else if (type == TokenType.ENVIRONMENT
        || type == TokenType.DATA
        || type == TokenType.PROCEDURE) {
      inIdentificationDivision = false;
    }
    emit(type, raw, start, pos);
    if (type == TokenType.PIC || type == TokenType.PICTURE) {
      picState = PicState.AFTER_PIC;
    } else if (inIdentificationDivision
        && type == TokenType.IDENT
        && (upper.equals("AUTHOR")
            || upper.equals("INSTALLATION")
            || upper.equals("DATE-WRITTEN")
            || upper.equals("DATE-COMPILED")
            || upper.equals("SECURITY")
            || upper.equals("REMARKS"))
        && !eof()
        && peek() == '.') {
      int dotStart = pos;
      pos++;
      emit(TokenType.PERIOD, ".", dotStart, pos);
      while (!eof() && peek() != '\n' && peek() != '\r') {
        pos++;
      }
    }
  }

  private void scanNumberOrDigitWord() {
    int start = pos;
    while (!eof() && isAsciiDigit(peek())) {
      pos++;
    }
    if (!eof() && (isAsciiLetter(peek()) || peek() == '-')) {
      while (!eof() && isWordChar(peek())) {
        pos++;
      }
      String raw = source.substring(start, pos);
      if (raw.charAt(raw.length() - 1) == '-') {
        diagnostics.error(
            source.positionAt(start),
            "Invalid identifier '" + raw + "': COBOL words cannot end with '-'");
        return;
      }
      if (!containsAsciiLetter(raw)) {
        diagnostics.error(
            source.positionAt(start),
            "Invalid token '"
                + raw
                + "': hyphenated COBOL identifiers must contain at least one letter");
        return;
      }
      emit(TokenType.IDENT, raw, start, pos);
      return;
    }
    if (!eof() && peek() == '.' && hasDigitAt(pos + 1)) {
      pos++;
      while (!eof() && isAsciiDigit(peek())) {
        pos++;
      }
      finishDecimalNumber(start);
      return;
    }
    emit(TokenType.NUMBER, source.substring(start, pos), start, pos);
  }

  private void scanDotOrDecimal() {
    int start = pos;
    if (hasDigitAt(pos + 1)) {
      pos++;
      while (!eof() && isAsciiDigit(peek())) {
        pos++;
      }
      finishDecimalNumber(start);
      return;
    }
    pos++;
    emit(TokenType.PERIOD, ".", start, pos);
  }

  private void finishDecimalNumber(int start) {
    if (!eof() && (isAsciiLetter(peek()) || (peek() == '.' && hasDigitAt(pos + 1)))) {
      // Consume malformed numeric tail while preserving any trailing sentence period.
      while (!eof() && (isWordChar(peek()) || (peek() == '.' && hasDigitAt(pos + 1)))) {
        pos++;
      }
      String raw = source.substring(start, pos);
      diagnostics.error(source.positionAt(start), "Invalid numeric literal '" + raw + "'");
      return;
    }
    emit(TokenType.NUMBER, source.substring(start, pos), start, pos);
  }

  private void scanString() {
    int firstStart = pos;
    boolean isFree = source.isFreeFormatAt(firstStart);
    StringBuilder value = new StringBuilder();
    if (!scanQuotedSegment(value)) {
      return;
    }
    int lastEnd = pos;
    while (true) {
      int savedPos = pos;
      skipWhitespace();
      if (!eof() && peek() == '&' && source.isFreeFormatAt(pos)) {
        int ampPos = pos++;
        skipWhitespace();
        if (!eof() && (peek() == '"' || peek() == '\'')) {
          if (!scanQuotedSegment(value)) {
            return;
          }
          lastEnd = pos;
        } else {
          diagnostics.error(
              source.positionAt(ampPos),
              "String concatenation operator '&' must be followed by a string literal");
          break;
        }
      } else {
        pos = savedPos;
        break;
      }
    }
    tokens.add(
        new Token(
            TokenType.STRING,
            value.toString(),
            source.span(firstStart, lastEnd),
            isFree,
            pendingComma));
    pendingComma = false;
  }

  private boolean scanQuotedSegment(StringBuilder value) {
    int start = pos;
    char quote = peek();
    pos++;
    while (!eof()) {
      char ch = peek();
      if (ch == '\n' || ch == '\r') {
        break;
      }
      if (ch == quote) {
        if (pos + 1 < length && source.charAt(pos + 1) == quote) {
          value.append(quote);
          pos += 2;
        } else {
          pos++;
          return true;
        }
      } else {
        value.append(ch);
        pos++;
      }
    }
    diagnostics.error(source.positionAt(start), "Unterminated string literal");
    return false;
  }

  private void scanOperatorOrError() {
    int start = pos;
    char ch = peek();
    // Keep '+' and '-' as separate tokens so unary and binary forms stay unambiguous for the
    // parser.
    switch (ch) {
      case '+' -> emitSingle(TokenType.PLUS, "+");
      case '-' -> emitSingle(TokenType.MINUS, "-");
      case '/' -> emitSingle(TokenType.SLASH, "/");
      case '=' -> emitSingle(TokenType.EQ, "=");
      case '(' -> emitSingle(TokenType.LPAREN, "(");
      case ')' -> emitSingle(TokenType.RPAREN, ")");
      case ':' -> emitSingle(TokenType.COLON, ":");
      case '*' -> {
        if (pos + 1 < length && source.charAt(pos + 1) == '*') {
          pos += 2;
          emit(TokenType.STAR_STAR, "**", start, pos);
        } else {
          emitSingle(TokenType.STAR, "*");
        }
      }
      case '>' -> {
        if (pos + 1 < length && source.charAt(pos + 1) == '=') {
          pos += 2;
          emit(TokenType.GE, ">=", start, pos);
        } else {
          emitSingle(TokenType.GT, ">");
        }
      }
      case '<' -> {
        if (pos + 1 < length && source.charAt(pos + 1) == '=') {
          pos += 2;
          emit(TokenType.LE, "<=", start, pos);
        } else {
          emitSingle(TokenType.LT, "<");
        }
      }
      case '&' -> {
        if (source.isFreeFormatAt(start)) {
          diagnostics.error(
              source.positionAt(start),
              "String concatenation operator '&' must appear between string literals");
        } else {
          diagnostics.error(
              source.positionAt(start),
              "Unexpected character '" + SourcePreprocessor.formatChar(ch) + "'");
        }
        pos++;
      }
      default -> {
        diagnostics.error(
            source.positionAt(start),
            "Unexpected character '" + SourcePreprocessor.formatChar(ch) + "'");
        pos++;
      }
    }
  }

  private void scanPicMode() {
    skipWhitespaceAndValidSeparators();
    if (eof()) {
      picState = PicState.NONE;
      return;
    }
    if (picState == PicState.AFTER_PIC && matchesOptionalPicIs()) {
      int start = pos;
      pos += 2;
      emit(TokenType.IS, source.substring(start, pos), start, pos);
      picState = PicState.AFTER_PIC_IS;
      return;
    }
    int start = pos;
    while (!eof() && !isWhitespace(peek()) && !isValidSeparatorAt(pos)) {
      pos++;
    }
    // Strip at most one trailing sentence period so PERIOD is lexed separately.
    if (pos > start && source.charAt(pos - 1) == '.') {
      pos--;
    }
    picState = PicState.NONE;
    if (pos > start) {
      emit(TokenType.PIC_STRING, source.substring(start, pos), start, pos);
    }
  }

  private boolean matchesOptionalPicIs() {
    if (pos + 1 >= length) {
      return false;
    }
    char c0 = source.charAt(pos);
    char c1 = source.charAt(pos + 1);
    if ((c0 != 'I' && c0 != 'i') || (c1 != 'S' && c1 != 's')) {
      return false;
    }
    int after = pos + 2;
    if (after >= length || isWhitespace(source.charAt(after)) || isValidSeparatorAt(after)) {
      return true;
    }
    if (source.charAt(after) == '.') {
      int afterDot = after + 1;
      return afterDot >= length
          || isWhitespace(source.charAt(afterDot))
          || isValidSeparatorAt(afterDot);
    }
    return false;
  }

  private void emit(TokenType type, String lexeme, int start, int end) {
    tokens.add(
        new Token(
            type, lexeme, source.span(start, end), source.isFreeFormatAt(start), pendingComma));
    pendingComma = false;
  }

  private void emitSingle(TokenType type, String lexeme) {
    int start = pos;
    pos++;
    emit(type, lexeme, start, pos);
  }

  private void skipWhitespace() {
    while (!eof() && isWhitespace(peek())) {
      pos++;
    }
  }

  private void skipWhitespaceAndValidSeparators() {
    while (!eof()) {
      if (isWhitespace(peek()) || isValidSeparatorAt(pos)) {
        pos++;
      } else {
        break;
      }
    }
  }

  private boolean isValidSeparatorAt(int index) {
    if (index >= length) {
      return false;
    }
    char ch = source.charAt(index);
    if (ch != ',' && ch != ';') {
      return false;
    }
    return index + 1 >= length || isWhitespace(source.charAt(index + 1));
  }

  private boolean hasDigitAt(int index) {
    return index < length && isAsciiDigit(source.charAt(index));
  }

  private boolean eof() {
    return pos >= length;
  }

  private char peek() {
    return source.charAt(pos);
  }

  private static boolean containsAsciiLetter(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (isAsciiLetter(text.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  private static boolean isWhitespace(char ch) {
    return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
  }

  private static boolean isAsciiLetter(char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
  }

  private static boolean isAsciiDigit(char ch) {
    return ch >= '0' && ch <= '9';
  }

  private static boolean isWordChar(char ch) {
    return isAsciiLetter(ch) || isAsciiDigit(ch) || ch == '-';
  }
}
