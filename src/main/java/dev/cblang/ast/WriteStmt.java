package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record WriteStmt(
    IdentifierRef recordName,
    Operand fromSource,
    AdvancingClause advancing,
    List<Statement> invalidKey,
    List<Statement> notInvalidKey,
    SourceSpan span)
    implements Statement {
  public enum AdvancingPosition {
    BEFORE,
    AFTER
  }

  public record AdvancingClause(
      AdvancingPosition position, Operand lines, boolean page, SourceSpan span) {
    public AdvancingClause {
      Objects.requireNonNull(position, "position");
      Objects.requireNonNull(span, "span");
      if (page && lines != null) {
        throw new IllegalArgumentException("lines must be null when page is true");
      }
      if (!page && lines == null) {
        throw new IllegalArgumentException("lines must not be null when page is false");
      }
    }
  }

  public WriteStmt {
    Objects.requireNonNull(recordName, "recordName");
    Objects.requireNonNull(invalidKey, "invalidKey");
    Objects.requireNonNull(notInvalidKey, "notInvalidKey");
    Objects.requireNonNull(span, "span");
    invalidKey = List.copyOf(invalidKey);
    notInvalidKey = List.copyOf(notInvalidKey);
  }

  public WriteStmt(
      IdentifierRef recordName, Operand fromSource, AdvancingClause advancing, SourceSpan span) {
    this(recordName, fromSource, advancing, List.of(), List.of(), span);
  }

  public WriteStmt(IdentifierRef recordName, Operand fromSource, SourceSpan span) {
    this(recordName, fromSource, null, List.of(), List.of(), span);
  }

  public boolean hasInvalidKey() {
    return !invalidKey.isEmpty() || !notInvalidKey.isEmpty();
  }
}
