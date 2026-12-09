package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record GoToStmt(List<ProcedureRef> targets, IdentifierRef dependingOn, SourceSpan span)
    implements Statement {
  public GoToStmt {
    Objects.requireNonNull(targets, "targets");
    targets = List.copyOf(targets);
    if (targets.isEmpty()) {
      throw new IllegalArgumentException("targets must not be empty");
    }
    if (dependingOn == null && targets.size() != 1) {
      throw new IllegalArgumentException("unconditional GO TO must have exactly one target");
    }
    Objects.requireNonNull(span, "span");
  }

  public boolean isComputed() {
    return dependingOn != null;
  }
}
