package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/** COBOL {@code CANCEL} statement supporting one or more program targets. */
public record CancelStmt(List<Operand> targets, SourceSpan span) implements Statement {
  public CancelStmt {
    Objects.requireNonNull(targets, "targets");
    Objects.requireNonNull(span, "span");
    if (targets.isEmpty()) {
      throw new IllegalArgumentException("targets must not be empty");
    }
    for (Operand target : targets) {
      Objects.requireNonNull(target, "target");
    }
    targets = List.copyOf(targets);
  }

  public CancelStmt(Operand target, SourceSpan span) {
    this(List.of(Objects.requireNonNull(target, "target")), span);
  }
}
