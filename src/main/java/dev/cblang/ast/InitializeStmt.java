package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record InitializeStmt(
    List<IdentifierRef> targets, List<ReplacingClause> replacing, SourceSpan span)
    implements Statement {
  public InitializeStmt {
    Objects.requireNonNull(targets, "targets");
    targets = List.copyOf(targets);
    if (targets.isEmpty()) {
      throw new IllegalArgumentException("targets must not be empty");
    }
    Objects.requireNonNull(replacing, "replacing");
    replacing = List.copyOf(replacing);
    Objects.requireNonNull(span, "span");
  }

  public record ReplacingClause(DataCategory category, Operand value, SourceSpan span) {
    public ReplacingClause {
      Objects.requireNonNull(category, "category");
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(span, "span");
    }
  }
}
