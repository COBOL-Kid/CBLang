package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record AddStmt(
    List<Operand> addends,
    List<Operand> toOperands,
    List<Boolean> toRounded,
    List<ArithmeticTarget> givingTargets,
    List<Statement> onSizeError,
    List<Statement> notOnSizeError,
    boolean corresponding,
    SourceSpan span)
    implements Statement {
  public AddStmt {
    Objects.requireNonNull(addends, "addends");
    Objects.requireNonNull(toOperands, "toOperands");
    Objects.requireNonNull(toRounded, "toRounded");
    Objects.requireNonNull(givingTargets, "givingTargets");
    Objects.requireNonNull(onSizeError, "onSizeError");
    Objects.requireNonNull(notOnSizeError, "notOnSizeError");
    Objects.requireNonNull(span, "span");
    addends = List.copyOf(addends);
    toOperands = List.copyOf(toOperands);
    toRounded = List.copyOf(toRounded);
    if (!toRounded.isEmpty() && toRounded.size() != toOperands.size()) {
      throw new IllegalArgumentException("toRounded must be empty or match toOperands size");
    }
    givingTargets = List.copyOf(givingTargets);
    onSizeError = List.copyOf(onSizeError);
    notOnSizeError = List.copyOf(notOnSizeError);
  }

  public AddStmt(
      List<Operand> addends,
      List<Operand> toOperands,
      List<Boolean> toRounded,
      List<ArithmeticTarget> givingTargets,
      List<Statement> onSizeError,
      List<Statement> notOnSizeError,
      SourceSpan span) {
    this(addends, toOperands, toRounded, givingTargets, onSizeError, notOnSizeError, false, span);
  }

  public AddStmt(
      List<Operand> addends,
      List<Operand> toOperands,
      List<IdentifierRef> givingTargets,
      SourceSpan span) {
    this(
        addends,
        toOperands,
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

  public boolean isToRounded(int index) {
    return index < toRounded.size() && toRounded.get(index);
  }

  public boolean hasSizeError() {
    return !onSizeError.isEmpty() || !notOnSizeError.isEmpty();
  }
}
