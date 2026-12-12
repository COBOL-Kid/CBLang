package dev.cblang.frontend;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class Lexer {
  private static final Map<String, TokenType> KEYWORDS;

  static {
    Map<String, TokenType> kw = new HashMap<>(160);
    // Structure (10)
    kw.put("IDENTIFICATION", TokenType.IDENTIFICATION);
    kw.put("ENVIRONMENT", TokenType.ENVIRONMENT);
    kw.put("DATA", TokenType.DATA);
    kw.put("PROCEDURE", TokenType.PROCEDURE);
    kw.put("DIVISION", TokenType.DIVISION);
    kw.put("SECTION", TokenType.SECTION);
    kw.put("PROGRAM-ID", TokenType.PROGRAM_ID);
    kw.put("WORKING-STORAGE", TokenType.WORKING_STORAGE);
    kw.put("CONFIGURATION", TokenType.CONFIGURATION);
    kw.put("INPUT-OUTPUT", TokenType.INPUT_OUTPUT);
    // Data / Usage / Value (18)
    kw.put("PIC", TokenType.PIC);
    kw.put("PICTURE", TokenType.PICTURE);
    kw.put("IS", TokenType.IS);
    kw.put("USAGE", TokenType.USAGE);
    kw.put("DISPLAY", TokenType.DISPLAY);
    kw.put("COMP", TokenType.COMP);
    kw.put("COMP-1", TokenType.COMP_1);
    kw.put("COMP-2", TokenType.COMP_2);
    kw.put("COMP-3", TokenType.COMP_3);
    kw.put("COMP-4", TokenType.COMP_4);
    kw.put("BINARY", TokenType.BINARY);
    kw.put("PACKED-DECIMAL", TokenType.PACKED_DECIMAL);
    kw.put("VALUE", TokenType.VALUE);
    kw.put("FILLER", TokenType.FILLER);
    kw.put("REDEFINES", TokenType.REDEFINES);
    kw.put("OCCURS", TokenType.OCCURS);
    kw.put("SIGN", TokenType.SIGN);
    kw.put("TIMES", TokenType.TIMES);
    // Figurative (14)
    kw.put("SPACE", TokenType.SPACE);
    kw.put("SPACES", TokenType.SPACES);
    kw.put("ZERO", TokenType.ZERO);
    kw.put("ZEROS", TokenType.ZEROS);
    kw.put("ZEROES", TokenType.ZEROES);
    kw.put("HIGH-VALUE", TokenType.HIGH_VALUE);
    kw.put("HIGH-VALUES", TokenType.HIGH_VALUES);
    kw.put("LOW-VALUE", TokenType.LOW_VALUE);
    kw.put("LOW-VALUES", TokenType.LOW_VALUES);
    kw.put("QUOTE", TokenType.QUOTE);
    kw.put("QUOTES", TokenType.QUOTES);
    kw.put("ALL", TokenType.ALL);
    kw.put("NULL", TokenType.NULL);
    kw.put("NULLS", TokenType.NULLS);
    // Statements / Clauses (73)
    kw.put("WITH", TokenType.WITH);
    kw.put("NO", TokenType.NO);
    kw.put("ADVANCING", TokenType.ADVANCING);
    kw.put("MOVE", TokenType.MOVE);
    kw.put("TO", TokenType.TO);
    kw.put("ADD", TokenType.ADD);
    kw.put("GIVING", TokenType.GIVING);
    kw.put("SUBTRACT", TokenType.SUBTRACT);
    kw.put("FROM", TokenType.FROM);
    kw.put("MULTIPLY", TokenType.MULTIPLY);
    kw.put("BY", TokenType.BY);
    kw.put("DIVIDE", TokenType.DIVIDE);
    kw.put("INTO", TokenType.INTO);
    kw.put("REMAINDER", TokenType.REMAINDER);
    kw.put("COMPUTE", TokenType.COMPUTE);
    kw.put("ROUNDED", TokenType.ROUNDED);
    kw.put("IF", TokenType.IF);
    kw.put("THEN", TokenType.THEN);
    kw.put("ELSE", TokenType.ELSE);
    kw.put("END-IF", TokenType.END_IF);
    kw.put("END-ADD", TokenType.END_ADD);
    kw.put("END-SUBTRACT", TokenType.END_SUBTRACT);
    kw.put("END-MULTIPLY", TokenType.END_MULTIPLY);
    kw.put("END-DIVIDE", TokenType.END_DIVIDE);
    kw.put("END-COMPUTE", TokenType.END_COMPUTE);
    kw.put("END-DISPLAY", TokenType.END_DISPLAY);
    kw.put("CONTINUE", TokenType.CONTINUE);
    kw.put("ACCEPT", TokenType.ACCEPT);
    kw.put("SET", TokenType.SET);
    kw.put("UP", TokenType.UP);
    kw.put("DOWN", TokenType.DOWN);
    kw.put("TRUE", TokenType.TRUE);
    kw.put("FALSE", TokenType.FALSE);
    kw.put("INITIALIZE", TokenType.INITIALIZE);
    kw.put("REPLACING", TokenType.REPLACING);
    kw.put("OF", TokenType.OF);
    kw.put("IN", TokenType.IN);
    kw.put("THRU", TokenType.THRU);
    kw.put("THROUGH", TokenType.THROUGH);
    kw.put("PERFORM", TokenType.PERFORM);
    kw.put("END-PERFORM", TokenType.END_PERFORM);
    kw.put("VARYING", TokenType.VARYING);
    kw.put("AFTER", TokenType.AFTER);
    kw.put("UNTIL", TokenType.UNTIL);
    kw.put("TEST", TokenType.TEST);
    kw.put("BEFORE", TokenType.BEFORE);
    kw.put("EVALUATE", TokenType.EVALUATE);
    kw.put("END-EVALUATE", TokenType.END_EVALUATE);
    kw.put("WHEN", TokenType.WHEN);
    kw.put("OTHER", TokenType.OTHER);
    kw.put("ALSO", TokenType.ALSO);
    kw.put("ANY", TokenType.ANY);
    kw.put("EXIT", TokenType.EXIT);
    kw.put("STOP", TokenType.STOP);
    kw.put("RUN", TokenType.RUN);
    kw.put("GOBACK", TokenType.GOBACK);
    kw.put("OPEN", TokenType.OPEN);
    kw.put("CLOSE", TokenType.CLOSE);
    kw.put("READ", TokenType.READ);
    kw.put("WRITE", TokenType.WRITE);
    kw.put("REWRITE", TokenType.REWRITE);
    kw.put("END-READ", TokenType.END_READ);
    kw.put("END-WRITE", TokenType.END_WRITE);
    kw.put("END-REWRITE", TokenType.END_REWRITE);
    kw.put("END-START", TokenType.END_START);
    kw.put("END-DELETE", TokenType.END_DELETE);
    kw.put("UNSTRING", TokenType.UNSTRING);
    kw.put("INSPECT", TokenType.INSPECT);
    kw.put("END-STRING", TokenType.END_STRING);
    kw.put("END-UNSTRING", TokenType.END_UNSTRING);
    kw.put("SEARCH", TokenType.SEARCH);
    kw.put("END-SEARCH", TokenType.END_SEARCH);
    kw.put("INVOKE", TokenType.INVOKE);
    kw.put("END-INVOKE", TokenType.END_INVOKE);
    // Relational / Logical (7)
    kw.put("EQUAL", TokenType.EQUAL);
    kw.put("GREATER", TokenType.GREATER);
    kw.put("THAN", TokenType.THAN);
    kw.put("LESS", TokenType.LESS);
    kw.put("OR", TokenType.OR);
    kw.put("AND", TokenType.AND);
    kw.put("NOT", TokenType.NOT);
    KEYWORDS = Map.copyOf(kw);
  }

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
      do {
        pos++;
      } while (!eof() && isAsciiDigit(peek()));
      finishDecimalNumber(start);
      return;
    }
    emit(TokenType.NUMBER, source.substring(start, pos), start, pos);
  }

  private void scanDotOrDecimal() {
    int start = pos;
    if (hasDigitAt(pos + 1)) {
      pos++;
      do {
        pos++;
      } while (!eof() && isAsciiDigit(peek()));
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
