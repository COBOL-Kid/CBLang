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
    // Statements / Clauses (77)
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
    kw.put("CALL", TokenType.CALL);
    kw.put("END-CALL", TokenType.END_CALL);
    kw.put("CANCEL", TokenType.CANCEL);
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

  private enum IdDivState {
    NONE,
    IN_ID_DIV,
    SAW_PROGRAM_ID,
    SAW_PROGRAM_ID_NAME
  }

  private enum FixedContResult {
    STOPPED,
    FREE_LINE_START,
    FREE_MID_LINE
  }

  private final PreprocessedSource source;
  private final DiagnosticBag diagnostics;
  private final int length;
  private final List<Token> tokens = new ArrayList<>();
  private int pos;
  private int lastTokenEnd = 0;
  private PicState picState = PicState.NONE;
  private boolean pendingComma = false;
  private boolean pendingNewline = true;
  private IdDivState idDivState = IdDivState.NONE;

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
    boolean eofPrecededByNewline = tokens.isEmpty() || pendingNewline;
    tokens.add(
        new Token(
            TokenType.EOF,
            "",
            SourceSpan.point(source.eofPosition()),
            false,
            false,
            true,
            eofPrecededByNewline));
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
    Token prev = tokens.isEmpty() ? null : tokens.get(tokens.size() - 1);
    boolean checkCommentEntry = false;
    if (type == TokenType.DIVISION && prev != null) {
      if (prev.type() == TokenType.IDENTIFICATION
          || (prev.type() == TokenType.IDENT && prev.lexeme().equalsIgnoreCase("ID"))) {
        idDivState = IdDivState.IN_ID_DIV;
      } else if (prev.type() == TokenType.ENVIRONMENT
          || prev.type() == TokenType.DATA
          || prev.type() == TokenType.PROCEDURE) {
        idDivState = IdDivState.NONE;
      } else if (idDivState == IdDivState.SAW_PROGRAM_ID) {
        idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
      }
    } else if (type == TokenType.IDENT
        && upper.equals("PROGRAM")
        && prev != null
        && prev.type() == TokenType.IDENT
        && prev.lexeme().equalsIgnoreCase("END")) {
      idDivState = IdDivState.NONE;
    } else if (type == TokenType.PROGRAM_ID) {
      if (idDivState == IdDivState.IN_ID_DIV || idDivState == IdDivState.SAW_PROGRAM_ID_NAME) {
        idDivState = IdDivState.SAW_PROGRAM_ID;
      }
    } else if (idDivState == IdDivState.SAW_PROGRAM_ID) {
      idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
    } else if ((idDivState == IdDivState.IN_ID_DIV
            || (idDivState == IdDivState.SAW_PROGRAM_ID_NAME && isAtLineStart(start)))
        && type == TokenType.IDENT
        && isIdMetadataParagraphName(upper)) {
      checkCommentEntry = true;
    }

    emit(type, raw, start, pos);
    if (type == TokenType.PIC || type == TokenType.PICTURE) {
      picState = PicState.AFTER_PIC;
    } else if (checkCommentEntry) {
      boolean isFree = source.isFreeFormatAt(start);
      int dotPos = findHorizontalPeriodAfter(pos, isFree);
      if (dotPos >= 0) {
        if (isFree) {
          idDivState = IdDivState.IN_ID_DIV;
          pos = dotPos + 1;
          emit(TokenType.PERIOD, ".", dotPos, pos);
          skipFreeIdCommentEntry();
        } else {
          int col = source.columnAt(start);
          if (col >= SourcePreprocessor.AREA_A_START && col <= SourcePreprocessor.AREA_A_END) {
            idDivState = IdDivState.IN_ID_DIV;
            pos = dotPos + 1;
            emit(TokenType.PERIOD, ".", dotPos, pos);
            skipFixedIdCommentEntry();
          }
        }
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
      if (idDivState == IdDivState.SAW_PROGRAM_ID) {
        idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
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
    if (idDivState == IdDivState.SAW_PROGRAM_ID) {
      idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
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
    if (idDivState == IdDivState.SAW_PROGRAM_ID_NAME) {
      idDivState = IdDivState.IN_ID_DIV;
    }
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
    if (idDivState == IdDivState.SAW_PROGRAM_ID) {
      idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
    }
    emit(TokenType.NUMBER, source.substring(start, pos), start, pos);
  }

  private void scanString() {
    boolean tokenPrecededByNewline = pendingNewline;
    int firstStart = pos;
    StringBuilder value = new StringBuilder();
    if (!scanQuotedSegment(value)) {
      return;
    }
    int lastEnd = pos;
    boolean trailingNewlineAfterError = false;
    while (true) {
      int savedPos = pos;
      pendingNewline = false;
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
          trailingNewlineAfterError = pendingNewline;
          break;
        }
      } else {
        pos = savedPos;
        break;
      }
    }
    if (idDivState == IdDivState.SAW_PROGRAM_ID) {
      idDivState = IdDivState.SAW_PROGRAM_ID_NAME;
    }
    pendingNewline = tokenPrecededByNewline;
    emit(TokenType.STRING, value.toString(), firstStart, lastEnd);
    pendingNewline = trailingNewlineAfterError;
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
    // Derive whitespace provenance directly from source offsets so skipped comments, separators,
    // and string-concatenation lookahead cannot desynchronize token spacing metadata.
    boolean precededByWhitespace = tokens.isEmpty() || start > lastTokenEnd;
    boolean precededByNewline = tokens.isEmpty() || pendingNewline;
    tokens.add(
        new Token(
            type,
            lexeme,
            source.span(start, end),
            source.isFreeFormatAt(start),
            pendingComma,
            precededByWhitespace,
            precededByNewline));
    lastTokenEnd = end;
    pendingComma = false;
    pendingNewline = false;
  }

  private void emitSingle(TokenType type, String lexeme) {
    int start = pos;
    pos++;
    emit(type, lexeme, start, pos);
  }

  private void skipWhitespace() {
    while (!eof() && isWhitespace(peek())) {
      char ch = peek();
      if (ch == '\n' || ch == '\r') {
        pendingNewline = true;
      }
      pos++;
    }
  }

  private void skipWhitespaceAndValidSeparators() {
    while (!eof()) {
      char ch = peek();
      if (isWhitespace(ch) || isValidSeparatorAt(pos)) {
        if (ch == '\n' || ch == '\r') {
          pendingNewline = true;
        }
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

  private boolean isAtLineStart(int offset) {
    for (int i = offset - 1; i >= 0; i--) {
      char c = source.charAt(i);
      if (c == '\n' || c == '\r') {
        return true;
      }
      if (c != ' ' && c != '\t') {
        return false;
      }
    }
    return true;
  }

  private static boolean isIdMetadataParagraphName(String upper) {
    return upper.equals("AUTHOR")
        || upper.equals("INSTALLATION")
        || upper.equals("DATE-WRITTEN")
        || upper.equals("DATE-COMPILED")
        || upper.equals("SECURITY")
        || upper.equals("REMARKS");
  }

  private int findHorizontalPeriodAfter(int idx, boolean expectedFree) {
    int scan = idx;
    while (scan < length
        && source.isFreeFormatAt(scan) == expectedFree
        && (source.charAt(scan) == ' ' || source.charAt(scan) == '\t')) {
      scan++;
    }
    if (scan < length
        && source.isFreeFormatAt(scan) == expectedFree
        && source.charAt(scan) == '.'
        && !hasDigitAt(scan + 1)) {
      return scan;
    }
    return -1;
  }

  private void skipFixedIdCommentEntry() {
    while (!eof() && peek() != '\n' && peek() != '\r') {
      // Stop if a mid-line COPY splices non-whitespace free content or a fixed Area A line.
      if (peek() != ' '
          && peek() != '\t'
          && (source.isFreeFormatAt(pos)
              || source.columnAt(pos) <= SourcePreprocessor.AREA_A_END)) {
        return;
      }
      pos++;
    }
    consumeLineTerminator();
    skipFixedIdCommentContinuations();
  }

  private FixedContResult skipFixedIdCommentContinuations() {
    while (!eof()) {
      // Skip all horizontal whitespace regardless of format (deleted REPLACE directives leave
      // spaces).
      while (!eof() && (peek() == ' ' || peek() == '\t')) {
        pos++;
      }
      if (eof()) {
        return FixedContResult.STOPPED;
      }
      if (peek() == '\n' || peek() == '\r') {
        consumeLineTerminator();
        continue;
      }
      if (source.isFreeFormatAt(pos)) {
        return FixedContResult.FREE_LINE_START;
      }
      if (source.columnAt(pos) <= SourcePreprocessor.AREA_A_END) {
        return FixedContResult.STOPPED;
      }
      while (!eof() && peek() != '\n' && peek() != '\r') {
        if (peek() != ' ' && peek() != '\t') {
          if (source.isFreeFormatAt(pos)) {
            return FixedContResult.FREE_MID_LINE;
          }
          if (source.columnAt(pos) <= SourcePreprocessor.AREA_A_END) {
            return FixedContResult.STOPPED;
          }
        }
        pos++;
      }
      consumeLineTerminator();
    }
    return FixedContResult.STOPPED;
  }

  private void consumeLineTerminator() {
    if (!eof() && peek() == '\r') {
      pendingNewline = true;
      pos++;
    }
    if (!eof() && peek() == '\n') {
      pendingNewline = true;
      pos++;
    }
  }

  private void skipFreeIdCommentEntry() {
    boolean atLineStart = false;
    while (!eof()) {
      if (!source.isFreeFormatAt(pos)) {
        if (atLineStart) {
          FixedContResult res = skipFixedIdCommentContinuations();
          if (res == FixedContResult.STOPPED) {
            return;
          }
          atLineStart = (res == FixedContResult.FREE_LINE_START);
          continue;
        }
        while (!eof() && (peek() == ' ' || peek() == '\t')) {
          pos++;
        }
        if (eof()) {
          return;
        }
        if (source.isFreeFormatAt(pos)) {
          continue;
        }
        if (peek() == '\n' || peek() == '\r') {
          consumeLineTerminator();
          atLineStart = true;
          continue;
        }
        if (source.columnAt(pos) <= SourcePreprocessor.AREA_A_END) {
          return;
        }
        while (!eof() && peek() != '\n' && peek() != '\r') {
          if (peek() != ' ' && peek() != '\t') {
            if (source.isFreeFormatAt(pos)) {
              break;
            }
            if (source.columnAt(pos) <= SourcePreprocessor.AREA_A_END) {
              return;
            }
          }
          pos++;
        }
        if (!eof() && (peek() == '\n' || peek() == '\r')) {
          consumeLineTerminator();
          atLineStart = true;
        }
        continue;
      }
      char ch = peek();
      if (ch == '\n' || ch == '\r') {
        atLineStart = true;
        pendingNewline = true;
        pos++;
        continue;
      }
      if (ch == ' ' || ch == '\t') {
        pos++;
        continue;
      }
      // Scan full digit-led words so tokens like "2026-AUTHOR." or "2026_PROGRAM-ID." never match a
      // paragraph or division header.
      if (isAsciiDigit(ch)) {
        while (!eof() && source.isFreeFormatAt(pos) && (isWordChar(peek()) || peek() == '_')) {
          pos++;
        }
        atLineStart = false;
        continue;
      }
      if (!isAsciiLetter(ch)) {
        // Consume attached identifier/word suffix so tokens like "X_PROGRAM-ID." or "_PROGRAM-ID."
        // never expose a mid-word header after non-word punctuation.
        pos++;
        if (ch != '.') {
          while (!eof() && source.isFreeFormatAt(pos) && (isWordChar(peek()) || peek() == '_')) {
            pos++;
          }
        }
        atLineStart = false;
        continue;
      }
      int wordStart = pos;
      while (!eof() && source.isFreeFormatAt(pos) && isWordChar(peek())) {
        pos++;
      }
      String upper = source.substring(wordStart, pos).toUpperCase(Locale.ROOT);
      int divEnd =
          (upper.equals("IDENTIFICATION")
                  || upper.equals("ID")
                  || upper.equals("ENVIRONMENT")
                  || upper.equals("DATA")
                  || upper.equals("PROCEDURE"))
              ? nextFreeWordEndOnLine(pos, "DIVISION")
              : -1;
      boolean isProcDivClause =
          upper.equals("PROCEDURE")
              && divEnd > 0
              && (nextFreeWordEndAcrossLines(divEnd, "USING") > 0
                  || nextFreeWordEndAcrossLines(divEnd, "RETURNING") > 0);
      if ((upper.equals("PROGRAM-ID") && hasFreePeriodAfter(pos))
          || (divEnd > 0 && hasFreePeriodAfter(divEnd))
          || isProcDivClause
          || (upper.equals("END") && isFreeEndProgramHeaderAfter(pos))
          || (atLineStart && isIdMetadataParagraphName(upper) && hasFreePeriodAfter(pos))) {
        pos = wordStart;
        return;
      }
      atLineStart = false;
    }
  }

  private int nextFreeWordEndAcrossLines(int idx, String expectedUpper) {
    int scan = idx;
    while (scan < length && source.isFreeFormatAt(scan)) {
      char c = source.charAt(scan);
      if (isWhitespace(c)) {
        scan++;
      } else if (c == '*' && scan + 1 < length && source.charAt(scan + 1) == '>') {
        scan += 2;
        while (scan < length && source.charAt(scan) != '\n' && source.charAt(scan) != '\r') {
          scan++;
        }
      } else {
        break;
      }
    }
    if (scan == idx
        || scan >= length
        || !source.isFreeFormatAt(scan)
        || !isAsciiLetter(source.charAt(scan))) {
      return -1;
    }
    int wordStart = scan;
    while (scan < length && source.isFreeFormatAt(scan) && isWordChar(source.charAt(scan))) {
      scan++;
    }
    return source.substring(wordStart, scan).equalsIgnoreCase(expectedUpper) ? scan : -1;
  }

  private int nextFreeWordEndOnLine(int idx, String expectedUpper) {
    int scan = idx;
    while (scan < length
        && source.isFreeFormatAt(scan)
        && (source.charAt(scan) == ' ' || source.charAt(scan) == '\t')) {
      scan++;
    }
    if (scan == idx
        || scan >= length
        || !source.isFreeFormatAt(scan)
        || !isAsciiLetter(source.charAt(scan))) {
      return -1;
    }
    int wordStart = scan;
    while (scan < length && source.isFreeFormatAt(scan) && isWordChar(source.charAt(scan))) {
      scan++;
    }
    return source.substring(wordStart, scan).equalsIgnoreCase(expectedUpper) ? scan : -1;
  }

  private boolean isFreeEndProgramHeaderAfter(int idx) {
    int progEnd = nextFreeWordEndOnLine(idx, "PROGRAM");
    if (progEnd < 0) {
      return false;
    }
    int scan = progEnd;
    while (scan < length
        && source.isFreeFormatAt(scan)
        && (source.charAt(scan) == ' ' || source.charAt(scan) == '\t')) {
      scan++;
    }
    if (scan == progEnd || scan >= length || !source.isFreeFormatAt(scan)) {
      return false;
    }
    char ch = source.charAt(scan);
    if (isAsciiLetter(ch) || isAsciiDigit(ch)) {
      while (scan < length && source.isFreeFormatAt(scan) && isWordChar(source.charAt(scan))) {
        scan++;
      }
      if (source.charAt(scan - 1) == '-') {
        return false;
      }
    } else if (ch == '"' || ch == '\'') {
      char quote = ch;
      scan++;
      boolean closed = false;
      while (scan < length && source.isFreeFormatAt(scan)) {
        char c = source.charAt(scan);
        if (c == '\n' || c == '\r') {
          return false;
        }
        scan++;
        if (c == quote) {
          if (scan < length && source.isFreeFormatAt(scan) && source.charAt(scan) == quote) {
            scan++;
          } else {
            closed = true;
            break;
          }
        }
      }
      if (!closed) {
        return false;
      }
    } else {
      return false;
    }
    return hasFreePeriodAfter(scan);
  }

  private boolean hasFreePeriodAfter(int idx) {
    int scan = idx;
    while (scan < length
        && source.isFreeFormatAt(scan)
        && (source.charAt(scan) == ' ' || source.charAt(scan) == '\t')) {
      scan++;
    }
    return scan < length
        && source.isFreeFormatAt(scan)
        && source.charAt(scan) == '.'
        && !hasDigitAt(scan + 1);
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
