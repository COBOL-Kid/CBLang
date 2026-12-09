package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ComputeStmt(
    List<ArithmeticTarget> targets,
    Expr expression,
    List<Statement> onSizeError,
    List<Statement> notOnSizeError,
    SourceSpan span)
    implements Statement {
  public ComputeStmt {
    Objects.requireNonNull(targets, "targets");
    Objects.requireNonNull(expression, "expression");
    Objects.requireNonNull(onSizeError, "onSizeError");
    Objects.requireNonNull(notOnSizeError, "notOnSizeError");
    Objects.requireNonNull(span, "span");
    targets = List.copyOf(targets);
    onSizeError = List.copyOf(onSizeError);
    notOnSizeError = List.copyOf(notOnSizeError);
  }

  public ComputeStmt(List<IdentifierRef> targets, Expr expression, SourceSpan span) {
    this(
        targets == null
            ? null
            : targets.stream().map(t -> t == null ? null : new ArithmeticTarget(t, false)).toList(),
        expression,
        List.of(),
        List.of(),
        span);
  }

  public boolean hasSizeError() {
    return !onSizeError.isEmpty() || !notOnSizeError.isEmpty();
  }
}
