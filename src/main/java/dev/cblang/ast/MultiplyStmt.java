package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record MultiplyStmt(
    Operand factor,
    List<Operand> byOperands,
    List<Boolean> byRounded,
    List<ArithmeticTarget> givingTargets,
    List<Statement> onSizeError,
    List<Statement> notOnSizeError,
    SourceSpan span)
    implements Statement {
  public MultiplyStmt {
    Objects.requireNonNull(factor, "factor");
    Objects.requireNonNull(byOperands, "byOperands");
    Objects.requireNonNull(byRounded, "byRounded");
    Objects.requireNonNull(givingTargets, "givingTargets");
    Objects.requireNonNull(onSizeError, "onSizeError");
    Objects.requireNonNull(notOnSizeError, "notOnSizeError");
    Objects.requireNonNull(span, "span");
    byOperands = List.copyOf(byOperands);
    byRounded = List.copyOf(byRounded);
    if (!byRounded.isEmpty() && byRounded.size() != byOperands.size()) {
      throw new IllegalArgumentException("byRounded must be empty or match byOperands size");
    }
    givingTargets = List.copyOf(givingTargets);
    onSizeError = List.copyOf(onSizeError);
    notOnSizeError = List.copyOf(notOnSizeError);
  }

  public MultiplyStmt(
      Operand factor,
      List<Operand> byOperands,
      List<IdentifierRef> givingTargets,
      SourceSpan span) {
    this(
        factor,
        byOperands,
        List.of(),
        givingTargets == null
            ? null
            : givingTargets.stream()
                .map(t -> t == null ? null : new ArithmeticTarget(t, false))
                .toList(),
        List.of(),
        List.of(),
        span);
  }

  public boolean isByRounded(int index) {
    return index < byRounded.size() && byRounded.get(index);
  }

  public boolean hasSizeError() {
    return !onSizeError.isEmpty() || !notOnSizeError.isEmpty();
  }
}
