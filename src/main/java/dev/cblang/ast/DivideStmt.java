package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DivideStmt(
    Operand first,
    DivideForm form,
    List<Operand> secondOperands,
    List<Boolean> secondRounded,
    List<ArithmeticTarget> givingTargets,
    IdentifierRef remainderTarget,
    List<Statement> onSizeError,
    List<Statement> notOnSizeError,
    SourceSpan span)
    implements Statement {
  public DivideStmt {
    Objects.requireNonNull(first, "first");
    Objects.requireNonNull(form, "form");
    Objects.requireNonNull(secondOperands, "secondOperands");
    Objects.requireNonNull(secondRounded, "secondRounded");
    Objects.requireNonNull(givingTargets, "givingTargets");
    // remainderTarget may be null when no REMAINDER clause is present
    Objects.requireNonNull(onSizeError, "onSizeError");
    Objects.requireNonNull(notOnSizeError, "notOnSizeError");
    Objects.requireNonNull(span, "span");
    secondOperands = List.copyOf(secondOperands);
    secondRounded = List.copyOf(secondRounded);
    if (!secondRounded.isEmpty() && secondRounded.size() != secondOperands.size()) {
      throw new IllegalArgumentException(
          "secondRounded must be empty or match secondOperands size");
    }
    givingTargets = List.copyOf(givingTargets);
    onSizeError = List.copyOf(onSizeError);
    notOnSizeError = List.copyOf(notOnSizeError);
  }

  public DivideStmt(
      Operand first,
      DivideForm form,
      List<Operand> secondOperands,
      List<IdentifierRef> givingTargets,
      IdentifierRef remainderTarget,
      SourceSpan span) {
    this(
        first,
        form,
        secondOperands,
        List.of(),
        givingTargets == null
            ? null
            : givingTargets.stream()
                .map(t -> t == null ? null : new ArithmeticTarget(t, false))
                .toList(),
        remainderTarget,
        List.of(),
        List.of(),
        span);
  }

  public boolean isSecondRounded(int index) {
    return index < secondRounded.size() && secondRounded.get(index);
  }

  public boolean hasSizeError() {
    return !onSizeError.isEmpty() || !notOnSizeError.isEmpty();
  }
}
