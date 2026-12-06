package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record SubtractStmt(
        List<Operand> subtrahends,
        List<Operand> fromOperands,
        List<IdentifierRef> givingTargets,
        SourceSpan span) implements Statement {
    public SubtractStmt {
        Objects.requireNonNull(subtrahends, "subtrahends");
        Objects.requireNonNull(fromOperands, "fromOperands");
        Objects.requireNonNull(givingTargets, "givingTargets");
        Objects.requireNonNull(span, "span");
        subtrahends = List.copyOf(subtrahends);
        fromOperands = List.copyOf(fromOperands);
        givingTargets = List.copyOf(givingTargets);
    }
}
