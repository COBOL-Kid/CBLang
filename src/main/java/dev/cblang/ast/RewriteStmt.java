package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record RewriteStmt(
    IdentifierRef recordName,
    Operand fromSource,
    List<Statement> invalidKey,
    List<Statement> notInvalidKey,
    SourceSpan span)
    implements Statement {
  public RewriteStmt {
    Objects.requireNonNull(recordName, "recordName");
    Objects.requireNonNull(invalidKey, "invalidKey");
    Objects.requireNonNull(notInvalidKey, "notInvalidKey");
    Objects.requireNonNull(span, "span");
    invalidKey = List.copyOf(invalidKey);
    notInvalidKey = List.copyOf(notInvalidKey);
  }

  public RewriteStmt(IdentifierRef recordName, Operand fromSource, SourceSpan span) {
    this(recordName, fromSource, List.of(), List.of(), span);
  }

  public boolean hasInvalidKey() {
    return !invalidKey.isEmpty() || !notInvalidKey.isEmpty();
  }
}
