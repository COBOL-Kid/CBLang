package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DisplayStmt(List<Operand> operands, boolean noAdvancing, SourceSpan span)
        implements Statement {
    public DisplayStmt {
        Objects.requireNonNull(operands, "operands");
        Objects.requireNonNull(span, "span");
        operands = List.copyOf(operands);
    }
}
