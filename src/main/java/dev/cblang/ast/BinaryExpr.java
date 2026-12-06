package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record BinaryExpr(Expr left, BinaryOp op, Expr right, SourceSpan span) implements Expr {
    public BinaryExpr {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(span, "span");
    }
}
