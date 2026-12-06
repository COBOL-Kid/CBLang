package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record OperandExpr(Operand operand, SourceSpan span) implements Expr {
    public OperandExpr {
        Objects.requireNonNull(operand, "operand");
        Objects.requireNonNull(span, "span");
    }
}
