package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;

public sealed interface Expr permits OperandExpr, UnaryExpr, BinaryExpr {
    SourceSpan span();
}
