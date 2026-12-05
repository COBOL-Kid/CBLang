package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record StopRunStmt(SourceSpan span) implements Statement {
    public StopRunStmt {
        Objects.requireNonNull(span, "span");
    }
}
