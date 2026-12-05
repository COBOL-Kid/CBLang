package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ComparisonCondition(
        Expr left,
        ComparisonOp op,
        boolean negated,
        Expr right,
        SourceSpan span) implements Condition {
    public ComparisonCondition {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(span, "span");
    }
}
