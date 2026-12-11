package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DeleteStmt(
    String fileName,
    SourceSpan fileNameSpan,
    List<Statement> invalidKey,
    List<Statement> notInvalidKey,
    SourceSpan span)
    implements Statement {
  public DeleteStmt {
    Objects.requireNonNull(fileName, "fileName");
    if (fileName.isBlank()) {
      throw new IllegalArgumentException("fileName must not be blank");
    }
    Objects.requireNonNull(fileNameSpan, "fileNameSpan");
    Objects.requireNonNull(invalidKey, "invalidKey");
    Objects.requireNonNull(notInvalidKey, "notInvalidKey");
    Objects.requireNonNull(span, "span");
    invalidKey = List.copyOf(invalidKey);
    notInvalidKey = List.copyOf(notInvalidKey);
  }

  public boolean hasInvalidKey() {
    return !invalidKey.isEmpty() || !notInvalidKey.isEmpty();
  }
}
