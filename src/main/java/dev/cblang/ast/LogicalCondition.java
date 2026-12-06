package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record LogicalCondition(
        Condition left,
        LogicalOp op,
        Condition right,
        SourceSpan span) implements Condition {
    public LogicalCondition {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(span, "span");
    }
}
