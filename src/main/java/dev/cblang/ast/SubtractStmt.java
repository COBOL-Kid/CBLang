package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record SubtractStmt(
    List<Operand> subtrahends,
    List<Operand> fromOperands,
    List<Boolean> fromRounded,
    List<ArithmeticTarget> givingTargets,
    List<Statement> onSizeError,
    List<Statement> notOnSizeError,
    boolean corresponding,
    SourceSpan span)
    implements Statement {
  public SubtractStmt {
    Objects.requireNonNull(subtrahends, "subtrahends");
    Objects.requireNonNull(fromOperands, "fromOperands");
    Objects.requireNonNull(fromRounded, "fromRounded");
    Objects.requireNonNull(givingTargets, "givingTargets");
    Objects.requireNonNull(onSizeError, "onSizeError");
    Objects.requireNonNull(notOnSizeError, "notOnSizeError");
    Objects.requireNonNull(span, "span");
    subtrahends = List.copyOf(subtrahends);
    fromOperands = List.copyOf(fromOperands);
    fromRounded = List.copyOf(fromRounded);
    if (!fromRounded.isEmpty() && fromRounded.size() != fromOperands.size()) {
      throw new IllegalArgumentException("fromRounded must be empty or match fromOperands size");
    }
    givingTargets = List.copyOf(givingTargets);
    onSizeError = List.copyOf(onSizeError);
    notOnSizeError = List.copyOf(notOnSizeError);
  }

  public SubtractStmt(
      List<Operand> subtrahends,
      List<Operand> fromOperands,
      List<Boolean> fromRounded,
      List<ArithmeticTarget> givingTargets,
      List<Statement> onSizeError,
      List<Statement> notOnSizeError,
      SourceSpan span) {
    this(
        subtrahends,
        fromOperands,
        fromRounded,
        givingTargets,
        onSizeError,
        notOnSizeError,
        false,
        span);
  }

  public SubtractStmt(
      List<Operand> subtrahends,
      List<Operand> fromOperands,
      List<IdentifierRef> givingTargets,
      SourceSpan span) {
    this(
        subtrahends,
        fromOperands,
        List.of(),
        givingTargets == null
            ? null
            : givingTargets.stream()
                .map(t -> t == null ? null : new ArithmeticTarget(t, false))
                .toList(),
        List.of(),
        List.of(),
        false,
        span);
  }

  public boolean isFromRounded(int index) {
    return index < fromRounded.size() && fromRounded.get(index);
  }

  public boolean hasSizeError() {
    return !onSizeError.isEmpty() || !notOnSizeError.isEmpty();
  }
}
