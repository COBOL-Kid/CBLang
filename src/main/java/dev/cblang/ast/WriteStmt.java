package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record WriteStmt(
    IdentifierRef recordName, Operand fromSource, AdvancingClause advancing, SourceSpan span)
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
    Objects.requireNonNull(span, "span");
  }

  public WriteStmt(IdentifierRef recordName, Operand fromSource, SourceSpan span) {
    this(recordName, fromSource, null, span);
  }
}
