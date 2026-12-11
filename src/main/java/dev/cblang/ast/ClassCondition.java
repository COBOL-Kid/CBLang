package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ClassCondition(Operand operand, ClassKind kind, boolean negated, SourceSpan span)
    implements Condition {
  public enum ClassKind {
    NUMERIC,
    ALPHABETIC,
    ALPHABETIC_LOWER,
    ALPHABETIC_UPPER
  }

  public ClassCondition {
    Objects.requireNonNull(operand, "operand");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(span, "span");
  }
}
