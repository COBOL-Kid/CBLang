package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DivideStmt(
        Operand first,
        DivideForm form,
        List<Operand> secondOperands,
        List<IdentifierRef> givingTargets,
        IdentifierRef remainderTarget,
        SourceSpan span) implements Statement {
    public DivideStmt {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(form, "form");
        Objects.requireNonNull(secondOperands, "secondOperands");
        Objects.requireNonNull(givingTargets, "givingTargets");
        // remainderTarget may be null when no REMAINDER clause is present
        Objects.requireNonNull(span, "span");
        secondOperands = List.copyOf(secondOperands);
        givingTargets = List.copyOf(givingTargets);
    }
}
