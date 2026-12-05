package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record AddStmt(
        List<Operand> addends,
        List<Operand> toOperands,
        List<IdentifierRef> givingTargets,
        SourceSpan span) implements Statement {
    public AddStmt {
        Objects.requireNonNull(addends, "addends");
        Objects.requireNonNull(toOperands, "toOperands");
        Objects.requireNonNull(givingTargets, "givingTargets");
        Objects.requireNonNull(span, "span");
        addends = List.copyOf(addends);
        toOperands = List.copyOf(toOperands);
        givingTargets = List.copyOf(givingTargets);
    }
}
