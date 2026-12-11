package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ReadStmt(
    String fileName,
    SourceSpan fileNameSpan,
    boolean nextRecord,
    boolean previousRecord,
    IdentifierRef intoTarget,
    IdentifierRef keyRef,
    List<Statement> atEnd,
    List<Statement> notAtEnd,
    List<Statement> invalidKey,
    List<Statement> notInvalidKey,
    SourceSpan span)
    implements Statement {
  public ReadStmt {
    Objects.requireNonNull(fileName, "fileName");
    if (fileName.isBlank()) {
      throw new IllegalArgumentException("fileName must not be blank");
    }
    Objects.requireNonNull(fileNameSpan, "fileNameSpan");
    Objects.requireNonNull(atEnd, "atEnd");
    Objects.requireNonNull(notAtEnd, "notAtEnd");
    Objects.requireNonNull(invalidKey, "invalidKey");
    Objects.requireNonNull(notInvalidKey, "notInvalidKey");
    Objects.requireNonNull(span, "span");
    atEnd = List.copyOf(atEnd);
    notAtEnd = List.copyOf(notAtEnd);
    invalidKey = List.copyOf(invalidKey);
    notInvalidKey = List.copyOf(notInvalidKey);
  }

  public ReadStmt(
      String fileName,
      SourceSpan fileNameSpan,
      IdentifierRef intoTarget,
      List<Statement> atEnd,
      List<Statement> notAtEnd,
      SourceSpan span) {
    this(
        fileName,
        fileNameSpan,
        false,
        false,
        intoTarget,
        null,
        atEnd,
        notAtEnd,
        List.of(),
        List.of(),
        span);
  }

  public boolean hasAtEnd() {
    return !atEnd.isEmpty() || !notAtEnd.isEmpty();
  }

  public boolean hasInvalidKey() {
    return !invalidKey.isEmpty() || !notInvalidKey.isEmpty();
  }
}
