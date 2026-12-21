package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;

public sealed interface Expr permits OperandExpr, UnaryExpr, BinaryExpr {
  SourceSpan span();

  default Expr withSpan(SourceSpan newSpan) {
    return switch (this) {
      case OperandExpr(Operand operand, SourceSpan ignored) -> new OperandExpr(operand, newSpan);
      case UnaryExpr(UnaryOp op, Expr operand, SourceSpan ignored) ->
          new UnaryExpr(op, operand, newSpan);
      case BinaryExpr(Expr left, BinaryOp op, Expr right, SourceSpan ignored) ->
          new BinaryExpr(left, op, right, newSpan);
    };
  }
}
