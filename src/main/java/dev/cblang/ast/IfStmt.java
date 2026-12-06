package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record IfStmt(
        Condition condition,
        List<Statement> thenBranch,
        List<Statement> elseBranch,
        SourceSpan span) implements Statement {
    public IfStmt {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(thenBranch, "thenBranch");
        Objects.requireNonNull(elseBranch, "elseBranch");
        Objects.requireNonNull(span, "span");
        thenBranch = List.copyOf(thenBranch);
        elseBranch = List.copyOf(elseBranch);
    }
}
