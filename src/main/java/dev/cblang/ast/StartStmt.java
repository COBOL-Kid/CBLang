package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record StartStmt(
    String fileName,
    SourceSpan fileNameSpan,
    IdentifierRef keyRef,
    ComparisonOp op,
    boolean negated,
    List<Statement> invalidKey,
    List<Statement> notInvalidKey,
    SourceSpan span)
    implements Statement {
  public StartStmt {
    Objects.requireNonNull(fileName, "fileName");
    if (fileName.isBlank()) {
      throw new IllegalArgumentException("fileName must not be blank");
    }
    Objects.requireNonNull(fileNameSpan, "fileNameSpan");
    Objects.requireNonNull(op, "op");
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
