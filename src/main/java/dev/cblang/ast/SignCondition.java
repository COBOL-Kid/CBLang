package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record SignCondition(Expr operand, SignKind kind, boolean negated, SourceSpan span)
    implements Condition {
  public enum SignKind {
    POSITIVE,
    NEGATIVE,
    ZERO
  }

  public SignCondition {
    Objects.requireNonNull(operand, "operand");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(span, "span");
  }
}
