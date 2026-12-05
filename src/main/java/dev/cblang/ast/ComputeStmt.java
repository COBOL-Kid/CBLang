package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ComputeStmt(
        List<IdentifierRef> targets,
        Expr expression,
        SourceSpan span) implements Statement {
    public ComputeStmt {
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(span, "span");
        targets = List.copyOf(targets);
    }
}
