package dev.cblang.frontend;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record Token(
    TokenType type,
    String lexeme,
    SourceSpan span,
    boolean freeFormat,
    boolean precededByComma,
    boolean precededByWhitespace) {
  public Token(TokenType type, String lexeme, SourceSpan span) {
    this(type, lexeme, span, false, false, true);
  }

  public Token(TokenType type, String lexeme, SourceSpan span, boolean freeFormat) {
    this(type, lexeme, span, freeFormat, false, true);
  }

  public Token(
      TokenType type, String lexeme, SourceSpan span, boolean freeFormat, boolean precededByComma) {
    this(type, lexeme, span, freeFormat, precededByComma, true);
  }

  public Token {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(lexeme, "lexeme");
    Objects.requireNonNull(span, "span");
    if (type != TokenType.EOF && type != TokenType.STRING && lexeme.isEmpty()) {
      throw new IllegalArgumentException("lexeme must not be empty for token type " + type);
    }
  }
}
