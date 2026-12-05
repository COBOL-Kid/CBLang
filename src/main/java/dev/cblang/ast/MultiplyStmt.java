package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record MultiplyStmt(
        Operand factor,
        List<Operand> byOperands,
        List<IdentifierRef> givingTargets,
        SourceSpan span) implements Statement {
    public MultiplyStmt {
        Objects.requireNonNull(factor, "factor");
        Objects.requireNonNull(byOperands, "byOperands");
        Objects.requireNonNull(givingTargets, "givingTargets");
        Objects.requireNonNull(span, "span");
        byOperands = List.copyOf(byOperands);
        givingTargets = List.copyOf(givingTargets);
    }
}
