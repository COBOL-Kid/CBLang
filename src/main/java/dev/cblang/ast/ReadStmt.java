package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ReadStmt(
    String fileName,
    SourceSpan fileNameSpan,
    IdentifierRef intoTarget,
    List<Statement> atEnd,
    List<Statement> notAtEnd,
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
    Objects.requireNonNull(span, "span");
    atEnd = List.copyOf(atEnd);
    notAtEnd = List.copyOf(notAtEnd);
  }

  public boolean hasAtEnd() {
    return !atEnd.isEmpty() || !notAtEnd.isEmpty();
  }
}
