package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ComparisonCondition(
    Expr left,
    ComparisonOp op,
    boolean negated,
    Expr right,
    SourceSpan span,
    boolean abbreviatedObject,
    boolean abbreviatedExplicitNot)
    implements Condition {
  public ComparisonCondition(
      Expr left, ComparisonOp op, boolean negated, Expr right, SourceSpan span) {
    this(left, op, negated, right, span, false, false);
  }

  public ComparisonCondition {
    Objects.requireNonNull(left, "left");
    Objects.requireNonNull(op, "op");
    Objects.requireNonNull(right, "right");
    Objects.requireNonNull(span, "span");
  }
}
